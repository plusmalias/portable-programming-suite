package com.ppsuite.app

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ppsuite.core.*
import com.termux.terminal.TerminalSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job as Work
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** What one agent's pane shows. */
data class AgentView(val agent: Agent, val state: AgentState, val unread: Int, val session: TerminalSession?)

/**
 * A project's swarm: real terminals, one per agent, each in its own copy of the project. Use on the main thread.
 * The app never types into an agent's terminal by itself, because the text could answer a question meant for the person.
 */
class Swarm(private val app: App, val project: String) {
    private val guest = "/root/.pps/swarm/$project"
    private val host = app.linux.hostFile(guest)
    private val board = SwarmBoard(File(host, "board"))
    private val prefs = app.getSharedPreferences("swarm", Context.MODE_PRIVATE)
    private val prefix = "swarm:$project:"
    /** Outside the Linux folder, as the wall needs. */
    private val walls = File(app.filesDir, "walls/$project")
    private val wall = SwarmWall(host, guest, app.linux.rootfs, walls)
    private val lessons = File(app.filesDir, "lessons/$project")
    private fun binds(r: SwarmRun) = if (r.walled) wall.binds() else emptyMap()

    var run by mutableStateOf<SwarmRun?>(null); private set
    var loaded by mutableStateOf(false); private set
    var agents by mutableStateOf<List<AgentView>>(emptyList()); private set
    var messages by mutableStateOf<List<SwarmMessage>>(emptyList()); private set
    /** What the team knows together. */
    var tasks by mutableStateOf<List<SwarmTask>>(emptyList()); private set
    var notes by mutableStateOf<List<SwarmNote>>(emptyList()); private set
    /** What is running now, such as combining. */
    var busy by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null)
    var done by mutableStateOf<String?>(null)
    var result by mutableStateOf<SwarmGit.Result?>(null); private set
    /** Tests running on the combined work, or Claude fixing a conflict in it. */
    var extra by mutableStateOf<TerminalSession?>(null); private set
    var extraIsTest by mutableStateOf(false); private set
    var extraExit by mutableStateOf<Int?>(null); private set
    /** Agents that still have to start. One at a time, so questions on first start don't pile up. */
    private val queue = ArrayDeque<Pair<Agent, Boolean>>()
    private var starting: String? = null
    private val openedAt = HashMap<String, Long>()
    private var watching: Work? = null

    // ---- the workflow ----
    /** Where the coordinator has got to. Null for swarms without a workflow. */
    var flow by mutableStateOf<FlowState?>(null); private set
    /** The clash that stopped the workflow, for "Ask Claude to fix it". */
    var flowConflict by mutableStateOf<SwarmGit.Result.Conflict?>(null); private set
    var plan by mutableStateOf<String?>(null); private set
    private var flowWorking = false
    private var flowTesting = false
    private var lastReady: SwarmGit.Result.Ready? = null
    private val wokenAt = HashMap<String, Long>()

    init {
        app.terminals.bells += { s -> agents.firstOrNull { it.session === s }?.let { if (it.agent.tool == AgentTool.ANTIGRAVITY && board.rawState(it.agent.name) == "tool") { board.setState(it.agent.name, "needs"); look() } } }
        app.terminals.watchers += { s -> if (s === extra && !s.isRunning) extraExit = s.exitStatus }
        app.scope.launch(Dispatchers.Main) {
            run = withContext(Dispatchers.IO) { File(host, "run.json").takeIf { it.isFile }?.let { SwarmRun.parse(it.readText()) } }
            flow = withContext(Dispatchers.IO) { board.flow() }
            loaded = true
            // The app stopped between creating the swarm and sending the first steps.
            run?.let { r -> if (flow == null && r.flow != null) engine(r)?.let { apply(it.start()) } }
            watch()
        }
    }

    // The form, kept here so switching tabs never loses it.
    var goal by mutableStateOf("")
    var team by mutableStateOf(prefs.getString("team2", null)?.let { SwarmRun.parse(it)?.agents?.map { a -> if (Edition.antigravity == null && a.tool == AgentTool.ANTIGRAVITY) a.copy(tool = AgentTool.CLAUDE, model = null) else a } } ?: listOf(member(AgentJob.BUILDER), member(AgentJob.TESTER)))
    var flowSettings by mutableStateOf(prefs.getString("flow", null)?.let { runCatching { FlowSettings.parse(Protocol.json.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject) }.getOrNull() } ?: FlowSettings())
    private fun member(j: AgentJob) = Agent(j.label, j, "", AgentTool.CLAUDE, null, PermissionMode.AUTO, "")
    fun addAgent() {
        val job = listOf(AgentJob.REVIEWER, AgentJob.TESTER, AgentJob.BUILDER, AgentJob.DESIGNER).first { j -> team.none { it.name.equals(j.label, ignoreCase = true) } }
        team = team + member(job)
    }
    val freeMemoryMb: Long get() = android.app.ActivityManager.MemoryInfo().also { app.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.availMem / 1_000_000

    private fun git(r: SwarmRun) = SwarmGit(r, Projects.guest(project), "$guest/copies", "$guest/${SwarmWall.HUB}") { folder ->
        // Git runs settings and hooks it finds in a folder, and agents can write in these. So they stay behind the wall.
        val theirs = folder.startsWith("$guest/"); Repo { app.linux.capture(it, folder, if (theirs) launch(r).gitEnv else emptyMap(), if (theirs) binds(r) else emptyMap()) }
    }
    private fun launch(r: SwarmRun) = SwarmLaunch(r, "$guest/board", "$guest/files")
    private fun key(name: String) = prefix + name
    private val AgentView.running get() = session?.isRunning == true
    val anyRunning get() = agents.any { it.running } || queue.isNotEmpty()

    private fun act(label: String, work: suspend () -> Unit) {
        if (busy != null) return
        busy = label; error = null; done = null
        app.scope.launch(Dispatchers.Main) { runCatching { work() }.onFailure { error = it.message ?: "That didn't work" }; busy = null; look() }
    }

    fun start(goal: String, team: List<Agent>) = act("Making a copy for each agent") {
        SwarmRun.problem(goal, team)?.let { throw IOException(it) }
        val agents = team.map { it.copy(session = UUID.randomUUID().toString()) }
        val r = withContext(Dispatchers.IO) {
            val s = app.projects.repo(project).state() ?: throw IOException("Start tracking this project in the Git tab first")
            if (!s.head.hasCommits) throw IOException("Make a first commit in the Git tab, so the agents have something to copy")
            if (s.changes.isNotEmpty()) throw IOException("Commit your changes in the Git tab first. The agents only get what is committed")
            if (app.projects.gitUser() == null) throw IOException("Git needs your name and email first. Add them in the Git tab")
            val r = SwarmRun(java.lang.Long.toString(System.currentTimeMillis() / 1000, 36), project, goal.trim(), s.head.branch ?: throw IOException("Switch to a branch in the Git tab first"), app.projects.repo(project).commitId(), agents, System.currentTimeMillis(), flowSettings.clamped(), walled = true)
            app.linux.deleteTree(host); app.linux.deleteTree(walls)
            File(host, "copies").mkdirs(); File(host, "files/no-github").mkdirs()
            try {
                board.create(agents.map { it.name }); writeFiles(r)
                val files = app.linux.capture(listOf("git", "-c", "core.quotePath=false", "ls-files"), Projects.guest(project)).text.lines()
                board.prepare(ProjectMap.of(files), if (lessons.isFile) lessons.readLines().filter { it.isNotBlank() } else emptyList())
                git(r).makeCopies(); addHooks(r)
                File(host, "run.json").writeText(r.toJson())
            } catch (e: Throwable) { app.linux.deleteTree(host); app.linux.deleteTree(walls); throw e }
            r
        }
        prefs.edit().putString("team2", r.toJson()).putString("flow", flowSettings.clamped().toJson().toString()).apply()
        run = r; result = null; this.goal = ""; flowConflict = null; lastReady = null; plan = null
        // The first steps are waiting in each agent's inbox when it starts.
        r.flow?.let { f -> apply(SwarmFlow(r, f).start()) }
        queue += agents.map { it to false }; watch()
    }

    private fun writeFiles(r: SwarmRun) {
        val l = launch(r)
        File(app.linux.rootfs, "usr/local/bin/swarm").apply { parentFile!!.mkdirs(); app.assets.open("swarm").use { i -> outputStream().use { i.copyTo(it) } }; setExecutable(true, false) }
        File(host, "files/claude.json").writeText(l.claudeSettings()); File(host, "files/antigravity.json").writeText(l.antigravitySettings()); File(host, "files/antigravity-auto.json").writeText(l.antigravitySettings(auto = true)); File(host, "files/ignore").writeText(SwarmLaunch.IGNORE + File(app.linux.rootfs, "root/.config/git/ignore").let { if (it.isFile) it.readText() else "" })
    }
    private fun addHooks(r: SwarmRun) {
        for (a in r.agents.filter { it.tool == AgentTool.ANTIGRAVITY }) File(host, "copies/${a.name}/${SwarmLaunch.HOOKS}").let { f -> if (!f.exists()) { f.parentFile!!.mkdirs(); f.writeText(launch(r).antigravityHooks()) } }
    }

    /** Opens an agent's terminal again, in the same conversation if it got that far. */
    fun reopen(a: Agent) { if (agents.none { it.agent == a && it.running } && queue.none { it.first == a }) { queue += a to true; watch() } }
    fun reopenAll() { run?.agents?.forEach(::reopen) }

    private fun open(r: SwarmRun, a: Agent, again: Boolean) {
        val folder = "$guest/copies/${a.name}"
        val resume = if (!again) null else when (a.tool) {
            AgentTool.CLAUDE -> a.session.takeIf { File(if (r.walled) wall.chats else File(app.linux.rootfs, "root/.claude/projects"), "${Transcript.folderName(folder)}/$it.jsonl").isFile }
            AgentTool.ANTIGRAVITY -> board.antigravitySession(a.name)
        }
        File(host, "board/state/${a.name}").delete()
        app.terminals.close(key(a.name))
        val program = if (a.tool == AgentTool.CLAUDE) "claude" else Antigravity.PROGRAM
        val s = app.terminals.open(key(a.name), folder, launch(r).command(a, program, resume), "Agents are working in $project", launch(r).env(a), binds(r))
        // A terminal's program only starts once it has a size, and this one may not be on screen.
        s.updateSize(60, 20, 10, 20)
        starting = a.name; openedAt[a.name] = SystemClock.elapsedRealtime()
    }

    /** Reads the shared folder once a second while there is something to see. */
    private fun watch() {
        if (watching?.isActive == true || run == null) return
        watching = app.scope.launch(Dispatchers.Main) {
            while (isActive && run != null) {
                look()
                stepFlow()
                val r = run ?: break
                // The next agent starts when the one before it has settled.
                val before = agents.firstOrNull { it.agent.name == starting }
                if (queue.isNotEmpty() && (before == null || !before.running || board.rawState(before.agent.name) != null)) {
                    val (a, again) = queue.removeFirst()
                    runCatching { open(r, a, again) }.onFailure { error = "${a.name}: ${it.message}" }
                    look()
                }
                delay(1000)
                if (!anyRunning && !app.visible) break
            }
        }
    }
    private fun engine(r: SwarmRun) = r.flow?.let { SwarmFlow(r, it) }

    /** Saves the coordinator's new state and does what it asked. */
    private fun apply(step: Step) {
        val r = run ?: return
        val (st, actions) = step
        flow = st
        val stageText = buildString {
            append(st.stage.label); r.flow?.let { append(", round ${st.round} of ${it.maxRounds}") }
            if (st.paused) append(" (paused by the person)"); if (st.note.isNotEmpty()) append(". ${st.note}")
        }
        runCatching { board.saveFlow(st); board.setStage(st.round, stageText) }
        for (a in actions) runCatching {
            when (a) {
                is FlowAction.Say -> {
                    board.post(a.to, a.text, SwarmFlow.COORDINATOR)
                    // A new stage is a fresh start for the agents' message share too.
                    (if (a.to == "all") r.agents.map { it.name } else listOf(a.to)).forEach(board::keepGoing)
                }
                is FlowAction.Reopen -> board.reopen(a.names)
                FlowAction.ClearPlan -> board.clearPlan()
                is FlowAction.Alert -> app.alert(project, 3, a.title, a.text)
            }
        }.onFailure { error = it.message }
        if (st.stage == Stage.READY && result == null) lastReady?.let { result = it }
        look()
    }

    /** One step of the workflow. Runs every second with the watcher. */
    private fun stepFlow() {
        val r = run ?: return
        val e = engine(r) ?: return
        val st = flow ?: return
        if (st.paused || busy != null || flowWorking) return
        wake()
        // True only while nothing changed since this step began: the swarm, its stage and the pause.
        fun still() = run === r && flow?.stage == st.stage && flow?.paused == false
        when (st.stage) {
            Stage.PLAN, Stage.PLAN_READY, Stage.BUILD, Stage.REVIEW -> {
                plan = board.plan()
                val next = e.tick(st, board.done(), board.verdicts(), plan)
                if (next.first != st || next.second.isNotEmpty()) apply(next)
            }
            Stage.COMBINE -> {
                flowWorking = true
                app.scope.launch(Dispatchers.Main) {
                    val out = runCatching { withContext(Dispatchers.IO) { git(r).combine() } }
                    flowWorking = false
                    if (!still()) return@launch
                    out.onFailure { error = "Combining: ${it.message}"; apply(e.pause(st) to emptyList()) }
                    out.onSuccess { res ->
                        when (res) {
                            is SwarmGit.Result.Ready -> { lastReady = res; flowConflict = null; apply(e.combined(st, null)) }
                            is SwarmGit.Result.Conflict -> { flowConflict = res; apply(e.combined(st, res.with, res.files)) }
                        }
                    }
                }
            }
            Stage.TEST -> when {
                // The test terminal was closed before it reported back: run the tests again.
                flowTesting && extra == null -> flowTesting = false
                flowTesting && extraExit != null -> {
                    flowTesting = false
                    val tail = runCatching { extra?.emulator?.screen?.transcriptText.orEmpty() }.getOrDefault("")
                    apply(e.tested(st, extraExit == 0, tail))
                }
                !flowTesting -> {
                    flowWorking = true
                    app.scope.launch(Dispatchers.Main) {
                        val c = withContext(Dispatchers.IO) { runCatching { testCommand() }.getOrNull() }
                        flowWorking = false
                        if (!still()) return@launch
                        if (c == null) apply(e.tested(st, null, "")) else { test(c); flowTesting = true }
                    }
                }
            }
            Stage.READY -> if (result == null && lastReady == null && !flowWorking) {
                // After the app was restarted: combine once more to show the result.
                flowWorking = true
                app.scope.launch(Dispatchers.Main) {
                    val res = runCatching { withContext(Dispatchers.IO) { git(r).combine() } }.getOrNull()
                    flowWorking = false
                    if (run !== r) return@launch
                    if (res is SwarmGit.Result.Ready) { lastReady = res; result = res } else if (res != null) result = res
                }
            }
            Stage.NEEDS_YOU -> {}
        }
    }

    /**
     * Combines afresh and shows the work to accept: the person's branch may have moved, or the tests may have changed a file.
     * Agents may still be waiting for the coordinator, which is safe to combine around.
     */
    fun showResult() {
        val r = run ?: return
        if (flowWorking) return
        closeExtra(); flowTesting = false; act("Combining the work") { result = withContext(Dispatchers.IO) { git(r).combine() }.also { if (it is SwarmGit.Result.Ready) lastReady = it } }
    }

    /**
     * In a workflow, an agent that has stopped only hears its next step if something types into its terminal. This types the
     * same line as the Nudge button, only when someone wrote to it, and never while it's asking anything.
     */
    private fun wake() {
        val now = SystemClock.elapsedRealtime()
        for (v in agents) if (canNudge(v) && board.needsWaking(v.agent.name) && now - (wokenAt[v.agent.name] ?: 0) > 45_000) { wokenAt[v.agent.name] = now; nudge(v.agent) }
    }

    fun approvePlan() { val r = run ?: return; val st = flow ?: return; val p = board.plan() ?: return; engine(r)?.let { apply(it.approvePlan(st, p)) } }
    fun revisePlan(note: String) { val r = run ?: return; val st = flow ?: return; val p = board.plan() ?: return; if (note.isNotBlank()) engine(r)?.let { apply(it.revisePlan(st, p, note)) } }
    fun pauseFlow() { val r = run ?: return; val st = flow ?: return; engine(r)?.let { apply(it.pause(st) to emptyList()) } }
    /** Resumes after a pause, combines again after a conflict, or allows one more review round. */
    fun resumeFlow() { val r = run ?: return; val st = flow ?: return; engine(r)?.let { closeExtra(); flowTesting = false; apply(it.resume(st)) } }

    /** The screen calls this when it appears. */
    fun appear() { if (run != null) { look(); watch() } }

    private fun look() {
        val r = run ?: run { agents = emptyList(); messages = emptyList(); tasks = emptyList(); notes = emptyList(); return }
        val now = r.agents.map { a ->
            val s = app.terminals.find(key(a.name))
            val state = when { s?.isRunning == true -> board.state(a.name).let {
                // Nothing reports the questions a program asks before it starts, such as whether to trust the folder. Starting takes a second or two.
                if (it == AgentState.STARTING && SystemClock.elapsedRealtime() - (openedAt[a.name] ?: 0) > 8000) AgentState.NEEDS_YOU else it
            }
                 queue.any { it.first == a } -> AgentState.STARTING; else -> AgentState.STOPPED }
            AgentView(a, state, board.unread(a.name), s)
        }
        for (v in now) if (v.state == AgentState.NEEDS_YOU && agents.firstOrNull { it.agent == v.agent }?.state != AgentState.NEEDS_YOU) app.alert(project, 3, "${v.agent.name} needs you in $project", "An agent is waiting for your answer")
        if (now.isNotEmpty() && now.all { it.state == AgentState.DONE } && agents.any { it.state != AgentState.DONE } && agents.isNotEmpty()) app.alert(project, 3, "The swarm has finished in $project", "Combine the work to see the result")
        if (now != agents) agents = now
        if (board.messageCount() != messages.size) messages = board.messages()
        board.tasks().let { if (it != tasks) tasks = it }; board.notes().let { if (it != notes) notes = it }
    }

    /** Someone typed in an agent's terminal. If it was asking something, this may be the answer. */
    fun typed(v: AgentView, key: Int) {
        if (board.rawState(v.agent.name) == "needs" && (key == 13 || key == 10 || key == 27 || key.toChar() in '1'..'9' || key.toChar() in "yn")) { board.setState(v.agent.name, "working"); look() }
    }

    fun say(to: String, text: String) { app.scope.launch(Dispatchers.Main) { runCatching { withContext(Dispatchers.IO) { board.post(to, text) } }.onFailure { error = it.message }; look() } }
    fun keepGoing(a: Agent) { board.keepGoing(a.name); look() }
    fun canNudge(v: AgentView) = v.running && v.unread > 0 && (v.state == AgentState.IDLE || v.state == AgentState.DONE)
    /** Only when the person asks, and only while the agent isn't asking anything. */
    fun nudge(a: Agent) {
        val v = agents.firstOrNull { it.agent == a } ?: return
        if (!canNudge(v)) return
        v.session!!.write("Read your new messages: swarm inbox")
        app.scope.launch(Dispatchers.Main) { delay(300); look(); agents.firstOrNull { it.agent == a }?.let { if (it.running && it.state != AgentState.NEEDS_YOU) it.session!!.write("\r") } }
    }

    fun stopAll() { queue.clear(); starting = null; app.terminals.closeAll(prefix); extra = null; look() }

    val canCombine get() = busy == null && queue.isEmpty() && agents.none { it.running && it.state in setOf(AgentState.WORKING, AgentState.NEEDS_YOU, AgentState.STARTING) }
    fun combine() { val r = run ?: return; if (!canCombine) return; closeExtra(); act("Combining the work") { result = withContext(Dispatchers.IO) { git(r).combine() } } }
    fun backToAgents() { closeExtra(); result = null }
    fun closeExtra() { app.terminals.close(key(SwarmRun.COMBINED)); extra = null; extraExit = null }

    /** The project's own test command, if it has one. Reads files: use it off the main thread. */
    fun testCommand(): RunChoice? = File(host, "copies/${SwarmRun.COMBINED}").let { d -> ProjectType.choices(d.list().orEmpty().toList(), File(d, "package.json").takeIf { it.isFile }?.let(Projects::readText)) }.firstOrNull { it.label.contains("test", ignoreCase = true) && it.command.isNotEmpty() }
    private fun openExtra(test: Boolean, guestCommand: List<String>, env: Map<String, String> = emptyMap()) {
        val r = run ?: return
        closeExtra(); extraIsTest = test
        extra = app.terminals.open(key(SwarmRun.COMBINED), "$guest/copies/${SwarmRun.COMBINED}", guestCommand, if (test) "Testing $project" else "Claude is fixing a conflict in $project", env, binds(r))
    }
    // CI=1 makes runners such as vitest finish instead of watching for changes.
    fun test(c: RunChoice) = openExtra(true, listOf("/bin/bash", "-lc", c.command), mapOf("CI" to "1"))
    fun fixConflict(c: SwarmGit.Result.Conflict) = openExtra(false, listOf("claude", "--permission-mode", PermissionMode.ASK.cli,
        "Several agents worked on this project on separate branches, and their work is being merged here. These files have conflicts with ${c.with}'s work:\n\n${c.files.joinToString("\n") { "- $it" }}\n\nThe goal was: ${run?.goal}\n\nResolve them so the intent of both sides is kept, finish the merge commit, and tell me what you decided. Don't push."))

    fun accept() { val r = run ?: return; act("Adding the work to ${r.branch}") {
        withContext(Dispatchers.IO) {
            git(r).accept()
            // What this team learned helps the next one.
            runCatching { SwarmBoard.lessons(board.notes()).let { if (it.isNotEmpty()) { lessons.parentFile!!.mkdirs(); SafeFile.write(lessons, it.joinToString("\n")) } } }
        }
        end(r); done = "The swarm's work is on ${r.branch} now"; app.gitWork(project).refresh()
    } }
    fun throwAway() { val r = run ?: return; act("Throwing the swarm's work away") { end(r) } }
    private suspend fun end(r: SwarmRun) {
        stopAll(); extraExit = null
        withContext(Dispatchers.IO) { git(r).throwAway(); app.linux.deleteTree(host); app.linux.deleteTree(walls) }
        run = null; result = null; flow = null; flowConflict = null; lastReady = null; plan = null; flowTesting = false; look()
    }
    /** The project is being deleted. */
    suspend fun forget() { stopAll(); run = null; watching?.cancel(); withContext(Dispatchers.IO) { app.linux.deleteTree(host); app.linux.deleteTree(walls); lessons.delete() } }
}

/** Google's own command line agent, installed and signed in by the person through Google's own script and page. */
object Antigravity {
    const val PROGRAM = "/root/.local/bin/agy"
    fun installed(app: App) = File(app.linux.rootfs, PROGRAM.trimStart('/')).isFile
    fun signedIn(app: App) = installed(app) && app.linux.capture(listOf(PROGRAM, "login", "--status")).code == 0
    /** Each model's id and Google's name for it. One per line, with a tab between. */
    fun models(app: App): Map<String, String> = app.linux.capture(listOf(PROGRAM, "models")).takeIf { it.code == 0 }?.text.orEmpty().lines().map { it.split('\t') }.filter { it.size >= 2 && it[0].isNotBlank() }.associate { it[0].trim() to it[1].trim() }
}

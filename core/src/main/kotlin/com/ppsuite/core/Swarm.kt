package com.ppsuite.core

import kotlinx.serialization.json.*
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class AgentTool(val label: String) { CLAUDE("Claude"), ANTIGRAVITY("Antigravity") }

enum class AgentJob(val label: String, val brief: String) {
    BUILDER("Builder", "Write the code that reaches the goal. Tell the others when something is ready to test or review."),
    TESTER("Tester", "Write and run tests for what the others make. Tell whoever wrote the code exactly what fails and how to repeat it."),
    REVIEWER("Reviewer", "Read what the others wrote and look for bugs, security holes and needless complexity. Tell the author; don't rewrite it yourself."),
    DESIGNER("Designer", "Make it clear and pleasant to use: layout, wording, colour, and how it works for everyone."),
    OTHER("Something else", ""),
}

/** [name] is also how the others address it. [session] lets Claude Code open the same conversation again. */
data class Agent(val name: String, val job: AgentJob, val task: String, val tool: AgentTool, val model: String?, val mode: PermissionMode, val session: String) {
    val brief get() = listOf(job.brief, task.trim()).filter { it.isNotEmpty() }.joinToString(" ")
}

data class SwarmRun(val id: String, val project: String, val goal: String, /** The person's branch, and where it was at the start. */ val branch: String, val base: String, val agents: List<Agent>, val created: Long,
    /** How the team works. Null for swarms started before workflows existed: the agents just talk. */ val flow: FlowSettings? = null,
    /** The team works behind a [SwarmWall], in its own copy of the history. False for swarms started before that existed. */ val walled: Boolean = false) {
    val prefix get() = "swarm/$id/"
    fun branchOf(a: Agent) = prefix + a.name
    val combined get() = prefix + COMBINED

    fun toJson() = buildJsonObject {
        put("id", id); put("project", project); put("goal", goal); put("branch", branch); put("base", base); put("created", created)
        putJsonArray("agents") { agents.forEach { a -> addJsonObject { put("name", a.name); put("job", a.job.name); put("task", a.task); put("tool", a.tool.name); put("model", a.model); put("mode", a.mode.name); put("session", a.session) } } }
        flow?.let { put("flow", it.toJson()) }; if (walled) put("walled", true)
    }.toString()

    companion object {
        const val COMBINED = "combined"
        const val MAX = 3
        fun parse(text: String): SwarmRun? = runCatching {
            val o = Protocol.json.parseToJsonElement(text) as JsonObject
            SwarmRun(o.str("id")!!, o.str("project")!!, o.str("goal")!!, o.str("branch")!!, o.str("base")!!, o["agents"]!!.jsonArray.map { e -> val a = e.jsonObject
                Agent(a.str("name")!!, AgentJob.valueOf(a.str("job")!!), a.str("task")!!, AgentTool.valueOf(a.str("tool")!!), a.str("model"), PermissionMode.valueOf(a.str("mode")!!), a.str("session")!!)
            }, o["created"]!!.jsonPrimitive.long, FlowSettings.parse(o["flow"] as? JsonObject), o.bool("walled") == true)
        }.getOrNull()

        private val NAME = Regex("[A-Za-z][A-Za-z0-9-]{0,11}")
        private val RESERVED = setOf("all", "you", "coordinator", COMBINED)
        /** Null when the team can start, otherwise what to change. */
        fun problem(goal: String, agents: List<Agent>): String? = when {
            goal.isBlank() -> "Say what the swarm should make or fix"
            agents.size !in 2..MAX -> "Use 2 or $MAX agents"
            agents.any { !NAME.matches(it.name) } -> "Names start with a letter and use up to 12 letters, numbers and dashes"
            agents.any { it.name.lowercase() in RESERVED } -> "Choose a different name than all, you, coordinator or combined"
            agents.all { it.job == AgentJob.REVIEWER } -> "Give at least one agent a job other than Reviewer"
            agents.map { it.name.lowercase() }.toSet().size != agents.size -> "Give every agent its own name"
            agents.any { it.brief.isEmpty() } -> "Describe every agent's job"
            else -> null
        }
    }
}

enum class AgentState(val label: String) { STARTING("Starting"), WORKING("Working"), NEEDS_YOU("Needs you"), IDLE("Waiting"), DONE("Finished"), PAUSED("Messages paused"), STOPPED("Stopped") }

/** One piece of the work. [owner] is who took it, or who it is meant for while it is open. */
data class SwarmTask(val id: Int, val state: State, val owner: String, val title: String, val files: List<String> = emptyList(), val result: String = "") {
    enum class State(val word: String, val label: String) { OPEN("open", "To do"), TAKEN("taken", "In progress"), DONE("done", "Done") }
}
/** Something worth knowing that one agent wrote down for all of them. */
data class SwarmNote(val from: String, val text: String)

data class SwarmMessage(val id: Int, val from: String, val to: String, val time: Long, val text: String)

/** The swarm's shared folder. Agents use it through the `swarm` script (app/src/main/assets/swarm), which explains the files. */
class SwarmBoard(private val dir: File) {
    fun create(names: List<String>) {
        for (n in names) File(dir, "inbox/$n").mkdirs()
        for (n in listOf("all", "state", "count", "verdict", "tasks")) File(dir, n).mkdirs()
        write(File(dir, "agents"), names.joinToString("") { "$it\n" })
    }
    private fun names() = File(dir, "agents").takeIf { it.isFile }?.readLines().orEmpty().filter { it.isNotBlank() }

    /** A message from the person, or from the app's [SwarmFlow.COORDINATOR], to one agent or "all". */
    fun post(to: String, text: String, from: String = YOU) = locked {
        val names = names(); require(to == "all" || to in names); require(from == YOU || from == SwarmFlow.COORDINATOR)
        val id = "%06d".format((messageFiles().lastOrNull()?.name?.toInt() ?: 0) + 1)
        val body = "$from\n$to\n${System.currentTimeMillis() / 1000}\n${text.trim()}\n"
        for (n in names) if (to == "all" || to == n) write(File(dir, "inbox/$n/$id"), body)
        write(File(dir, "all/$id"), body)
        // Someone is paying attention, so the agents may go on talking.
        if (from == YOU) names.forEach(::keepGoing)
    }

    // ---- what a workflow reads and writes ----
    fun clearPlan() { File(dir, "plan.md").delete() }
    /**
     * Whether NAME has an unread message worth waking a stopped agent for: anything but news that someone finished. A colleague's
     * message doesn't count once the agent has had its share, or two of them could keep each other going for ever.
     */
    fun needsWaking(name: String): Boolean {
        val spent = (File(dir, "count/$name").takeIf { it.isFile }?.let { runCatching { it.readText().trim().toInt() }.getOrNull() } ?: 0) >= SHARE
        return File(dir, "inbox/$name").listFiles { f -> NUMBER.matches(f.name) }.orEmpty().any { f ->
            val l = runCatching { f.useLines { it.take(4).toList() } }.getOrNull().orEmpty()
            when (l.firstOrNull()) { null -> false; YOU, SwarmFlow.COORDINATOR -> true; else -> !spent && l.getOrNull(3)?.startsWith(NEWS) != true }
        }
    }

    // ---- what the team knows together ----
    /** Oldest first. */
    fun notes(): List<SwarmNote> = File(dir, "notes").takeIf { it.isFile }?.let { runCatching { it.readLines() }.getOrNull() }.orEmpty()
        .mapNotNull { l -> l.split('\t', limit = 2).takeIf { it.size == 2 && it[1].isNotBlank() }?.let { SwarmNote(it[0], it[1]) } }
    fun map(): String? = File(dir, "map.md").takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }?.takeIf { it.isNotBlank() }
    /** Before the agents start: the shape of the project, and what earlier swarms learned about it. */
    fun prepare(map: String, lessons: List<String>) {
        write(File(dir, "map.md"), map)
        write(File(dir, "notes"), lessons.joinToString("") { "$EARLIER\t${it.replace(Regex("\\s+"), " ").trim()}\n" })
    }
    fun tasks(): List<SwarmTask> = File(dir, "tasks").listFiles { f -> TASK.matches(f.name) }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
        val p = runCatching { f.readText().split("\n", limit = 5) }.getOrNull()?.takeIf { it.size >= 4 } ?: return@mapNotNull null
        val st = SwarmTask.State.entries.firstOrNull { it.word == p[0] } ?: return@mapNotNull null
        SwarmTask(f.name.toInt(), st, p[1], p[3], p[2].split(' ').filter { it.isNotBlank() }, p.getOrNull(4).orEmpty().trim())
    }
    fun plan(): String? = File(dir, "plan.md").takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }?.takeIf { it.isNotBlank() }
    /** Agents that ran `swarm done` since their marks were last cleared. */
    fun done(): Set<String> = names().filter { File(dir, "done.$it").exists() }.toSet()
    fun reopen(names: List<String>) { for (n in names) File(dir, "done.$n").delete() }
    fun verdicts(): Map<String, Verdict> = names().mapNotNull { n ->
        val p = File(dir, "verdict/$n").takeIf { it.isFile }?.let { runCatching { it.readText().split("\n", limit = 3) }.getOrNull() } ?: return@mapNotNull null
        val round = p.getOrNull(0)?.trim()?.toIntOrNull() ?: return@mapNotNull null
        n to Verdict(round, p.getOrNull(1)?.trim() == "ok", p.getOrNull(2)?.trim().orEmpty())
    }.toMap()
    /** What `swarm stage` prints and which round `swarm verdict` records. */
    fun setStage(round: Int, text: String) { write(File(dir, "round"), "$round\n"); write(File(dir, "stage"), text.trim() + "\n") }
    fun flow(): FlowState? = File(dir, "flow.json").takeIf { it.isFile }?.let { runCatching { FlowState.parse(it.readText()) }.getOrNull() }
    fun saveFlow(s: FlowState) = write(File(dir, "flow.json"), s.toJson())

    private fun messageFiles() = File(dir, "all").listFiles { f -> NUMBER.matches(f.name) }.orEmpty().sortedBy { it.name }
    fun messageCount() = messageFiles().size
    fun messages(): List<SwarmMessage> = messageFiles().mapNotNull { f ->
        val p = runCatching { f.readText().split("\n", limit = 4) }.getOrNull()?.takeIf { it.size == 4 } ?: return@mapNotNull null
        SwarmMessage(f.name.toInt(), p[0], p[1], p[2].toLongOrNull() ?: 0, p[3].trimEnd())
    }
    fun unread(name: String) = File(dir, "inbox/$name").list { _, n -> NUMBER.matches(n) }.orEmpty().size

    /** The word the script wrote. "tool" means Antigravity started a tool, or is asking about it. */
    fun rawState(name: String) = File(dir, "state/$name").takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }
    fun state(name: String): AgentState = when (rawState(name)) { null -> AgentState.STARTING; "needs" -> AgentState.NEEDS_YOU; "idle" -> AgentState.IDLE; "done" -> AgentState.DONE; "paused" -> AgentState.PAUSED; else -> AgentState.WORKING }
    fun setState(name: String, word: String) = write(File(dir, "state/$name"), "$word\n")
    fun keepGoing(name: String) { File(dir, "count/$name").delete(); if (rawState(name) == "paused") setState(name, "idle") }
    fun antigravitySession(name: String) = File(dir, "session/$name").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    private fun write(f: File, text: String) {
        val tmp = File(f.parentFile, ".app-${f.name}"); tmp.writeText(text)
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun <T> locked(work: () -> T): T {
        val lock = File(dir, "lock").toPath(); var tries = 0
        while (true) try { Files.createDirectory(lock); break } catch (e: FileAlreadyExistsException) { if (++tries > 100) Files.deleteIfExists(lock); Thread.sleep(50) }
        try { return work() } finally { Files.deleteIfExists(lock) }
    }
    companion object { const val YOU = "You"; private val NUMBER = Regex("\\d{6}"); private val TASK = Regex("\\d{3}")
        /** The same number as LIMIT in the script. */
        const val SHARE = 30
        private const val NEWS = "I have finished my job."
        const val EARLIER = "Earlier swarm"
        /** What to keep for the next swarm: the newest notes, without repeats. */
        fun lessons(notes: List<SwarmNote>) = notes.map { it.text }.asReversed().distinct().take(40).asReversed()
    }
}

/**
 * Everything a swarm does with Git. [at] gives the repository in a folder as Linux sees it. [copies] is where the agents' folders go.
 * In a walled swarm the team's branches live in [hub], a separate copy, and the person's project only ever takes in a finished commit.
 */
class SwarmGit(private val run: SwarmRun, private val project: String, private val copies: String, private val hub: String = "$copies/../${SwarmWall.HUB}", private val at: (String) -> Repo) {
    private val mine = at(project)
    /** Where the team's branches are. */
    private val team = if (run.walled) at(hub) else mine
    private val branch = "refs/heads/${run.branch}"
    /** The combined work as the person reviewed it, inside their own repository but not on any branch. */
    private val reviewed = "refs/pp-suite/${run.id}"
    fun folder(name: String) = "$copies/$name"

    sealed interface Result {
        /** [files] differ from the person's branch. [leftOut] looked private, so they weren't committed. */
        data class Ready(val files: List<FileDiff>, val leftOut: List<String>) : Result
        data class Conflict(val with: String, val files: List<String>) : Result
    }

    fun makeCopies() {
        if (run.walled) { mine.copyHistory(hub, run.branch); team.forgetOrigin() }
        // Git still remembers copies whose folders were lost, such as when a start was interrupted.
        else mine.forgetLostCopies()
        try { for (a in run.agents) team.addCopy(folder(a.name), run.branchOf(a), run.base) } catch (e: Throwable) { runCatching { throwAway() }; throw e }
    }

    /** The team can't see the person's project, so new commits there are carried over. Also undoes anything an agent did to that branch in the copy. */
    private fun catchUp() {
        if (!run.walled) return
        val tip = mine.commitId(branch)
        if (!team.has(tip)) {
            val file = "$copies/.update"
            mine.pack(file, run.branch, run.base); team.unpack(file)
        }
        team.point(branch, tip)
    }

    /** Commits what each agent left behind, then joins everything in a separate folder. Call it again after a conflict is fixed. */
    fun combine(): Result {
        val leftOut = ArrayList<String>()
        for (a in run.agents) {
            val r = at(folder(a.name)); val s = r.state() ?: throw IOException("${a.name}'s copy is gone")
            if (s.conflicts) return Result.Conflict(a.name, s.changes.filter { it.kind == Change.Kind.CONFLICT }.map { it.path })
            val private = s.changes.filter { PrivateFiles.looksPrivate(it.path) }
            leftOut += private.map { "${a.name}: ${it.path}" }
            if (s.changes.size > private.size) r.commit("${a.job.label}: work by ${a.name}", private)
        }
        catchUp()
        val folder = folder(SwarmRun.COMBINED)
        if (team.branches().none { it.name == run.combined }) team.addCopy(folder, run.combined, run.base)
        val c = at(folder)
        val s = c.state() ?: throw IOException("The combined copy is gone")
        conflict(c)?.let { return Result.Conflict("the others", it) }
        // Outside a merge, new files here only come from running the tests.
        if (c.merging) c.commit("Combine the swarm's work") else if (edited(s)) c.commit("Fix the combined work", s.changes.filter { it.kind == Change.Kind.NEW })
        // The person's own branch first: it may have moved on since the swarm began.
        for ((who, ref) in listOf(run.branch to branch) + run.agents.map { it.name to "refs/heads/${run.branchOf(it)}" })
            if (!c.contains(ref) && !c.merge(ref, "Add the work of $who")) return Result.Conflict(who, conflict(c).orEmpty())
        // The person reads the exact commit they would get, from their own repository, not what the team's copy says about it.
        if (run.walled) mine.take(hub, run.combined, reviewed)
        return Result.Ready(mine.compare(branch, if (run.walled) reviewed else "refs/heads/${run.combined}"), leftOut)
    }
    private fun edited(s: RepoState) = s.changes.any { it.kind != Change.Kind.NEW }
    private fun conflict(r: Repo) = r.state()!!.changes.filter { it.kind == Change.Kind.CONFLICT }.map { it.path }.ifEmpty { null }

    /** Puts the combined work on the person's branch. The only thing here that touches it. */
    fun accept() {
        val s = mine.state() ?: throw IOException("Git isn't tracking this project")
        if (s.head.branch != run.branch) throw IOException("Switch back to ${run.branch} first")
        if (s.changes.isNotEmpty()) throw IOException("Commit your own changes first")
        val c = at(folder(SwarmRun.COMBINED))
        if (c.merging || edited(c.state()!!)) throw IOException("The combined copy has changes that aren't reviewed yet. Combine again.")
        if (run.walled) {
            if (c.commitId() != mine.commitId(reviewed)) throw IOException("The combined copy has changes that aren't reviewed yet. Combine again.")
            if (!mine.contains(branch, reviewed)) throw IOException("${run.branch} has new commits. Combine again.")
            mine.forwardTo(reviewed); mine.forget(reviewed)
        } else {
            if (!c.contains(branch)) throw IOException("${run.branch} has new commits. Combine again.")
            mine.forwardTo("refs/heads/${run.combined}")
        }
    }

    /** Removes the agents' folders and branches, and nothing else. */
    fun throwAway() {
        for (n in run.agents.map { it.name } + SwarmRun.COMBINED) runCatching { team.removeCopy(folder(n)) }
        if (run.walled) mine.forget(reviewed) else mine.dropBranches(run.prefix)
    }
}

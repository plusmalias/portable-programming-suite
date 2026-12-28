package com.ppsuite.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.*
import com.ppsuite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SwarmTab(app: App, project: String, modifier: Modifier, git: () -> Unit, antigravity: () -> Unit) {
    val s = remember(project) { app.swarm(project) }
    LaunchedEffect(project) { s.appear() }
    when {
        !s.loaded -> Text("Loading", modifier.padding(16.dp))
        s.run == null -> Setup(app, s, modifier, git, antigravity)
        s.result != null -> Review(app, s, s.result!!, modifier)
        else -> Panes(app, s, modifier)
    }
}

@Composable
private fun <T> Choice(label: String, value: T, options: List<T>, name: (T) -> String, set: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip({ open = true }, { Text("$label: ${name(value)}") })
        DropdownMenu(open, { open = false }) { for (o in options) DropdownMenuItem({ Text(name(o)) }, { set(o); open = false }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Setup(app: App, s: Swarm, modifier: Modifier, git: () -> Unit, antigravity: () -> Unit) {
    val colours = agentColors()
    var google by remember { mutableStateOf<Boolean?>(null) }
    var models by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val uses = s.team.any { it.tool == AgentTool.ANTIGRAVITY }
    LaunchedEffect(uses) { if (uses) withContext(Dispatchers.IO) { val ok = runCatching { Antigravity.signedIn(app) }.getOrDefault(false); google = ok; if (ok) models = runCatching { Antigravity.models(app) }.getOrDefault(emptyMap()) } }
    fun change(i: Int, a: Agent) { s.team = s.team.toMutableList().also { it[i] = a } }
    val problem = SwarmRun.problem(s.goal, s.team)
    Column(modifier) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            s.done?.let { Row(verticalAlignment = Alignment.CenterVertically) { Text(it, Modifier.weight(1f)); TextButton(git) { Text("Open Git") } } }
            OutlinedTextField(s.goal, { s.goal = it }, Modifier.fillMaxWidth(), label = { Text("What should the swarm do?") }, minLines = 2, maxLines = 6)
            s.team.forEachIndexed { i, a ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).background(colours[i % colours.size], CircleShape))
                            Spacer(Modifier.width(10.dp))
                            OutlinedTextField(a.name, { change(i, a.copy(name = it.trim())) }, Modifier.weight(1f), label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, autoCorrectEnabled = false))
                            if (s.team.size > 2) TextButton({ s.team = s.team - a }) { Text("Remove") }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Choice("Job", a.job, AgentJob.entries, { it.label }) { j -> change(i, a.copy(job = j, name = if (a.name == a.job.label && j != AgentJob.OTHER && s.team.none { it.name == j.label }) j.label else a.name)) }
                            if (Edition.antigravity != null) Choice("Agent", a.tool, AgentTool.entries, { it.label }) { t -> change(i, a.copy(tool = t, model = null)) }
                            Choice("Model", a.model, listOf(null) + if (a.tool == AgentTool.CLAUDE) listOf("opus", "sonnet", "haiku") else models.keys.toList(), { it?.let { id -> models[id] ?: id.replaceFirstChar(Char::uppercase) } ?: "Your usual one" }) { m -> change(i, a.copy(model = m)) }
                            Choice("Approvals", a.mode, PermissionMode.entries, { it.label }) { m -> change(i, a.copy(mode = m)) }
                        }
                        OutlinedTextField(a.task, { change(i, a.copy(task = it)) }, Modifier.fillMaxWidth(), label = { Text(if (a.job == AgentJob.OTHER) "What is its job?" else "Anything extra (optional)") }, maxLines = 4)
                        if (a.mode == PermissionMode.AUTO) Text(if (a.tool == AgentTool.CLAUDE) "Works without asking. A safety check blocks risky actions, but it can miss some." else "Edits files, commits, and runs the project and its tests without asking, with no safety check on that code. Asks before other commands, such as deleting or installing.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (s.team.size < SwarmRun.MAX) OutlinedButton({ s.addAgent() }) { Text("Add an agent") }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp)) {
                val f = s.flowSettings
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("How they work", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Choice("Workflow", f.planFirst, listOf(true, false), { if (it) "Plan first, then build" else "Build straight away" }) { s.flowSettings = f.copy(planFirst = it) }
                        Choice("Review rounds", f.maxRounds, (1..FlowSettings.MAX_ROUNDS).toList(), { "up to $it" }) { s.flowSettings = f.copy(maxRounds = it) }
                    }
                    Text(
                        (if (f.planFirst) "The first builder writes a plan and you approve it. " else "") +
                            "Then they build, the app combines everyone's work and runs the tests, reviewers check it, and the builders fix what they find, until it passes or the rounds run out. You get it back to accept.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Agents may use helpers")
                            Text("Claude agents can start their own helper agents to explore, build, test, review and tidy up in parallel. Uses your plan limits faster.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(f.helpers, { s.flowSettings = f.copy(helpers = it) })
                    }
                }
            }
            if (uses && google == false) { Text("Antigravity isn't ready yet. It's Google's own program and needs your Google sign-in."); Button(antigravity) { Text("Set up Antigravity") } }
            Text("Each agent gets its own copy of what you last committed, so files Git ignores, such as .env, aren't included. A swarm uses your plan's limits much faster than one chat.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val need = 350L * s.team.size
            if (remember(s.team.size) { s.freeMemoryMb } < need) Text("This phone is low on memory. Close other apps first, or Android may stop an agent.", color = MaterialTheme.colorScheme.error)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                s.error?.let { e ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e, Modifier.weight(1f), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        if ("Git tab" in e) OutlinedButton(git) { Text("Open Git") }
                    }
                }
                s.busy?.let { Text(it, style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (problem != null && s.goal.isNotBlank()) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Button({ s.start(s.goal, s.team) }, Modifier.fillMaxWidth().height(52.dp), enabled = problem == null && s.busy == null && !(uses && google != true)) { Text("Start the swarm") }
            }
        }
    }
}

@Composable
private fun Panes(app: App, s: Swarm, modifier: Modifier) {
    val run = s.run ?: return
    val colours = agentColors()
    var chosen by rememberSaveable(run.id) { mutableStateOf(run.agents[0].name) }
    var big by rememberSaveable(run.id) { mutableStateOf(false) }
    var talking by rememberSaveable { mutableStateOf(false) }
    var team by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<String?>(null) }
    val keys = remember(run.id) { run.agents.associate { it.name to Keys() } }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BackHandler(big) { big = false }
    if (talking) { Messages(s, run, modifier) { talking = false }; return }
    if (team) { Team(s, modifier) { team = false }; return }
    BoxWithConstraints(modifier) { val wide = maxWidth > maxHeight && !keyboard; Column(Modifier.fillMaxSize()) {
        if (!keyboard) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ talking = true }) { Text(if (s.messages.isEmpty()) "Messages" else "Messages (${s.messages.size})") }
                TextButton({ team = true }) { Text(if (s.tasks.isEmpty()) "Tasks" else "Tasks (${s.tasks.count { it.state == SwarmTask.State.DONE }} of ${s.tasks.size})") }
                if (run.flow == null) TextButton({ s.combine() }, enabled = s.canCombine) { Text("Combine") }
                Spacer(Modifier.weight(1f))
                if (s.anyRunning) TextButton({ s.stopAll() }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Stop all") } else TextButton({ s.reopenAll() }) { Text("Continue") }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        if (run.flow != null) DropdownMenuItem({ Text("Combine now and review") }, { menu = false; s.showResult() })
                        DropdownMenuItem({ Text("Throw the swarm away") }, { menu = false; ask = "discard" })
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        s.busy?.let { Text(it, Modifier.padding(horizontal = 16.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
        s.error?.let { e -> Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) { Text(e, Modifier.weight(1f), color = MaterialTheme.colorScheme.error); TextButton({ s.error = null }) { Text("OK") } } }
        if (run.flow != null && !keyboard) FlowBar(app, s, run)
        // The keyboard leaves room for only one terminal.
        val shown = if (big || keyboard) s.agents.filter { it.agent.name == chosen } else s.agents
        val pane: @Composable (AgentView, Modifier) -> Unit = { v, m ->
            val i = run.agents.indexOf(v.agent)
            Pane(app, s, v, colours[i % colours.size], keys.getValue(v.agent.name), v.agent.name == chosen, big, m, { chosen = v.agent.name }) { chosen = v.agent.name; big = !big }
        }
        if (wide) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) { for (v in shown) key(v.agent.name) { pane(v, Modifier.weight(1f).fillMaxHeight()) } }
        else Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) { for (v in shown) key(v.agent.name) { pane(v, Modifier.weight(1f).fillMaxWidth()) } }
        s.agents.firstOrNull { it.agent.name == chosen }?.let { v -> KeyRow(app, keys.getValue(chosen), answers = true) { s.typed(v, it) } }
    } }
    if (ask == "discard") Confirm("Throw the swarm away?", "Deletes all the work these agents did. Your own branch, ${run.branch}, isn't touched.", "Throw away", { ask = null; s.throwAway() }, { ask = null }, danger = true)
}

/** Where the workflow is, and what the person can do there. */
@Composable
private fun FlowBar(app: App, s: Swarm, run: SwarmRun) {
    val st = s.flow ?: return
    val f = run.flow ?: return
    var reading by remember { mutableStateOf(false) }
    val stages = listOfNotNull(Stage.PLAN.takeIf { f.planFirst }, Stage.BUILD, Stage.COMBINE, Stage.TEST, Stage.REVIEW, Stage.READY)
    val at = stages.indexOf(if (st.stage == Stage.PLAN_READY) Stage.PLAN else st.stage)
    val needs = st.stage == Stage.NEEDS_YOU || st.stage == Stage.PLAN_READY
    Surface(color = if (needs) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(st.stage.label + if (st.paused) " (paused)" else "", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text("Round ${st.round} of ${maxOf(f.maxRounds, st.round)}", style = MaterialTheme.typography.labelMedium)
            }
            if (at >= 0) LinearProgressIndicator({ (at + 1f) / stages.size }, Modifier.fillMaxWidth())
            if (st.note.isNotEmpty()) Text(st.note, style = MaterialTheme.typography.bodySmall)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    st.paused -> Button({ s.resumeFlow() }) { Text("Resume") }
                    st.stage == Stage.PLAN_READY -> Button({ reading = true }) { Text("Read the plan") }
                    st.stage == Stage.NEEDS_YOU && st.hold == Hold.CONFLICT -> {
                        s.flowConflict?.let { c -> Button({ s.fixConflict(c) }, enabled = s.extra?.isRunning != true) { Text("Ask Claude to fix it") } }
                        OutlinedButton({ s.resumeFlow() }, enabled = s.extra?.isRunning != true) { Text("Continue") }
                    }
                    st.stage == Stage.NEEDS_YOU && st.hold == Hold.OUT_OF_ROUNDS -> {
                        Button({ s.resumeFlow() }) { Text("One more round") }
                        OutlinedButton({ s.showResult() }, enabled = s.busy == null) { Text("Review it myself") }
                    }
                    st.stage == Stage.READY -> Button({ s.showResult() }, enabled = s.busy == null) { Text("Review the result") }
                    else -> TextButton({ s.pauseFlow() }) { Text("Pause workflow") }
                }
            }
            if (st.stage == Stage.NEEDS_YOU && st.hold == Hold.OUT_OF_ROUNDS && st.findings.isNotBlank())
                Text("Still asked for:\n" + st.findings, style = MaterialTheme.typography.bodySmall, maxLines = 6)
        }
    }
    // Tests and conflict fixes run in a terminal of their own.
    s.extra?.let { x ->
        val keys = remember(x) { Keys() }
        val baseSp = app.settings.state.collectAsStateWithLifecycle().value.terminalFontSp
        Text(if (s.extraIsTest) "Tests on the combined work" else "Claude fixing the clash", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
        TerminalPane(app, x, keys, Modifier.fillMaxWidth().height(180.dp), textSp = (baseSp - 3).coerceAtLeast(9))
        if (!s.extraIsTest) KeyRow(app, keys, answers = true)
    }
    if (reading) PlanDialog(s.plan.orEmpty(), { reading = false; s.approvePlan() }, { note -> reading = false; s.revisePlan(note) }) { reading = false }
}

@Composable
private fun PlanDialog(plan: String, start: () -> Unit, change: (String) -> Unit, close: () -> Unit) {
    var note by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("The plan") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MarkdownView(plan)
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Changes you want (optional)") }, minLines = 2, maxLines = 5)
            }
        },
        confirmButton = { if (note.isBlank()) Button(start) { Text("Start building") } else Button({ change(note) }) { Text("Ask for changes") } },
        dismissButton = { TextButton(close) { Text("Not yet") } },
    )
}

@Composable
private fun Pane(app: App, s: Swarm, v: AgentView, colour: Color, keys: Keys, chosen: Boolean, big: Boolean, modifier: Modifier, choose: () -> Unit, resize: () -> Unit) {
    val needs = v.state == AgentState.NEEDS_YOU
    val baseSp = app.settings.state.collectAsStateWithLifecycle().value.terminalFontSp
    Column(modifier.border(if (chosen) 2.dp else 0.dp, if (chosen) colour else Color.Transparent)) {
        Row(Modifier.fillMaxWidth().background(if (needs) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = choose).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(colour, CircleShape)); Spacer(Modifier.width(8.dp))
            Text(v.agent.name, style = MaterialTheme.typography.titleSmall, maxLines = 1); Spacer(Modifier.width(8.dp))
            Text(v.state.label + if (v.unread > 0) ", ${v.unread} unread" else "", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, maxLines = 1, color = if (needs) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                v.state == AgentState.STOPPED -> TextButton({ s.reopen(v.agent) }) { Text("Open again") }
                v.state == AgentState.PAUSED -> TextButton({ s.keepGoing(v.agent) }) { Text("Keep going") }
                s.canNudge(v) -> TextButton({ s.nudge(v.agent) }) { Text("Nudge") }
            }
            IconButton(resize) { Icon(if (big) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull, if (big) "Show every agent" else "Enlarge ${v.agent.name}", Modifier.size(18.dp)) }
        }
        val t = v.session
        if (t != null) TerminalPane(app, t, keys, Modifier.weight(1f).fillMaxWidth(), textSp = if (big) baseSp else (baseSp - 4).coerceAtLeast(9), onFocus = choose, onKey = { s.typed(v, it) })
        else Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) { Text(if (v.state == AgentState.STARTING) "Starts when the agent before it is ready" else "Not running", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** What the team knows together: the work and who has it, and what they learned. */
@Composable
private fun Team(s: Swarm, modifier: Modifier, back: () -> Unit) {
    BackHandler { back() }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton(back) { Text("Back to agents") } }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text("Tasks", style = MaterialTheme.typography.titleMedium) }
            if (s.tasks.isEmpty()) item { Text("The agents list their work here once they have a plan.", color = quiet) }
            items(s.tasks, key = { "t${it.id}" }) { t -> Column {
                Text(t.title, style = MaterialTheme.typography.bodyLarge)
                Text(t.state.label + when { t.owner.isEmpty() -> ""; t.state == SwarmTask.State.OPEN -> ", for ${t.owner}"; else -> ", ${t.owner}" }, style = MaterialTheme.typography.bodySmall, color = if (t.state == SwarmTask.State.TAKEN) MaterialTheme.colorScheme.primary else quiet)
                if (t.result.isNotEmpty()) Text(t.result, style = MaterialTheme.typography.bodySmall)
            } }
            item { Text("What they learned", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium) }
            if (s.notes.isEmpty()) item { Text("Notes the agents share. When you accept their work, the next swarm in this project starts with them.", color = quiet) }
            items(s.notes.asReversed()) { n -> Column { Text(n.from, style = MaterialTheme.typography.titleSmall); Text(n.text) } }
        }
    }
}

@Composable
private fun Messages(s: Swarm, run: SwarmRun, modifier: Modifier, back: () -> Unit) {
    val colours = agentColors()
    var to by rememberSaveable { mutableStateOf("all") }
    var draft by rememberSaveable { mutableStateOf("") }
    BackHandler { back() }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) { TextButton(back) { Text("Back to agents") } }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
            items(s.messages.asReversed(), key = { it.id }) { m -> Column {
                val i = run.agents.indexOfFirst { it.name == m.from }
                Row(verticalAlignment = Alignment.CenterVertically) { if (i >= 0) { Box(Modifier.size(10.dp).background(colours[i % colours.size], CircleShape)); Spacer(Modifier.width(8.dp)) }; Text("${m.from} to ${if (m.to == "all") "everyone" else m.to}", style = MaterialTheme.typography.titleSmall) }
                Text(m.text)
            } }
            if (s.messages.isEmpty()) item { Text("What the agents tell each other shows up here. You can write to them too.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Row(Modifier.padding(horizontal = 8.dp)) { Choice("To", to, listOf("all") + run.agents.map { it.name }, { if (it == "all") "Everyone" else it }) { to = it } }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Message") }, maxLines = 5); Spacer(Modifier.width(8.dp))
            FilledIconButton({ s.say(to, draft.trim()); draft = "" }, Modifier.size(52.dp), enabled = draft.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    }
}

@Composable
private fun Review(app: App, s: Swarm, r: SwarmGit.Result, modifier: Modifier) {
    val run = s.run ?: return
    var ask by remember { mutableStateOf<String?>(null) }
    var test by remember(r) { mutableStateOf<RunChoice?>(null) }
    val keys = remember(s.extra) { Keys() }
    val baseSp = app.settings.state.collectAsStateWithLifecycle().value.terminalFontSp
    LaunchedEffect(r) { if (r is SwarmGit.Result.Ready) test = withContext(Dispatchers.IO) { runCatching { s.testCommand() }.getOrNull() } }
    BackHandler { s.backToAgents() }
    val quiet = s.busy == null
    Column(modifier) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ s.backToAgents() }, contentPadding = PaddingValues(0.dp)) { Text("Back to agents") }
            s.busy?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            when (r) {
                is SwarmGit.Result.Conflict -> {
                    Text("${r.with}'s work changes the same lines as the work before it:\n${r.files.joinToString("\n")}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ s.fixConflict(r) }, enabled = quiet && s.extra?.isRunning != true) { Text("Ask Claude to fix it") }
                        OutlinedButton({ s.combine() }, enabled = quiet) { Text("Combine again") }
                    }
                }
                is SwarmGit.Result.Ready -> {
                    Text(if (r.files.isEmpty()) "The agents haven't changed any files." else "${r.files.size} changed files, ready to add to ${run.branch}.")
                    if (r.leftOut.isNotEmpty()) Text("Left out because they look private:\n${r.leftOut.joinToString("\n")}", color = MaterialTheme.colorScheme.error)
                    if (s.extraIsTest) s.extraExit?.let { Text(if (it == 0) "The tests pass." else "The tests failed with exit code $it.", color = if (it == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ ask = "accept" }, enabled = quiet && r.files.isNotEmpty()) { Text("Accept") }
                        test?.let { c -> if (s.extra == null) OutlinedButton({ s.test(c) }, enabled = quiet) { Text("Run the tests") } else OutlinedButton({ s.closeExtra() }) { Text("Close tests") } }
                        TextButton({ ask = "discard" }, enabled = quiet, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Throw away") }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        val x = s.extra
        if (x != null) { TerminalPane(app, x, keys, Modifier.weight(1f).fillMaxWidth(), textSp = (baseSp - 2).coerceAtLeast(10)); KeyRow(app, keys, answers = !s.extraIsTest) }
        else if (r is SwarmGit.Result.Ready) FileDiffs(Result.success(r.files), Modifier.weight(1f))
    }
    when (ask) {
        "accept" -> Confirm("Add this to ${run.branch}?", "Puts the combined work on your branch, then closes the swarm and removes the agents' copies. Nothing is pushed.", "Accept", { ask = null; s.accept() }, { ask = null })
        "discard" -> Confirm("Throw the swarm away?", "Deletes all the work these agents did. Your own branch, ${run.branch}, isn't touched.", "Throw away", { ask = null; s.throwAway() }, { ask = null }, danger = true)
    }
}

@Composable
fun AntigravityScreen(app: App, modifier: Modifier, back: () -> Unit) {
    var running by rememberSaveable { mutableStateOf(false) }
    var ready by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(running) { if (!running) ready = withContext(Dispatchers.IO) { runCatching { Antigravity.signedIn(app) }.getOrDefault(false) } }
    Column(modifier) {
        ScreenHeader("Antigravity", back = { app.terminals.close("antigravity"); if (running) running = false else back() })
        if (running) {
            TerminalScreen(app, "antigravity", "/root", Modifier.weight(1f).fillMaxWidth(), Edition.antigravity!!, onEnded = { running = false })
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (ready) {
                    null -> Text("Checking")
                    true -> { Text("Installed and signed in. You can use it in a swarm."); Button(back) { Text("Done") } }
                    false -> {
                        Text("Google's coding agent. This runs Google's own installer, which takes about 320 MB, and then signs you in on Google's page. PP Suite never sees your password. Google doesn't say it supports this kind of Linux, so some things may not work.")
                        Button({ running = true }) { Text("Install and sign in") }
                        TextButton(back) { Text("Not now") }
                    }
                }
            }
        }
    }
}

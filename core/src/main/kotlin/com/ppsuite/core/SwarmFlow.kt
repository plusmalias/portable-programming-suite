package com.ppsuite.core

import kotlinx.serialization.json.*

/** How a swarm works. [planFirst]: a lead writes a plan the person approves before anyone builds. */
data class FlowSettings(val planFirst: Boolean = true, val maxRounds: Int = 3, val helpers: Boolean = true) {
    fun clamped() = copy(maxRounds = maxRounds.coerceIn(1, MAX_ROUNDS))
    fun toJson() = buildJsonObject { put("planFirst", planFirst); put("maxRounds", maxRounds); put("helpers", helpers) }
    companion object {
        const val MAX_ROUNDS = 5
        fun parse(o: JsonObject?) = o?.let {
            FlowSettings(it["planFirst"]?.jsonPrimitive?.booleanOrNull ?: true, it["maxRounds"]?.jsonPrimitive?.intOrNull ?: 3, it["helpers"]?.jsonPrimitive?.booleanOrNull ?: true).clamped()
        }
    }
}

enum class Stage(val label: String) {
    PLAN("Planning"), PLAN_READY("Plan ready for you"), BUILD("Building"), COMBINE("Combining"), TEST("Testing"),
    REVIEW("Reviewing"), READY("Ready for you"), NEEDS_YOU("Needs you"),
}

/** A reviewer's answer for one round, written by `swarm verdict`. */
data class Verdict(val round: Int, val ok: Boolean, val notes: String)

/** Why the flow is waiting for the person in [Stage.NEEDS_YOU]. */
enum class Hold { NONE, CONFLICT, OUT_OF_ROUNDS }

data class FlowState(
    val stage: Stage,
    val round: Int = 1,
    val paused: Boolean = false,
    val hold: Hold = Hold.NONE,
    val note: String = "",
    /** The plan the person was last shown, or asked to change. A different plan means the lead updated it. */
    val planSeen: String = "",
    val testPassed: Boolean? = null,
    val testTail: String = "",
    /** The last review's requests, kept for one more round. */
    val findings: String = "",
) {
    fun toJson() = buildJsonObject {
        put("stage", stage.name); put("round", round); put("paused", paused); put("hold", hold.name); put("note", note)
        put("planSeen", planSeen); testPassed?.let { put("testPassed", it) }; put("testTail", testTail); put("findings", findings)
    }.toString()

    companion object {
        fun parse(text: String): FlowState? = runCatching {
            val o = Protocol.json.parseToJsonElement(text) as JsonObject
            FlowState(Stage.valueOf(o.str("stage")!!), o["round"]!!.jsonPrimitive.int, o["paused"]?.jsonPrimitive?.boolean ?: false,
                Hold.valueOf(o.str("hold") ?: "NONE"), o.str("note").orEmpty(), o.str("planSeen").orEmpty(),
                o["testPassed"]?.jsonPrimitive?.booleanOrNull, o.str("testTail").orEmpty(), o.str("findings").orEmpty())
        }.getOrNull()
    }
}

sealed interface FlowAction {
    data class Say(val to: String, val text: String) : FlowAction
    /** Clears these agents' "done" marks, so the next round waits for them again. */
    data class Reopen(val names: List<String>) : FlowAction
    data class Alert(val title: String, val text: String) : FlowAction
    /** Deletes the saved plan, after the person asked for changes. */
    data object ClearPlan : FlowAction
}

typealias Step = Pair<FlowState, List<FlowAction>>

/**
 * Moves a team through plan, build, combine, test, review and fix rounds. Pure: the app feeds it what the agents wrote
 * and carries out what it returns. The app does the combining and testing itself when the stage says so.
 */
class SwarmFlow(private val run: SwarmRun, private val settings: FlowSettings) {
    /** Writes the plan. The first builder, or the first agent. */
    val lead: Agent = run.agents.firstOrNull { it.job == AgentJob.BUILDER } ?: run.agents.first()
    /** Everyone but reviewers builds, and must finish each round. */
    val makers: List<Agent> = run.agents.filter { it.job != AgentJob.REVIEWER }
    /** Reviewers and testers check the combined work. With neither, the builders check each other's. */
    val checkers: List<Agent> = run.agents.filter { it.job == AgentJob.REVIEWER || it.job == AgentJob.TESTER }.ifEmpty { run.agents }
    private val combined get() = run.combined
    private val rounds get() = settings.maxRounds

    fun start(): Step =
        if (settings.planFirst) FlowState(Stage.PLAN) to run.agents.map { a -> FlowAction.Say(a.name, if (a == lead) planBrief(a) else planWait(a)) }
        else build(FlowState(Stage.BUILD), plan = null)

    /** Called every second with what the agents wrote. Combining and testing are reported through [combined] and [tested]. */
    fun tick(s: FlowState, done: Set<String>, verdicts: Map<String, Verdict>, plan: String?): Step {
        if (s.paused) return s to emptyList()
        return when (s.stage) {
            Stage.PLAN -> if (!plan.isNullOrBlank() && plan.trim() != s.planSeen)
                s.copy(stage = Stage.PLAN_READY, planSeen = plan.trim()) to listOf(FlowAction.Alert("The plan is ready in ${run.project}", "Read it and start the building"))
            else s to emptyList()
            Stage.BUILD -> if (makers.all { it.name in done }) s.copy(stage = Stage.COMBINE, note = "") to emptyList() else s to emptyList()
            Stage.REVIEW -> review(s, verdicts)
            else -> s to emptyList()
        }
    }

    fun approvePlan(s: FlowState, plan: String): Step =
        if (s.stage != Stage.PLAN_READY) s to emptyList() else build(s.copy(stage = Stage.BUILD, planSeen = plan.trim()), plan.trim())

    fun revisePlan(s: FlowState, plan: String, note: String): Step =
        if (s.stage != Stage.PLAN_READY) s to emptyList()
        // The app deletes the old plan, so whatever the lead saves next counts as new, even the same text.
        else s.copy(stage = Stage.PLAN, planSeen = "") to listOf(FlowAction.ClearPlan, FlowAction.Say(lead.name,
            "The person wants changes to the plan:\n${note.trim()}\n\nUpdate it and save it again with `swarm plan --file FILE`, then ${waitHow(lead)}."))

    /** [conflictWith] is null when the work combined cleanly. */
    fun combined(s: FlowState, conflictWith: String?, files: List<String> = emptyList()): Step =
        if (s.stage != Stage.COMBINE) s to emptyList()
        else if (conflictWith == null) s.copy(stage = Stage.TEST) to emptyList()
        else s.copy(stage = Stage.NEEDS_YOU, hold = Hold.CONFLICT, note = "$conflictWith's work clashes with the others in ${files.joinToString(", ")}") to
            listOf(FlowAction.Alert("The swarm needs you in ${run.project}", "Two agents changed the same lines"))

    /** [passed] is null when the project has no test command. */
    fun tested(s: FlowState, passed: Boolean?, tail: String): Step {
        if (s.stage != Stage.TEST) return s to emptyList()
        val n = s.copy(stage = Stage.REVIEW, testPassed = passed, testTail = tail.takeLast(TAIL))
        return n to checkers.map { FlowAction.Say(it.name, reviewBrief(it, n)) }
    }

    private fun review(s: FlowState, verdicts: Map<String, Verdict>): Step {
        val mine = checkers.mapNotNull { a -> verdicts[a.name]?.takeIf { it.round == s.round }?.let { a to it } }
        if (mine.size < checkers.size) return s to emptyList()
        val wanted = mine.filter { !it.second.ok }.joinToString("\n\n") { (a, v) -> "${a.name}: ${v.notes.trim()}" }
        val ok = wanted.isEmpty() && s.testPassed != false
        return when {
            ok -> s.copy(stage = Stage.READY, findings = "") to listOf(
                FlowAction.Say("all", "The work passed review and is ready for the person. Stop now and don't change anything else."),
                FlowAction.Alert("The swarm's work is ready in ${run.project}", "It passed review${if (s.testPassed == true) " and the tests" else ""}"))
            s.round >= rounds -> s.copy(stage = Stage.NEEDS_YOU, hold = Hold.OUT_OF_ROUNDS, findings = wanted, note = "Still not right after $rounds review ${if (rounds == 1) "round" else "rounds"}") to listOf(
                FlowAction.Say("all", "That was the last review round. The person decides what happens next: stop for now. If they allow another round, the coordinator will write to you."),
                FlowAction.Alert("The swarm needs you in ${run.project}", "The review still wants changes after the last round"))
            else -> fix(s.copy(findings = wanted))
        }
    }

    private fun fix(s: FlowState): Step {
        val n = s.copy(stage = Stage.BUILD, round = s.round + 1, hold = Hold.NONE, note = "")
        return n to listOf(FlowAction.Reopen(makers.map { it.name })) + makers.map { FlowAction.Say(it.name, fixBrief(it, n)) } +
            checkers.filter { it !in makers }.map { FlowAction.Say(it.name, "Round ${n.round} of $rounds: the others are fixing what the review found. Don't change files. The next review comes later: ${waitHow(it)}.") }
    }

    /** The person's way out of [Stage.NEEDS_YOU]: combine again after a conflict is fixed, or allow one more round. */
    fun resume(s: FlowState): Step = when {
        s.paused -> s.copy(paused = false) to emptyList()
        s.stage == Stage.NEEDS_YOU && s.hold == Hold.CONFLICT -> s.copy(stage = Stage.COMBINE, hold = Hold.NONE, note = "") to emptyList()
        s.stage == Stage.NEEDS_YOU && s.hold == Hold.OUT_OF_ROUNDS -> SwarmFlow(run, settings.copy(maxRounds = s.round + 1)).fix(s)
        else -> s to emptyList()
    }

    fun pause(s: FlowState) = s.copy(paused = true)

    // A `swarm done` from before the building started doesn't count.
    private fun build(s: FlowState, plan: String?): Step = s to listOf(FlowAction.Reopen(run.agents.map { it.name })) + run.agents.map { a -> FlowAction.Say(a.name, buildBrief(a, s, plan)) }

    // ---- what the coordinator tells each agent ----

    fun waitHow(a: Agent) = waiting(a)
    private fun roleLine(a: Agent) = "${a.name} (${a.job.label.lowercase()}${if (a.brief.isNotEmpty()) ": ${a.brief}" else ""})"

    private fun planBrief(a: Agent) = buildString {
        append("Stage: plan. You are the lead. Before anyone changes a file, explore the project${if (settings.helpers && a.tool == AgentTool.CLAUDE) " (the explorer helper is good for this)" else ""} and write a plan for the goal that the others can follow.\n")
        append("The team: ${run.agents.joinToString("; ") { roleLine(it) }}.\n")
        append("The plan should say: what will change and why, the files and the interfaces between the parts (exact names and signatures), who does which part so that no two agents edit the same file, and how it will be tested.\n")
        append("Then put the work on the team's list, one piece per task, with the files each one owns: `swarm task add \"what to do\" --for NAME --files \"path path\"`. Small pieces are better: they can be done side by side.\n")
        append("`swarm map` shows the project's files. If you learn how the parts fit together, save a better one page map with `swarm map --file FILE`, and put anything else the others need in `swarm note`.\n")
        append("Save the plan with `swarm plan --file FILE` (write it to a file outside the project, such as /tmp/plan.md). Don't commit it. The person reads it next. Then ${waitHow(a)}.")
    }
    private fun planWait(a: Agent) = "Stage: plan. ${lead.name} is writing the plan. Don't change any files yet. You may look around the project to be ready. Your part comes next: ${waitHow(a)}."

    private fun buildBrief(a: Agent, s: FlowState, plan: String?) = buildString {
        append("Stage: build, round ${s.round} of $rounds.\n")
        if (plan != null) append("The plan the person approved:\n$plan\n\n")
        if (a !in makers) {
            append("The others are building. Read the ${if (plan != null) "plan and the " else ""}code so you're ready, but don't change files. You will review everything together once it's combined. Until then, ${waitHow(a)}.")
            return@buildString
        }
        append("Your part: ${a.brief}\n")
        if (a.job == AgentJob.TESTER) append("Write tests for what the builders make, against the agreed interfaces. Ask them for exact names with `swarm say` when you need them.\n")
        append("Take your work from `swarm tasks`: claim a task before you start it and finish it after. When yours are done, take any that is still open.\n")
        append("When your part is finished and its tests pass, commit it, run `swarm done \"what you did\"`, then ${waitHow(a)}.")
    }

    private fun reviewBrief(a: Agent, s: FlowState) = buildString {
        append("Stage: review, round ${s.round} of $rounds. Everyone's work is combined on the branch $combined.\n")
        append("See every change with `git diff ${run.base}..$combined`, and read a file with `git show $combined:PATH`. Don't change files.\n")
        append(when (s.testPassed) {
            true -> "The project's tests pass on it.\n"
            false -> "The project's tests FAIL on it. The end of the output:\n```\n${s.testTail}\n```\n"
            null -> "The project has no test command, so check carefully and reason about whether it works.\n"
        })
        if (settings.helpers && a.tool == AgentTool.CLAUDE) append("Use your reviewer and security-checker helpers on separate parts if it's large.\n")
        append("Check that it reaches the goal (${run.goal.trim()}) and is correct, tested, secure and as simple as it can be. Then answer with ")
        append("`swarm verdict ok \"short notes\"` or `swarm verdict fix \"a numbered list: file, problem, the fix\"`. Only ask for fixes that matter. Then ${waitHow(a)}.")
    }

    private fun fixBrief(a: Agent, s: FlowState) = buildString {
        append("Stage: fix, round ${s.round} of $rounds. First bring in everyone's combined work: `git merge --no-edit $combined`.\n")
        if (s.findings.isNotBlank()) append("The review asked for:\n${s.findings}\n\n")
        if (s.testPassed == false) append("The project's tests failed. The end of the output:\n```\n${s.testTail}\n```\n\n")
        append("Fix what belongs to your part, and tell the owner with `swarm say` when something belongs to someone else. Run the tests, commit, then run `swarm done \"what you fixed\"` and ${waitHow(a)}.")
    }

    companion object { const val TAIL = 3000; const val COORDINATOR = "Coordinator"
        /** One long wait catches a quick answer. After that, stopping is free, and the app wakes the agent: asking again and again uses up the person's plan. */
        fun waiting(a: Agent) = "run `swarm wait${if (a.tool == AgentTool.CLAUDE) " 540` (Bash timeout 600000 ms)" else "`"} once, and if nothing comes, just stop: the app wakes you when there is something for you"
    }
}

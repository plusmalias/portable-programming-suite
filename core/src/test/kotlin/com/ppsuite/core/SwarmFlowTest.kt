package com.ppsuite.core

import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

class SwarmFlowTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun agent(n: String, j: AgentJob, t: AgentTool = AgentTool.CLAUDE) = Agent(n, j, "", t, null, PermissionMode.AUTO, "id-$n")
    private val ada = agent("Ada", AgentJob.BUILDER)
    private val ted = agent("Ted", AgentJob.TESTER)
    private val rex = agent("Rex", AgentJob.REVIEWER, AgentTool.ANTIGRAVITY)
    private fun run(vararg a: Agent, f: FlowSettings = FlowSettings()) = SwarmRun("r1", "demo", "Add a greet function", "main", "abc123", a.toList(), 1, f)
    private fun flow(vararg a: Agent, f: FlowSettings = FlowSettings()) = SwarmFlow(run(*a, f = f), f)
    private fun says(step: Step) = step.second.filterIsInstance<FlowAction.Say>()
    private fun v(round: Int, ok: Boolean, notes: String = "") = Verdict(round, ok, notes)

    @Test fun `plan first asks the lead for a plan and the others to wait`() {
        val f = flow(ada, ted, rex)
        val (s, actions) = f.start()
        assertEquals(Stage.PLAN, s.stage)
        val byName = says(s to actions).associate { it.to to it.text }
        assertTrue("You are the lead" in byName.getValue("Ada") && "swarm plan --file" in byName.getValue("Ada"))
        assertTrue("Ada is writing the plan" in byName.getValue("Ted"))
        assertTrue("swarm wait 540" in byName.getValue("Ted") && "running `swarm wait` until" in byName.getValue("Rex"), "Antigravity has no long Bash timeout")
        // Nothing happens until a plan appears, and then the person is told.
        assertEquals(Stage.PLAN, f.tick(s, emptySet(), emptyMap(), null).first.stage)
        val ready = f.tick(s, emptySet(), emptyMap(), "1. Ada writes greet()\n")
        assertEquals(Stage.PLAN_READY, ready.first.stage); assertTrue(ready.second.any { it is FlowAction.Alert })
    }

    @Test fun `asking for changes waits for a new plan, approving starts the building with the plan`() {
        val f = flow(ada, rex)
        var s = f.tick(f.start().first, emptySet(), emptyMap(), "v1").first
        val asked = f.revisePlan(s, "v1", "Use a class")
        assertEquals(Stage.PLAN, asked.first.stage); assertTrue("Use a class" in says(asked).single { it.to == "Ada" }.text)
        assertTrue(FlowAction.ClearPlan in asked.second, "the old plan is deleted")
        assertEquals(Stage.PLAN, f.tick(asked.first, emptySet(), emptyMap(), null).first.stage)
        assertEquals(Stage.PLAN_READY, f.tick(asked.first, emptySet(), emptyMap(), "v1").first.stage, "even the same text, saved again, is shown")
        s = f.tick(asked.first, emptySet(), emptyMap(), "v2").first; assertEquals(Stage.PLAN_READY, s.stage)
        val go = f.approvePlan(s, "v2")
        assertEquals(Stage.BUILD, go.first.stage)
        assertEquals(FlowAction.Reopen(listOf("Ada", "Rex")), go.second.first(), "a done from the planning stage doesn't count")
        val msgs = says(go).associate { it.to to it.text }
        assertTrue("v2" in msgs.getValue("Ada") && "swarm done" in msgs.getValue("Ada"))
        assertTrue("don't change files" in msgs.getValue("Rex"), "the reviewer waits during building")
    }

    @Test fun `building ends when every maker is done, then combine, test and review`() {
        val f = flow(ada, ted, rex, f = FlowSettings(planFirst = false))
        val s = f.start().first; assertEquals(Stage.BUILD, s.stage)
        assertEquals(Stage.BUILD, f.tick(s, setOf("Ada"), emptyMap(), null).first.stage, "the tester must finish too")
        val c = f.tick(s, setOf("Ada", "Ted"), emptyMap(), null).first; assertEquals(Stage.COMBINE, c.stage)
        val t = f.combined(c, null).first; assertEquals(Stage.TEST, t.stage)
        val r = f.tested(t, true, "ok")
        assertEquals(Stage.REVIEW, r.first.stage)
        assertEquals(setOf("Ted", "Rex"), says(r).map { it.to }.toSet(), "reviewers and testers check")
        assertTrue(says(r).all { "git diff abc123..swarm/r1/combined" in it.text && "tests pass" in it.text })
    }

    @Test fun `all approve means ready`() {
        val f = flow(ada, rex, f = FlowSettings(planFirst = false))
        val s = FlowState(Stage.REVIEW, round = 1, testPassed = true)
        assertEquals(Stage.REVIEW, f.tick(s, emptySet(), mapOf("Rex" to v(0, true)), null).first.stage, "an old round's verdict doesn't count")
        val done = f.tick(s, emptySet(), mapOf("Rex" to v(1, true)), null)
        assertEquals(Stage.READY, done.first.stage); assertTrue(done.second.any { it is FlowAction.Alert })
    }

    @Test fun `a fix verdict starts a new round for the makers with the findings`() {
        val f = flow(ada, ted, rex, f = FlowSettings(planFirst = false))
        val s = FlowState(Stage.REVIEW, round = 1, testPassed = true)
        val step = f.tick(s, emptySet(), mapOf("Ted" to v(1, true), "Rex" to v(1, false, "1. greet.py: empty name crashes")), null)
        assertEquals(Stage.BUILD, step.first.stage); assertEquals(2, step.first.round)
        assertEquals(FlowAction.Reopen(listOf("Ada", "Ted")), step.second.first())
        val ada = says(step).single { it.to == "Ada" }.text
        assertTrue("empty name crashes" in ada && "git merge --no-edit swarm/r1/combined" in ada && "round 2 of 3" in ada)
        assertTrue("Don't change files" in says(step).single { it.to == "Rex" }.text)
    }

    @Test fun `failing tests send the output back even when reviewers approve`() {
        val f = flow(ada, rex, f = FlowSettings(planFirst = false))
        val r = f.tested(FlowState(Stage.TEST), false, "AssertionError: 2 != 3")
        assertTrue("FAIL" in says(r).single().text && "2 != 3" in says(r).single().text)
        val step = f.tick(r.first, emptySet(), mapOf("Rex" to v(1, true)), null)
        assertEquals(Stage.BUILD, step.first.stage); assertTrue("2 != 3" in says(step).single { it.to == "Ada" }.text)
    }

    @Test fun `no test command still reviews, and says so`() {
        val f = flow(ada, rex, f = FlowSettings(planFirst = false))
        val r = f.tested(FlowState(Stage.TEST), null, "")
        assertTrue("no test command" in says(r).single().text)
        assertEquals(Stage.READY, f.tick(r.first, emptySet(), mapOf("Rex" to v(1, true)), null).first.stage)
    }

    @Test fun `out of rounds hands over to the person, who can allow one more`() {
        val f = flow(ada, rex, f = FlowSettings(planFirst = false, maxRounds = 2))
        val s = FlowState(Stage.REVIEW, round = 2, testPassed = true)
        val held = f.tick(s, emptySet(), mapOf("Rex" to v(2, false, "still wrong")), null).first
        assertEquals(Stage.NEEDS_YOU, held.stage); assertEquals(Hold.OUT_OF_ROUNDS, held.hold); assertEquals("Rex: still wrong", held.findings)
        val more = f.resume(held)
        assertEquals(Stage.BUILD, more.first.stage); assertEquals(3, more.first.round)
        assertTrue("still wrong" in says(more).single { it.to == "Ada" }.text && "round 3 of 3" in says(more).single { it.to == "Ada" }.text)
    }

    @Test fun `a conflict waits for the person, then combines again`() {
        val f = flow(ada, rex, f = FlowSettings(planFirst = false))
        val held = f.combined(FlowState(Stage.COMBINE), "Ada", listOf("greet.py")).first
        assertEquals(Hold.CONFLICT, held.hold); assertTrue("greet.py" in held.note)
        assertEquals(Stage.COMBINE, f.resume(held).first.stage)
    }

    @Test fun `pause stops everything until resumed`() {
        val f = flow(ada, rex, f = FlowSettings(planFirst = false))
        val p = f.pause(FlowState(Stage.BUILD))
        assertEquals(p to emptyList(), f.tick(p, setOf("Ada"), emptyMap(), null))
        assertEquals(Stage.COMBINE, f.tick(f.resume(p).first, setOf("Ada"), emptyMap(), null).first.stage)
    }

    @Test fun `with no reviewers or testers the builders check each other`() {
        val bo = agent("Bo", AgentJob.BUILDER)
        val f = flow(ada, bo, f = FlowSettings(planFirst = false))
        assertEquals(listOf("Ada", "Bo"), f.checkers.map { it.name }); assertEquals("Ada", f.lead.name)
    }

    @Test fun `flow state and settings survive saving, and old runs still load`() {
        val s = FlowState(Stage.REVIEW, 2, paused = true, hold = Hold.NONE, note = "n \"q\"", planSeen = "p", testPassed = false, testTail = "t", findings = "f")
        assertEquals(s, FlowState.parse(s.toJson()))
        val r = run(ada, rex, f = FlowSettings(planFirst = false, maxRounds = 9))
        assertEquals(FlowSettings(planFirst = false, maxRounds = 5), SwarmRun.parse(r.toJson())!!.flow)
        val old = (Protocol.json.parseToJsonElement(r.toJson()) as JsonObject).filterKeys { it != "flow" }
        assertNull(SwarmRun.parse(JsonObject(old).toString())!!.flow)
        assertEquals("Give at least one agent a job other than Reviewer", SwarmRun.problem("x", listOf(rex, rex.copy(name = "Rae"))))
        assertNotNull(SwarmRun.problem("x", listOf(ada, rex.copy(name = "Coordinator"))))
    }

    @Test fun `claude agents get six helpers with mixed models, and none without helpers`() {
        val r = run(ada.copy(model = "opus"), rex)
        val l = SwarmLaunch(r, "/b", "/f")
        val cmd = l.command(r.agents[0], "claude", null)
        val helpers = Protocol.json.parseToJsonElement(cmd[cmd.indexOf("--agents") + 1]) as JsonObject
        assertEquals(listOf("explorer", "implementer", "test-writer", "reviewer", "simplifier", "security-checker"), helpers.keys.toList())
        val models = helpers.mapValues { it.value.jsonObject.str("model") }
        assertEquals(mapOf("explorer" to "haiku", "implementer" to "opus", "test-writer" to "sonnet", "reviewer" to "opus", "simplifier" to "sonnet", "security-checker" to "sonnet"), models)
        assertEquals(listOf("Read", "Grep", "Glob"), helpers.obj("explorer")!!["tools"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertNull(helpers.obj("implementer")!!["tools"])
        assertTrue("helper agents" in l.brief(r.agents[0]) && "Coordinator" in l.brief(r.agents[0]))
        assertTrue("ask a Claude teammate" in l.brief(rex) && "--agents" !in l.command(rex, "agy", null))
        val noHelpers = run(ada, rex, f = FlowSettings(helpers = false))
        assertTrue("--agents" !in SwarmLaunch(noHelpers, "/b", "/f").command(ada, "claude", null))
        assertEquals("600000", (Protocol.json.parseToJsonElement(l.claudeSettings()) as JsonObject).obj("env")!!.str("BASH_MAX_TIMEOUT_MS"))
        val legacy = SwarmRun("r", "p", "g", "main", "b", listOf(ada, rex), 1)
        assertTrue("don't merge or switch branches" in SwarmLaunch(legacy, "/b", "/f").brief(ada))
    }

    // ---- the swarm script's workflow commands ----
    private val dir by lazy { tmp.newFolder("board").also { SwarmBoard(it).create(listOf("Ada", "Rex")) } }
    private fun sh(who: String, vararg a: String): Pair<Int, String> {
        val p = ProcessBuilder(listOf("sh", File("../app/src/main/assets/swarm").absolutePath) + a).directory(dir)
            .apply { environment().apply { put("PPS_SWARM", dir.path); put("PPS_AGENT", who) } }.redirectErrorStream(true).start()
        p.outputStream.close(); val out = p.inputStream.bufferedReader().readText(); return p.waitFor() to out
    }

    @Test fun `the script saves the plan and verdicts for the app`() {
        val b = SwarmBoard(dir)
        assertEquals("There is no plan yet.", sh("Rex", "plan").second.trim())
        val f = File(tmp.root, "plan.md").apply { writeText("1. Ada: greet()\n2. Rex: review\n") }
        assertEquals(0, sh("Ada", "plan", "--file", f.path).first)
        assertEquals("1. Ada: greet()\n2. Rex: review\n", b.plan()); assertTrue("Ada: greet()" in sh("Rex", "plan").second)
        assertEquals(1, sh("Ada", "plan", "--file", "/nope").first)
        b.setStage(2, "Building, round 2 of 3"); assertEquals(1, sh("Rex", "verdict", "ok").first, "no verdicts outside a review")
        b.setStage(2, "Reviewing, round 2 of 3"); assertEquals("Reviewing, round 2 of 3", sh("Rex", "stage").second.trim())
        assertEquals(0, sh("Rex", "verdict", "fix", "1. greet.py: crash on \"\"").first)
        assertEquals(Verdict(2, false, "1. greet.py: crash on \"\""), b.verdicts()["Rex"])
        assertEquals(1, sh("Rex", "verdict", "maybe", "x").first); assertEquals(1, sh("Rex", "verdict", "fix").first)
        sh("Rex", "verdict", "ok"); assertEquals(Verdict(2, true, ""), b.verdicts()["Rex"])
        b.saveFlow(FlowState(Stage.BUILD))
        assertTrue("keep running `swarm wait`" in sh("Ada", "done", "built it").second); assertEquals(setOf("Ada"), b.done())
        // A question after finishing doesn't undo "done" in a workflow.
        b.post("Ada", "quick question"); sh("Ada", "hook", "claude", "stop"); assertEquals(setOf("Ada"), b.done())
        b.reopen(listOf("Ada")); assertEquals(emptySet(), b.done())
        assertTrue(b.needsWaking("Rex").not()); b.post("Rex", "next step", from = SwarmFlow.COORDINATOR); assertTrue(b.needsWaking("Rex"))
    }

    @Test fun `coordinator messages are labelled and never use up an agent's share`() {
        val b = SwarmBoard(dir)
        File(dir, "count/Ada").writeText("30\n")
        b.post("Ada", "Stage: build", from = SwarmFlow.COORDINATOR)
        val out = sh("Ada", "inbox").second
        assertTrue("app coordinating this swarm" in out && "Stage: build" in out, out)
        assertEquals("30", File(dir, "count/Ada").readText().trim()); assertNotEquals(AgentState.PAUSED, b.state("Ada"))
        // An agent's message over the limit waits, but a coordinator message behind it still gets through.
        File(dir, "inbox/Ada/000100").writeText("Rex\nAda\n1\nchatter\n"); b.post("Ada", "Stage: review", from = SwarmFlow.COORDINATOR)
        val both = sh("Ada", "inbox").second; assertTrue("Stage: review" in both && "chatter" !in both, both)
        assertEquals("No new messages.", sh("Ada", "inbox").second.trim())
        assertEquals(AgentState.PAUSED, b.state("Ada"), "only chatter over the limit is left: paused")
        assertFailsWith<IllegalArgumentException> { b.post("Ada", "hi", from = "Rex") }
    }
}

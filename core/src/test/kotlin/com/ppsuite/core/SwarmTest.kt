package com.ppsuite.core

import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

class SwarmTest {
    @get:Rule val tmp = TemporaryFolder()
    private val board by lazy { tmp.newFolder("board") }
    private val b by lazy { SwarmBoard(board).apply { create(listOf("Ada", "Bob", "Cy")) } }
    private fun exec(dir: File, cmd: List<String>, env: Map<String, String> = emptyMap(), input: String = ""): Output {
        val p = ProcessBuilder(cmd).directory(dir).apply { environment().apply { put("HOME", tmp.root.path); put("GIT_CONFIG_NOSYSTEM", "1"); putAll(env) } }.start()
        runCatching { p.outputStream.use { it.write(input.toByteArray()) } } // It may have finished already.
        var err = ""; val t = kotlin.concurrent.thread { err = p.errorStream.bufferedReader().readText() }
        val out = p.inputStream.bufferedReader().readText(); t.join(); return Output(p.waitFor(), out, err.trim())
    }
    private fun swarm(who: String, vararg a: String, input: String = "{}") = exec(board, listOf("sh", File("../app/src/main/assets/swarm").absolutePath) + a, mapOf("PPS_SWARM" to board.path, "PPS_AGENT" to who), input)
    private fun json(o: Output) = Protocol.json.parseToJsonElement(o.text) as JsonObject
    private fun agent(n: String, j: AgentJob = AgentJob.BUILDER, t: AgentTool = AgentTool.CLAUDE, m: PermissionMode = PermissionMode.ASK) = Agent(n, j, "do \"it\"", t, null, m, "id-$n")

    @Test fun `messages arrive once, in order, and say who sent them`() {
        b; val odd = "a \"quote\" \\ back\$(touch pwned) `id` 'x'\n\ttab\nünï -n"
        assertEquals(0, swarm("Ada", "say", "Bob", odd).code); assertEquals(0, swarm("Cy", "say", "all", "second").code); b.post("Bob", "third")
        assertEquals(3, b.unread("Bob")); assertEquals(1, b.unread("Ada")); assertEquals(0, b.unread("Cy"))
        val text = json(swarm("Bob", "hook", "claude", "deliver")).obj("hookSpecificOutput")!!.str("additionalContext")!!
        assertTrue(odd in text, text); assertTrue(text.indexOf(odd) < text.indexOf("second") && text.indexOf("second") < text.indexOf("third"))
        assertTrue("from Ada, another agent" in text && "from the person you work for:\nthird" in text)
        assertEquals("", swarm("Bob", "hook", "claude", "deliver").text); assertEquals("{}", swarm("Bob", "hook", "agy", "deliver").text.trim())
        assertEquals(listOf("Ada" to "Bob", "Cy" to "all", "You" to "Bob"), b.messages().map { it.from to it.to }); assertEquals(odd, b.messages()[0].text)
        assertFalse(File(board, "pwned").exists())
    }

    @Test fun `bad receivers are refused`() {
        b; for (n in listOf("Bo", "../x", ".*", "-x", "")) assertEquals(1, swarm("Ada", "say", n, "hi").code, n)
        assertTrue(b.messages().isEmpty()); assertFailsWith<IllegalArgumentException> { b.post("../x", "hi") }
    }

    @Test fun `an agent that stops gets its messages first, in the form its program expects`() {
        b; swarm("Ada", "say", "all", "look")
        assertEquals("block", json(swarm("Bob", "hook", "claude", "stop")).str("decision")); assertEquals(AgentState.WORKING, b.state("Bob"))
        assertEquals("", swarm("Bob", "hook", "claude", "stop").text); assertEquals(AgentState.IDLE, b.state("Bob"))
        val r = json(swarm("Cy", "hook", "agy", "stop", input = """{"a":1,"conversationId":"12ab-cd","x":{}}""")); assertEquals("continue", r.str("decision")); assertTrue("look" in r.str("reason")!!)
        assertEquals("12ab-cd", b.antigravitySession("Cy"))
        swarm("Ada", "say", "Cy", "again"); assertTrue("again" in json(swarm("Cy", "hook", "agy", "deliver"))["injectSteps"]!!.jsonArray[0].jsonObject.obj("systemMessage")!!.str("systemMessage")!!)
    }

    @Test fun `states follow the work`() {
        b; assertEquals(AgentState.STARTING, b.state("Ada"))
        for ((w, s) in listOf("working" to AgentState.WORKING, "needs" to AgentState.NEEDS_YOU, "tool" to AgentState.WORKING, "idle" to AgentState.IDLE)) { swarm("Ada", "hook", "claude", w); assertEquals(s, b.state("Ada")) }
        swarm("Ada", "done", "the page"); swarm("Ada", "hook", "claude", "deliver"); swarm("Ada", "hook", "claude", "stop"); assertEquals(AgentState.DONE, b.state("Ada"))
        assertTrue("the page" in b.messages().single().text); assertEquals(1, b.unread("Bob"))
        // A new request reopens the job.
        b.post("Ada", "one more"); swarm("Ada", "hook", "claude", "stop"); swarm("Ada", "hook", "claude", "stop"); assertEquals(AgentState.IDLE, b.state("Ada"))
    }

    @Test fun `someone else finishing doesn't wake an agent that has finished`() {
        b; swarm("Ada", "done", "a"); swarm("Bob", "done", "b")
        assertEquals("", swarm("Ada", "hook", "claude", "stop").text); assertEquals(AgentState.DONE, b.state("Ada")); assertEquals(0, b.unread("Ada"))
        // But it's news to one that is still working, and a real message still gets through.
        assertTrue("finished my job" in json(swarm("Cy", "hook", "claude", "stop")).str("reason")!!)
        swarm("Cy", "say", "Ada", "one more thing"); swarm("Cy", "done", "c"); assertTrue("one more thing" in json(swarm("Ada", "hook", "claude", "stop")).str("reason")!!)
    }

    @Test fun `two agents can't talk forever`() {
        b; repeat(35) { File(board, "inbox/Bob/%06d".format(it + 1)).writeText("Ada\nBob\n1\nm$it\n") }
        val text = json(swarm("Bob", "hook", "claude", "deliver")).obj("hookSpecificOutput")!!.str("additionalContext")!!
        assertTrue(text.endsWith("\nm29") && "m30" !in text); assertEquals(5, b.unread("Bob"))
        assertEquals("", swarm("Bob", "hook", "claude", "stop").text); assertEquals(AgentState.PAUSED, b.state("Bob")); assertTrue("paused" in swarm("Bob", "wait", "5").text)
        b.keepGoing("Bob"); assertEquals(AgentState.IDLE, b.state("Bob")); assertTrue("m34" in swarm("Bob", "inbox").text); assertEquals(0, b.unread("Bob"))
    }

    @Test fun `messages sent at the same moment all get through`() {
        b; val t = (1..4).map { n -> kotlin.concurrent.thread { repeat(4) { if (n == 4) b.post("all", "app $it") else assertEquals(0, swarm(listOf("Ada", "Bob", "Cy")[n - 1], "say", "all", "m $n $it").code) } } }; t.forEach { it.join() }
        assertEquals((1..16).toList(), b.messages().map { it.id }); assertEquals(12, b.unread("Ada")); assertFalse(File(board, "lock").exists())
        // A lock left by something that was killed doesn't block the swarm for good.
        File(board, "lock").mkdir(); b.post("all", "after"); assertEquals(17, b.messages().size)
    }

    @Test fun `a team is checked before it starts, and remembered exactly`() {
        fun p(vararg a: Agent, goal: String = "g") = SwarmRun.problem(goal, a.toList())
        assertNull(p(agent("Ada"), agent("Bob"))); assertNotNull(p(agent("Ada"))); assertNotNull(p(agent("Ada"), agent("Bob"), goal = " ")); assertNotNull(p(agent("A"), agent("B"), agent("C"), agent("D")))
        for (n in listOf("all", "You", "ada", "a b", "", "-x", "combined", "../x", "1a")) assertNotNull(p(agent("Ada"), agent(n)), n)
        assertNotNull(p(agent("Ada"), agent("Bob", AgentJob.OTHER).copy(task = " ")))
        val r = SwarmRun("1", "p", "goal\n\"x\"", "main", "abc", listOf(agent("Ada"), agent("Bob").copy(model = "opus")), 5); assertEquals(r, SwarmRun.parse(r.toJson())); assertNull(SwarmRun.parse("{}"))
    }

    @Test fun `no agent is ever started without approvals, and none can push`() {
        val r = SwarmRun("1", "p", "--help", "main", "abc", listOf(agent("Ada"), agent("Bob", t = AgentTool.ANTIGRAVITY)), 5); val l = SwarmLaunch(r, "/b", "/f")
        for (t in AgentTool.entries) for (m in PermissionMode.entries) for (resume in listOf(null, "x")) { val c = l.command(agent("Ada", t = t, m = m), "prog", resume); assertTrue(c.none { "dangerously" in it || "bypass" in it }); assertFalse(c.last().startsWith("--")) }
        // Antigravity's own auto mode falls back to asking about everything on Android, so it must never be used.
        val auto = l.command(agent("Ada", t = AgentTool.ANTIGRAVITY, m = PermissionMode.AUTO), "p", null); assertEquals("accept-edits", auto[auto.indexOf("--mode") + 1]); assertTrue("/f/antigravity-auto.json" in auto)
        assertTrue("/f/antigravity.json" in l.command(agent("Ada", t = AgentTool.ANTIGRAVITY), "p", null))
        val allowed = SwarmLaunch.AUTO.map { it.removePrefix("regex:").split(" ") }
        for (bad in listOf("rm", "curl", "wget", "sh", "bash", "apk", "pip", "npx", "gh", "sudo", "find", "env", "xargs")) assertTrue(allowed.none { it[0] == bad }, bad)
        for (bad in listOf(listOf("git"), listOf("python3"), listOf("node"), listOf("npm"), listOf("git", "push"), listOf("python3", "-c"))) assertFalse(bad in allowed, "$bad")
        for (s in listOf(l.claudeSettings(), l.antigravitySettings(), l.antigravitySettings(auto = true))) { assertTrue("git push" in s); Protocol.json.parseToJsonElement(s) }
        assertTrue("PreInvocation" in l.antigravityHooks())
        val c = l.command(r.agents[0], "claude", null); assertEquals("id-Ada", c[c.indexOf("--session-id") + 1]); assertEquals("x", l.command(r.agents[0], "claude", "x").let { it[it.indexOf("--resume") + 1] })
    }

    // ---- Git ----
    private val home by lazy { exec(tmp.root, listOf("git", "config", "--global", "user.name", "T")); exec(tmp.root, listOf("git", "config", "--global", "user.email", "t@example.com")); tmp.newFolder("project").apply { exec(this, listOf("git", "init", "-q", "-b", "main")); File(this, "f").writeText("1\n2\n3\n"); repo(path).commit("start") } }
    private fun repo(p: String) = Repo { exec(File(p), it) }
    @Test fun `the hook file the app adds never reaches the person's branch`() {
        val files = tmp.newFolder("files"); File(files, "ignore").writeText(SwarmLaunch.IGNORE)
        val r = SwarmRun("r1", "p", "g", "main", repo(home.path).commitId(), listOf(agent("Ada", t = AgentTool.ANTIGRAVITY), agent("Bob")), 5)
        val env = SwarmLaunch(r, "/b", files.path).gitEnv
        val g = SwarmGit(r, home.path, File(tmp.root, "copies").path, at = { p -> Repo { exec(File(p), it, env) } }); g.makeCopies()
        home.at("Ada", ".agents").mkdirs(); home.at("Ada", SwarmLaunch.HOOKS).writeText("{}"); home.at("Ada", ".agents/rules.md").writeText("mine"); home.at("Ada", "a.txt").writeText("a")
        home.at("Bob", ".claude").mkdirs(); home.at("Bob", ".claude/settings.local.json").writeText("{}")
        assertEquals(setOf("a.txt", ".agents/rules.md"), assertIs<SwarmGit.Result.Ready>(g.combine()).files.map { it.path }.toSet())
        g.accept(); assertFalse(File(home, SwarmLaunch.HOOKS).exists()); assertTrue(File(home, "a.txt").exists())
    }

    @Test fun `a swarm can start after an earlier one lost its folders`() {
        begin(); File(tmp.root, "copies").deleteRecursively()
        val r = SwarmRun("r2", "p", "g", "main", repo(home.path).commitId(), listOf(agent("Ada"), agent("Bob")), 5)
        SwarmGit(r, home.path, File(tmp.root, "copies").path, at = ::repo).makeCopies(); assertTrue(home.at("Ada", "f").exists())
    }

    private fun begin(walled: Boolean = false): Pair<SwarmRun, SwarmGit> {
        val r = SwarmRun("r1", "p", "g", "main", repo(home.path).commitId(), listOf(agent("Ada"), agent("Bob", AgentJob.TESTER)), 5, walled = walled)
        return r to SwarmGit(r, home.path, File(tmp.root, "copies").path, at = ::repo).apply { makeCopies() }
    }
    private fun File.at(n: String, f: String) = File(tmp.root, "copies/$n/$f")

    @Test fun `work from every copy ends up on the person's branch only when accepted`() = accepting(false)
    @Test fun `work from every copy ends up on the person's branch only when accepted, behind the wall`() = accepting(true)
    private fun accepting(walled: Boolean) {
        val (r, g) = begin(walled); val start = repo(home.path).commitId()
        home.at("Ada", "a.txt").writeText("a\n"); home.at("Ada", ".env").writeText("KEY=1\n"); home.at("Bob", "b.txt").writeText("b\n"); repo(g.folder("Bob")).commit("mine")
        val ready = assertIs<SwarmGit.Result.Ready>(g.combine()); assertEquals(setOf("a.txt", "b.txt"), ready.files.map { it.path }.toSet()); assertEquals(listOf("Ada: .env"), ready.leftOut)
        assertEquals(start, repo(home.path).commitId()); assertFalse(File(home, "a.txt").exists())
        File(home, "own.txt").writeText("x"); assertFailsWith<java.io.IOException> { g.accept() }; assertEquals(start, repo(home.path).commitId())
        repo(home.path).commit("own"); assertFailsWith<java.io.IOException> { g.accept() }
        assertIs<SwarmGit.Result.Ready>(g.combine()); g.accept()
        for (f in listOf("a.txt", "b.txt", "own.txt")) assertTrue(File(home, f).exists(), f)
        g.throwAway(); assertEquals(listOf("main"), repo(home.path).branches().map { it.name }); assertTrue(File(home, "a.txt").exists()); assertEquals(0, File(tmp.root, "copies").list()!!.count { it != ".update" }); assertEquals(r.prefix, "swarm/r1/")
    }

    @Test fun `a conflict waits to be fixed, then combining goes on`() = fixing(false)
    @Test fun `a conflict waits to be fixed, then combining goes on, behind the wall`() = fixing(true)
    private fun fixing(walled: Boolean) {
        val (_, g) = begin(walled); home.at("Ada", "f").writeText("1\nada\n3\n"); home.at("Bob", "f").writeText("1\nbob\n3\n")
        val c = assertIs<SwarmGit.Result.Conflict>(g.combine()); assertEquals("Bob", c.with); assertEquals(listOf("f"), c.files)
        assertIs<SwarmGit.Result.Conflict>(g.combine()); assertFailsWith<java.io.IOException> { g.accept() }
        File(g.folder("combined"), "f").writeText("1\nboth\n3\n"); exec(File(g.folder("combined")), listOf("git", "add", "f"))
        assertIs<SwarmGit.Result.Ready>(g.combine())
        // What a test run leaves behind isn't part of the work, but an edit nobody reviewed blocks accepting.
        File(g.folder("combined"), "report.log").writeText("x"); File(g.folder("combined"), "f").writeText("sneaky\n"); assertFailsWith<java.io.IOException> { g.accept() }
        assertIs<SwarmGit.Result.Ready>(g.combine()).let { r -> assertEquals(listOf("f"), r.files.map { it.path }); assertTrue(r.files[0].lines.any { it.text == "sneaky" }) }
        g.accept(); assertEquals("sneaky\n", File(home, "f").readText()); assertFalse(File(home, "report.log").exists())
    }

    @Test fun `throwing away never touches the person's branches or files`() = throwing(false)
    @Test fun `throwing away never touches the person's branches or files, behind the wall`() = throwing(true)
    private fun throwing(walled: Boolean) {
        val (_, g) = begin(walled); repo(home.path).create("swarm-notes"); File(home, "own").writeText("x"); home.at("Ada", "a").writeText("a"); g.combine(); val at = repo(home.path).commitId()
        g.throwAway(); assertEquals(setOf("main", "swarm-notes"), repo(home.path).branches().map { it.name }.toSet()); assertEquals(at, repo(home.path).commitId()); assertEquals("x", File(home, "own").readText())
        assertFailsWith<IllegalArgumentException> { repo(home.path).dropBranches("swarm/") }; assertFailsWith<IllegalArgumentException> { repo(home.path).dropBranches("main") }
    }

    @Test fun `a walled team can't move the person's work, and only what was reviewed is accepted`() {
        val (r, g) = begin(true); val start = repo(home.path).commitId(); val hub = File(tmp.root, SwarmWall.HUB)
        assertFalse("remote" in File(hub, "config").readText()); assertEquals(listOf("main"), repo(home.path).branches().map { it.name })
        // An agent rewrites the copy of the person's branch, and plants a hook and a setting in the shared history.
        home.at("Ada", "a.txt").writeText("a"); repo(g.folder("Ada")).commit("a"); exec(hub, listOf("git", "update-ref", "refs/heads/main", "refs/heads/${r.branchOf(r.agents[0])}"))
        File(hub, "hooks").mkdirs(); File(hub, "hooks/reference-transaction").apply { writeText("#!/bin/sh\ntouch ${tmp.root}/pwned\n") }
        File(home, "own.txt").writeText("x"); repo(home.path).commit("own"); val own = repo(home.path).commitId()
        val ready = assertIs<SwarmGit.Result.Ready>(g.combine()); assertEquals(listOf("a.txt"), ready.files.map { it.path }); assertEquals(own, repo(home.path).commitId()); assertNotEquals(start, own)
        // Slipping in another commit after the review doesn't get it accepted.
        File(g.folder("combined"), "late.txt").writeText("late"); repo(g.folder("combined")).commit("late"); assertFailsWith<java.io.IOException> { g.accept() }; assertEquals(own, repo(home.path).commitId())
        assertEquals(setOf("a.txt", "late.txt"), assertIs<SwarmGit.Result.Ready>(g.combine()).files.map { it.path }.toSet()); g.accept(); assertTrue(File(home, "late.txt").exists() && File(home, "own.txt").exists())
        assertEquals("", exec(home, listOf("git", "for-each-ref", "refs/pp-suite")).text); assertEquals(listOf("main"), repo(home.path).branches().map { it.name })
    }

    @Test fun `runs from before the wall are still understood`() {
        val r = SwarmRun("1", "p", "g", "main", "abc", listOf(agent("Ada"), agent("Bob")), 5); assertFalse("walled" in r.toJson()); assertFalse(SwarmRun.parse(r.toJson())!!.walled)
        assertEquals(r.copy(walled = true), SwarmRun.parse(r.copy(walled = true).toJson()))
    }
}

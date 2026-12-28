package com.ppsuite.core

import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

/** What a team knows together: notes, tasks and the map. */
class HiveTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir by lazy { tmp.newFolder("board") }
    private val b by lazy { SwarmBoard(dir).apply { create(listOf("Ada", "Bob", "Cy")) } }
    private fun swarm(who: String, vararg a: String): Output {
        val p = ProcessBuilder(listOf("sh", File("../app/src/main/assets/swarm").absolutePath) + a).directory(tmp.root).apply { environment().apply { put("PPS_SWARM", dir.path); put("PPS_AGENT", who) } }.start()
        runCatching { p.outputStream.use { it.write("{}".toByteArray()) } } // It may have finished already.
        var err = ""; val t = kotlin.concurrent.thread { err = p.errorStream.bufferedReader().readText() }
        val out = p.inputStream.bufferedReader().readText(); t.join(); return Output(p.waitFor(), out.trim(), err.trim())
    }
    private fun delivered(o: Output) = (Protocol.json.parseToJsonElement(o.text) as JsonObject).obj("hookSpecificOutput")!!.str("additionalContext")!!

    @Test fun `a note reaches everyone else once, with their next step`() {
        b; val odd = "use `make x` \$(touch pwned) \"q\" \\ %s\tand\nmore"
        assertEquals(0, swarm("Ada", "note", odd).code); assertEquals(listOf(SwarmNote("Ada", "use `make x` \$(touch pwned) \"q\" \\ %s and more")), b.notes()); assertFalse(File(tmp.root, "pwned").exists())
        assertTrue("- Ada: use `make x`" in delivered(swarm("Bob", "hook", "claude", "deliver"))); assertEquals("", swarm("Bob", "hook", "claude", "deliver").text)
        // Not to the one who wrote it, and it doesn't use up anyone's share of messages.
        assertEquals("", swarm("Ada", "hook", "claude", "deliver").text); assertFalse(File(dir, "count/Bob").exists())
        val long = "ü".repeat(400); swarm("Ada", "note", "x$long"); b.notes().last().text.let { assertTrue(it.length in 240..260 && it.endsWith("ü...") && "\uFFFD" !in it, it) }; delivered(swarm("Bob", "hook", "claude", "deliver")); File(dir, "notes").let { f -> f.writeText(f.readLines()[0] + "\n") }; for (n in listOf("Ada", "Bob", "Cy")) File(dir, "seen/$n").delete(); swarm("Bob", "notes"); swarm("Ada", "notes")
        swarm("Bob", "note", "two"); assertTrue("already knows" in swarm("Cy", "note", "two").text); assertEquals(2, b.notes().size)
        assertEquals("- Ada: use `make x` \$(touch pwned) \"q\" \\ %s and more\n- Bob: two", swarm("Cy", "notes").text); assertEquals("", swarm("Cy", "hook", "claude", "deliver").text)
        // With a message at the same time, both arrive.
        swarm("Ada", "say", "Cy", "hello"); swarm("Ada", "note", "three"); delivered(swarm("Cy", "hook", "claude", "deliver")).let { assertTrue("hello" in it && "- Ada: three" in it, it) }
    }

    @Test fun `what one swarm learned is there for the next`() {
        b.prepare("the map", listOf("tests run with make", "a\n b")); assertEquals("the map", swarm("Ada", "map").text); assertEquals("the map", b.map())
        assertTrue("Earlier swarm: tests run with make" in delivered(swarm("Ada", "hook", "claude", "deliver")))
        swarm("Ada", "note", "new"); assertEquals(listOf("tests run with make", "a b", "new"), SwarmBoard.lessons(b.notes()))
        val f = tmp.newFile("m.md").apply { writeText("better") }; assertEquals(0, swarm("Bob", "map", "--file", f.path).code); assertEquals("better", b.map()); assertEquals(1, swarm("Bob", "map", "--file", "/none").code)
        assertEquals(40, SwarmBoard.lessons((1..60).map { SwarmNote("A", "n$it") }).size)
    }

    @Test fun `no two agents take the same work or the same file`() {
        b; assertEquals("No tasks yet.", swarm("Ada", "tasks").text)
        assertEquals("Added task 1.", swarm("Ada", "task", "add", "the page", "--for", "Bob", "--files", "a.kt b.kt").text); swarm("Ada", "task", "add", "the", "style", "--files", "b.kt c.kt"); swarm("Ada", "task", "add", "tests")
        assertEquals("1. [open, Bob] the page (files: a.kt b.kt)\n2. [open] the style (files: b.kt c.kt)\n3. [open] tests", swarm("Cy", "tasks").text)
        assertTrue("meant for Bob" in swarm("Cy", "task", "claim", "1").error); assertEquals(0, swarm("Bob", "task", "claim", "001").code); assertTrue("already taken by Bob" in swarm("Bob", "task", "claim", "1").error)
        assertTrue("Bob is working in b.kt" in swarm("Cy", "task", "claim", "2").error); assertEquals(SwarmTask.State.OPEN, b.tasks()[1].state)
        assertEquals(1, swarm("Cy", "task", "finish", "1", "x").code); assertEquals(0, swarm("Bob", "task", "finish", "1", "done \"it\"").code)
        assertEquals(SwarmTask(1, SwarmTask.State.DONE, "Bob", "the page", listOf("a.kt", "b.kt"), "done \"it\""), b.tasks()[0])
        assertEquals(0, swarm("Cy", "task", "claim", "2").code); assertEquals(0, swarm("Cy", "task", "drop", "2").code); assertEquals("", b.tasks()[1].owner)
        for (bad in listOf("", "x", "../1", "9", "0", "1234", "-1")) assertEquals(1, swarm("Ada", "task", "claim", bad).code, bad)
        for (bad in listOf(arrayOf("task"), arrayOf("task", "add"), arrayOf("task", "add", "x", "--for", "Nobody"), arrayOf("task", "add", "x", "--for"), arrayOf("note"))) assertEquals(1, swarm("Ada", *bad).code, bad.joinToString())
        assertFalse(File(dir, "lock").exists())
        // Ten tries at once: exactly one gets it.
        val codes = java.util.Collections.synchronizedList(ArrayList<Int>()); (1..9).map { i -> kotlin.concurrent.thread { codes += swarm(listOf("Ada", "Bob", "Cy")[i % 3], "task", "claim", "3").code } }.forEach { it.join() }; assertEquals(1, codes.count { it == 0 })
    }

    @Test fun `a stopped agent is woken for what matters, but two can't keep each other going`() {
        b; assertFalse(b.needsWaking("Ada")); swarm("Bob", "done", "mine"); assertFalse(b.needsWaking("Ada")); swarm("Bob", "say", "Ada", "can you check?"); assertTrue(b.needsWaking("Ada"))
        File(dir, "count/Ada").writeText("${SwarmBoard.SHARE}\n"); assertFalse(b.needsWaking("Ada")); b.post("Ada", "hi"); assertTrue(b.needsWaking("Ada"))
        assertTrue("LIMIT=${SwarmBoard.SHARE}\n" in File("../app/src/main/assets/swarm").readText())
    }

    @Test fun `the map shows a project's shape on one page`() {
        val m = ProjectMap.of(listOf("README.md", "package.json", "src/a.ts", "src/b.ts", "src/a.test.ts", "test/x.ts", "LICENSE") + (1..40).map { "img/$it.png" })
        for (s in listOf("47 files", ".png (40)", "- README.md:", "- package.json: Node project", "Tests are in: src, test", "- src: a.test.ts, a.ts, b.ts", "and 32 more")) assertTrue(s in m, "$s\n$m")
        assertTrue(ProjectMap.of((1..5000).map { "dir$it/file$it.kt" }).let { it.length < 6200 && "more folders" in it }); assertEquals("The project is empty.", ProjectMap.of(emptyList()))
    }
}

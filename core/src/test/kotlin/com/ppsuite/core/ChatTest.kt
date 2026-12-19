package com.ppsuite.core

import kotlinx.serialization.json.*
import org.junit.Test
import java.io.*
import kotlin.concurrent.thread
import kotlin.test.*

class ChatTest {
    private val recording = javaClass.getResource("/session.log")!!.readText().lines().filter { it.isNotBlank() }
    private val fromClaude = recording.filter { it.startsWith("< ") }.map { it.drop(2) }
    private val toClaude = recording.filter { it.startsWith("> ") }.map { Protocol.json.parseToJsonElement(it.drop(2)).jsonObject }
    private fun String.j() = Protocol.json.parseToJsonElement(this).jsonObject

    @Test fun `recorded session is fully understood`() {
        val events = fromClaude.flatMap(Protocol::parse)
        assertEquals(emptyList(), events.filterIsInstance<Event.Unknown>())
        assertEquals(listOf("Write", "Write", "Edit", "Bash"), events.filterIsInstance<Event.PermissionRequest>().map { it.tool })
        assertEquals(2, events.count { it is Event.TurnDone && !it.isError })
    }

    @Test fun `our messages match the ones the real CLI accepted`() {
        assertEquals(toClaude[0], Protocol.initialize("req_1").j())
        val text = toClaude[1]["message"]!!.jsonObject.str("content")!!
        assertEquals(toClaude[1], Protocol.userMessage(text).j())
        val replies = toClaude.filter { it.str("type") == "control_response" }.map { it.obj("response")!! }
        assertEquals(replies[0], Protocol.deny(replies[0].str("request_id")!!, "User said no").j().obj("response"))
        assertEquals(replies[1], Protocol.allow(replies[1].str("request_id")!!, replies[1].obj("response")!!.obj("updatedInput")!!).j().obj("response"))
    }

    @Test fun `replaying builds the right chat`() {
        var s = ChatState()
        for (line in recording) {
            if (line.startsWith("< ")) Protocol.parse(line.drop(2)).forEach { s = s.on(it) }
            else {
                val o = line.drop(2).j()
                if (o.str("type") == "user") s = s.sent(o.obj("message")!!.str("content")!!)
                if (o.str("type") == "control_response") {
                    val r = o.obj("response")!!
                    s = s.decided(r.str("request_id")!!, if (r.obj("response")!!.str("behavior") == "allow") Decision.ALLOWED else Decision.DENIED)
                }
            }
        }
        val tools = s.items.filterIsInstance<ChatItem.Tool>()
        assertEquals(listOf("Write", "Write", "Edit", "Bash"), tools.map { it.name })
        assertEquals(listOf(Decision.DENIED, Decision.ALLOWED, Decision.ALLOWED, Decision.ALLOWED), tools.map { it.approval!!.decision })
        assertTrue(tools[0].isError); assertEquals("User said no", tools[0].result)
        assertEquals("hello", tools[3].result)
        // Streamed text and the final copy must not both appear.
        val said = s.items.filterIsInstance<ChatItem.Assistant>()
        assertEquals(2, said.size); assertTrue(said.none { it.live })
        assertFalse(s.busy); assertNotNull(s.sessionId)
        assertTrue(s.items.none { it is ChatItem.Notice })
    }

    private class Pipe {
        val toApp = PipedOutputStream(); val appIn = PipedInputStream(toApp, 1 shl 16)
        val sent = ByteArrayOutputStream()
        fun say(s: String) { toApp.write((s + "\n").toByteArray()); toApp.flush() }
        fun replies() = sent.toString().lines().filter { it.contains("\"behavior\"") }
    }
    private fun waitFor(what: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!what()) { check(System.nanoTime() < end) { "timed out" }; Thread.sleep(2) }
    }
    private val ask = """{"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"Bash","input":{"command":"ls"},"tool_use_id":"t1"}}"""

    @Test fun `lost connection expires the question and never approves`() {
        val p = Pipe(); val s = ClaudeSession(p.appIn, p.sent)
        val t = thread { s.run() }
        p.say(ask); waitFor { s.state.value.pending.size == 1 }
        p.toApp.close(); t.join(5000)
        assertEquals(Decision.EXPIRED, (s.state.value.items[0] as ChatItem.Tool).approval!!.decision)
        assertFalse(s.answer("r1", true)); assertEquals(0, p.replies().size)
        assertFalse(s.state.value.connected)
    }

    @Test fun `only the first answer counts`() {
        val p = Pipe(); val s = ClaudeSession(p.appIn, p.sent)
        val t = thread { s.run() }
        p.say(ask); waitFor { s.state.value.pending.size == 1 }
        assertTrue(s.answer("r1", false)); assertFalse(s.answer("r1", true))
        assertEquals(1, p.replies().size); assertTrue(p.replies()[0].contains("deny"))
        p.toApp.close(); t.join(5000)
    }

    @Test fun `withdrawn question can't be answered`() {
        val p = Pipe(); val s = ClaudeSession(p.appIn, p.sent)
        val t = thread { s.run() }
        p.say(ask); waitFor { s.state.value.pending.size == 1 }
        p.say("""{"type":"control_cancel_request","request_id":"r1"}"""); waitFor { s.state.value.pending.isEmpty() }
        assertFalse(s.answer("r1", true)); assertEquals(0, p.replies().size)
        p.toApp.close(); t.join(5000)
    }

    @Test fun `unsupported requests still get an answer`() {
        val p = Pipe(); val s = ClaudeSession(p.appIn, p.sent)
        val t = thread { s.run() }
        p.say("""{"type":"control_request","request_id":"x","request":{"subtype":"mcp_message"}}""")
        waitFor { p.sent.toString().contains("Not supported") }
        p.toApp.close(); t.join(5000)
    }

    @Test fun `stopping mid-answer is reported`() {
        val p = Pipe(); val s = ClaudeSession(p.appIn, p.sent)
        s.send("hi"); p.toApp.close(); s.run()
        assertTrue((s.state.value.items.last() as ChatItem.Notice).isError); assertFalse(s.state.value.busy)
    }

    @Test fun `odd lines never throw`() {
        for (l in listOf("garbage", "{}", "[]", """{"type":"new_thing"}""", """{"type":"assistant"}""",
            """{"type":"control_request"}""", """{"type":"system","subtype":"init"}""", """{"type":"assistant","message":{"content":[{"type":"tool_use"}]}}""")) {
            var s = ChatState(); Protocol.parse(l).forEach { s = s.on(it) }
        }
        assertTrue(Protocol.parse("""{"type":"new_thing"}""").single() is Event.Unknown)
        assertTrue(Protocol.parse("").isEmpty())
    }

    @Test fun `launch flags`() {
        val a = Protocol.launchArgs("abc", PermissionMode.ASK)
        assertEquals("abc", a[a.indexOf("--resume") + 1]); assertEquals("stdio", a[a.indexOf("--permission-prompt-tool") + 1])
        assertTrue(a.none { it.contains("dangerously") || it.contains("bypass") })
    }
}

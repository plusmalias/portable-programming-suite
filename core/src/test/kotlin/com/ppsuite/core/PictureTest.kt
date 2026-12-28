package com.ppsuite.core

import kotlinx.serialization.json.*
import org.junit.Test
import kotlin.test.*

class PictureTest {
    @Test fun `photos go along with a message, and show again later`() {
        val m = Protocol.json.parseToJsonElement(Protocol.userMessage("look", listOf(Picture("image/jpeg", "QUJD")))).jsonObject
        val c = m.obj("message")!!["content"]!!.jsonArray; assertEquals("QUJD", c[0].jsonObject.obj("source")!!.str("data")); assertEquals("look", c[1].jsonObject.str("text"))
        assertEquals("look", Protocol.json.parseToJsonElement(Protocol.userMessage("look")).jsonObject.obj("message")!!.str("content"))
        assertEquals(ChatItem.User("look", 1), ChatState().sent("look", 1).items.single())
        fun line(content: String) = """{"type":"user","message":{"role":"user","content":$content}}"""
        val lines = sequenceOf(line("""[{"type":"image","source":{}},{"type":"image","source":{}}]"""), line("""[{"type":"image"},{"type":"text","text":"hi"}]"""))
        assertEquals(listOf(ChatItem.User("", 2), ChatItem.User("hi", 1)), Transcript.load(lines, "x").items); assertEquals("Photo", Transcript.title(lines))
    }

    @Test fun `the models an account has come from Claude Code itself`() {
        val line = """{"type":"control_response","response":{"subtype":"success","request_id":"r1","response":{"models":[{"value":"default","displayName":"Default","description":"d"},{"value":"sonnet"}]}}}"""
        val e = Protocol.parse(line); val l = assertIs<Event.Models>(e[0]).list; assertEquals(listOf(ModelChoice("default", "Default", "d"), ModelChoice("sonnet", "sonnet")), l); assertIs<Event.ControlResult>(e[1])
        assertEquals(l, ModelChoice.decode(ModelChoice.encode(l))); assertEquals(ModelChoice.USUAL, ModelChoice.decode(null)); assertEquals(ModelChoice.USUAL, ModelChoice.decode("junk"))
        assertFalse("--model" in Protocol.launchArgs(null, PermissionMode.ASK, "default")); Protocol.launchArgs(null, PermissionMode.ASK, "haiku", "/x").let { assertEquals("haiku", it[it.indexOf("--model") + 1]); assertEquals("/x", it[it.indexOf("--add-dir") + 1]) }
        assertTrue("\"model\":null" in Protocol.setModel("1", "default")); assertTrue("\"model\":\"opus\"" in Protocol.setModel("1", "opus"))
    }

    @Test fun `new kinds of messages from Claude Code don't clutter the chat`() {
        val s = listOf("""{"type":"tool_use_summary"}""", """{"type":"something_new","x":1}""").flatMap { Protocol.parse(it) }.fold(ChatState()) { a, e -> a.on(e) }; assertEquals(emptyList(), s.items)
    }
}

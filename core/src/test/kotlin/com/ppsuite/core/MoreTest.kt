package com.ppsuite.core

import kotlinx.serialization.json.*
import org.junit.Test
import kotlin.test.*

class MoreTest {
    private val saved = javaClass.getResource("/transcript.jsonl")!!.readText().lines()

    @Test fun `saved chat reopens as it was`() {
        val s = Transcript.load(saved.asSequence(), "abc")
        assertEquals("abc", s.sessionId); assertFalse(s.busy)
        assertEquals(2, s.items.count { it is ChatItem.User })
        assertEquals(listOf("Write", "Write", "Edit", "Bash"), s.items.filterIsInstance<ChatItem.Tool>().map { it.name })
        assertTrue(s.items.filterIsInstance<ChatItem.Tool>().all { it.result != null })
        assertEquals(2, s.items.count { it is ChatItem.Assistant }); assertTrue(s.pending.isEmpty())
        assertTrue(Transcript.title(saved.asSequence())!!.startsWith("Use the Write tool"))
        assertEquals("-root-projects-my-app-1", Transcript.folderName("/root/projects/my_app.1"))
    }

    @Test fun `a step cut off by a crash doesn't look like it's running`() {
        val cut = saved.takeWhile { !it.contains("User said no") }
        val t = Transcript.load(cut.asSequence(), "a").items.filterIsInstance<ChatItem.Tool>().single()
        assertTrue(t.stopped); assertNull(t.result)
        assertTrue(Transcript.load(saved.asSequence(), "a").items.filterIsInstance<ChatItem.Tool>().none { it.stopped })
    }

    @Test fun `spoken words go after typed ones`() {
        assertEquals("fix the bug", Dictation.join("", " fix the bug "))
        assertEquals("Please fix the bug", Dictation.join("Please", "fix the bug"))
        assertEquals("a\nb", Dictation.join("a\n", "b"))
        assertEquals("typed", Dictation.join("typed", "  "))
    }

    @Test fun `pressing stop isn't shown as an error`() {
        val end = Event.TurnDone(true, "error_during_execution", null, null)
        val stopped = ChatState().sent("go").copy(stopAsked = true).on(end)
        assertEquals(ChatItem.Notice("You stopped Claude.", false), stopped.items.last())
        assertFalse(stopped.busy)
        assertTrue((stopped.sent("again").on(end).items.last() as ChatItem.Notice).isError)
    }

    @Test fun `the mode shown is the one Claude Code confirmed`() {
        fun ChatState.read(line: String) = Protocol.parse(line).fold(this) { s, e -> s.on(e) }
        val auto = ChatState().read("""{"type":"control_response","response":{"subtype":"success","request_id":"m1","response":{"mode":"auto"}}}""")
        assertEquals(PermissionMode.AUTO, auto.mode)
        assertEquals(PermissionMode.ASK, auto.read("""{"type":"system","subtype":"status","permissionMode":"default"}""").mode)
        val failed = auto.read("""{"type":"control_response","response":{"subtype":"error","request_id":"m2","error":"no"}}""")
        assertEquals(PermissionMode.AUTO, failed.mode); assertTrue((failed.items.last() as ChatItem.Notice).isError)
        val refused = auto.read("""{"type":"system","subtype":"init","session_id":"s","model":"m","permissionMode":"default"}""")
        assertEquals(PermissionMode.ASK, refused.mode); assertTrue((refused.items.last() as ChatItem.Notice).text.startsWith("Auto mode isn't available"))
        assertTrue("auto" in Protocol.launchArgs(null, PermissionMode.AUTO))
    }

    @Test fun `internal lines are hidden`() {
        val l = sequenceOf("broken \"type\":\"user\"", """{"type":"user","isMeta":true,"message":{"content":"x"}}""",
            """{"type":"user","isSidechain":true,"message":{"content":"x"}}""", """{"type":"user","message":{"content":"<command-name>/x</command-name>"}}""")
        assertTrue(Transcript.load(l, "a").items.isEmpty()); assertNull(Transcript.title(l))
    }

    @Test fun questions() {
        val input = Protocol.json.parseToJsonElement("""{"questions":[{"question":"Which?","header":"H","options":[{"label":"A","description":"a"},{"label":"B"}],"multiSelect":true}]}""").jsonObject
        val q = Questions.parse(input).single()
        assertEquals("Which?", q.text); assertTrue(q.multi); assertEquals(listOf("A", "B"), q.choices.map { it.label })
        val a = Questions.answer(input, mapOf("Which?" to listOf("A", "B")))
        assertEquals(input["questions"], a["questions"]); assertEquals("A, B", a.obj("answers")!!.str("Which?"))
        assertTrue(Questions.parse(JsonObject(emptyMap())).isEmpty())
    }

    @Test fun `git status`() {
        val s = Git.status(" M a b.txt\u0000?? new.kt\u0000R  now.txt\u0000before.txt\u0000 D gone\u0000UU both\u0000")
        assertEquals(listOf("a b.txt" to "Edited", "new.kt" to "New", "now.txt" to "Renamed", "gone" to "Deleted", "both" to "Conflict"), s.map { it.path to it.kind.label })
        assertTrue(Git.status("").isEmpty())
    }

    @Test fun `git diff`() {
        val d = Git.diff("diff --git a/x b/x\n--- a/x\n+++ b/x\n@@ -1,2 +1,2 @@ fun a()\n same\n--- old\n+new\n\\ No newline at end of file\n")
        assertEquals(listOf(LineKind.GAP, LineKind.SAME, LineKind.REMOVED, LineKind.ADDED), d.map { it.kind })
        assertEquals("-- old", d[2].text); assertEquals("fun a()", d[0].text)
    }

    @Test fun names() {
        assertNull(Names.problem("my-app", emptyList())); assertNotNull(Names.problem("My-App", listOf("my-app")))
        for (bad in listOf("", "..", ".git", "a/b", "a b", "-rf", "a;b")) assertNotNull(Names.problem(bad, emptyList()), bad)
        assertEquals("repo", Names.fromUrl("https://github.com/me/repo.git")); assertEquals("repo", Names.fromUrl("git@github.com:me/repo.git"))
        assertEquals("repo", Names.fromUrl(" https://github.com/me/repo/ "))
        for (bad in listOf("--upload-pack=x", "file:///etc", "http://x/y", "ext::sh -c x", "repo")) assertNull(Names.fromUrl(bad), bad)
    }

    @Test fun markdown() {
        val b = Markdown.parse("# Hi\ntext **b**\nmore\n\n- one\n  1. two\n```kt\nval a = \"|\"\n```\n| a | b |\n|---|---|\n| 1 | 2 |\nend")
        assertEquals(listOf(Block.Heading(1, "Hi"), Block.Paragraph("text **b**\nmore"), Block.Bullet(0, "•", "one"), Block.Bullet(1, "1.", "two"),
            Block.Code("kt", "val a = \"|\""), Block.Table(listOf(listOf("a", "b"), listOf("1", "2"))), Block.Paragraph("end")), b)
        assertEquals(Block.Code("", "open"), Markdown.parse("```\nopen").single())
        assertEquals(listOf(Markdown.Style.PLAIN to "a ", Markdown.Style.CODE to "x*y*z", Markdown.Style.PLAIN to " ", Markdown.Style.BOLD to "b"), Markdown.inline("a `x*y*z` **b**"))
        assertEquals(listOf(Markdown.Style.PLAIN to "2 * 3 * 4"), Markdown.inline("2 * 3 * 4"))
    }
}

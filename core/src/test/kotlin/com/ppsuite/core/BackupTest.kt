package com.ppsuite.core

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class BackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root by lazy { tmp.newFolder("projects") }
    private val other by lazy { tmp.newFolder("other") }
    private fun git(dir: File, vararg a: String): Pair<Int, String> {
        val p = ProcessBuilder(listOf("git", "-c", "user.name=T", "-c", "user.email=t@example.com") + a).directory(dir).redirectErrorStream(true).start()
        val t = p.inputStream.bufferedReader().readText(); return p.waitFor() to t
    }
    /** What proot leaves behind when a program makes a hard link and removes the first name, as Git does. */
    private fun prootLink(f: File) {
        val last = File(f.parentFile, ".l2s.tmp_obj_ab0001.0001"); val mid = File(f.parentFile, ".l2s.tmp_obj_ab0001")
        f.renameTo(last); Files.createSymbolicLink(mid.toPath(), last.toPath()); Files.createSymbolicLink(f.toPath(), mid.toPath())
    }
    private fun restore(i: java.io.InputStream, to: File) = Backup.restore(i, to).names.values.toList()
    private fun backup(vararg names: String) = ByteArrayOutputStream().also { Backup.write(root, names.toList(), it) }.toByteArray()

    @Test fun `a Git project made under proot comes back working`() {
        val p = File(root, "app").apply { mkdirs() }
        git(p, "init", "-q", "-b", "main"); File(p, "run.sh").apply { writeText("#!/bin/sh\n"); setExecutable(true) }; File(p, "src").mkdir(); File(p, "src/ü a.txt").writeText("hi\r\n")
        Files.createSymbolicLink(File(p, "link").toPath(), Paths.get("src/ü a.txt")); Files.createSymbolicLink(File(p, "python").toPath(), Paths.get("/usr/bin/python3"))
        git(p, "add", "-A"); assertEquals(0, git(p, "commit", "-q", "-m", "1").first)
        val objects = File(p, ".git/objects").walk().filter { it.isFile && it.parentFile.name.length == 2 }.toList(); assertTrue(objects.isNotEmpty())
        objects.forEach(::prootLink); assertEquals(0, git(p, "fsck", "--strict").first)

        val zip = backup("app")
        val sum = Backup.check(zip.inputStream()); assertEquals(listOf("app"), sum.projects)
        assertEquals(listOf("app"), restore(zip.inputStream(), other))
        val q = File(other, "app")
        // Without the originals, to prove nothing still points at them.
        p.deleteRecursively()
        git(q, "fsck", "--strict").let { assertEquals(0, it.first, it.second) }; assertEquals("", git(q, "status", "--porcelain").second)
        assertTrue(q.walk().none { it.name.startsWith(".l2s.") })
        assertEquals("hi\r\n", File(q, "link").readText()); assertEquals("/usr/bin/python3", Files.readSymbolicLink(File(q, "python").toPath()).toString())
        assertTrue(Files.isExecutable(File(q, "run.sh").toPath())); assertFalse(Files.isExecutable(File(q, "src/ü a.txt").toPath()))
        assertTrue(File(q, ".git/refs/tags").isDirectory)
    }

    @Test fun `restoring never replaces a project`() {
        File(root, "a").mkdirs(); File(root, "a/f").writeText("old"); File(root, "b c").mkdirs(); val zip = backup("a", "b c")
        File(root, "a/f").writeText("new")
        assertEquals(listOf("a-2", "b c-2"), restore(zip.inputStream(), root)); assertEquals(listOf("a-3", "b c-3"), restore(zip.inputStream(), root))
        assertEquals("new", File(root, "a/f").readText()); assertEquals("old", File(root, "a-2/f").readText())
    }

    @Test fun `a cut or damaged backup is refused and leaves nothing behind`() {
        File(root, "a").mkdirs(); File(root, "a/f").writeBytes(ByteArray(50_000) { (it * 31 % 251).toByte() }); File(root, "a/g").writeText("g")
        val zip = backup("a")
        for (n in listOf(0, 10, zip.size / 4, zip.size / 2)) { assertFailsWith<IOException>("$n") { Backup.check(zip.copyOf(n).inputStream()) }; assertFailsWith<IOException> { Backup.restore(zip.copyOf(n).inputStream(), other) } }
        val hurt = zip.clone().also { it[200] = (it[200] + 1).toByte() }
        assertFailsWith<IOException> { Backup.restore(hurt.inputStream(), other) }
        assertEquals(0, other.list()!!.size)
    }

    private fun zip(vararg e: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for ((n, t) in e) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray().inputStream()
    private fun list(files: Int, links: String = "{}", programs: String = "[]") = "pp-suite-backup.json" to """{"version":1,"files":$files,"projects":["a"],"programs":$programs,"links":$links}"""

    @Test fun `a hostile backup can't write outside`() {
        val outside = tmp.newFolder("outside")
        for (z in listOf(arrayOf("a/../../evil" to "x", list(1)), arrayOf("/a/evil" to "x", list(1)), arrayOf("../evil" to "x", list(1)), arrayOf(".ssh/evil" to "x", list(1)), arrayOf("evil" to "x", list(1)),
            arrayOf("a/f" to "x", list(1, """{"a/../../evil":"x"}""")), arrayOf("a/f" to "x", list(1, """{"a/l":"$outside","a/l/evil":"x"}""")), arrayOf("a/f" to "x", list(1, programs = """["../x"]""")),
            arrayOf("a/f" to "x"), arrayOf("a/f" to "x", list(2)), arrayOf("a/f" to "x", "b/f" to "x", list(2)), arrayOf("a/f" to "x", list(1), "a/g" to "x"))) {
            assertFailsWith<IOException>(z.joinToString { it.first }) { Backup.restore(zip(*z), other) }
        }
        assertEquals(0, other.list()!!.size); assertEquals(0, outside.list()!!.size); assertFalse(File(tmp.root, "evil").exists())
        assertEquals(listOf("a"), restore(zip("a/f" to "x", list(1)), other))
    }

    @Test fun `chats and settings come back with their project`() {
        File(root, "a").mkdirs(); File(root, "a/f").writeText("x"); File(root, "b").mkdirs()
        val chats = tmp.newFolder("chats"); val one = File(chats, "11-22.jsonl").apply { writeText("""{"type":"user","cwd":"/root/projects/a","message":{"content":"hi"}}""" + "\n") }
        val o = ByteArrayOutputStream(); Backup.write(root, listOf("a", "b"), o, Backup.Extras(mapOf("a" to listOf(one, File(chats, "gone.jsonl"))), "{}")); val zip = o.toByteArray()
        Backup.check(zip.inputStream()).let { assertEquals(1, it.chats); assertEquals(1, it.files); assertEquals(listOf("a", "b"), it.projects) }
        val claude = tmp.newFolder("claude")
        // The name is taken, so the project and its chat both move to the new one.
        val r = Backup.restore(zip.inputStream(), root, { File(claude, it) }); assertEquals(mapOf("a" to "a-2", "b" to "b-2"), r.names); assertEquals(1, r.chats); assertEquals("{}", r.settings)
        val back = File(claude, "a-2/11-22.jsonl"); assertTrue(Transcript.belongs(back.readLines().asSequence(), "/root/projects/a-2")); assertFalse(Transcript.belongs(back.readLines().asSequence(), "/root/projects/a"))
        assertTrue(root.list()!!.none { it.startsWith(".") })
        // A chat that is already here is never replaced.
        val same = tmp.newFolder("same"); File(claude, "a").mkdirs(); File(claude, "a/11-22.jsonl").writeText("newer"); assertEquals(0, Backup.restore(zip.inputStream(), same, { File(claude, it) }).chats); assertEquals("newer", File(claude, "a/11-22.jsonl").readText())
        // Cut short, or holding something else, it is refused.
        assertFailsWith<IOException> { Backup.check(zip.copyOf(zip.size / 2).inputStream()) }
        for (n in listOf(".pp-suite/chats/a/x.sh", ".pp-suite/chats/../x.jsonl", ".pp-suite/x", ".pp-suite/chats/a/../../x.jsonl")) assertFailsWith<IOException>(n) { Backup.restore(zip("a/f" to "x", n to "x", list(1)), other) }
        assertEquals(0, other.list()!!.size)
    }

    @Test fun `a backup without chats still opens in older versions`() {
        File(root, "a").mkdirs(); val o = ByteArrayOutputStream(); Backup.write(root, listOf("a"), o)
        val z = java.util.zip.ZipInputStream(o.toByteArray().inputStream()); var text = ""; while (true) { val e = z.nextEntry ?: break; if (e.name == "pp-suite-backup.json") text = z.readBytes().decodeToString() }
        assertTrue("\"version\":1" in text, text)
    }

    @Test fun `reads what ripgrep prints`() {
        fun line(text: String, s: Int, e: Int) = """{"type":"match","data":{"path":{"text":"./a.txt"},"lines":{"text":"$text\n"},"line_number":7,"absolute_offset":0,"submatches":[{"match":{"text":"hello"},"start":$s,"end":$e}]}}"""
        fun marked(h: Hit) = h.marks.map { h.text.substring(it) }
        Search.parse(line("héllo wörld hello", 14, 19))!!.let { assertEquals("a.txt", it.path); assertEquals(7, it.line); assertEquals("héllo wörld hello", it.text); assertEquals(listOf("hello"), marked(it)) }
        Search.parse(line("\\tdeep hello", 6, 11))!!.let { assertEquals("deep hello", it.text); assertEquals(listOf("hello"), marked(it)) }
        Search.parse(line("x".repeat(300) + "hello" + "y".repeat(300), 300, 305))!!.let { assertTrue(it.text.length < 210 && it.text.startsWith("…") && it.text.endsWith("…")); assertEquals(listOf("hello"), marked(it)) }
        assertNull(Search.parse("""{"type":"begin","data":{"path":{"text":"./a.txt"}}}""")); assertNull(Search.parse("rg: error")); assertNull(Search.parse("""{"type":"match","data":{"path":{"bytes":"/w=="}}}"""))
        assertEquals(listOf("-e", "-rf", "--", "."), Search.command("-rf").takeLast(4))
    }
}

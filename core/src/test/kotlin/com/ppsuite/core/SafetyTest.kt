package com.ppsuite.core

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

class SafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `saving replaces the whole file or nothing`() {
        val f = tmp.newFile("run.sh"); f.writeText("old"); Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rwxr-x---"))
        SafeFile.write(f, "new ü"); assertEquals("new ü", f.readText()); assertEquals("rwxr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        // Through a link, as proot leaves for hard links, the file behind it changes and the link stays.
        val link = File(tmp.root, "link"); Files.createSymbolicLink(link.toPath(), f.toPath()); SafeFile.write(link, "via"); assertTrue(Files.isSymbolicLink(link.toPath())); assertEquals("via", f.readText())
        SafeFile.write(File(tmp.root, "made"), "x"); assertEquals("x", File(tmp.root, "made").readText())
        assertFailsWith<java.io.IOException> { SafeFile.write(File(tmp.root, "no/such/dir"), "x") }
        assertEquals(setOf("run.sh", "link", "made"), tmp.root.list()!!.toSet())
    }

    @Test fun `unsaved typing survives the app being closed`() {
        val dir = File(tmp.root, "drafts"); val d = Drafts(dir); assertEquals(emptyList(), d.all())
        d.keep(Draft("src/a b.kt", "1\r\n", "1\n2 \"ü\"\n")); d.keep(Draft("src/x/y", "", "y")); d.keep(Draft("srcs", "", "z"))
        assertEquals(Draft("src/a b.kt", "1\r\n", "1\n2 \"ü\"\n"), Drafts(dir).all().first { it.path == "src/a b.kt" })
        d.keep(Draft("src/a b.kt", "1\r\n", "3")); assertEquals("3", Drafts(dir).all().single { it.path == "src/a b.kt" }.text)
        File(dir, "broken.json").writeText("{"); assertEquals(3, d.all().size)
        d.dropUnder("src"); assertEquals(listOf("srcs"), d.all().map { it.path }); d.drop("srcs"); assertEquals(emptyList(), d.all())
    }

    @Test fun `projects whose names look alike keep their own chats`() {
        assertEquals(Transcript.folderName("/root/projects/my.app"), Transcript.folderName("/root/projects/my-app"))
        fun chat(cwd: String) = sequenceOf("""{"type":"summary"}""", """{"type":"user","cwd":"$cwd","message":{"content":"x"}}""")
        assertTrue(Transcript.belongs(chat("/root/projects/my.app"), "/root/projects/my.app")); assertFalse(Transcript.belongs(chat("/root/projects/my-app"), "/root/projects/my.app"))
        assertTrue(Transcript.belongs(chat("/root/projects/my.app/src"), "/root/projects/my.app")); assertFalse(Transcript.belongs(chat("/root/projects/my.apps"), "/root/projects/my.app"))
        assertTrue(Transcript.belongs(sequenceOf("""{"type":"user"}""", "junk"), "/root/projects/a")); assertFalse(Transcript.belongs(sequenceOf("junk"), "/root/projects/a", unsure = false))
    }

    @Test fun `repairing Linux keeps the home folder, even when it's cut off at any point`() {
        class Cut : RuntimeException()
        // Stops before the n-th thing the swap does to the disk, as a flat battery would, then starts again.
        for (n in 0..6) {
            val base = tmp.newFolder("base$n"); File(base, "alpine/root/.claude").mkdirs(); File(base, "alpine/root/.claude/chat").writeText("mine"); File(base, "alpine/broken").writeText("x")
            File(base, "alpine.partial/root").mkdirs(); File(base, "alpine.partial/root/fresh").writeText(""); File(base, "alpine.partial/bin").writeText("new")
            var left = n
            fun rm(f: File) { if (left-- == 0) throw Cut(); f.deleteRecursively() }
            try { RootfsSwap(base, ::rm).start() } catch (e: Cut) { RootfsSwap(base) { it.deleteRecursively() }.finish() }
            assertEquals("mine", File(base, "alpine/root/.claude/chat").readText(), "$n"); assertEquals("new", File(base, "alpine/bin").readText()); assertFalse(File(base, "alpine/broken").exists() || File(base, "alpine/root/fresh").exists()); assertEquals(listOf("alpine"), base.list()!!.toList())
        }
        // Every place it can stop, made by hand: marked; old one moved aside; home moved; new one in place.
        fun state(name: String, make: File.() -> Unit) { val b = tmp.newFolder(name); File(b, "alpine.swap").writeText(""); b.make(); RootfsSwap(b) { it.deleteRecursively() }.finish(); assertEquals("mine", File(b, "alpine/root/x").readText(), name); assertEquals("new", File(b, "alpine/bin").readText()); assertEquals(listOf("alpine"), b.list()!!.toList()) }
        fun File.put(path: String, text: String) = File(this, path).run { parentFile.mkdirs(); writeText(text) }
        state("s1") { put("alpine/root/x", "mine"); put("alpine.partial/bin", "new"); put("alpine.partial/root/y", "") }
        state("s2") { put("alpine.old/root/x", "mine"); put("alpine.partial/bin", "new"); put("alpine.partial/root/y", "") }
        state("s3") { put("alpine.old/etc", ""); put("alpine.partial/bin", "new"); put("alpine.partial/root/x", "mine") }
        state("s4") { put("alpine.old/etc", ""); put("alpine/bin", "new"); put("alpine/root/x", "mine") }
        // A first set-up has no old one, and nothing happens without a mark.
        val first = tmp.newFolder("first"); first.put("alpine.partial/bin", "new"); RootfsSwap(first) { it.deleteRecursively() }.apply { finish(); assertFalse(now.exists()); start(); assertTrue(now.exists()) }
    }
}

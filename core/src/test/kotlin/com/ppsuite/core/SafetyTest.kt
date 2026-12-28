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
        assertTrue(Transcript.belongs(sequenceOf("""{"type":"user"}""", "junk"), "/root/projects/a"))
    }
}

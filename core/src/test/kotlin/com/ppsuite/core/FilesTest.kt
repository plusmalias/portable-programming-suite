package com.ppsuite.core

import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.*
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.test.*

class FilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun kinds(d: List<DiffLine>) = d.map { (when (it.kind) { LineKind.SAME -> " "; LineKind.ADDED -> "+"; LineKind.REMOVED -> "-"; LineKind.GAP -> "~" }) + it.text }

    @Test fun diffs() {
        assertEquals(listOf(" a", "-b", "+x", " c"), kinds(DiffModel.diff("a\nb\nc\n", "a\nx\nc\n")))
        assertEquals(listOf("+a"), kinds(DiffModel.diff("", "a\n")))
        assertEquals(listOf("-a"), kinds(DiffModel.diff("a\n", "")))
        assertEquals(emptyList(), DiffModel.diff("", ""))
        val long = (1..50).joinToString("\n")
        assertEquals(listOf("~46 unchanged lines", " 47", " 48", " 49", "-50", "+z"), kinds(DiffModel.diff(long, long.removeSuffix("50") + "z")))
    }

    @Test fun `huge diff stays correct and quick`() {
        val a = (1..5000).joinToString("\n") { "a$it" }; val b = (1..5000).joinToString("\n") { "b$it" }
        val d = DiffModel.diff(a, b)
        assertEquals(5000, d.count { it.kind == LineKind.ADDED }); assertEquals(5000, d.count { it.kind == LineKind.REMOVED })
    }

    @Test fun `diff for tools`() {
        val w = buildJsonObject { put("content", "new\n") }
        assertEquals(listOf("-old", "+new"), kinds(DiffModel.forTool("Write", w, "old\n")!!))
        assertNull(DiffModel.forTool("Bash", w, null))
    }

    private fun entry(name: String, type: Char, body: String = "", link: String = "", mode: String = "0000644"): ByteArray {
        val h = ByteArray(512)
        fun put(at: Int, s: String) = s.toByteArray().copyInto(h, at)
        put(0, name); put(100, mode); put(124, body.length.toString(8).padStart(11, '0')); h[156] = type.code.toByte(); put(157, link)
        return h + body.toByteArray() + ByteArray((512 - body.length % 512) % 512)
    }
    private fun gz(vararg e: ByteArray, end: Boolean = true): InputStream {
        val o = ByteArrayOutputStream()
        GZIPOutputStream(o).use { g -> e.forEach(g::write); if (end) g.write(ByteArray(1024)) }
        return o.toByteArray().inputStream()
    }

    @Test fun `unpacks files, links and modes`() {
        val root = tmp.root.toPath().resolve("r")
        Rootfs.unpack(gz(entry("./bin/", '5', mode = "0000755"), entry("./bin/busybox", '0', "BB", mode = "0000755"),
            entry("./bin/sh", '2', link = "/bin/busybox"), entry("./bin/hard", '1', link = "./bin/busybox")), root)
        assertEquals("BB", Files.readString(root.resolve("bin/busybox"))); assertTrue(Files.isExecutable(root.resolve("bin/busybox")))
        assertEquals("/bin/busybox", Files.readSymbolicLink(root.resolve("bin/sh")).toString())
        assertEquals("BB", Files.readString(root.resolve("bin/hard")))
    }

    @Test fun `refuses to escape or to accept a cut archive`() {
        val root = tmp.root.toPath().resolve("r")
        assertFailsWith<IOException> { Rootfs.unpack(gz(entry("../evil", '0', "x")), root) }
        assertFailsWith<IOException> { Rootfs.unpack(gz(entry("l", '2', link = "/tmp"), entry("l/evil", '0', "x")), root) }
        assertFailsWith<IOException> { Rootfs.unpack(gz(entry("a", '0', "x"), end = false), root) }
    }

    @Test fun `unpacks what the Play version's packing script makes`() {
        val d = tmp.newFolder("image"); val long = "usr/lib/" + "deep-folder-name/".repeat(12) + "a very long file name ü " + "x".repeat(110)
        File(d, long).apply { parentFile.mkdirs(); writeText("long") }; File(d, "bin").mkdirs(); File(d, "bin/tool").apply { writeText("#!"); setExecutable(true) }
        Files.createLink(File(d, "bin/same").toPath(), File(d, "bin/tool").toPath()); Files.createSymbolicLink(File(d, "bin/link").toPath(), java.nio.file.Paths.get("/bin/tool")); File(d, "empty").mkdir()
        val out = tmp.root.resolve("image.bin"); assertEquals(0, ProcessBuilder("tar", "--format=pax", "-C", d.path, "-czf", out.path, ".").inheritIO().start().waitFor())
        val root = tmp.root.toPath().resolve("unpacked"); out.inputStream().use { Rootfs.unpack(it, root) }
        assertEquals("long", Files.readString(root.resolve(long))); assertTrue(Files.isExecutable(root.resolve("bin/tool")) && Files.isExecutable(root.resolve("bin/same"))); assertEquals("/bin/tool", Files.readSymbolicLink(root.resolve("bin/link")).toString()); assertTrue(Files.isDirectory(root.resolve("empty")))
    }

    @Test fun `unpacks the real Alpine image`() {
        val image = File("../app/src/full/assets/alpine-rootfs.bin")
        org.junit.Assume.assumeTrue(image.exists())
        val root = tmp.root.toPath().resolve("alpine")
        image.inputStream().use { Rootfs.unpack(it, root) }
        assertTrue(Files.isExecutable(root.resolve("bin/busybox"))); assertTrue(Files.isSymbolicLink(root.resolve("bin/sh")))
        assertTrue(Files.readString(root.resolve("etc/alpine-release")).startsWith("3.25"))
    }

    @Test fun `proot command`() {
        val c = Proot("/lib/libproot.so", "/lib/l.so", "/r", "/p", "/t").command(listOf("claude", "--version"), "/root/projects/x")
        assertEquals("/lib/libproot.so", c.first()); assertEquals(listOf("claude", "--version"), c.takeLast(2))
        assertEquals("/root/projects/x", c[c.indexOf("-w") + 1]); assertTrue("/p:/root/projects" in c)
    }
}

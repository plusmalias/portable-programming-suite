package com.ppsuite.core

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermission.*
import java.util.zip.GZIPInputStream

/** Unpacks the Alpine .tar.gz. Android has no tar library, and the format is small. */
object Rootfs {
    fun unpack(gz: InputStream, root: Path) {
        Files.createDirectories(root)
        val input = GZIPInputStream(gz, 1 shl 16)
        val header = ByteArray(512)
        var paxPath: String? = null; var paxLink: String? = null
        while (true) {
            readFully(input, header)
            if (header.all { it == 0.toByte() }) return
            val size = octal(header, 124, 12)
            val type = header[156].toInt().toChar()
            if (type == 'x' || type == 'g') {
                val body = ByteArray(size.toInt()).also { readFully(input, it) }
                skip(input, pad(size))
                if (type == 'x') pax(body).let { paxPath = it["path"]; paxLink = it["linkpath"] }
                continue
            }
            val prefix = text(header, 345, 155)
            val name = paxPath ?: text(header, 0, 100).let { if (prefix.isEmpty()) it else "$prefix/$it" }
            val link = paxLink ?: text(header, 157, 100)
            paxPath = null; paxLink = null
            val mode = octal(header, 100, 8).toInt()
            val target = inside(root, name)
            when (type) {
                '5' -> { Files.createDirectories(target); chmod(target, mode or 0b111_000_000) }
                '0', '\u0000' -> {
                    prepare(root, target)
                    Files.newOutputStream(target).use { copy(input, it, size) }
                    chmod(target, mode or 0b110_000_000)
                }
                '2' -> { prepare(root, target); Files.createSymbolicLink(target, target.fileSystem.getPath(link)) }
                // App storage may refuse hard links, so copy.
                '1' -> { prepare(root, target); Files.copy(inside(root, link), target, REPLACE_EXISTING) }
                else -> skip(input, size) // devices and fifos: /dev is bound from Android
            }
            skip(input, pad(size))
        }
    }

    private fun prepare(root: Path, target: Path) {
        // Refuse to write through a symlink that an earlier entry planted.
        var p = target.parent
        while (p != null && p != root) {
            if (Files.isSymbolicLink(p)) throw IOException("Archive entry goes through a link: $target")
            p = p.parent
        }
        Files.createDirectories(target.parent)
        if (Files.exists(target, NOFOLLOW_LINKS)) Files.delete(target)
    }

    private fun inside(root: Path, name: String): Path {
        val p = root.resolve(name.trimStart('/')).normalize()
        if (!p.startsWith(root.normalize())) throw IOException("Archive entry outside the target: $name")
        return p
    }

    private fun chmod(p: Path, mode: Int) {
        val all = arrayOf(OTHERS_EXECUTE, OTHERS_WRITE, OTHERS_READ, GROUP_EXECUTE, GROUP_WRITE, GROUP_READ, OWNER_EXECUTE, OWNER_WRITE, OWNER_READ)
        Files.setPosixFilePermissions(p, all.filterIndexedTo(HashSet<PosixFilePermission>()) { i, _ -> mode shr i and 1 == 1 })
    }

    private fun pax(b: ByteArray): Map<String, String> {
        val out = HashMap<String, String>(); var i = 0
        while (i < b.size) {
            val space = (i until b.size).firstOrNull { b[it] == ' '.code.toByte() } ?: break
            val len = String(b, i, space - i).toInt()
            val (k, v) = String(b, space + 1, i + len - space - 2).split("=", limit = 2)
            out[k] = v; i += len
        }
        return out
    }

    private fun text(b: ByteArray, at: Int, len: Int): String {
        var n = 0
        while (n < len && b[at + n] != 0.toByte()) n++
        return String(b, at, n)
    }
    private fun octal(b: ByteArray, at: Int, len: Int) = text(b, at, len).trim().ifEmpty { "0" }.toLong(8)
    private fun pad(size: Long) = (512 - size % 512) % 512

    private fun readFully(i: InputStream, b: ByteArray) {
        var n = 0
        while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) throw EOFException("Archive is cut short"); n += r }
    }
    private fun copy(i: InputStream, o: java.io.OutputStream, size: Long) {
        val buf = ByteArray(1 shl 16); var left = size
        while (left > 0) {
            val r = i.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (r < 0) throw EOFException("Archive is cut short")
            o.write(buf, 0, r); left -= r
        }
    }
    private fun skip(i: InputStream, size: Long) = copy(i, object : java.io.OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }, size)
}

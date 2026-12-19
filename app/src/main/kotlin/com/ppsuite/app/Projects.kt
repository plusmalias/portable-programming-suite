package com.ppsuite.app

import com.ppsuite.app.linux.Linux
import com.ppsuite.core.*
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What would be lost if this project were deleted now. */
data class ProjectInfo(val name: String, val git: Boolean = false, val changes: Int = 0, val hasRemote: Boolean = false, val unpushed: Int = 0) {
    val summary: String get() = when {
        !git -> "Not tracked by Git"
        else -> listOfNotNull(
            if (changes > 0) "$changes uncommitted" else null,
            if (!hasRemote) "only on this phone" else if (unpushed > 0) "$unpushed not pushed" else null,
        ).joinToString(" · ").ifEmpty { "Saved and pushed" }
    }
}

/** Blocking calls: use them off the main thread. */
class Projects(private val linux: Linux) {
    fun names(): List<String> = linux.projects.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty()
        .sortedByDescending { it.lastModified() }.map { it.name }

    fun info(): Map<String, ProjectInfo> {
        val script = """for d in */; do d="${'$'}{d%/}"; [ -e "${'$'}d/.git" ] || continue
            printf '%s\t%s\t%s\t%s\n' "${'$'}(git -C "${'$'}d" status --porcelain -uall 2>/dev/null | wc -l)" "${'$'}(git -C "${'$'}d" remote 2>/dev/null | wc -l)" "${'$'}(git -C "${'$'}d" log --branches --not --remotes --oneline 2>/dev/null | wc -l)" "${'$'}d"; done"""
        return linux.capture(listOf("/bin/sh", "-c", script), Proot.GUEST_PROJECTS).text.lines().mapNotNull { l ->
            val p = l.split("\t", limit = 4)
            if (p.size < 4) null else ProjectInfo(p[3], true, p[0].trim().toInt(), p[1].trim().toInt() > 0, p[2].trim().toInt())
        }.associateBy { it.name }
    }

    fun create(name: String) {
        Names.problem(name, names())?.let { throw IOException(it) }
        if (!File(linux.projects, name).mkdirs()) throw IOException("Could not create the folder")
        startGit(name)
    }

    /** Git won't commit without these. Null if not set. */
    fun gitUser(): Pair<String, String>? {
        fun get(k: String) = linux.capture(listOf("git", "config", "--global", k)).text.trim().ifEmpty { null }
        return (get("user.name") ?: return null) to (get("user.email") ?: return null)
    }

    fun setGitUser(name: String, email: String) = listOf("user.name" to name.trim(), "user.email" to email.trim()).forEach { (k, v) ->
        val o = linux.capture(listOf("git", "config", "--global", k, v))
        if (o.code != 0) throw IOException(o.error.ifEmpty { "Could not save" })
    }

    fun startGit(name: String) {
        val o = linux.capture(listOf("git", "init", "-q", "-b", "main"), guest(name))
        if (o.code != 0) throw IOException(o.error.ifEmpty { "git init failed" })
    }

    fun clone(url: String): String {
        val name = Names.fromUrl(url) ?: throw IOException("That doesn't look like a repository link")
        Names.problem(name, names())?.let { throw IOException(it) }
        val o = linux.capture(listOf("git", "clone", "--", url.trim(), name), Proot.GUEST_PROJECTS)
        if (o.code != 0) throw IOException(o.error.lines().lastOrNull { it.isNotBlank() } ?: "git clone failed")
        return name
    }

    fun delete(name: String) {
        require(Names.problem(name, emptyList()) == null)
        linux.deleteTree(File(linux.projects, name))
        if (File(linux.projects, name).exists()) throw IOException("Some files could not be deleted")
    }

    fun export(name: String, out: OutputStream) = ZipOutputStream(out.buffered()).use { zip ->
        val root = File(linux.projects, name)
        // Links are left out: they may point outside the project.
        root.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }.forEach { f ->
            zip.putNextEntry(ZipEntry(name + "/" + f.relativeTo(root).path))
            f.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    /** Null if the project isn't tracked by Git. */
    fun changes(name: String): List<Change>? {
        val o = linux.capture(listOf("git", "status", "--porcelain", "-z", "-uall"), guest(name))
        if (o.code != 0) { if (o.error.contains("not a git repository")) return null; throw IOException(o.error) }
        return Git.status(o.text)
    }

    fun diff(name: String, c: Change): List<DiffLine> {
        if (c.kind != Change.Kind.NEW) {
            val o = linux.capture(listOf("git", "diff", "--no-color", "--no-ext-diff", "HEAD", "--", c.path), guest(name))
            if (o.code == 0) return Git.diff(o.text)
        }
        val f = File(linux.projects, "$name/${c.path}")
        return DiffModel.diff("", readText(f) ?: return listOf(DiffLine(LineKind.GAP, "Not a text file, or too large to show")))
    }

    companion object {
        private const val MAX_TEXT = 512 * 1024
        fun guest(name: String) = "${Proot.GUEST_PROJECTS}/$name"

        /** Null when the file isn't text or is too large to edit here. */
        fun readText(f: File): String? {
            if (!f.isFile || f.length() > MAX_TEXT) return null
            val bytes = f.readBytes()
            if (bytes.any { it == 0.toByte() }) return null
            return runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrNull()
        }
    }
}

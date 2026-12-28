package com.ppsuite.core

import kotlinx.serialization.json.*
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Projects as an ordinary zip any computer can open. The last entry lists what a zip can't hold (links, and which files
 * are programs) and how many files there should be, so a backup that was cut short is never taken for a whole one.
 */
object Backup {
    private const val LIST = "pp-suite-backup.json"
    /** 2 added chats and settings. A backup without either is still written as 1, so older versions can read it. */
    private const val VERSION = 2
    /** No project's name can start with a dot, so this can't be one. */
    private const val EXTRA = ".pp-suite"
    data class Summary(val projects: List<String>, val files: Int, val chats: Int = 0)

    /** What a project needs besides its folder. [chats] are Claude Code's saved conversations, by project. */
    data class Extras(val chats: Map<String, List<File>> = emptyMap(), val settings: String? = null)
    /** [names] says what each project in the backup is called now. */
    class Restored(val names: Map<String, String>, val chats: Int, val settings: String?)

    /**
     * proot can't make hard links on Android. It leaves a link to a file called ".l2s.something" instead, and Git makes
     * every commit that way. Such a link is written as the file it stands for.
     */
    private fun standIn(name: String) = name.startsWith(".l2s.") || name.startsWith(".proot.l2s.")

    fun write(root: File, names: List<String>, out: OutputStream, extras: Extras = Extras(), onFile: (Int) -> Unit = {}): Summary {
        var files = 0; var chats = 0; val programs = ArrayList<String>(); val links = LinkedHashMap<String, String>()
        ZipOutputStream(out.buffered()).use { zip ->
            fun add(real: Path, name: String) {
                // Opening it first means a file deleted meanwhile leaves no empty entry behind.
                val input = try { Files.newInputStream(real) } catch (e: NoSuchFileException) { return }
                input.use {
                    zip.putNextEntry(ZipEntry(name).apply { time = Files.getLastModifiedTime(real).toMillis() })
                    it.copyTo(zip); zip.closeEntry()
                }
                if (PosixFilePermission.OWNER_EXECUTE in Files.getPosixFilePermissions(real)) programs += name
                onFile(++files)
            }
            fun folder(dir: Path, name: String) {
                // Empty folders matter: Git doesn't recognise a repository without its "refs" folder.
                zip.putNextEntry(ZipEntry("$name/")); zip.closeEntry()
                for (p in Files.newDirectoryStream(dir).use { it.toList() }.sorted()) {
                    val n = p.fileName.toString(); val full = "$name/$n"
                    when {
                        standIn(n) -> {}
                        Files.isSymbolicLink(p) -> {
                            val target = Files.readSymbolicLink(p)
                            if (standIn(target.fileName?.toString().orEmpty())) add(p.toRealPath(), full) else links[full] = target.toString()
                        }
                        Files.isDirectory(p) -> folder(p, full)
                        Files.isRegularFile(p) -> add(p, full)
                    }
                }
            }
            for (n in names) folder(root.toPath().resolve(n), n)
            // Chats are read whole first: one may still be growing.
            for ((project, list) in extras.chats) if (project in names) for (f in list) {
                val text = runCatching { f.readBytes() }.getOrNull() ?: continue
                zip.putNextEntry(ZipEntry("$EXTRA/chats/$project/${f.name}").apply { time = f.lastModified() }); zip.write(text); zip.closeEntry(); chats++
            }
            extras.settings?.let { zip.putNextEntry(ZipEntry("$EXTRA/settings.json")); zip.write(it.toByteArray()); zip.closeEntry() }
            zip.putNextEntry(ZipEntry(LIST))
            zip.write(buildJsonObject {
                put("version", if (chats > 0 || extras.settings != null) VERSION else 1); put("files", files); put("chats", chats)
                putJsonArray("projects") { names.forEach(::add) }
                putJsonArray("programs") { programs.forEach(::add) }
                putJsonObject("links") { links.forEach { (k, v) -> put(k, v) } }
            }.toString().toByteArray())
            zip.closeEntry()
        }
        return Summary(names, files, chats)
    }

    /** Reads a whole backup without keeping anything. Throws if it's damaged or incomplete. */
    fun check(input: InputStream): Summary = read(input, {}, { _, i -> i.copyTo(Nowhere) }, { _, i -> i.copyTo(Nowhere) }).first

    /**
     * Adds the projects of a backup to [root]. A project whose name is taken gets a new one, so nothing is ever replaced.
     * Either every project appears or none does. Returns the names they got. [chatFolder] is where Claude Code looks for the chats of a project, by its new name.
     */
    fun restore(input: InputStream, root: File, chatFolder: ((String) -> File)? = null, onFile: (Int) -> Unit = {}): Restored {
        val tmp = Files.createTempDirectory(root.toPath().createDirs(), ".restore").toRealPath()
        // Beside the projects, never inside one, so a chat can't pass for a project file.
        val side = Files.createTempDirectory(root.toPath(), ".restore-chats").toRealPath()
        val moved = LinkedHashMap<String, File>()
        try {
            var count = 0
            val (summary, list) = read(input, { Files.createDirectories(tmp.resolve(it)) }, { name, i ->
                val f = tmp.resolve(name); Files.createDirectories(f.parent)
                // Fails if the file is already there, so one entry can't overwrite another.
                Files.copy(i, f); onFile(++count)
            }) { name, i -> val f = side.resolve(name); Files.createDirectories(f.parent); Files.copy(i, f) }
            for (p in (list["programs"] as? JsonArray).orEmpty()) {
                val f = tmp.resolve(safe(p.jsonPrimitive.content))
                if (Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) Files.setPosixFilePermissions(f, Files.getPosixFilePermissions(f) + PosixFilePermission.OWNER_EXECUTE)
            }
            // Links come last, so nothing can be written through one.
            for ((name, target) in list.obj("links").orEmpty()) {
                val f = tmp.resolve(safe(name))
                if (!Files.isDirectory(f.parent) || f.parent.toRealPath() != f.parent) throw IOException("The backup is damaged: $name")
                Files.createSymbolicLink(f, java.nio.file.Paths.get(target.jsonPrimitive.content))
            }
            for (n in summary.projects) {
                val to = File(root, freeName(n, root.list().orEmpty().toList()))
                Files.move(tmp.resolve(n), to.toPath(), StandardCopyOption.ATOMIC_MOVE); moved[n] = to
            }
            // The projects are in place. A chat that can't be brought back is no reason to take them away again.
            var chats = 0
            if (chatFolder != null) for ((old, to) in moved) {
                val from = side.resolve("chats/$old").toFile().listFiles().orEmpty().filter { CHAT.matches(it.name) }
                for (f in from) runCatching {
                    val dir = chatFolder(to.name).apply { mkdirs() }; val target = File(dir, f.name)
                    // The same chat is already on this phone, perhaps with more in it.
                    if (!target.exists()) { target.writeText(rehome(f.readText(), old, to.name)); chats++ }
                }
            }
            return Restored(moved.mapValues { it.value.name }, chats, side.resolve("settings.json").toFile().takeIf { it.isFile }?.readText())
        } catch (e: Throwable) {
            moved.values.forEach { delete(it.toPath()) }
            throw e
        } finally { delete(tmp); delete(side) }
    }

    /** A chat says which folder it ran in. A project that got a new name needs its chats to say so too. */
    private fun rehome(chat: String, old: String, new: String) = if (old == new) chat else
        chat.replace("\"cwd\":\"${Proot.GUEST_PROJECTS}/$old\"", "\"cwd\":\"${Proot.GUEST_PROJECTS}/$new\"").replace("\"cwd\":\"${Proot.GUEST_PROJECTS}/$old/", "\"cwd\":\"${Proot.GUEST_PROJECTS}/$new/")

    fun freeName(name: String, taken: Collection<String>): String =
        (sequenceOf(name) + generateSequence(2) { it + 1 }.map { "$name-$it" }).first { n -> taken.none { it.equals(n, ignoreCase = true) } }

    private fun Path.createDirs(): Path = Files.createDirectories(this)

    private fun read(input: InputStream, onFolder: (String) -> Unit, onFile: (String, InputStream) -> Unit, onExtra: (String, InputStream) -> Unit): Pair<Summary, JsonObject> {
        val bad = "This isn't a PP Suite backup, or it was cut short"
        var files = 0; var chats = 0; val tops = LinkedHashSet<String>(); var list: JsonObject? = null
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (list != null) throw IOException(bad)
                    if (e.name == LIST) { list = Protocol.json.parseToJsonElement(zip.readBytes().decodeToString()) as JsonObject; continue }
                    if (e.name.startsWith("$EXTRA/")) {
                        val name = e.name.removePrefix("$EXTRA/")
                        // Only the two things this app writes there. Anything else isn't ours.
                        val parts = name.split('/')
                        if (parts.size == 3 && parts[0] == "chats" && CHAT.matches(parts[2])) { safe(parts[1]); chats++ } else if (name != "settings.json") throw IOException(bad)
                        onExtra(name, Open(zip)); continue
                    }
                    val name = safe(e.name.removeSuffix("/"))
                    tops += name.substringBefore('/')
                    if (e.isDirectory) onFolder(name) else { if ('/' !in name) throw IOException(bad); onFile(name, Open(zip)); files++ }
                }
            }
        } catch (e: java.util.zip.ZipException) { throw IOException("The backup is damaged", e) } catch (e: java.io.EOFException) { throw IOException(bad, e) }
          catch (e: kotlinx.serialization.SerializationException) { throw IOException(bad, e) }
        val l = list ?: throw IOException(bad)
        if ((l.int("version") ?: 0) > VERSION) throw IOException("This backup was made by a newer version of PP Suite")
        val projects = (l["projects"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
        if (l.int("files") != files || projects.toSet() != tops) throw IOException(bad)
        if ((l.int("chats") ?: 0) != chats) throw IOException(bad)
        return Summary(projects, files, chats) to l
    }
    private fun JsonObject.int(key: String) = this[key]?.jsonPrimitive?.intOrNull

    private val CHAT = Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.jsonl")

    /** Refuses a name that would land outside its own project. */
    private fun safe(name: String): String {
        val parts = name.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." } || '\u0000' in name || parts[0].startsWith(".")) throw IOException("The backup has an unsafe file name: $name")
        return name
    }

    private fun delete(p: Path) {
        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) Files.newDirectoryStream(p).use { it.toList() }.forEach(::delete)
        Files.deleteIfExists(p)
    }

    /** The zip stays open when one of its files has been read. */
    private class Open(i: InputStream) : FilterInputStream(i) { override fun close() {} }
    private object Nowhere : OutputStream() { override fun write(b: Int) {}; override fun write(b: ByteArray, off: Int, len: Int) {} }
}

package com.ppsuite.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest

/** Typing that isn't in the project's file yet. [saved] is what the file held when the typing began. */
data class Draft(val path: String, val saved: String, val text: String)

/** Keeps unsaved typing on disk, one small file per open file, so Android closing the app never loses it. */
class Drafts(private val dir: File) {
    @Synchronized fun keep(d: Draft) {
        dir.mkdirs()
        SafeFile.write(file(d.path), buildJsonObject { put("path", d.path); put("saved", d.saved); put("text", d.text) }.toString())
    }
    @Synchronized fun drop(path: String) { file(path).delete() }
    /** Forgets everything at or under [path]. */
    @Synchronized fun dropUnder(path: String) = all().filter { it.path == path || it.path.startsWith("$path/") }.forEach { drop(it.path) }
    @Synchronized fun all(): List<Draft> = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.lastModified() }.mapNotNull { f ->
        runCatching {
            val o = Protocol.json.parseToJsonElement(f.readText()) as JsonObject
            Draft(o.str("path")!!, o.str("saved")!!, o.str("text")!!)
        }.getOrNull()
    }
    // The name is only a label; the real path is inside. Any path makes a valid file name this way.
    private fun file(path: String) = File(dir, MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }.take(32) + ".json")
}

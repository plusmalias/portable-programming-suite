package com.ppsuite.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One line that matches. [marks] are the matching parts of [text]. */
data class Hit(val path: String, val line: Int, val text: String, val marks: List<IntRange>)

object Search {
    const val LIMIT = 500
    private const val BEFORE = 40
    private const val WIDTH = 200

    /** Finds exactly what was typed. Capitals only matter if some were typed. Skips what .gitignore lists. */
    fun command(query: String) = listOf("rg", "--json", "--smart-case", "--fixed-strings", "--hidden", "--glob", "!.git", "--glob", "!.l2s.*",
        "--max-filesize", "1M", "--sort", "path", "-e", query, "--", ".")

    /** Reads one line of `rg --json`. Null for anything that isn't a match in a text file. */
    fun parse(line: String): Hit? {
        val o = runCatching { Protocol.json.parseToJsonElement(line) as JsonObject }.getOrNull() ?: return null
        if (o.str("type") != "match") return null
        val d = o.obj("data") ?: return null
        val path = d.obj("path")?.str("text") ?: return null
        val full = d.obj("lines")?.str("text")?.trimEnd('\n', '\r') ?: return null
        val number = d["line_number"]?.jsonPrimitive?.content?.toIntOrNull() ?: return null
        // ripgrep counts bytes, Kotlin counts characters.
        val bytes = full.toByteArray()
        fun at(byte: Int) = String(bytes, 0, byte.coerceIn(0, bytes.size)).length
        val marks = (d["submatches"] as? JsonArray).orEmpty().mapNotNull { m ->
            val s = (m as? JsonObject)?.get("start")?.jsonPrimitive?.content?.toIntOrNull(); val e = (m as? JsonObject)?.get("end")?.jsonPrimitive?.content?.toIntOrNull()
            if (s == null || e == null || e <= s) null else at(s) until at(e)
        }
        // Show the part of a long line around the first match.
        val indent = full.length - full.trimStart().length
        val first = marks.firstOrNull()?.first ?: 0
        val cut = if (first - indent > BEFORE * 2) first - BEFORE else minOf(indent, first)
        val lead = if (cut > indent) "…" else ""
        val text = lead + full.drop(cut).take(WIDTH) + if (full.length - cut > WIDTH) "…" else ""
        val end = lead.length + minOf(WIDTH, full.length - cut)
        val shown = marks.map { (it.first - cut + lead.length)..(it.last - cut + lead.length) }.filter { it.first >= 0 && it.first < end }.map { it.first..minOf(it.last, end - 1) }
        return Hit(path.removePrefix("./"), number, text, shown)
    }
}

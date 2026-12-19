package com.ppsuite.core

import kotlinx.serialization.json.JsonObject

enum class LineKind { SAME, ADDED, REMOVED, GAP }
data class DiffLine(val kind: LineKind, val text: String)

object DiffModel {
    private const val MAX_CELLS = 4_000_000L

    /** The change a Write or Edit call would make, or null for other tools. [oldFile] is the file now, if it exists. */
    fun forTool(name: String, input: JsonObject, oldFile: String?): List<DiffLine>? = when (name) {
        "Write" -> input.str("content")?.let { diff(oldFile.orEmpty(), it) }
        "Edit" -> input.str("new_string")?.let { diff(input.str("old_string").orEmpty(), it) }
        else -> null
    }

    fun diff(old: String, new: String, context: Int = 3): List<DiffLine> {
        val a = lines(old); val b = lines(new)
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) start++
        var end = 0
        while (end < a.size - start && end < b.size - start && a[a.size - 1 - end] == b[b.size - 1 - end]) end++
        val out = ArrayList<DiffLine>()
        for (i in 0 until start) out += DiffLine(LineKind.SAME, a[i])
        middle(a.subList(start, a.size - end), b.subList(start, b.size - end), out)
        for (i in a.size - end until a.size) out += DiffLine(LineKind.SAME, a[i])
        return collapse(out, context)
    }

    private fun lines(s: String) = if (s.isEmpty()) emptyList() else s.removeSuffix("\n").split("\n")

    private fun middle(a: List<String>, b: List<String>, out: MutableList<DiffLine>) {
        // Too big for the table: still correct, just shown as one whole replacement.
        if ((a.size + 1L) * (b.size + 1L) > MAX_CELLS) {
            a.forEach { out += DiffLine(LineKind.REMOVED, it) }; b.forEach { out += DiffLine(LineKind.ADDED, it) }
            return
        }
        val lcs = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed())
            lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        var i = 0; var j = 0
        while (i < a.size || j < b.size) when {
            i < a.size && j < b.size && a[i] == b[j] -> { out += DiffLine(LineKind.SAME, a[i]); i++; j++ }
            i < a.size && (j == b.size || lcs[i + 1][j] >= lcs[i][j + 1]) -> out += DiffLine(LineKind.REMOVED, a[i++])
            else -> out += DiffLine(LineKind.ADDED, b[j++])
        }
    }

    private fun collapse(all: List<DiffLine>, context: Int): List<DiffLine> {
        val keep = BooleanArray(all.size)
        all.forEachIndexed { i, l ->
            if (l.kind != LineKind.SAME) for (k in maxOf(0, i - context)..minOf(all.size - 1, i + context)) keep[k] = true
        }
        val out = ArrayList<DiffLine>(); var i = 0
        while (i < all.size) {
            if (keep[i]) { out += all[i++]; continue }
            val from = i
            while (i < all.size && !keep[i]) i++
            out += DiffLine(LineKind.GAP, "${i - from} unchanged lines")
        }
        return out
    }
}

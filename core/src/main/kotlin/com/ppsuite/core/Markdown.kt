package com.ppsuite.core

sealed interface Block {
    data class Code(val language: String, val text: String) : Block
    data class Heading(val level: Int, val text: String) : Block
    data class Bullet(val indent: Int, val marker: String, val text: String) : Block
    data class Table(val rows: List<List<String>>) : Block
    data class Paragraph(val text: String) : Block
}

/** Just the Markdown that chat replies use. Anything else stays as plain text, so nothing is ever lost. */
object Markdown {
    private val heading = Regex("^(#{1,6})\\s+(.*)")
    private val bullet = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)")
    private val rule = Regex("^\\s*\\|?[\\s:|-]*-[\\s:|-]*$")

    fun parse(text: String): List<Block> {
        val out = ArrayList<Block>(); val para = ArrayList<String>()
        fun flush() { if (para.isNotEmpty()) { out += Block.Paragraph(para.joinToString("\n")); para.clear() } }
        val lines = text.split("\n"); var i = 0
        while (i < lines.size) {
            val l = lines[i]
            val fence = l.trimStart().takeWhile { it == '`' }
            if (fence.length >= 3) {
                flush()
                val body = ArrayList<String>(); val language = l.trim().drop(fence.length).trim(); i++
                // An unclosed block is normal while a reply is still arriving.
                while (i < lines.size && !(lines[i].trim().length >= fence.length && lines[i].trim().all { it == '`' })) body += lines[i++]
                i++
                out += Block.Code(language, body.joinToString("\n")); continue
            }
            if (l.contains('|') && i + 1 < lines.size && lines[i + 1].contains('|') && rule.matches(lines[i + 1])) {
                flush()
                val rows = arrayListOf(cells(l)); i += 2
                while (i < lines.size && lines[i].contains('|')) rows += cells(lines[i++])
                out += Block.Table(rows); continue
            }
            val h = heading.find(l); val b = bullet.find(l)
            when {
                h != null -> { flush(); out += Block.Heading(h.groupValues[1].length, h.groupValues[2]) }
                b != null -> { flush(); out += Block.Bullet(b.groupValues[1].length / 2, b.groupValues[2].let { if (it[0].isDigit()) it else "•" }, b.groupValues[3]) }
                l.isBlank() -> flush()
                else -> para += l
            }
            i++
        }
        flush()
        return out
    }

    private fun cells(l: String) = l.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

    enum class Style { PLAIN, BOLD, ITALIC, CODE }
    private val span = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*|(?<![\\w*])\\*([^*\\s][^*]*)\\*(?![\\w*])")

    fun inline(text: String): List<Pair<Style, String>> {
        val out = ArrayList<Pair<Style, String>>(); var at = 0
        for (m in span.findAll(text)) {
            if (m.range.first > at) out += Style.PLAIN to text.substring(at, m.range.first)
            out += when {
                m.groups[1] != null -> Style.CODE to m.groupValues[1]
                m.groups[2] != null -> Style.BOLD to m.groupValues[2]
                else -> Style.ITALIC to m.groupValues[3]
            }
            at = m.range.last + 1
        }
        if (at < text.length) out += Style.PLAIN to text.substring(at)
        return out
    }
}

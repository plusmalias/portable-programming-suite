package com.ppsuite.core

/**
 * The shape of a project on one page, made from its file names alone. Every agent starts by reading it, instead of each of
 * them searching the whole project for the same things.
 */
object ProjectMap {
    private const val ROOM = 6000
    private val KNOWN = mapOf("package.json" to "Node project: scripts and libraries", "Cargo.toml" to "Rust project", "go.mod" to "Go module", "settings.gradle.kts" to "Gradle build", "settings.gradle" to "Gradle build",
        "application.fam" to "Flipper app", "pyproject.toml" to "Python project", "requirements.txt" to "Python libraries", "Makefile" to "make targets", "CLAUDE.md" to "instructions for Claude", "AGENTS.md" to "instructions for agents", "README.md" to "what it is and how to use it")
    private val TEST = Regex("(^|/)(tests?|__tests__|spec)/|[._-](test|spec)\\.|Test\\.(kt|java)$|(^|/)test_[^/]*\\.py$")

    fun of(files: List<String>): String {
        val sorted = files.filter { it.isNotBlank() }.sorted()
        if (sorted.isEmpty()) return "The project is empty."
        val kinds = sorted.groupingBy { it.substringAfterLast('/').substringAfterLast('.', "") }.eachCount().filterKeys { it.isNotEmpty() }.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(8)
        val out = StringBuilder("${sorted.size} files" + (if (kinds.isEmpty()) "" else ", mostly " + kinds.joinToString(", ") { ".${it.key} (${it.value})" }) + ".\n")
        val key = sorted.filter { it.substringAfterLast('/') in KNOWN }.sortedWith(compareBy({ it.count { c -> c == '/' } }, { it })).take(12)
        if (key.isNotEmpty()) out.append("\nStart here:\n").apply { for (f in key) append("- $f: ${KNOWN[f.substringAfterLast('/')]}\n") }
        sorted.filter { TEST.containsMatchIn(it) }.map { it.substringBeforeLast('/', ".") }.distinct().take(6).let { if (it.isNotEmpty()) out.append("\nTests are in: ${it.joinToString(", ")}\n") }
        out.append("\nFolders:\n")
        // Small folders list their files. Big ones only say how many, so one folder can't push out the rest.
        for ((dir, inside) in sorted.groupBy { it.substringBeforeLast('/', ".") }.toSortedMap()) {
            val names = inside.map { it.substringAfterLast('/') }
            val line = "- $dir: " + if (names.size <= 12) names.joinToString(", ") else names.take(8).joinToString(", ") + " and ${names.size - 8} more"
            if (out.length + line.length > ROOM) { out.append("- and more folders\n"); break }
            out.append(line).append('\n')
        }
        return out.toString().trimEnd()
    }
}

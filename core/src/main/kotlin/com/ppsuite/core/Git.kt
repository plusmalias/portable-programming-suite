package com.ppsuite.core

/** [from] is the old name of a renamed file. */
data class Change(val path: String, val kind: Kind, val from: String? = null) {
    enum class Kind(val label: String) { NEW("New"), EDITED("Edited"), DELETED("Deleted"), RENAMED("Renamed"), CONFLICT("Conflict") }
}

object Git {
    /** Parses `git status --porcelain -z`. Names are separated by NUL, so spaces and odd characters are safe. */
    fun status(out: String): List<Change> {
        val parts = out.split('\u0000'); val list = ArrayList<Change>(); var i = 0
        while (i < parts.size) {
            val p = parts[i++]
            if (p.length < 4) continue
            val code = p.substring(0, 2)
            // A rename is followed by its old name.
            val from = if ('R' in code || 'C' in code) parts.getOrNull(i++) else null
            list += Change(p.substring(3), when {
                code == "??" -> Change.Kind.NEW
                'U' in code || code == "AA" || code == "DD" -> Change.Kind.CONFLICT
                'R' in code -> Change.Kind.RENAMED
                'D' in code -> Change.Kind.DELETED
                'A' in code || 'C' in code -> Change.Kind.NEW
                else -> Change.Kind.EDITED
            }, from.takeIf { 'R' in code })
        }
        return list
    }

    /** Parses one file's unified diff. */
    fun diff(out: String): List<DiffLine> {
        val list = ArrayList<DiffLine>(); var inHunk = false
        for (l in out.removeSuffix("\n").split("\n")) when {
            l.startsWith("@@") -> { inHunk = true; list += DiffLine(LineKind.GAP, l.substringAfterLast("@@").trim()) }
            l.startsWith("Binary files") -> list += DiffLine(LineKind.GAP, "Binary file changed")
            !inHunk -> {}
            l.startsWith("+") -> list += DiffLine(LineKind.ADDED, l.drop(1))
            l.startsWith("-") -> list += DiffLine(LineKind.REMOVED, l.drop(1))
            l.startsWith("\\") -> {}
            else -> list += DiffLine(LineKind.SAME, l.drop(1))
        }
        return list
    }
}

object Names {
    private val ok = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    /** Null when the name is fine, otherwise what's wrong with it. */
    fun problem(name: String, taken: Collection<String>): String? = when {
        name.isEmpty() -> "Enter a name"
        !ok.matches(name) -> "Use letters, numbers, dots, dashes and underscores"
        taken.any { it.equals(name, ignoreCase = true) } -> "There is already a project with that name"
        else -> null
    }
    private val branch = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,99}")
    /** Stricter than Git, so a name is always safe to use. Null when it's fine. */
    fun branchProblem(name: String, taken: Collection<String>): String? = when {
        name.isEmpty() -> "Enter a name"
        !branch.matches(name) || ".." in name || "//" in name || "/." in name || name.endsWith("/") || name.endsWith(".") || name.split('/').any { it.endsWith(".lock") } -> "Use letters, numbers, dashes and slashes"
        taken.any { it.equals(name, ignoreCase = true) } -> "There is already a branch with that name"
        else -> null
    }

    /** "owner/name" is short for a repository on GitHub. */
    fun cloneUrl(text: String): String = text.trim().let { if (Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+").matches(it)) "https://github.com/$it" else it }

    /** The folder name `git clone` would use, or null if this isn't a link we can clone. */
    fun fromUrl(url: String): String? {
        val u = url.trim()
        if (!u.startsWith("https://") && !Regex("""[\w.-]+@[\w.-]+:.+""").matches(u)) return null
        return u.trimEnd('/').substringAfterLast('/').substringAfterLast(':').removeSuffix(".git").takeIf { ok.matches(it) }
    }
}

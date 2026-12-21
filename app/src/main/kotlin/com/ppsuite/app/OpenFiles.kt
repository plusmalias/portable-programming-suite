package com.ppsuite.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** A file open in the editor. [saved] is exactly what was on disk; the editor itself only uses \n line ends. */
class OpenFile(val path: String, saved: String, targetLine: Int = 0) {
    var saved by mutableStateOf(saved); private set
    var text by mutableStateOf(saved.replace("\r\n", "\n"))
    /** Goes up when the text was replaced from outside the editor. */
    var version by mutableIntStateOf(0); private set
    /** 1-based line to jump to once when opened from search; 0 keeps the editor's current scroll position. */
    var targetLine by mutableIntStateOf(targetLine)
    val dirty get() = text != saved.replace("\r\n", "\n")
    /** What to write: Windows line ends stay Windows line ends. */
    val toSave get() = if ("\r\n" in saved) text.replace("\n", "\r\n") else text

    fun replace(disk: String) { saved = disk; text = disk.replace("\r\n", "\n"); version++ }
    fun wasSaved(written: String) { saved = written }
}

/** The open files of one project. Kept outside the screen, so switching tabs never loses typing. Main thread only. */
class OpenFiles {
    val files = mutableStateListOf<OpenFile>()
    var current by mutableStateOf<OpenFile?>(null)
    fun find(path: String) = files.firstOrNull { it.path == path }
    fun add(path: String, text: String, line: Int = 0) {
        val f = find(path)?.also { if (!it.dirty && it.saved != text) it.replace(text) }
            ?: OpenFile(path, text, line).also { files += it }
        if (line > 0) f.targetLine = line
        current = f
    }
    fun close(f: OpenFile) {
        val i = files.indexOf(f); files.remove(f)
        if (current === f) current = files.getOrNull((i - 1).coerceAtLeast(0))
    }
    /** Closes everything at or under [path]. */
    fun closeUnder(path: String) = files.filter { it.path == path || it.path.startsWith("$path/") }.forEach(::close)

    companion object {
        fun problem(name: String, dir: File): String? = when {
            name.isBlank() -> "Type a name"
            '/' in name || name == "." || name == ".." || name.any { it.isISOControl() } -> "That name can't be used"
            name == ".git" -> "Git uses that name"
            File(dir, name).exists() -> "$name already exists"
            else -> null
        }
    }
}

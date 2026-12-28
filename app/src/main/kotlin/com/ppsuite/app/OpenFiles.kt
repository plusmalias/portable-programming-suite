package com.ppsuite.app

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ppsuite.core.Draft
import com.ppsuite.core.Drafts
import com.ppsuite.core.SafeFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

/**
 * The open files of one project. Kept outside the screen, so switching tabs never loses typing. Main thread only.
 * Typing is also kept on disk within a second, so closing the app never loses it either.
 */
class OpenFiles(private val root: File, private val drafts: Drafts, private val scope: CoroutineScope, private val autosave: () -> Boolean) {
    val files = mutableStateListOf<OpenFile>()
    var current by mutableStateOf<OpenFile?>(null)
    private val waiting = HashMap<OpenFile, Job>()

    init {
        // Typing that was on screen when Android closed the app.
        for (d in drafts.all()) files += OpenFile(d.path, d.saved).also { it.text = d.text }
        current = files.lastOrNull()
    }

    fun find(path: String) = files.firstOrNull { it.path == path }
    fun add(path: String, text: String, line: Int = 0) {
        val f = find(path)?.also { if (!it.dirty && it.saved != text) it.replace(text) }
            ?: OpenFile(path, text, line).also { files += it }
        if (line > 0) f.targetLine = line
        current = f
    }

    /** The person typed. */
    fun typed(f: OpenFile, text: String) {
        if (f.text == text) return
        f.text = text
        waiting.remove(f)?.cancel()
        waiting[f] = scope.launch(Dispatchers.Main) { delay(SETTLE_MS); keep(f) }
    }

    /** Saves the file itself when that is safe and wanted. Otherwise keeps the typing beside it until the person decides. */
    private suspend fun keep(f: OpenFile) {
        if (f !in files) return
        if (!f.dirty) { withContext(Dispatchers.IO) { drafts.drop(f.path) }; return }
        val draft = Draft(f.path, f.saved, f.text); val body = f.toSave; val wanted = autosave()
        val written = withContext(Dispatchers.IO) {
            // First of all the typing itself. Whatever happens next, it's safe.
            runCatching { drafts.keep(draft) }.onFailure { Log.w("PPSuite", "Could not keep unsaved typing", it) }
            val disk = File(root, f.path)
            // Claude may have changed the file meanwhile. Then only the person can say which one to keep.
            if (wanted && Projects.readText(disk) == draft.saved) runCatching { SafeFile.write(disk, body); drafts.drop(f.path) }.isSuccess else false
        }
        if (written && f in files) f.wasSaved(body)
    }

    /** Android may close the app any time after this, so nothing waits. */
    fun keepAll() { for (f in files.filter { it.dirty }) { waiting.remove(f)?.cancel(); scope.launch(Dispatchers.Main) { keep(f) } } }

    /** Null when it worked, otherwise what went wrong. [force] writes over changes made by something else. */
    suspend fun save(f: OpenFile, force: Boolean = false): Saved {
        waiting.remove(f)?.cancel()
        val disk = File(root, f.path); val body = f.toSave
        if (!force && withContext(Dispatchers.IO) { Projects.readText(disk) } != f.saved) return Saved.CHANGED
        return withContext(Dispatchers.IO) { runCatching { SafeFile.write(disk, body); drafts.drop(f.path) } }.fold({ f.wasSaved(body); Saved.OK }, { Saved(it.message ?: "That didn't work") })
    }
    data class Saved(val problem: String?) { companion object { val OK = Saved(null); val CHANGED = Saved("changed") } }

    fun close(f: OpenFile) {
        waiting.remove(f)?.cancel()
        val i = files.indexOf(f); files.remove(f)
        if (current === f) current = files.getOrNull((i - 1).coerceAtLeast(0))
        scope.launch { drafts.drop(f.path) }
    }
    /** The project is being deleted: nothing may be written after this. */
    fun forget() { waiting.values.forEach { it.cancel() }; waiting.clear(); files.clear(); current = null }
    /** Closes everything at or under [path]. */
    fun closeUnder(path: String) = files.filter { it.path == path || it.path.startsWith("$path/") }.forEach(::close)

    companion object {
        private const val SETTLE_MS = 800L
        fun problem(name: String, dir: File): String? = when {
            name.isBlank() -> "Type a name"
            '/' in name || name == "." || name == ".." || name.any { it.isISOControl() } -> "That name can't be used"
            name == ".git" -> "Git uses that name"
            File(dir, name).exists() -> "$name already exists"
            else -> null
        }
    }
}

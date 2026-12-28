package com.ppsuite.app

import com.ppsuite.core.Toolkit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class ToolkitState(val installed: Set<Toolkit> = emptySet(),
    /** Added on the Tools screen, so they can be removed there. Claude or the user may have installed others by hand. */
    val removable: Set<Toolkit> = emptySet(),
    val busy: Toolkit? = null, val line: String = "", val error: String? = null)

/** The one place that downloads optional tools. */
class Toolkits(private val app: App) {
    private val _state = MutableStateFlow(ToolkitState())
    val state: StateFlow<ToolkitState> = _state
    private val lock = Mutex()

    private fun present() = Toolkit.entries.filter { java.nio.file.Files.exists(File(app.linux.rootfs, it.program).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) }.toSet()
    private fun ours(): Set<Toolkit> {
        val world = runCatching { File(app.linux.rootfs, "etc/apk/world").readLines() }.getOrDefault(emptyList())
        return Toolkit.entries.filter { t -> world.any { it.trimStart('.').substringBefore('=') == group(t) } }.toSet()
    }
    fun refresh() = app.scope.launch { _state.update { it.copy(installed = present(), removable = ours()) } }

    private fun group(t: Toolkit) = "pps-${t.name.lowercase()}"
    /** The Play version brings its tools itself and can't add any. */
    val canAdd get() = Edition.add(Toolkit.C, "x") != null
    fun add(t: Toolkit) = work(t) {
        val free = app.linux.freeMb()
        if (free < t.sizeMb * 2L) throw java.io.IOException("needs about ${t.sizeMb * 2} MB free, this phone has $free MB")
        Edition.add(t, group(t)) ?: throw java.io.IOException("this version can't add tools")
    }
    fun remove(t: Toolkit) = work(t) { Edition.remove(group(t)) ?: throw java.io.IOException("this tool is part of the app") }

    private fun work(t: Toolkit, script: () -> String) = app.scope.launch {
        lock.withLock {
            _state.update { it.copy(busy = t, line = "Starting", error = null) }
            KeepAliveService.hold(app, "toolkit", "Changing tools: ${t.label}")
            val error = runCatching {
                var last = ""
                val code = app.linux.run(listOf("/bin/sh", "-c", script())) { l -> if (l.isNotBlank()) { last = l; _state.update { it.copy(line = l.take(120)) } } }
                if (code != 0) throw java.io.IOException(last.ifEmpty { "exit code $code" })
            }.exceptionOrNull()
            KeepAliveService.release(app, "toolkit")
            _state.update { it.copy(installed = present(), removable = ours(), busy = null, line = "", error = error?.let { e -> "${t.label}: ${e.message}" }) }
        }
    }
}

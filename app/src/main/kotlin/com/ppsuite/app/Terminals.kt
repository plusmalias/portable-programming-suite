package com.ppsuite.app

import android.content.ClipData
import android.content.ClipboardManager
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import java.io.File

/** Owns the shells, one per project, so they survive screen changes and rotation. Use on the main thread. */
class Terminals(private val app: App) {
    private val sessions = HashMap<String, TerminalSession>()
    /** Redraw the terminals that are on screen. Several can be. */
    private val screens = HashMap<TerminalSession, () -> Unit>()
    fun show(s: TerminalSession, redraw: () -> Unit) { screens[s] = redraw }
    fun hide(s: TerminalSession, redraw: () -> Unit) { if (screens[s] === redraw) screens.remove(s) }
    /** Told when a program rings the bell. */
    val bells = ArrayList<(TerminalSession) -> Unit>()
    /** Told about every change, on screen or not. */
    val watchers = ArrayList<(TerminalSession) -> Unit>()
    private fun changed(s: TerminalSession) { screens[s]?.invoke(); watchers.forEach { it(s) } }

    fun running(key: String) = sessions[key]?.takeIf { it.isRunning }

    /** The running terminal for [key], or a new one. */
    fun open(key: String, cwd: String, guest: List<String> = listOf("/bin/bash", "-l"), note: String = "Terminal open", env: Map<String, String> = emptyMap(), wall: Map<String, String> = emptyMap()): TerminalSession {
        running(key)?.let { return it }
        val cmd = app.linux.command(guest, cwd, mapOf("BROWSER" to "/usr/local/bin/xdg-open") + env, wall)
        val host = app.linux.hostEnv.map { (k, v) -> "$k=$v" }.toTypedArray()
        KeepAliveService.hold(app, "terminal:$key", note)
        return TerminalSession(cmd[0], app.filesDir.path, cmd.toTypedArray(), host, 5000, client).also { sessions[key] = it }
    }

    /** The terminal for [key], even if its program has ended. */
    fun find(key: String) = sessions[key]
    fun closeAll(prefix: String) = sessions.keys.filter { it.startsWith(prefix) }.forEach(::close)
    fun close(key: String) { sessions.remove(key)?.let { end(it); KeepAliveService.release(app, "terminal:$key") } }

    /**
     * Stops a terminal and everything started in it. proot traces every program it runs, even ones that moved to the background,
     * and they can't work without it. Stopping only proot would leave them behind.
     */
    fun end(s: TerminalSession) {
        if (!s.isRunning) return
        val proot = s.pid
        // Again, in case something started a program in between.
        for (round in 1..3) { traced(proot).forEach { runCatching { Os.kill(it, OsConstants.SIGKILL) } } }
        s.finishIfRunning()
    }
    private fun traced(by: Int) = File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }.filter { pid ->
        runCatching { File("/proc/$pid/status").useLines { l -> l.firstOrNull { it.startsWith("TracerPid:") } }?.substringAfter(':')?.trim()?.toInt() == by }.getOrDefault(false)
    }

    fun paste(s: TerminalSession) = client.onPasteTextFromClipboard(s)

    private val client = object : TerminalSessionClient {
        override fun onTextChanged(s: TerminalSession) = changed(s)
        override fun onTitleChanged(s: TerminalSession) {}
        override fun onSessionFinished(s: TerminalSession) {
            sessions.entries.firstOrNull { it.value === s }?.let { KeepAliveService.release(app, "terminal:${it.key}") }
            changed(s)
        }
        override fun onCopyTextToClipboard(s: TerminalSession, text: String) =
            app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("terminal", text))
        override fun onPasteTextFromClipboard(s: TerminalSession?) {
            val text = app.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(app)
            if (!text.isNullOrEmpty()) s?.emulator?.paste(text.toString())
        }
        override fun onBell(s: TerminalSession) = bells.forEach { it(s) }
        override fun onColorsChanged(s: TerminalSession) { screens[s]?.invoke() }
        override fun onTerminalCursorStateChange(on: Boolean) {}
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(t: String?, m: String?) { Log.e(t, m.orEmpty()) }
        override fun logWarn(t: String?, m: String?) { Log.w(t, m.orEmpty()) }
        override fun logInfo(t: String?, m: String?) {}
        override fun logDebug(t: String?, m: String?) {}
        override fun logVerbose(t: String?, m: String?) {}
        override fun logStackTraceWithMessage(t: String?, m: String?, e: Exception?) { Log.e(t, m, e) }
        override fun logStackTrace(t: String?, e: Exception?) { Log.e(t, "", e) }
    }
}

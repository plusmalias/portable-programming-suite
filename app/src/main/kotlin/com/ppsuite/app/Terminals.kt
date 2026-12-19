package com.ppsuite.app

import android.content.ClipData
import android.content.ClipboardManager
import android.util.Log
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient

/** Owns the shells, one per project, so they survive screen changes and rotation. Use on the main thread. */
class Terminals(private val app: App) {
    private val sessions = HashMap<String, TerminalSession>()
    /** Redraws whichever terminal is on screen. */
    var onChange: (TerminalSession) -> Unit = {}
    /** Told about every change, on screen or not. */
    val watchers = ArrayList<(TerminalSession) -> Unit>()
    private fun changed(s: TerminalSession) { onChange(s); watchers.forEach { it(s) } }

    fun running(key: String) = sessions[key]?.takeIf { it.isRunning }

    /** The running terminal for [key], or a new one. */
    fun open(key: String, cwd: String, guest: List<String> = listOf("/bin/bash", "-l"), note: String = "Terminal open"): TerminalSession {
        running(key)?.let { return it }
        val cmd = app.linux.command(guest, cwd, mapOf("BROWSER" to "/usr/local/bin/xdg-open"))
        val env = app.linux.hostEnv.map { (k, v) -> "$k=$v" }.toTypedArray()
        KeepAliveService.hold(app, "terminal:$key", note)
        return TerminalSession(cmd[0], app.filesDir.path, cmd.toTypedArray(), env, 5000, client).also { sessions[key] = it }
    }

    fun close(key: String) { sessions.remove(key)?.let { it.finishIfRunning(); KeepAliveService.release(app, "terminal:$key") } }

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
        override fun onBell(s: TerminalSession) {}
        override fun onColorsChanged(s: TerminalSession) = onChange(s)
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

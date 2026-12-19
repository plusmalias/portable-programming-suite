package com.ppsuite.app.ui

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ppsuite.app.App
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/** Ctrl and Alt on the key row apply to the next key typed. */
private class Sticky { var ctrl by mutableStateOf(false); var alt by mutableStateOf(false) }

@Composable
fun TerminalScreen(
    app: App, key: String, cwd: String, modifier: Modifier = Modifier,
    guest: List<String> = listOf("/bin/bash", "-l"), /** Shows this session instead of starting a shell. */
    attach: (() -> TerminalSession)? = null, onEnded: (() -> Unit)? = null,
) = key(key) {
    val finished by rememberUpdatedState(onEnded)
    val open = { attach?.invoke() ?: app.terminals.open(key, cwd, guest) }
    val sticky = remember { Sticky() }
    var view by remember { mutableStateOf<TerminalView?>(null) }
    var ended by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { app.terminals.onChange = {} } }
    // Only works once the view is on screen. Without it, Enter on a keyboard presses the Back button instead.
    LaunchedEffect(view) {
        view?.let { v -> v.post { v.requestFocus(); if (attach == null) (v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, 0) } }
    }
    Column(modifier) {
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                TerminalView(ctx, null).apply {
                    val size = IntArray(1) { (13 * ctx.resources.displayMetrics.scaledDensity).toInt() }
                    setTextSize(size[0]); setTerminalViewClient(ViewClient(this, sticky, size))
                    isFocusable = true; isFocusableInTouchMode = true; keepScreenOn = true
                    attachSession(open())
                    app.terminals.onChange = { s ->
                        if (s === currentSession) { onScreenUpdated(); if (!s.isRunning) finished?.invoke() ?: run { ended = true } }
                    }
                    // The terminal's own colours assume a dark background, whatever the app's theme.
                    setBackgroundColor(0xFF0E1512.toInt()); view = this
                }
            },
        )
        if (ended && attach == null) Button(onClick = { ended = false; view?.attachSession(open()) }, Modifier.fillMaxWidth().padding(8.dp)) { Text("Start a new shell") }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
            fun key(code: Int) { view?.handleKeyCode(code, 0); view?.requestFocus() }
            @Composable fun K(label: String, on: Boolean = false, click: () -> Unit) =
                TextButton(click, colors = if (on) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.textButtonColors()) { Text(label) }
            K("Esc") { key(KeyEvent.KEYCODE_ESCAPE) }
            K("Tab") { key(KeyEvent.KEYCODE_TAB) }
            K("Ctrl", sticky.ctrl) { sticky.ctrl = !sticky.ctrl }
            K("Alt", sticky.alt) { sticky.alt = !sticky.alt }
            K("←") { key(KeyEvent.KEYCODE_DPAD_LEFT) }
            K("↑") { key(KeyEvent.KEYCODE_DPAD_UP) }
            K("↓") { key(KeyEvent.KEYCODE_DPAD_DOWN) }
            K("→") { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
            K("Paste") { view?.currentSession?.let(app.terminals::paste) }
            for (c in listOf("/", "-", "|", "~")) K(c) { view?.currentSession?.write(c) }
        }
    }
}

private class ViewClient(private val view: TerminalView, private val sticky: Sticky, private val size: IntArray) : TerminalViewClient {
    override fun onScale(scale: Float): Float {
        if (scale in 0.9f..1.1f) return scale
        val density = view.resources.displayMetrics.scaledDensity
        size[0] = (size[0] + if (scale > 1) density.toInt() else -density.toInt()).coerceIn((7 * density).toInt(), (28 * density).toInt())
        view.setTextSize(size[0])
        return 1f
    }
    override fun onSingleTapUp(e: MotionEvent) {
        view.requestFocus()
        (view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(view, 0)
    }
    override fun shouldBackButtonBeMappedToEscape() = false
    override fun shouldEnforceCharBasedInput() = true
    override fun shouldUseCtrlSpaceWorkaround() = false
    override fun isTerminalViewSelected() = true
    override fun copyModeChanged(on: Boolean) {}
    override fun onKeyDown(code: Int, e: KeyEvent, s: TerminalSession) = false
    override fun onKeyUp(code: Int, e: KeyEvent) = false
    override fun onLongPress(e: MotionEvent) = false
    override fun readControlKey() = sticky.ctrl
    override fun readAltKey() = sticky.alt
    override fun readShiftKey() = false
    override fun readFnKey() = false
    override fun onCodePoint(cp: Int, ctrl: Boolean, s: TerminalSession): Boolean { sticky.ctrl = false; sticky.alt = false; return false }
    override fun onEmulatorSet() {}
    override fun logError(t: String?, m: String?) { Log.e(t, m.orEmpty()) }
    override fun logWarn(t: String?, m: String?) { Log.w(t, m.orEmpty()) }
    override fun logInfo(t: String?, m: String?) {}
    override fun logDebug(t: String?, m: String?) {}
    override fun logVerbose(t: String?, m: String?) {}
    override fun logStackTraceWithMessage(t: String?, m: String?, e: Exception?) { Log.e(t, m, e) }
    override fun logStackTrace(t: String?, e: Exception?) { Log.e(t, "", e) }
}

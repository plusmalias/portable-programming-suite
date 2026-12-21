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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.App
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/** One terminal on screen, shared by the terminal itself and the key row. Ctrl and Alt apply to the next key typed. */
class Keys {
    var ctrl by mutableStateOf(false); var alt by mutableStateOf(false)
    var view by mutableStateOf<TerminalView?>(null)
}

@Composable
fun TerminalScreen(
    app: App, key: String, cwd: String, modifier: Modifier = Modifier,
    guest: List<String> = listOf("/bin/bash", "-l"), /** Shows this session instead of starting a shell. */
    attach: (() -> TerminalSession)? = null, onEnded: (() -> Unit)? = null,
) = key(key) {
    val open = { attach?.invoke() ?: app.terminals.open(key, cwd, guest) }
    var session by remember { mutableStateOf(open()) }
    val keys = remember { Keys() }
    var ended by remember { mutableStateOf(false) }
    val fontSp = app.settings.state.collectAsStateWithLifecycle().value.terminalFontSp
    Column(modifier) {
        TerminalPane(app, session, keys, Modifier.weight(1f).fillMaxWidth(), textSp = fontSp, keyboard = attach == null) { onEnded?.invoke() ?: run { ended = true } }
        if (ended && attach == null) Button(onClick = { ended = false; session = open() }, Modifier.fillMaxWidth().padding(8.dp)) { Text("Start a new shell") }
        KeyRow(app, keys)
    }
}

/** Shows a running terminal. [onKey] hears every character typed into it. */
@Composable
fun TerminalPane(app: App, session: TerminalSession, keys: Keys, modifier: Modifier, textSp: Int = 13, keyboard: Boolean = false, onFocus: () -> Unit = {}, onKey: (Int) -> Unit = {}, onEnded: () -> Unit = {}) = key(session) {
    val ended by rememberUpdatedState(onEnded); val focus by rememberUpdatedState(onFocus); val typed by rememberUpdatedState(onKey)
    // Only works once the view is on screen. Without it, Enter on a keyboard presses the Back button instead.
    LaunchedEffect(keys.view) {
        if (keyboard) keys.view?.let { v -> v.post { v.requestFocus(); (v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, 0) } }
    }
    var redraw by remember { mutableStateOf<(() -> Unit)?>(null) }
    var mine by remember { mutableStateOf<TerminalView?>(null) }
    var appliedSp by remember { mutableIntStateOf(textSp) }
    val size = remember { IntArray(1) }
    DisposableEffect(Unit) { onDispose { redraw?.let { app.terminals.hide(session, it) }; if (keys.view === mine) keys.view = null } }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TerminalView(ctx, null).apply {
                size[0] = (textSp * ctx.resources.displayMetrics.scaledDensity).toInt()
                setTextSize(size[0]); setTerminalViewClient(ViewClient(this, keys, size, { focus() }, { typed(it) }))
                isFocusable = true; isFocusableInTouchMode = true; keepScreenOn = true
                attachSession(session)
                val draw = { onScreenUpdated(); if (!session.isRunning) ended() }
                app.terminals.show(session, draw); redraw = draw
                // The terminal's own colours assume a dark background, whatever the app's theme.
                setBackgroundColor(0xFF0E1512.toInt()); mine = this; keys.view = this
            }
        },
        update = { v ->
            if (appliedSp != textSp) {
                appliedSp = textSp
                size[0] = (textSp * v.resources.displayMetrics.scaledDensity).toInt()
                v.setTextSize(size[0])
            }
        },
    )
}

/** Keys phones don't have. [answers] starts with the ones that answer an agent's question. The arrows always fit without scrolling. */
@Composable
fun KeyRow(app: App, keys: Keys, answers: Boolean = false, onKey: (Int) -> Unit = {}) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val view = keys.view
                fun key(code: Int) { view?.handleKeyCode(code, 0); view?.requestFocus() }
                fun write(text: String) { view?.currentSession?.write(text) }
                // Narrower than a normal button, so more of them fit.
                @Composable fun K(label: String, name: String = label, on: Boolean = false, click: () -> Unit) = Box(
                    Modifier.height(44.dp).widthIn(min = 40.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable(role = Role.Button, onClick = click).semantics { contentDescription = name }.padding(horizontal = 8.dp),
                    Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                        style = if (label.length == 1) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
                @Composable fun Arrows() {
                    K("←", "Left") { key(KeyEvent.KEYCODE_DPAD_LEFT) }; K("↑", "Up") { key(KeyEvent.KEYCODE_DPAD_UP) }
                    K("↓", "Down") { key(KeyEvent.KEYCODE_DPAD_DOWN) }; K("→", "Right") { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
                }
                if (answers) {
                    K("Enter") { write("\r"); onKey(13) }
                    Arrows()
                    for (n in 1..4) K("$n") { write("$n"); onKey('0'.code + n) }
                }
                K("Esc") { key(KeyEvent.KEYCODE_ESCAPE); onKey(27) }
                if (answers) K("⇧Tab", "Shift Tab") { write("\u001b[Z") }
                K("Tab") { key(KeyEvent.KEYCODE_TAB) }
                K("Ctrl", on = keys.ctrl) { keys.ctrl = !keys.ctrl }
                K("Alt", on = keys.alt) { keys.alt = !keys.alt }
                if (!answers) Arrows()
                K("Paste") { view?.currentSession?.let(app.terminals::paste) }
                for (c in listOf("/", "-", "|", "~")) K(c) { write(c) }
            }
        }
    }
}

private class ViewClient(private val view: TerminalView, private val keys: Keys, private val size: IntArray, private val onFocus: () -> Unit, private val onKey: (Int) -> Unit) : TerminalViewClient {
    override fun onScale(scale: Float): Float {
        if (scale in 0.9f..1.1f) return scale
        val density = view.resources.displayMetrics.scaledDensity
        size[0] = (size[0] + if (scale > 1) density.toInt() else -density.toInt()).coerceIn((7 * density).toInt(), (28 * density).toInt())
        view.setTextSize(size[0])
        return 1f
    }
    override fun onSingleTapUp(e: MotionEvent) {
        view.requestFocus(); onFocus()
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
    override fun readControlKey() = keys.ctrl
    override fun readAltKey() = keys.alt
    override fun readShiftKey() = false
    override fun readFnKey() = false
    override fun onCodePoint(cp: Int, ctrl: Boolean, s: TerminalSession): Boolean { keys.ctrl = false; keys.alt = false; onKey(cp); return false }
    override fun onEmulatorSet() {}
    override fun logError(t: String?, m: String?) { Log.e(t, m.orEmpty()) }
    override fun logWarn(t: String?, m: String?) { Log.w(t, m.orEmpty()) }
    override fun logInfo(t: String?, m: String?) {}
    override fun logDebug(t: String?, m: String?) {}
    override fun logVerbose(t: String?, m: String?) {}
    override fun logStackTraceWithMessage(t: String?, m: String?, e: Exception?) { Log.e(t, m, e) }
    override fun logStackTrace(t: String?, e: Exception?) { Log.e(t, "", e) }
}

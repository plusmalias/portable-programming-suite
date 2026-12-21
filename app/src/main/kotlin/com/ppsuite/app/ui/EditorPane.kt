package com.ppsuite.app.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.App
import com.ppsuite.app.OpenFile
import com.ppsuite.app.OpenFiles
import com.ppsuite.app.Projects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.coroutines.resume

private fun js(s: String) = JsonPrimitive(s).toString()

private class Bridge(val changed: (String, String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @JavascriptInterface fun changed(path: String, text: String) { main.post { changed.invoke(path, text) } }
}

/** The editor is our own page from the app's files. It has no network and never loads anything else. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EditorPane(
    app: App,
    root: File,
    open: OpenFiles,
    modifier: Modifier,
    back: () -> Unit,
    browse: () -> Unit = back,
) {
    val file = open.current ?: return
    var view by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf<OpenFile?>(null) }
    // The file whose save found Claude's changes on disk, and what to do once it is saved. Not always the tab on screen.
    var conflict by remember { mutableStateOf<Pair<OpenFile, () -> Unit>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var openedFile by remember { mutableStateOf<OpenFile?>(null) }
    var openedVersion by remember { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()
    val prefs by app.settings.state.collectAsStateWithLifecycle()
    val dark = isAppDark()
    val fontSp = prefs.editorFontSp

    /** Takes over the newest typing, which the page otherwise reports a moment later. */
    suspend fun sync(f: OpenFile) {
        val v = view ?: return
        if (!ready || open.current !== f) return
        val raw = suspendCancellableCoroutine<String?> { c -> v.evaluateJavascript("PP.text()") { if (c.isActive) c.resume(it) } }
        decode(raw)?.let { f.text = it }
    }
    fun save(f: OpenFile, force: Boolean = false, then: () -> Unit = {}) = scope.launch {
        if (open.current === f) sync(f)
        val disk = File(root, f.path)
        // Claude may have changed the file since it was opened.
        val now = withContext(Dispatchers.IO) { Projects.readText(disk) }
        if (!force && now != f.saved) { conflict = f to then; return@launch }
        val body = f.toSave
        runCatching { withContext(Dispatchers.IO) { disk.writeText(body) } }.onSuccess { f.wasSaved(body); error = null; then() }.onFailure { error = "Could not save: ${it.message}" }
    }
    fun forget(f: OpenFile) { view?.evaluateJavascript("PP.close(${js(f.path)})", null); open.close(f) }

    BackHandler { back() }
    LaunchedEffect(ready, dark, fontSp) { if (ready) view?.evaluateJavascript("PP.look($dark, $fontSp)", null) }
    LaunchedEffect(file) {
        error = null
        // Pick up Claude's changes, unless there is typing here that would be lost.
        val now = withContext(Dispatchers.IO) { Projects.readText(File(root, file.path)) }
        if (now != null && now != file.saved && !file.dirty) file.replace(now)
    }
    LaunchedEffect(ready, file, file.version, file.targetLine) {
        if (!ready) return@LaunchedEffect
        val line = file.targetLine
        if (openedFile !== file || openedVersion != file.version || line > 0) {
            openedFile = file
            openedVersion = file.version
            if (line > 0) file.targetLine = 0
            view?.evaluateJavascript("PP.open(${js(file.path)}, ${js(file.text)}, $line)", null)
        }
    }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(browse) { Icon(Icons.AutoMirrored.Filled.List, "Show files") }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (f in open.files) {
                    val base = f.path.substringAfterLast('/')
                    val duplicate = open.files.count { it.path.substringAfterLast('/') == base } > 1
                    val tabLabel = if (duplicate && '/' in f.path) {
                        "${f.path.substringBeforeLast('/').substringAfterLast('/')}/$base"
                    } else base
                    InputChip(
                        selected = f === file,
                        onClick = { if (f !== file) scope.launch { sync(file); open.current = f } },
                        label = { Text(tabLabel, maxLines = 1) },
                        leadingIcon = if (f.dirty) ({
                            Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                        }) else null,
                        trailingIcon = {
                            IconButton(
                                onClick = { scope.launch { if (f === file) sync(f); if (f.dirty) closing = f else forget(f) } },
                                modifier = Modifier.size(20.dp),
                            ) {
                                Icon(Icons.Default.Close, "Close ${f.path}", Modifier.size(14.dp))
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            if (file.dirty) {
                FilledTonalButton({ save(file) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)) { Text("Save") }
            } else {
                TextButton({ save(file) }, enabled = false, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) { Text("Save") }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        error?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.error) }
        AndroidView({ ctx ->
            WebView(ctx).apply {
                // Without this, Android tells the page it has no height, and anything sized "100%" disappears.
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.blockNetworkLoads = true; settings.allowFileAccess = false; settings.allowContentAccess = false
                setBackgroundColor(0)
                addJavascriptInterface(Bridge { path, text -> open.find(path)?.text = text }, "Host")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(v: WebView, url: String) { ready = true }
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
                }
                loadUrl("file:///android_asset/editor/index.html"); view = this
            }
        }, Modifier.weight(1f).fillMaxWidth(), onRelease = { v ->
            // Keep the last keystrokes, then let the page go.
            val f = open.current
            v.evaluateJavascript("PP.text()") { raw -> if (f != null && open.current === f) decode(raw)?.let { f.text = it }; v.destroy() }
        })
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                fun run(code: String) { view?.let { it.requestFocus(); it.evaluateJavascript(code, null) } }
                IconButton({ run("PP.undo()") }, Modifier.size(40.dp)) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                IconButton({ run("PP.redo()") }, Modifier.size(40.dp)) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
                IconButton({ run("PP.find()") }, Modifier.size(40.dp)) { Icon(Icons.Default.Search, "Find and replace") }
                @Composable
                fun KeyPill(label: String, monoText: Boolean = true, onClick: () -> Unit) {
                    Surface(
                        onClick = onClick,
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.height(36.dp).widthIn(min = 38.dp),
                    ) {
                        Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                            Text(
                                label,
                                style = if (monoText) mono else MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
                KeyPill("Tab", monoText = false) { run("PP.tab()") }
                for (c in listOf("{", "}", "(", ")", "[", "]", "<", ">", "=", "\"", "'", ";", ":", "/", "_", "$", "#")) {
                    KeyPill(c) { run("PP.insert(${js(c)})") }
                }
            }
        }
    }
    closing?.let { target ->
        val targetName = target.path.substringAfterLast('/')
        AlertDialog(
            onDismissRequest = { closing = null },
            title = { Text("Save $targetName?") },
            text = { Text("It has changes that aren't saved.") },
            confirmButton = { TextButton({ closing = null; save(target) { forget(target) } }) { Text("Save") } },
            dismissButton = {
                TextButton(
                    { closing = null; forget(target) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Throw away") }
            },
        )
    }
    conflict?.let { (target, then) ->
        val name = target.path.substringAfterLast('/')
        AlertDialog(
            onDismissRequest = { conflict = null },
            title = { Text("This file changed") },
            text = { Text("Something else, probably Claude, changed $name after you opened it.") },
            confirmButton = { TextButton({ conflict = null; save(target, force = true, then) }) { Text("Keep mine") } },
            dismissButton = {
                TextButton({
                    conflict = null
                    scope.launch {
                        val disk = withContext(Dispatchers.IO) { Projects.readText(File(root, target.path)) }
                        if (disk == null) error = "$name was deleted or is no longer text. Keep mine saves your copy." else target.replace(disk)
                    }
                }) { Text("Load theirs") }
            },
        )
    }
}

private fun decode(raw: String?): String? = raw?.takeIf { it.startsWith("\"") }?.let { runCatching { (Json.parseToJsonElement(it) as JsonPrimitive).content }.getOrNull() }

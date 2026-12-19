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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
fun EditorPane(root: File, open: OpenFiles, modifier: Modifier, browse: () -> Unit) {
    val file = open.current ?: return
    var view by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()

    /** Takes over the newest typing, which the page otherwise reports a moment later. */
    suspend fun sync(f: OpenFile) {
        val v = view ?: return
        if (!ready || open.current !== f) return
        val raw = suspendCancellableCoroutine<String?> { c -> v.evaluateJavascript("PP.text()") { if (c.isActive) c.resume(it) } }
        decode(raw)?.let { f.text = it }
    }
    fun save(f: OpenFile, force: Boolean = false, then: () -> Unit = {}) = scope.launch {
        sync(f)
        val disk = File(root, f.path)
        // Claude may have changed the file since it was opened.
        val now = withContext(Dispatchers.IO) { Projects.readText(disk) }
        if (!force && now != f.saved) { ask = "changed"; return@launch }
        val body = f.toSave
        runCatching { withContext(Dispatchers.IO) { disk.writeText(body) } }.onSuccess { f.wasSaved(body); error = null; then() }.onFailure { error = "Could not save: ${it.message}" }
    }
    fun forget(f: OpenFile) { view?.evaluateJavascript("PP.close(${js(f.path)})", null); open.close(f) }

    BackHandler { browse() }
    LaunchedEffect(ready, dark) { if (ready) view?.evaluateJavascript("PP.look($dark, 14)", null) }
    LaunchedEffect(file) {
        error = null
        // Pick up Claude's changes, unless there is typing here that would be lost.
        val now = withContext(Dispatchers.IO) { Projects.readText(File(root, file.path)) }
        if (now != null && now != file.saved && !file.dirty) file.replace(now)
    }
    LaunchedEffect(ready, file, file.version) { if (ready) view?.evaluateJavascript("PP.open(${js(file.path)}, ${js(file.text)}, 0)", null) }

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(browse) { Icon(Icons.AutoMirrored.Filled.List, "Show files") }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (f in open.files) InputChip(f === file, { if (f !== file) scope.launch { sync(file); open.current = f } }, { Text(f.path.substringAfterLast('/') + if (f.dirty) " •" else "", maxLines = 1) },
                    trailingIcon = if (f === file) ({ IconButton({ if (f.dirty) ask = "close" else forget(f) }, Modifier.size(24.dp)) { Icon(Icons.Default.Close, "Close ${f.path}") } }) else null)
            }
            TextButton({ save(file) }, enabled = file.dirty) { Text("Save") }
        }
        error?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error) }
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
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            fun run(code: String) { view?.let { it.requestFocus(); it.evaluateJavascript(code, null) } }
            IconButton({ run("PP.undo()") }) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
            IconButton({ run("PP.redo()") }) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
            IconButton({ run("PP.find()") }) { Icon(Icons.Default.Search, "Find and replace") }
            TextButton({ run("PP.tab()") }) { Text("Tab") }
            for (c in listOf("{", "}", "(", ")", "[", "]", "<", ">", "=", "\"", "'", ";", ":", "/", "_", "$", "#"))
                TextButton({ run("PP.insert(${js(c)})") }, Modifier.widthIn(min = 44.dp), contentPadding = PaddingValues(0.dp)) { Text(c, style = mono) }
        }
    }
    val name = file.path.substringAfterLast('/')
    if (ask == "close") AlertDialog({ ask = null }, title = { Text("Save $name?") }, text = { Text("It has changes that aren't saved.") },
        confirmButton = { TextButton({ ask = null; save(file) { forget(file) } }) { Text("Save") } },
        dismissButton = { TextButton({ ask = null; forget(file) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Throw away") } })
    if (ask == "changed") AlertDialog({ ask = null }, title = { Text("This file changed") }, text = { Text("Something else, probably Claude, changed $name after you opened it.") },
        confirmButton = { TextButton({ ask = null; save(file, force = true) }) { Text("Keep mine") } },
        dismissButton = { TextButton({ ask = null; scope.launch {
            val disk = withContext(Dispatchers.IO) { Projects.readText(File(root, file.path)) }
            if (disk == null) error = "$name was deleted or is no longer text. Keep mine saves your copy." else file.replace(disk)
        } }) { Text("Load theirs") } })
}

private fun decode(raw: String?): String? = raw?.takeIf { it.startsWith("\"") }?.let { runCatching { (Json.parseToJsonElement(it) as JsonPrimitive).content }.getOrNull() }

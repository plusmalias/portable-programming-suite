package com.ppsuite.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.ppsuite.app.App
import com.ppsuite.core.LocalUrl

/** Lays the page out as wide as a computer screen, then shrinks it to fit. */
private const val WIDE = "(function(){var m=document.querySelector('meta[name=viewport]')||document.head.appendChild(Object.assign(document.createElement('meta'),{name:'viewport'}));m.content='width=1200'})()"

/** Shows a website running on this phone. The page gets no access to the app, and other links open in the browser. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewTab(app: App, project: String, modifier: Modifier, askClaude: (String) -> Unit) {
    val slot = remember(project) { app.runner.slot(project) }
    var typed by rememberSaveable(project, slot.address) { mutableStateOf(slot.address.orEmpty()) }
    var view by remember { mutableStateOf<WebView?>(null) }
    var wide by rememberSaveable { mutableStateOf(false) }
    val wideNow by rememberUpdatedState(wide)
    var canGoBack by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    val problems = remember { mutableStateListOf<String>() }
    val focus = LocalFocusManager.current
    val go = { LocalUrl.of(typed)?.let { slot.address = it; view?.loadUrl(it) }; focus.clearFocus() }
    BackHandler(canGoBack) { view?.goBack() }
    LaunchedEffect(view, slot.address) { val v = view; val a = slot.address; if (v != null && a != null && v.url != a) v.loadUrl(a) }
    Column(modifier) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(typed, { typed = it }, Modifier.weight(1f), label = { Text("Address or port") }, singleLine = true, isError = typed.isNotBlank() && LocalUrl.of(typed) == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }))
            IconButton({ problems.clear(); if (view?.url == null) go() else view?.reload() }) { Icon(Icons.Default.Refresh, "Reload") }
            FilterChip(wide, { wide = !wide; view?.reload() }, { Text("Wide") })
        }
        if (typed.isNotBlank() && LocalUrl.of(typed) == null) Text("Preview only shows sites running on this phone, such as localhost:3000.", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.error)
        if (problems.isNotEmpty()) Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(problems.last(), Modifier.weight(1f), maxLines = 2, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            TextButton({ askClaude("The website at ${view?.url ?: typed} shows these errors:\n\n```\n${problems.joinToString("\n")}\n```\n\nFind the cause and fix it.") }) { Text("Ask Claude to fix") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (slot.address == null) Text("Start your site in the Run tab. It opens here when it's ready. You can also type its port.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        fun note(text: String) { if (text !in problems) problems += text.take(600); if (problems.size > 20) problems.removeAt(0) }
        AndroidView({ ctx ->
            WebView(ctx).apply {
                // Without this, Android tells the page it has no height, and anything sized "100%" disappears.
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundColor(android.graphics.Color.WHITE)
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                settings.allowFileAccess = false; settings.allowContentAccess = false
                settings.useWideViewPort = true; settings.loadWithOverviewMode = true
                settings.builtInZoomControls = true; settings.displayZoomControls = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                        if (!r.isForMainFrame || LocalUrl.of(r.url.toString()) != null) return false
                        if (r.hasGesture() && r.url.scheme in setOf("http", "https")) runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                        return true
                    }
                    override fun onPageStarted(v: WebView, url: String, icon: Bitmap?) { loading = true; problems.clear() }
                    override fun onPageFinished(v: WebView, url: String) { loading = false; canGoBack = v.canGoBack(); if (wideNow) v.evaluateJavascript(WIDE, null) }
                    override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) = note("${r.url}: ${e.description}")
                    override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, e: WebResourceResponse) { if (r.url.path != "/favicon.ico") note("${r.url}: ${e.statusCode} ${e.reasonPhrase}") }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                        if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR && "favicon.ico" !in m.message()) note("${m.message()} (${m.sourceId().substringAfterLast('/')}:${m.lineNumber()})")
                        return true
                    }
                }
                view = this
            }
        }, Modifier.weight(1f).fillMaxWidth(), onRelease = { it.destroy() })
    }
}

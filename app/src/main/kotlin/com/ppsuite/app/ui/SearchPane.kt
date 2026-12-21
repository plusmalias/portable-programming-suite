package com.ppsuite.app.ui

import kotlinx.coroutines.isActive
import kotlinx.coroutines.awaitCancellation
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ppsuite.app.App
import com.ppsuite.app.Projects
import com.ppsuite.core.Hit
import com.ppsuite.core.Search
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SearchPane(
    app: App,
    project: String,
    root: File,
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onOpenHit: (path: String, text: String, line: Int) -> Unit,
) {
    var hits by remember(project) { mutableStateOf<List<Hit>>(emptyList()) }
    var searching by remember(project) { mutableStateOf(false) }
    var truncated by remember(project) { mutableStateOf(false) }
    var error by remember(project) { mutableStateOf<String?>(null) }
    val requester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    BackHandler { onBack() }
    LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { requester.requestFocus() } }

    LaunchedEffect(project, query) {
        if (query.isBlank()) {
            hits = emptyList()
            searching = false
            truncated = false
            error = null
            return@LaunchedEffect
        }
        searching = true
        error = null
        delay(160)
        hits = emptyList()
        truncated = false
        try {
            withContext(Dispatchers.IO) {
                val p = app.linux.process(Search.command(query), Projects.guest(project)).start()
                // readLine() ignores cancellation, so a newer query kills this rg to end its output.
                val killer = launch { try { awaitCancellation() } finally { p.destroy() } }
                try {
                    p.outputStream.close()
                    var stderr = ""
                    val errReader = kotlin.concurrent.thread(name = "rg-stderr") {
                        stderr = runCatching { p.errorStream.bufferedReader().readText() }.getOrDefault("")
                    }
                    val found = ArrayList<Hit>()
                    var hitLimit = false
                    var lastEmit = System.nanoTime()
                    p.inputStream.bufferedReader().use { reader ->
                        while (true) {
                            ensureActive()
                            val raw = reader.readLine() ?: break
                            val hit = Search.parse(raw) ?: continue
                            found += hit
                            if (found.size >= Search.LIMIT) {
                                hitLimit = true
                                break
                            }
                            val now = System.nanoTime()
                            if (now - lastEmit >= 60_000_000L) {
                                val snapshot = found.toList()
                                withContext(Dispatchers.Main) { hits = snapshot }
                                lastEmit = now
                            }
                        }
                    }
                    if (hitLimit) runCatching { p.destroy() }
                    val code = p.waitFor()
                    errReader.join(500)
                    val all = found.toList()
                    withContext(Dispatchers.Main) {
                        hits = all
                        truncated = hitLimit
                        if (!hitLimit && code >= 2 && all.isEmpty()) {
                            error = stderr.trim().ifEmpty { "Search failed (exit code $code)" }
                        }
                    }
                } finally {
                    killer.cancel()
                    runCatching { p.destroy() }
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (isActive) error = t.message ?: "Search failed"
        } finally {
            // A replaced search leaves the flags to the one that replaced it.
            if (isActive) searching = false
        }
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to files") }
            OutlinedTextField(
                value = query,
                onValueChange = { onQueryChange(it); error = null },
                modifier = Modifier.weight(1f).focusRequester(requester),
                placeholder = { Text("Search in $project") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (query.isNotEmpty()) ({
                    IconButton({ onQueryChange("") }) { Icon(Icons.Default.Clear, "Clear search") }
                }) else null,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            )
        }
        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        else HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        error?.let {
            Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        when {
            query.isBlank() -> {
                Text(
                    "Type words or code to find matches across every file in $project. Files ignored by Git are skipped.",
                    Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            !searching && hits.isEmpty() && error == null -> {
                Text(
                    "No matches for \"$query\".",
                    Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                val fileCount = remember(hits) { hits.asSequence().map { it.path }.distinct().count() }
                if (hits.isNotEmpty()) {
                    val summary = if (truncated) {
                        "Showing first ${Search.LIMIT} matches across $fileCount ${if (fileCount == 1) "file" else "files"} — type more to narrow down"
                    } else {
                        "${hits.size} ${if (hits.size == 1) "match" else "matches"} in $fileCount ${if (fileCount == 1) "file" else "files"}"
                    }
                    Text(
                        summary,
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
                val highlightBg = MaterialTheme.colorScheme.primaryContainer
                val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    itemsIndexed(hits, key = { idx, h -> "${h.path}:${h.line}:$idx" }) { _, hit ->
                        val preview = remember(hit.text, hit.marks, highlightBg, highlightFg) {
                            buildAnnotatedString {
                                append(hit.text)
                                for (r in hit.marks) {
                                    val s = r.first.coerceIn(0, hit.text.length)
                                    val e = (r.last + 1).coerceIn(s, hit.text.length)
                                    if (e > s) addStyle(SpanStyle(background = highlightBg, color = highlightFg, fontWeight = FontWeight.SemiBold), s, e)
                                }
                            }
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    focus.clearFocus()
                                    scope.launch {
                                        val text = withContext(Dispatchers.IO) { Projects.readText(File(root, hit.path)) }
                                        if (text == null) {
                                            error = "${hit.path} isn't text, or it's too large to edit here."
                                        } else {
                                            error = null
                                            onOpenHit(hit.path, text, hit.line)
                                        }
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val folder = hit.path.substringBeforeLast('/', "")
                                val fileName = hit.path.substringAfterLast('/')
                                if (folder.isNotEmpty()) {
                                    Text(
                                        "$folder/",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                }
                                Text(
                                    fileName,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                                Text(
                                    ":${hit.line}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                )
                            }
                            Text(preview, style = mono, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        }
    }
}

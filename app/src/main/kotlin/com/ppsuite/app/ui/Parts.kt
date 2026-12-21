package com.ppsuite.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.ppsuite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 18.sp)

@Composable
fun ScreenHeader(title: String, back: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    BackHandler(onBack = back)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
            actions()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** Added and removed lines carry a dedicated + / - gutter and scroll horizontally without truncating approvals. */
@Composable
fun DiffView(lines: List<DiffLine>, modifier: Modifier = Modifier, limit: Int = 60) {
    var all by remember(lines) { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape),
    ) {
        val minWidth = maxWidth
        val shown = if (all || limit >= lines.size) lines else lines.take(limit)
        Column(Modifier.fillMaxWidth()) {
            if (lines.isEmpty()) {
                Text("No changes", Modifier.padding(10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                SelectionContainer {
                    Column(
                        Modifier
                            .horizontalScroll(rememberScrollState())
                            // Measuring every row twice is fine for a few hundred lines, not thousands.
                            .then(if (shown.size <= 400) Modifier.width(IntrinsicSize.Max) else Modifier)
                            .widthIn(min = minWidth)
                            .padding(vertical = 4.dp),
                    ) {
                        for (l in shown) {
                            val (sign, bg, signColor) = when (l.kind) {
                                LineKind.ADDED -> Triple("+", addedColor(), MaterialTheme.colorScheme.primary)
                                LineKind.REMOVED -> Triple("-", removedColor(), MaterialTheme.colorScheme.error)
                                LineKind.SAME -> Triple(" ", Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant)
                                LineKind.GAP -> Triple("⋯", MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(
                                Modifier.fillMaxWidth().background(bg).padding(vertical = if (l.kind == LineKind.GAP) 3.dp else 1.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    sign,
                                    Modifier.width(24.dp).padding(start = 8.dp),
                                    style = mono.copy(fontWeight = FontWeight.Bold),
                                    color = signColor,
                                    softWrap = false,
                                )
                                Text(
                                    l.text,
                                    Modifier.padding(end = 12.dp),
                                    style = mono,
                                    color = if (l.kind == LineKind.GAP) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
            if (!all && lines.size > limit) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                TextButton({ all = true }, Modifier.fillMaxWidth()) {
                    Text("Show ${lines.size - limit} more lines")
                }
            }
        }
    }
}

@Composable
fun CodeBox(text: String, language: String = "", modifier: Modifier = Modifier, copy: Boolean = true) {
    val context = LocalContext.current
    var copied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    val doCopy = {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", text))
        copied = true
    }
    val shape = RoundedCornerShape(8.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = shape,
    ) {
        if (copy && language.isNotBlank()) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(language, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(doCopy, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) {
                        Icon(if (copied) Icons.Default.Check else Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (copied) "Copied" else "Copy", style = MaterialTheme.typography.labelMedium)
                    }
                }
                SelectionContainer {
                    Text(
                        text,
                        Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                        style = mono,
                        color = MaterialTheme.colorScheme.onSurface,
                        softWrap = false,
                    )
                }
            }
        } else {
            Box(Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Text(
                        text,
                        Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 12.dp, end = if (copy) 44.dp else 12.dp, top = 10.dp, bottom = 10.dp),
                        style = mono,
                        color = MaterialTheme.colorScheme.onSurface,
                        softWrap = false,
                    )
                }
                if (copy) {
                    IconButton(
                        onClick = doCopy,
                        modifier = Modifier.align(Alignment.TopEnd).size(36.dp),
                    ) {
                        Icon(
                            if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = if (copied) "Copied" else "Copy code",
                            modifier = Modifier.size(16.dp),
                            tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun styled(text: String): AnnotatedString {
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val codeFg = MaterialTheme.colorScheme.onSurface
    return buildAnnotatedString {
        for ((style, t) in Markdown.inline(text)) withStyle(when (style) {
            Markdown.Style.PLAIN -> SpanStyle()
            Markdown.Style.BOLD -> SpanStyle(fontWeight = FontWeight.SemiBold)
            Markdown.Style.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
            Markdown.Style.CODE -> SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, color = codeFg, fontSize = 13.5.sp)
        }) { append(t) }
    }
}

@Composable
fun MarkdownView(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { Markdown.parse(text) }
    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (b in blocks) when (b) {
                is Block.Paragraph -> Text(styled(b.text))
                is Block.Heading -> Text(styled(b.text), style = if (b.level <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall)
                is Block.Bullet -> Row(Modifier.padding(start = (b.indent * 16).dp)) { Text(b.marker, Modifier.widthIn(min = 20.dp)); Text(styled(b.text)) }
                is Block.Code -> CodeBox(b.text, b.language)
                is Block.Table -> {
                    val colCount = b.rows.maxOfOrNull { it.size } ?: 0
                    val widths = remember(b.rows) {
                        (0 until colCount).map { col ->
                            val longest = b.rows.maxOfOrNull { r -> r.getOrNull(col)?.length ?: 0 } ?: 0
                            (longest * 8 + 24).dp.coerceIn(88.dp, 240.dp)
                        }
                    }
                    Column(Modifier.horizontalScroll(rememberScrollState())) {
                        b.rows.forEachIndexed { i, r ->
                            Row {
                                for (col in 0 until colCount) {
                                    Text(
                                        styled(r.getOrNull(col).orEmpty()),
                                        Modifier.width(widths[col]).widthIn(min = 88.dp, max = 240.dp).padding(6.dp),
                                        fontWeight = if (i == 0) FontWeight.SemiBold else null,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Confirm(title: String, text: String, yes: String, onYes: () -> Unit, onNo: () -> Unit, danger: Boolean = false) = AlertDialog(
    onDismissRequest = onNo, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onYes, colors = if (danger) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.textButtonColors()) { Text(yes) } },
    dismissButton = { TextButton(onNo) { Text("Cancel") } },
)

@Composable
fun GitNameDialog(app: com.ppsuite.app.App, saved: () -> Unit, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var loaded by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (!loaded) {
            val existing = withContext(Dispatchers.IO) { runCatching { app.projects.gitUser() }.getOrNull() }
            if (existing != null) {
                if (name.isBlank()) name = existing.first
                if (email.isBlank()) email = existing.second
            }
            loaded = true
        }
    }
    AlertDialog(
        onDismissRequest = close,
        modifier = Modifier.imePadding(),
        properties = DialogProperties(decorFitsSystemWindows = false),
        title = { Text("Your name in Git") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("These are saved in every commit. Anyone who can see the repository can see them.")
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    email,
                    { email = it },
                    label = { Text("Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { app.projects.setGitUser(name, email) } }
                            .onSuccess { saved() }
                            .onFailure { error = it.message }
                    }
                },
                enabled = name.isNotBlank() && email.contains("@"),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

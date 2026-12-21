package com.ppsuite.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ppsuite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 18.sp)

/** Added and removed lines also carry + and -, so colour isn't the only sign. */
@Composable
fun DiffView(lines: List<DiffLine>, modifier: Modifier = Modifier, limit: Int = 60) {
    var all by remember(lines) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(vertical = 4.dp)) {
        for (l in if (all) lines else lines.take(limit)) {
            val (sign, bg) = when (l.kind) {
                LineKind.ADDED -> "+" to addedColor(); LineKind.REMOVED -> "-" to removedColor()
                LineKind.SAME -> " " to Color.Transparent; LineKind.GAP -> "⋯" to Color.Transparent
            }
            Text("$sign ${l.text}", Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp), style = mono,
                color = if (l.kind == LineKind.GAP) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        }
        if (!all && lines.size > limit) TextButton({ all = true }) { Text("Show ${lines.size - limit} more lines") }
        if (lines.isEmpty()) Text("No changes", Modifier.padding(8.dp))
    }
}

@Composable
fun CodeBox(text: String, language: String = "", modifier: Modifier = Modifier, copy: Boolean = true) {
    val context = LocalContext.current
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        if (copy) Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(language, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", text)) }) { Text("Copy") }
        }
        SelectionContainer { Text(text, Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = if (copy) 0.dp else 10.dp, bottom = 10.dp), style = mono, softWrap = false) }
    }
}

@Composable
private fun styled(text: String): AnnotatedString {
    val code = MaterialTheme.colorScheme.surfaceContainerHigh
    return buildAnnotatedString {
        for ((style, t) in Markdown.inline(text)) withStyle(when (style) {
            Markdown.Style.PLAIN -> SpanStyle()
            Markdown.Style.BOLD -> SpanStyle(fontWeight = FontWeight.SemiBold)
            Markdown.Style.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
            Markdown.Style.CODE -> SpanStyle(fontFamily = FontFamily.Monospace, background = code, fontSize = 14.sp)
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
                is Block.Table -> Column(Modifier.horizontalScroll(rememberScrollState())) {
                    b.rows.forEachIndexed { i, r ->
                        Row { for (c in r) Text(styled(c), Modifier.width(140.dp).padding(6.dp), fontWeight = if (i == 0) FontWeight.SemiBold else null, style = MaterialTheme.typography.bodyMedium) }
                        HorizontalDivider()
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
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(close, title = { Text("Your name in Git") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("These are saved in every commit. Anyone who can see the repository can see them.")
        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
        OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } }, confirmButton = { TextButton({ scope.launch {
        withContext(Dispatchers.IO) { runCatching { app.projects.setGitUser(name, email) } }.onSuccess { saved() }.onFailure { error = it.message }
    } }, enabled = name.isNotBlank() && email.contains("@")) { Text("Save") } }, dismissButton = { TextButton(close) { Text("Cancel") } })
}

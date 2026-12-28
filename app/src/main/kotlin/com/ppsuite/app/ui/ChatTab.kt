package com.ppsuite.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.App
import com.ppsuite.app.Attachments
import com.ppsuite.app.Chat
import com.ppsuite.app.SavedChat
import com.ppsuite.app.Voice
import com.ppsuite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val pretty = Json { prettyPrint = true }
private val dateSuffix = Regex("-\\d{8}(?=\\[|$)")

private fun shortModel(model: String): String =
    model.removePrefix("claude-").replace(dateSuffix, "")

private fun formatCost(usd: Double): String =
    if (usd < 0.01) String.format(Locale.US, "$%.3f", usd) else String.format(Locale.US, "$%.2f", usd)

@Composable
fun ChatTab(app: App, chat: Chat, signIn: () -> Unit, modifier: Modifier = Modifier) {
    val account by app.account.collectAsStateWithLifecycle()
    val models by app.settings.models.collectAsStateWithLifecycle()
    val model by chat.model.collectAsStateWithLifecycle()
    // Kept with the app, so picking a photo and turning the phone doesn't lose it.
    val attached = remember(chat.project) { chat.attached }
    var attachError by remember { mutableStateOf<String?>(null) }
    var attaching by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    val s by chat.state.collectAsStateWithLifecycle()
    var draft by rememberSaveable(chat.project) { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val voice = remember(chat.project) { Voice(context.applicationContext) { draft = it } }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) voice.start(draft) else voice.refused() }
    DisposableEffect(voice) { onDispose { voice.cancel() } }
    // Never listen while the app is out of sight.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { voice.cancel() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            attaching = true; attachError = null
            val room = (Attachments.MOST - attached.size).coerceAtLeast(0)
            if (uris.size > room) attachError = "Up to ${Attachments.MOST} files can go with one message."
            for (u in uris.take(room)) withContext(Dispatchers.IO) { runCatching { app.attachments.take(chat.project, u) } }.onSuccess { attached += it }.onFailure { attachError = it.message ?: "That file can't be read" }
            attaching = false
        }
    }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var history by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scrolledUp by remember { derivedStateOf { list.firstVisibleItemIndex > 1 } }
    val ask = s.pending.firstOrNull()
    LaunchedEffect(ask != null) { if (ask != null && voice.listening) voice.cancel() }
    LaunchedEffect(s.items.lastOrNull() is ChatItem.User) { if (s.items.lastOrNull() is ChatItem.User) list.scrollToItem(0) }
    BoxWithConstraints(modifier) { val room = maxHeight; val small = room < SMALL; Column(Modifier.fillMaxSize()) {
        if (!small) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                ModeMenu(s.mode, chat::setMode)
                Spacer(Modifier.width(6.dp))
                ModelMenu(models, model) { chat.setModel(it) }
                val meta = buildList {
                    s.model?.takeIf { it.isNotBlank() }?.let { add(shortModel(it)) }
                    // People on a plan don't pay this. It only tells them something wrong.
                    s.costUsd?.takeIf { it > 0.0 && account?.plan == null }?.let { add(formatCost(it)) }
                }.joinToString(" · ")
                Text(meta, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ history = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("Old chats") }
                TextButton({ chat.newChat() }, enabled = s.items.isNotEmpty() && !s.busy, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("New chat") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Newest first in a reversed list keeps the latest text in view while it arrives.
            LazyColumn(Modifier.fillMaxSize(), list, reverseLayout = true, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)) {
                if (s.busy && s.pending.isEmpty()) item { Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Working", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
                items(s.items.size) { i ->
                    when (val item = s.items[s.items.size - 1 - i]) {
                        is ChatItem.User -> Box(Modifier.fillMaxWidth().padding(start = 40.dp), Alignment.CenterEnd) {
                            Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = RoundedCornerShape(16.dp)) {
                                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onPrimaryContainer) {
                                    // Shown exactly as typed: Markdown would turn __init__ bold and drop * and _.
                                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                        if (item.pictures > 0) Text(if (item.pictures == 1) "1 photo" else "${item.pictures} photos", style = MaterialTheme.typography.labelMedium)
                                        if (item.text.isNotBlank()) SelectionContainer { Text(item.text) }
                                    }
                                }
                            }
                        }
                        is ChatItem.Assistant -> {
                            val next = if (i == 0) null else s.items[s.items.size - i]
                            // Once per answer, under its end.
                            val end = !item.live && (next is ChatItem.User || next == null && !s.busy)
                            Column { MarkdownView(item.text); if (end && canReport) TextButton({ report = item.text }, contentPadding = PaddingValues(0.dp), modifier = Modifier.height(32.dp)) { Text("Report", style = MaterialTheme.typography.labelMedium) } }
                        }
                        is ChatItem.Tool -> ToolCard(chat, item, item.id in expanded) { expanded = if (item.id in expanded) expanded - item.id else expanded + item.id }
                        is ChatItem.Notice -> Column {
                            Text(item.text, color = if (item.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            if (item.isError && (item.text.contains("/login") || item.text.contains("auth", true))) Button(signIn) { Text("Sign in") }
                        }
                    }
                }
                if (s.items.isEmpty()) item {
                    Text("Ask Claude to build, fix or explain something in ${chat.project}. ${if (s.mode == PermissionMode.ASK) "It asks before it changes files or runs commands." else ""}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (scrolledUp) {
                Surface(
                    onClick = { scope.launch { list.animateScrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    tonalElevation = 3.dp,
                    shadowElevation = 3.dp,
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Jump to latest", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        if (ask != null) ApprovalPanel(chat, ask, s.pending.size, s.busy, small, (room * if (small) 0.35f else 0.48f).coerceAtMost(340.dp))
        voice.error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        attachError?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        if (ask == null && (attached.isNotEmpty() || attaching)) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (a in attached.toList()) InputChip(true, { attached.remove(a) }, { Text(a.name, Modifier.widthIn(max = 160.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }, trailingIcon = { Icon(Icons.Default.Close, "Remove ${a.name}", Modifier.size(16.dp)) })
            if (attaching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        // Hide the composer while an approval or question is pending so inputs never compete.
        if (ask == null) Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
            IconButton({ pick.launch(arrayOf("image/*", "*/*")) }, Modifier.size(52.dp), enabled = !attaching && attached.size < Attachments.MOST) { Icon(Icons.Default.AttachFile, "Add photos or files") }
            OutlinedTextField(draft, { voice.cancel(); draft = it }, Modifier.weight(1f), placeholder = { Text(if (voice.listening) "Listening" else "Message Claude") }, maxLines = 6, shape = RoundedCornerShape(20.dp),
                trailingIcon = {
                    IconButton({
                        if (voice.listening) voice.stop()
                        else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) voice.start(draft)
                        else askMic.launch(Manifest.permission.RECORD_AUDIO)
                    }) { Icon(if (voice.listening) Icons.Default.MicOff else Icons.Default.Mic, if (voice.listening) "Stop listening" else "Speak your message", tint = if (voice.listening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                })
            Spacer(Modifier.width(8.dp))
            if (s.busy) FilledTonalIconButton({ chat.interrupt() }, Modifier.size(52.dp)) { Icon(Icons.Default.Stop, "Stop Claude") }
            if (!s.busy || draft.isNotBlank() || attached.isNotEmpty()) FilledIconButton({ voice.cancel(); chat.send(draft.trim(), attached.toList()); draft = ""; attached.clear(); attachError = null }, Modifier.size(52.dp), enabled = !attaching && (draft.isNotBlank() || attached.isNotEmpty())) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    } }
    if (history) HistoryDialog(chat) { history = false }
    report?.let { ReportDialog(it) { report = null } }
}

@Composable
private fun ModelMenu(models: List<ModelChoice>, now: String, set: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip({ open = true }, { Text((models.firstOrNull { it.value == now }?.label ?: now).substringBefore(" ("), maxLines = 1) })
        DropdownMenu(open, { open = false }) {
            for (m in models) DropdownMenuItem({ Column {
                Text(m.label)
                // The last part is the price for people who pay by use. Everyone else would misread it.
                m.detail.substringBefore(" · $").takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } }, { set(m.value); open = false })
        }
    }
}

@Composable
private fun ModeMenu(mode: PermissionMode, set: (PermissionMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip({ open = true }, { Text(mode.label, maxLines = 1) })
        DropdownMenu(open, { open = false }) {
            for (m in PermissionMode.entries) DropdownMenuItem({ Column {
                Text(m.label)
                Text(when (m) {
                    PermissionMode.ASK -> "Asks before changing files or running commands"
                    PermissionMode.ACCEPT_EDITS -> "Changes files freely, asks before most commands"
                    PermissionMode.PLAN -> "Looks around and writes a plan, changes nothing"
                    PermissionMode.AUTO -> "Works without asking. A safety check blocks risky actions, but it can miss some"
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }, { set(m); open = false })
        }
    }
}

private fun toolIcon(name: String): ImageVector = when (name) {
    "Bash" -> Icons.Default.Terminal
    "Write", "Edit", "MultiEdit", "NotebookEdit" -> Icons.Default.Edit
    "Read" -> Icons.Default.Visibility
    "Glob", "Grep", "WebSearch", "WebFetch" -> Icons.Default.Search
    "ExitPlanMode" -> Icons.Default.Checklist
    Questions.TOOL -> Icons.AutoMirrored.Filled.HelpOutline
    else -> Icons.Default.Build
}

@Composable
private fun ToolCard(chat: Chat, t: ChatItem.Tool, open: Boolean, toggle: () -> Unit) {
    val waiting = t.approval?.decision == Decision.WAITING
    val status = when {
        waiting -> "Waiting for you"
        t.approval?.decision == Decision.DENIED -> "Denied"
        t.approval?.decision == Decision.EXPIRED && t.result == null -> "Not answered"
        t.isError -> "Failed"
        t.result != null -> "Done"
        t.stopped -> "Didn't finish"
        else -> "Running"
    }
    val running = status == "Running"
    val bad = t.isError || status == "Denied"
    Surface(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        border = if (waiting) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    toolIcon(t.name),
                    contentDescription = t.name,
                    modifier = Modifier.size(16.dp),
                    tint = if (waiting) MaterialTheme.colorScheme.primary else if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Text(chat.toolTitle(t.name, t.input), Modifier.weight(1f), style = if (t.name == "Bash") mono else MaterialTheme.typography.bodyMedium, maxLines = if (open) 6 else 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(8.dp))
                if (running) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                if (waiting) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = RoundedCornerShape(999.dp)) {
                        Text(status, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    Text(status, style = MaterialTheme.typography.labelMedium, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(4.dp))
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open) "Hide details" else "Show details", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val desc = t.approval?.description?.trim()?.takeIf { it.isNotEmpty() && (t.name != "Bash" || it != t.input.str("description")?.trim()) }
                if (desc != null) Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ToolDetail(chat, t, inApproval = false)
                if (!t.result.isNullOrBlank()) CodeBox(t.result!!.let { if (it.length > 20_000) it.take(20_000) + "\n[cut off here]" else it }, "Result")
            }
        }
    }
}

/** Shows everything the tool was given. An approval must never hide part of what it approves. */
@Composable
private fun ToolDetail(chat: Chat, t: ChatItem.Tool, inApproval: Boolean = false) {
    val diff = remember(t.id, t.input) { chat.diff(t) }
    // Approvals show far more, but not unbounded: thousands of rows at once freeze the screen. "Show more" reveals the rest.
    val limit = if (inApproval) 2_000 else 60
    when {
        diff != null -> {
            if (t.input["replace_all"].toString() == "true") Text("Replaces every match in the file", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DiffView(diff, limit = limit)
        }
        t.name == "Bash" -> {
            t.input.str("description")?.takeIf { it.isNotBlank() }?.let { Text(it) }
            SelectionContainer { Text(t.input.str("command").orEmpty(), style = mono) }
        }
        t.name == "ExitPlanMode" && t.input.str("plan") != null -> MarkdownView(t.input.str("plan")!!)
        t.name == Questions.TOOL -> for (q in Questions.parse(t.input)) Text(q.text)
        t.input.isNotEmpty() -> SelectionContainer { Text(pretty.encodeToString(JsonObject.serializer(), t.input), style = mono) }
    }
}

@Composable
private fun ApprovalStopButton(small: Boolean = false, onStop: () -> Unit) {
    // Sideways, a full-height text button would squeeze Allow and Deny off the panel.
    if (small) { IconButton(onStop, Modifier.size(32.dp)) { Icon(Icons.Default.Stop, "Stop Claude", tint = MaterialTheme.colorScheme.error) }; return }
    TextButton(onStop, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
        Icon(Icons.Default.Stop, "Stop Claude", Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Stop")
    }
}

@Composable
private fun ApprovalPanel(chat: Chat, t: ChatItem.Tool, count: Int, busy: Boolean, small: Boolean, detail: Dp) {
    val a = t.approval ?: return
    val questions = remember(a.requestId) { if (t.name == Questions.TOOL) Questions.parse(a.input) else emptyList() }
    val bashDesc = if (t.name == "Bash") a.input.str("description")?.trim() else null
    val extraDesc = a.description?.trim()?.takeIf { it.isNotEmpty() && it != bashDesc }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), tonalElevation = 4.dp) {
        Column(Modifier.fillMaxWidth().padding(if (small) 8.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (small) 6.dp else 12.dp)) {
            if (questions.isNotEmpty()) {
                if (busy || count > 1) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Question" + if (count > 1) "  (1 of $count)" else "", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (busy) ApprovalStopButton(small) { chat.interrupt() }
                    }
                }
                if (extraDesc != null) Text(extraDesc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                QuestionForm(chat, a, questions, detail)
                return@Column
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (t.name) {
                        "Bash" -> "Run this command?"
                        "Write", "Edit" -> chat.toolTitle(t.name, a.input) + "?"
                        "ExitPlanMode" -> "Go ahead with this plan?"
                        else -> "Allow ${t.name}?"
                    } + if (count > 1) "  (1 of $count)" else "",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (busy) ApprovalStopButton(small) { chat.interrupt() }
            }
            Column(Modifier.heightIn(max = detail).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (extraDesc != null) Text(extraDesc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ToolDetail(chat, t.copy(input = a.input), inApproval = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ chat.answer(a.requestId, false) }, Modifier.weight(1f).height(52.dp)) { Text(if (t.name == "ExitPlanMode") "Keep planning" else "Deny") }
                Button({ chat.answer(a.requestId, true) }, Modifier.weight(1f).height(52.dp)) { Text(if (t.name == "ExitPlanMode") "Go ahead" else "Allow") }
            }
        }
    }
}

@Composable
private fun QuestionForm(chat: Chat, a: Approval, questions: List<Question>, detail: Dp) {
    val picked = remember(a.requestId) { mutableStateMapOf<String, List<String>>() }
    val typed = remember(a.requestId) { mutableStateMapOf<String, String>() }
    Column(Modifier.heightIn(max = detail).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (q in questions) {
            Text(q.text, style = MaterialTheme.typography.titleMedium)
            for (c in q.choices) {
                val on = c.label in picked[q.text].orEmpty()
                Surface(onClick = {
                    typed.remove(q.text)
                    val now = picked[q.text].orEmpty()
                    picked[q.text] = if (!q.multi) listOf(c.label) else if (on) now - c.label else now + c.label
                }, color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp)) { Text(if (on) "✓" else "", Modifier.width(22.dp)); Column {
                        Text(c.label); c.description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    } }
                }
            }
            OutlinedTextField(typed[q.text].orEmpty(), { typed[q.text] = it; picked.remove(q.text) }, Modifier.fillMaxWidth(), placeholder = { Text("Or type your own answer") })
        }
    }
    fun answers() = questions.associate { q -> q.text to (typed[q.text]?.trim()?.takeIf { it.isNotEmpty() }?.let(::listOf) ?: picked[q.text].orEmpty()) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ chat.answer(a.requestId, false) }, Modifier.weight(1f).height(52.dp)) { Text("Skip") }
        Button({ chat.answer(a.requestId, true, Questions.answer(a.input, answers())) }, Modifier.weight(1f).height(52.dp), enabled = answers().values.all { it.isNotEmpty() }) { Text("Answer") }
    }
}

@Composable
private fun HistoryDialog(chat: Chat, close: () -> Unit) {
    var chats by remember { mutableStateOf<List<SavedChat>?>(null) }
    LaunchedEffect(Unit) { chats = withContext(Dispatchers.IO) { chat.saved() } }
    AlertDialog(close, confirmButton = { TextButton(close) { Text("Close") } }, title = { Text("Old chats") }, text = {
        LazyColumn {
            val c = chats
            if (c == null) item { Text("Loading") } else if (c.isEmpty()) item { Text("No chats in this project yet.") }
            else items(c.size) { i ->
                Column(Modifier.fillMaxWidth().clickable { chat.openSaved(c[i].id); close() }.padding(vertical = 10.dp)) {
                    Text(c[i].title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(c[i].time)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    })
}

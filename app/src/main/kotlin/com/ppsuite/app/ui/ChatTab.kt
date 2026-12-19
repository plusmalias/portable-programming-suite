package com.ppsuite.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.Chat
import com.ppsuite.app.SavedChat
import com.ppsuite.app.Voice
import com.ppsuite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.text.DateFormat
import java.util.Date

private val pretty = Json { prettyPrint = true }

@Composable
fun ChatTab(chat: Chat, signIn: () -> Unit, modifier: Modifier = Modifier) {
    val s by chat.state.collectAsStateWithLifecycle()
    var draft by rememberSaveable(chat.project) { mutableStateOf("") }
    val context = LocalContext.current
    val voice = remember(chat.project) { Voice(context.applicationContext) { draft = it } }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) voice.start(draft) else voice.refused() }
    DisposableEffect(voice) { onDispose { voice.cancel() } }
    // Never listen while the app is out of sight.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { voice.cancel() }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var history by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(s.items.lastOrNull() is ChatItem.User) { if (s.items.lastOrNull() is ChatItem.User) list.scrollToItem(0) }
    BoxWithConstraints(modifier) { val room = maxHeight; val small = room < SMALL; Column(Modifier.fillMaxSize()) {
        if (!small) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ModeMenu(s.mode, chat::setMode)
            Spacer(Modifier.weight(1f))
            TextButton({ history = true }) { Text("Old chats") }
            TextButton({ chat.newChat() }, enabled = s.items.isNotEmpty() && !s.busy) { Text("New chat") }
        }
        // Newest first in a reversed list keeps the latest text in view while it arrives.
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, reverseLayout = true, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)) {
            if (s.busy && s.pending.isEmpty()) item { Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Working", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            items(s.items.size) { i ->
                when (val item = s.items[s.items.size - 1 - i]) {
                    is ChatItem.User -> Box(Modifier.fillMaxWidth().padding(start = 40.dp), Alignment.CenterEnd) {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(16.dp)) { Text(item.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                    }
                    is ChatItem.Assistant -> MarkdownView(item.text)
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
        val ask = s.pending.firstOrNull()
        if (ask != null) ApprovalPanel(chat, ask, s.pending.size, small, (room * 0.45f).coerceAtMost(320.dp))
        voice.error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        // When it's tight, answering comes first.
        if (ask == null || !small) Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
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
            if (!s.busy || draft.isNotBlank()) FilledIconButton({ voice.cancel(); chat.send(draft.trim()); draft = "" }, Modifier.size(52.dp), enabled = draft.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    } }
    if (history) HistoryDialog(chat) { history = false }
}

@Composable
private fun ModeMenu(mode: PermissionMode, set: (PermissionMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip({ open = true }, { Text(mode.label) })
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

@Composable
private fun ToolCard(chat: Chat, t: ChatItem.Tool, open: Boolean, toggle: () -> Unit) {
    val status = when {
        t.approval?.decision == Decision.WAITING -> "Waiting for you"
        t.approval?.decision == Decision.DENIED -> "Denied"
        t.approval?.decision == Decision.EXPIRED && t.result == null -> "Not answered"
        t.isError -> "Failed"
        t.result != null -> "Done"
        t.stopped -> "Didn't finish"
        else -> "Running"
    }
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp)) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(chat.toolTitle(t.name, t.input), Modifier.weight(1f), style = if (t.name == "Bash") mono else MaterialTheme.typography.bodyMedium, maxLines = if (open) 6 else 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(10.dp))
                Text(status, style = MaterialTheme.typography.labelMedium, color = if (t.isError || status == "Denied") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolDetail(chat, t)
                if (!t.result.isNullOrBlank()) CodeBox(t.result!!.let { if (it.length > 20_000) it.take(20_000) + "\n[cut off here]" else it }, "Result")
            }
        }
    }
}

/** Shows everything the tool was given. An approval must never hide part of what it approves. */
@Composable
private fun ToolDetail(chat: Chat, t: ChatItem.Tool) {
    val diff = remember(t.id, t.input) { chat.diff(t) }
    when {
        diff != null -> { if (t.input["replace_all"].toString() == "true") Text("Replaces every match in the file"); DiffView(diff) }
        t.name == "Bash" -> { t.input.str("description")?.let { Text(it) }; Text(t.input.str("command").orEmpty(), style = mono) }
        t.name == "ExitPlanMode" && t.input.str("plan") != null -> MarkdownView(t.input.str("plan")!!)
        t.name == Questions.TOOL -> for (q in Questions.parse(t.input)) Text(q.text)
        t.input.isNotEmpty() -> Text(pretty.encodeToString(JsonObject.serializer(), t.input), style = mono)
    }
}

@Composable
private fun ApprovalPanel(chat: Chat, t: ChatItem.Tool, count: Int, small: Boolean, detail: Dp) {
    val a = t.approval ?: return
    val questions = remember(a.requestId) { if (t.name == Questions.TOOL) Questions.parse(a.input) else emptyList() }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), tonalElevation = 4.dp) {
        Column(Modifier.fillMaxWidth().padding(if (small) 8.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (small) 6.dp else 12.dp)) {
            if (questions.isNotEmpty()) { QuestionForm(chat, a, questions, detail); return@Column }
            Text(when (t.name) { "Bash" -> "Run this command?"; "Write", "Edit" -> chat.toolTitle(t.name, t.input) + "?"; "ExitPlanMode" -> "Go ahead with this plan?"; else -> "Allow ${t.name}?" } + if (count > 1) "  (1 of $count)" else "",
                style = MaterialTheme.typography.titleMedium)
            Column(Modifier.heightIn(max = detail).verticalScroll(rememberScrollState())) { ToolDetail(chat, t.copy(input = a.input)) }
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

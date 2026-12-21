package com.ppsuite.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.App
import com.ppsuite.app.ProjectInfo
import com.ppsuite.app.Projects
import com.ppsuite.core.GitFailure
import com.ppsuite.core.GitProblem
import com.ppsuite.core.Template
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProjectsScreen(app: App, modifier: Modifier, open: (String) -> Unit, signIn: () -> Unit, terminal: () -> Unit, tools: () -> Unit, gitHub: () -> Unit) {
    val account by app.account.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var names by remember { mutableStateOf<List<String>?>(null) }
    var info by remember { mutableStateOf<Map<String, ProjectInfo>?>(null) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var input by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var template by rememberSaveable { mutableStateOf(Template.BLANK) }
    var needsGitHub by remember { mutableStateOf(false) }
    var gitMissing by remember { mutableStateOf(false) }
    suspend fun refresh() {
        names = withContext(Dispatchers.IO) { app.projects.names() }
        info = withContext(Dispatchers.IO) { runCatching { app.projects.info() }.getOrNull() }
        gitMissing = withContext(Dispatchers.IO) { runCatching { app.projects.gitUser() == null }.getOrDefault(false) }
    }
    LaunchedEffect(Unit) { app.checkAccount(); refresh() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        val name = target
        if (uri != null && name != null) app.scope.launch {
            message = runCatching { context.contentResolver.openOutputStream(uri)!!.use { app.projects.export(name, it) } }.fold({ "Exported $name" }, { "Export failed: ${it.message}" })
        }
    }
    fun go(work: () -> String) = scope.launch {
        busy = true; error = null; needsGitHub = false
        runCatching { withContext(Dispatchers.IO) { work() } }.onSuccess { dialog = null; input = ""; template = Template.BLANK; open(it) }.onFailure { error = it.message; needsGitHub = (it as? GitFailure)?.problem == GitProblem.SIGN_IN }
        busy = false
    }
    Column(modifier.padding(horizontal = 16.dp)) {
        Text("Projects", Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.headlineMedium)
        val a = account
        if (a != null && a.loggedIn) Text(listOfNotNull(a.email, a.plan?.replaceFirstChar(Char::uppercase)).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (a != null && !a.loggedIn) Button(signIn, Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text("Sign in to Claude") }
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ error = null; dialog = "new" }) { Text("New") }
            OutlinedButton({ error = null; dialog = "clone" }) { Text("Clone") }
            OutlinedButton(terminal) { Text("Terminal") }
            TextButton(tools) { Text("Tools") }
        }
        if (gitMissing) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Git needs your name and email before it can save commits.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton({ error = null; dialog = "git" }) { Text("Add") }
        }
        message?.let { Text(it, Modifier.padding(vertical = 4.dp)) }
        LazyColumn(Modifier.weight(1f)) {
            items(names.orEmpty(), key = { it }) { n ->
                var menu by remember { mutableStateOf(false) }
                ListItem({ Text(n) }, Modifier.clickable { open(n) }, supportingContent = { Text(info?.let { (it[n] ?: ProjectInfo(n)).summary } ?: " ") }, trailingContent = {
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More for $n") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Export as zip") }, { menu = false; target = n; export.launch("$n.zip") })
                            DropdownMenuItem({ Text("Delete") }, { menu = false; target = n; dialog = "delete" })
                        }
                    }
                })
            }
            if (names?.isEmpty() == true) item { Text("No projects yet. Start a new one, or clone one from GitHub.", Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    when (dialog) {
        "new", "clone" -> {
            val clone = dialog == "clone"
            // Shrinks above the keyboard, so the buttons stay in reach.
            AlertDialog({ if (!busy) dialog = null }, modifier = Modifier.imePadding(), properties = DialogProperties(decorFitsSystemWindows = false), title = { Text(if (clone) "Clone a repository" else "New project") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(input, { input = it; error = null }, label = { Text(if (clone) "Link, or owner/name on GitHub" else "Name") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = if (clone) KeyboardType.Uri else KeyboardType.Ascii), isError = error != null, enabled = !busy)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (clone && needsGitHub) TextButton({ dialog = null; gitHub() }) { Text("GitHub account") }
                if (!clone) for (t in Template.entries) Row(Modifier.fillMaxWidth().selectable(t == template, enabled = !busy, role = Role.RadioButton) { template = t }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(t == template, null); Spacer(Modifier.width(12.dp))
                    Column { Text(t.label); Text(t.detail + if (t.later) ". Building it on the phone comes in a later update" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            } }, confirmButton = { TextButton({ go { if (clone) app.projects.clone(input) else input.trim().also { app.projects.create(it, template) } } }, enabled = !busy && input.isNotBlank()) { Text(if (clone) "Clone" else "Create") } },
                dismissButton = { TextButton({ dialog = null }, enabled = !busy) { Text("Cancel") } })
        }
        "git" -> GitNameDialog(app, { dialog = null; gitMissing = false }) { dialog = null }
        "delete" -> target?.let { n ->
            Confirm("Delete $n?", "This permanently deletes the project from this phone. ${(info?.get(n) ?: ProjectInfo(n)).summary}.", "Delete", {
                dialog = null
                scope.launch { app.closeProject(n); message = withContext(Dispatchers.IO) { runCatching { app.projects.delete(n) } }.exceptionOrNull()?.message; refresh() }
            }, { dialog = null }, danger = true)
        }
    }
}

/** Below this height, headers give way to the content. */
val SMALL = 320.dp

@Composable
fun ProjectScreen(app: App, name: String, modifier: Modifier, back: () -> Unit, signIn: () -> Unit, gitHub: () -> Unit, antigravity: () -> Unit) {
    var tab by rememberSaveable(name) { mutableIntStateOf(0) }
    val chat = remember(name) { app.chats.of(name) }
    LaunchedEffect(name) { chat.clearNotification() }
    BoxWithConstraints(modifier) { val small = maxHeight < SMALL; Column(Modifier.fillMaxSize()) {
        // Sideways with the keyboard open there is only room for the content itself.
        if (!small) Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to projects") }
            Text(name, style = MaterialTheme.typography.titleLarge)
        }
        if (!small) ScrollableTabRow(tab, edgePadding = 0.dp) { listOf("Chat", "Swarm", "Files", "Run", "Preview", "Git", "Terminal").forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t, maxLines = 1, softWrap = false) }) } }
        val m = Modifier.weight(1f).fillMaxWidth()
        val askClaude = { text: String -> chat.send(text); tab = 0 }
        when (tab) {
            0 -> ChatTab(chat, signIn, m)
            1 -> SwarmTab(app, name, m, { tab = 5 }, antigravity)
            2 -> FilesTab(app, name, m)
            3 -> RunTab(app, name, m, { tab = 4 }, askClaude)
            4 -> PreviewTab(app, name, m, askClaude)
            5 -> GitTab(app, name, m, gitHub, askClaude)
            else -> TerminalScreen(app, name, Projects.guest(name), m)
        }
    } }
}

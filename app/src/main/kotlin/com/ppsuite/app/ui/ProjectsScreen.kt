package com.ppsuite.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.App
import com.ppsuite.app.ProjectInfo
import com.ppsuite.app.Projects
import com.ppsuite.core.AgentState
import com.ppsuite.core.GitFailure
import com.ppsuite.core.GitProblem
import com.ppsuite.core.Template
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class ProjectKind(val label: String, val icon: ImageVector) {
    ANDROID("Android", Icons.Default.PhoneAndroid),
    FLIPPER("Flipper", Icons.Default.Memory),
    NODE("Node", Icons.Default.Code),
    WEB("Website", Icons.Default.Language),
    PYTHON("Python", Icons.Default.Code),
    RUST("Rust", Icons.Default.Build),
    GO("Go", Icons.Default.Code),
    C("C / Make", Icons.Default.Build),
    FOLDER("Project", Icons.Default.Folder);

    companion object {
        fun detect(dir: File): ProjectKind {
            val files = dir.list().orEmpty().toSet()
            return when {
                "application.fam" in files -> FLIPPER
                "gradlew" in files || "settings.gradle.kts" in files || "settings.gradle" in files -> ANDROID
                "package.json" in files -> NODE
                "index.html" in files -> WEB
                "Cargo.toml" in files -> RUST
                "go.mod" in files -> GO
                files.any { it.endsWith(".py") } -> PYTHON
                "Makefile" in files || "makefile" in files || files.any { it.endsWith(".c") || it.endsWith(".cpp") } -> C
                else -> FOLDER
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(
    app: App,
    modifier: Modifier,
    open: (String) -> Unit,
    signIn: () -> Unit,
    terminal: () -> Unit,
    tools: () -> Unit,
    gitHub: () -> Unit,
    antigravity: () -> Unit = {},
    settings: () -> Unit = {},
) {
    val account by app.account.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var names by remember { mutableStateOf<List<String>?>(null) }
    var info by remember { mutableStateOf<Map<String, ProjectInfo>?>(null) }
    var kinds by remember { mutableStateOf<Map<String, ProjectKind>>(emptyMap()) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var overflow by remember { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var template by rememberSaveable { mutableStateOf(Template.BLANK) }
    var needsGitHub by remember { mutableStateOf(false) }
    var gitMissing by remember { mutableStateOf(false) }
    suspend fun refresh() {
        val list = withContext(Dispatchers.IO) { app.projects.names() }
        names = list
        kinds = withContext(Dispatchers.IO) { list.associateWith { ProjectKind.detect(File(app.linux.projects, it)) } }
        info = withContext(Dispatchers.IO) { runCatching { app.projects.info() }.getOrNull() }
        gitMissing = withContext(Dispatchers.IO) { runCatching { app.projects.gitUser() == null }.getOrDefault(false) }
    }
    LaunchedEffect(Unit) { app.checkAccount(); refresh() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        val name = target
        if (uri != null && name != null) app.scope.launch {
            message = runCatching { context.contentResolver.openOutputStream(uri)!!.use { app.projects.export(name, it) } }
                .fold({ "Exported $name" }, { "Export failed: ${it.message}" })
        }
    }
    fun go(work: () -> String) = scope.launch {
        busy = true; error = null; needsGitHub = false
        runCatching { withContext(Dispatchers.IO) { work() } }
            .onSuccess { dialog = null; input = ""; template = Template.BLANK; open(it) }
            .onFailure { error = it.message; needsGitHub = (it as? GitFailure)?.problem == GitProblem.SIGN_IN }
        busy = false
    }
    Column(modifier.padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Projects", style = MaterialTheme.typography.headlineMedium)
                val a = account
                if (a != null && a.loggedIn) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                        Text(
                            listOfNotNull(a.email, a.plan?.replaceFirstChar(Char::uppercase)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            IconButton(onClick = tools) { Icon(Icons.Default.Build, contentDescription = "Tools") }
            IconButton(onClick = settings) { Icon(Icons.Default.Settings, contentDescription = "Settings and backup") }
            Box {
                IconButton(onClick = { overflow = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More destinations") }
                DropdownMenu(overflow, { overflow = false }) {
                    DropdownMenuItem({ Text("Settings & backup") }, { overflow = false; settings() })
                    DropdownMenuItem({ Text("Tools") }, { overflow = false; tools() })
                    DropdownMenuItem({ Text("GitHub account") }, { overflow = false; gitHub() })
                    DropdownMenuItem({ Text("Antigravity setup") }, { overflow = false; antigravity() })
                    DropdownMenuItem({ Text("Linux terminal") }, { overflow = false; terminal() })
                    DropdownMenuItem({ Text("Claude sign-in") }, { overflow = false; signIn() })
                }
            }
        }
        val a = account
        if (a != null && !a.loggedIn) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Sign in with your Claude account to chat and build.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(8.dp))
                    Button(signIn) { Text("Sign in") }
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button({ error = null; dialog = "new" }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New")
            }
            FilledTonalButton({ error = null; dialog = "clone" }) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Clone")
            }
            OutlinedButton(terminal) {
                Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Terminal")
            }
            OutlinedButton(tools) { Text("Tools") }
        }
        if (gitMissing) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Git needs your name and email before it can save commits.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton({ error = null; dialog = "git" }) { Text("Add") }
                }
            }
        }
        message?.let {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton({ message = null }) { Text("OK") }
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(names.orEmpty(), key = { it }) { n ->
                var menu by remember { mutableStateOf(false) }
                val projectInfo = info?.let { it[n] ?: ProjectInfo(n) }
                val kind = kinds[n] ?: ProjectKind.FOLDER
                val synced = projectInfo?.git == true && projectInfo.changes == 0 && projectInfo.hasRemote && projectInfo.unpushed == 0
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { open(n) },
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.size(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(kind.icon, contentDescription = kind.label, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(n, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (kind != ProjectKind.FOLDER) {
                                    Text(
                                        kind.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Text(
                                projectInfo?.summary ?: " ",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (synced) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More for $n") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("Export as zip") }, { menu = false; target = n; export.launch("$n.zip") })
                                DropdownMenuItem(
                                    { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                    { menu = false; target = n; dialog = "delete" },
                                )
                            }
                        }
                    }
                }
            }
            if (names?.isEmpty() == true) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    ) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("No projects yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Start a new project from a template, clone a repository from GitHub, or restore a backup zip in Settings.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button({ error = null; dialog = "new" }) { Text("New project") }
                                OutlinedButton(settings) { Text("Restore backup") }
                            }
                        }
                    }
                }
            }
        }
    }
    when (dialog) {
        "new", "clone" -> {
            val clone = dialog == "clone"
            // Shrinks above the keyboard, so the buttons stay in reach.
            AlertDialog(
                onDismissRequest = { if (!busy) dialog = null },
                modifier = Modifier.imePadding(),
                properties = DialogProperties(decorFitsSystemWindows = false),
                title = { Text(if (clone) "Clone a repository" else "New project") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        OutlinedTextField(
                            input,
                            { input = it; error = null },
                            label = { Text(if (clone) "Link, or owner/name on GitHub" else "Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(
                                KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                                keyboardType = if (clone) KeyboardType.Uri else KeyboardType.Ascii,
                            ),
                            isError = error != null,
                            enabled = !busy,
                        )
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }
                        if (clone && needsGitHub) TextButton({ dialog = null; gitHub() }) { Text("GitHub account") }
                        if (!clone) {
                            Spacer(Modifier.height(8.dp))
                            for (t in Template.entries) Row(
                                Modifier
                                    .fillMaxWidth()
                                    .selectable(t == template, enabled = !busy, role = Role.RadioButton) { template = t }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(t == template, null)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(t.label)
                                    Text(
                                        t.detail + if (t.later) ". Building it on the phone comes in a later update" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                    }
                },
                confirmButton = {
                    TextButton(
                        { go { if (clone) app.projects.clone(input) else input.trim().also { app.projects.create(it, template) } } },
                        enabled = !busy && input.isNotBlank(),
                    ) { Text(if (clone) "Clone" else "Create") }
                },
                dismissButton = { TextButton({ dialog = null }, enabled = !busy) { Text("Cancel") } },
            )
        }
        "git" -> GitNameDialog(app, { dialog = null; gitMissing = false }) { dialog = null }
        "delete" -> target?.let { n ->
            Confirm(
                "Delete $n?",
                "This permanently deletes the project from this phone. ${(info?.get(n) ?: ProjectInfo(n)).summary}.",
                "Delete",
                {
                    dialog = null
                    scope.launch {
                        app.closeProject(n)
                        message = withContext(Dispatchers.IO) { runCatching { app.projects.delete(n) } }.exceptionOrNull()?.message
                        refresh()
                    }
                },
                { dialog = null },
                danger = true,
            )
        }
    }
}

/** Below this height, headers give way to the content. */
val SMALL = 320.dp

private data class TabSpec(
    val title: String,
    val icon: ImageVector,
    val badgeText: String? = null,
    val dot: Boolean = false,
    val urgent: Boolean = false,
)

@Composable
fun ProjectScreen(
    app: App,
    name: String,
    modifier: Modifier,
    back: () -> Unit,
    signIn: () -> Unit,
    gitHub: () -> Unit,
    antigravity: () -> Unit,
    tools: () -> Unit = {},
    settings: () -> Unit = {},
) {
    var tab by rememberSaveable(name) { mutableIntStateOf(0) }
    val chat = remember(name) { app.chats.of(name) }
    val chatState by chat.state.collectAsStateWithLifecycle()
    val swarm = remember(name) { app.swarm(name) }
    val openFiles = remember(name) { app.openFiles(name) }
    val runSlot = remember(name) { app.runner.slot(name) }
    val gitWork = remember(name) { app.gitWork(name) }

    LaunchedEffect(name) { chat.clearNotification() }
    LaunchedEffect(name, chatState.busy) {
        if (!chatState.busy) gitWork.refresh()
    }

    val pendingApprovals = chatState.pending.size
    val swarmNeeds = swarm.agents.count { it.state == AgentState.NEEDS_YOU }
    val swarmUnread = swarm.agents.sumOf { it.unread }
    val swarmDone = swarm.agents.isNotEmpty() && swarm.agents.all { it.state == AgentState.DONE }
    val dirtyFiles = openFiles.files.any { it.dirty }
    val activeRun = runSlot.run
    val previewLive = runSlot.address != null && activeRun?.running == true
    val gitChanges = gitWork.state?.changes?.size ?: 0
    val gitConflicts = gitWork.state?.conflicts == true
    val terminalRunning = remember(name, tab) { app.terminals.running(name) != null }

    val tabs = listOf(
        TabSpec(
            title = "Chat",
            icon = Icons.AutoMirrored.Filled.Chat,
            badgeText = if (pendingApprovals > 0) "$pendingApprovals" else null,
            dot = pendingApprovals == 0 && chatState.busy,
            urgent = pendingApprovals > 0,
        ),
        TabSpec(
            title = "Swarm",
            icon = Icons.Default.Groups,
            badgeText = when {
                swarmNeeds > 0 -> "$swarmNeeds"
                swarmUnread > 0 -> "$swarmUnread"
                else -> null
            },
            dot = swarmNeeds == 0 && swarmUnread == 0 && (swarm.anyRunning || swarmDone),
            urgent = swarmNeeds > 0,
        ),
        TabSpec(
            title = "Files",
            icon = Icons.AutoMirrored.Filled.InsertDriveFile,
            dot = dirtyFiles,
        ),
        TabSpec(
            title = "Run",
            icon = Icons.Default.PlayArrow,
            dot = activeRun?.running == true || activeRun?.failed == true,
            urgent = activeRun?.failed == true,
        ),
        TabSpec(
            title = "Preview",
            icon = Icons.Default.Public,
            dot = previewLive,
        ),
        TabSpec(
            title = "Git",
            icon = Icons.Default.AccountTree,
            badgeText = when {
                gitConflicts -> "!"
                gitChanges > 0 -> "$gitChanges"
                else -> null
            },
            urgent = gitConflicts,
        ),
        TabSpec(
            title = "Terminal",
            icon = Icons.Default.Terminal,
            dot = terminalRunning,
        ),
    )

    BoxWithConstraints(modifier) {
        val small = maxHeight < SMALL
        Column(Modifier.fillMaxSize()) {
            // Sideways with the keyboard open there is only room for the content itself.
            if (!small) {
                Row(
                    Modifier.fillMaxWidth().padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to projects") }
                    Text(
                        name,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(tools) { Icon(Icons.Default.Build, "Tools") }
                    IconButton(settings) { Icon(Icons.Default.Settings, "Settings") }
                }
                ScrollableTabRow(selectedTabIndex = tab, edgePadding = 4.dp) {
                    tabs.forEachIndexed { i, spec ->
                        Tab(
                            selected = tab == i,
                            onClick = { tab = i },
                            modifier = Modifier.height(44.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(spec.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(spec.title, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
                                when {
                                    spec.badgeText != null -> Badge(
                                        containerColor = if (spec.urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = if (spec.urgent) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSecondaryContainer,
                                    ) { Text(spec.badgeText) }
                                    spec.dot -> Badge(
                                        modifier = Modifier.size(7.dp),
                                        containerColor = if (spec.urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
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
        }
    }
}

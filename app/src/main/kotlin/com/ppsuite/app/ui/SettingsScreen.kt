package com.ppsuite.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.App
import com.ppsuite.app.BuildConfig
import com.ppsuite.app.Edition
import com.ppsuite.app.KeepAliveService
import com.ppsuite.core.AppSettings
import com.ppsuite.core.Backup
import com.ppsuite.core.PermissionMode
import com.ppsuite.core.ThemeChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class StorageSnapshot(
    val freeBytes: Long,
    val projectsBytes: Long,
    val linuxBytes: Long,
    val projectCount: Int,
)

/** The full texts, packed in the app because their terms ask for it. */
private val LICENCES = listOf("GPL-2", "LGPL-3", "GPL-3", "Apache-2.0", "MIT-CodeMirror")

private data class PendingRestore(
    val uri: Uri,
    val summary: Backup.Summary,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(app: App, modifier: Modifier, privacy: () -> Unit, back: () -> Unit) {
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val linuxState by app.linux.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var storage by remember { mutableStateOf<StorageSnapshot?>(null) }
    var measuringStorage by remember { mutableStateOf(false) }
    var gitUser by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editingGitUser by remember { mutableStateOf(false) }

    val backupBusy by app.settings.backupBusy.collectAsStateWithLifecycle()
    var backupFiles by remember { mutableIntStateOf(0) }
    var backupResult by remember { mutableStateOf<String?>(null) }
    var backupError by remember { mutableStateOf<String?>(null) }
    var pendingRestore by remember { mutableStateOf<PendingRestore?>(null) }
    var licence by remember { mutableStateOf<String?>(null) }
    var repairing by remember { mutableStateOf(false) }
    val toolUpdate by app.toolUpdate.collectAsStateWithLifecycle()
    var showLicences by remember { mutableStateOf(false) }

    suspend fun loadStorage() {
        measuringStorage = true
        storage = withContext(Dispatchers.IO) {
            StorageSnapshot(
                freeBytes = app.linux.freeMb() * 1_000_000L,
                projectsBytes = AppSettings.treeBytes(app.linux.projects.toPath()),
                linuxBytes = AppSettings.treeBytes(app.linux.rootfs.toPath()),
                projectCount = app.projects.names().size,
            )
        }
        measuringStorage = false
    }

    LaunchedEffect(Unit) {
        gitUser = withContext(Dispatchers.IO) { runCatching { app.projects.gitUser() }.getOrNull() }
        loadStorage()
    }

    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        app.settings.backupBusy.value = "Backing up all projects"
        backupFiles = 0
        backupError = null
        backupResult = null
        KeepAliveService.hold(app, "backup", "Backing up projects")
        app.scope.launch {
            val outcome = runCatching {
                val names = app.projects.names()
                if (names.isEmpty()) throw java.io.IOException("There are no projects to back up yet.")
                context.contentResolver.openOutputStream(uri)!!.use { out ->
                    val extras = Backup.Extras(names.associateWith { app.chats.files(it) }, app.settings.state.value.encode())
                    Backup.write(app.linux.projects, names, out, extras) { count -> backupFiles = count }
                }
            }
            KeepAliveService.release(app, "backup")
            withContext(Dispatchers.Main) {
                app.settings.backupBusy.value = null
                outcome.onSuccess { s ->
                    backupResult = "Backed up ${s.projects.size} ${if (s.projects.size == 1) "project" else "projects"} (${s.files} files), ${s.chats} ${if (s.chats == 1) "chat" else "chats"} and your settings."
                }.onFailure { e ->
                    backupError = "Backup failed: ${e.message ?: "Could not write the file"}"
                }
            }
        }
    }

    val pickRestore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        app.settings.backupBusy.value = "Checking backup archive"
        backupFiles = 0
        backupError = null
        backupResult = null
        scope.launch {
            val checked = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)!!.use { Backup.check(it) }
                }
            }
            app.settings.backupBusy.value = null
            checked.onSuccess { summary ->
                pendingRestore = PendingRestore(uri, summary)
            }.onFailure { e ->
                backupError = e.message ?: "This backup could not be read."
            }
        }
    }

    fun runRestore(pending: PendingRestore) {
        pendingRestore = null
        app.settings.backupBusy.value = "Restoring ${pending.summary.projects.size} ${if (pending.summary.projects.size == 1) "project" else "projects"}"
        backupFiles = 0
        backupError = null
        backupResult = null
        KeepAliveService.hold(app, "backup", "Restoring projects")
        app.scope.launch {
            val outcome = runCatching {
                context.contentResolver.openInputStream(pending.uri)!!.use { input ->
                    Backup.restore(input, app.linux.projects, { app.chats.folder(it) }) { count -> backupFiles = count }
                }
            }
            KeepAliveService.release(app, "backup")
            withContext(Dispatchers.Main) {
                app.settings.backupBusy.value = null
                outcome.onSuccess { restored ->
                    app.settings.update { AppSettings.restored(restored.settings, it) }
                    backupResult = "Restored ${restored.names.values.joinToString(", ")}" + if (restored.chats > 0) " and ${restored.chats} ${if (restored.chats == 1) "chat" else "chats"}." else "."
                    scope.launch { loadStorage() }
                }.onFailure { e ->
                    backupError = "Restore failed: ${e.message ?: "Could not restore the backup"}"
                }
            }
        }
    }

    Column(modifier) {
        ScreenHeader("Settings", back)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Appearance: Theme + Font sizes
            SectionCard("Appearance") {
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (choice in ThemeChoice.entries) {
                        val selected = settings.theme == choice
                        FilterChip(
                            selected = selected,
                            onClick = { app.settings.update { it.copy(theme = choice) } },
                            label = { Text(choice.label) },
                            leadingIcon = if (selected) ({ Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }) else null,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FontSizeRow(
                    label = "Code editor text size",
                    valueSp = settings.editorFontSp,
                    range = AppSettings.EDITOR_FONT_RANGE,
                    defaultSp = AppSettings.DEFAULT_EDITOR_SP,
                ) { next -> app.settings.update { it.copy(editorFontSp = next) } }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "fun greet(name: String) = \"Hello, \$name\"",
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = mono.copy(fontSize = settings.editorFontSp.sp, lineHeight = (settings.editorFontSp + 6).sp),
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FontSizeRow(
                    label = "Terminal text size",
                    valueSp = settings.terminalFontSp,
                    range = AppSettings.TERMINAL_FONT_RANGE,
                    defaultSp = AppSettings.DEFAULT_TERMINAL_SP,
                ) { next -> app.settings.update { it.copy(terminalFontSp = next) } }
                Text(
                    "Applies when opening terminals. You can also pinch to zoom inside any open terminal.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard("Editor") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Save by itself")
                        Text("Writes your typing to the file a moment after you stop. Switched off, unsaved typing is still kept until you save it or throw it away.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(settings.autosave, { on -> app.settings.update { it.copy(autosave = on) } })
                }
            }

            // 2. Default Claude mode & Git identity
            SectionCard("Chat & Git defaults") {
                Text("Default mode for new chats", style = MaterialTheme.typography.labelLarge)
                for (m in PermissionMode.entries) {
                    val selected = settings.defaultMode == m
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected, role = Role.RadioButton) { app.settings.update { it.copy(defaultMode = m) } }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected, onClick = null)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(m.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                when (m) {
                                    PermissionMode.ASK -> "Asks before changing files or running commands"
                                    PermissionMode.ACCEPT_EDITS -> "Changes files freely, asks before most commands"
                                    PermissionMode.PLAN -> "Looks around and writes a plan, changes nothing"
                                    PermissionMode.AUTO -> "Works without asking. Claude Code's safety check blocks risky actions, though it can miss some"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (m == PermissionMode.AUTO && selected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Git commit identity", style = MaterialTheme.typography.labelLarge)
                        Text(
                            gitUser?.let { "${it.first} <${it.second}>" } ?: "Not set yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton({ editingGitUser = true }) { Text(if (gitUser == null) "Add" else "Change") }
                }
            }

            // 3. Multi-project Backup & Restore
            SectionCard("Backup & restore") {
                Text(
                    "Save every project with its Git history and chats, and your settings, into one ordinary zip file, or bring them back from an earlier backup. Restoring never overwrites an existing project. Sign-ins aren't included. Chats can hold private things, so keep the file somewhere safe.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val count = storage?.projectCount ?: 0
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                            createBackup.launch("pp-suite-backup-$stamp.zip")
                        },
                        enabled = backupBusy == null && (storage == null || count > 0),
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (count > 0) "Back up all ($count)" else "Back up all")
                    }
                    OutlinedButton(
                        onClick = { pickRestore.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = backupBusy == null,
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restore backup")
                    }
                }
                backupBusy?.let { status ->
                    Text(if (backupFiles > 0) "$status ($backupFiles files)" else status, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                backupResult?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
                backupError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }

            // 4. Storage & versions
            SectionCard("Storage & system") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Storage on this phone", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    IconButton(onClick = { scope.launch { loadStorage() } }, enabled = !measuringStorage) {
                        Icon(Icons.Default.Refresh, contentDescription = "Recalculate storage")
                    }
                }
                val s = storage
                if (s == null || measuringStorage) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    InfoRow("Projects (${s.projectCount})", AppSettings.formatBytes(s.projectsBytes))
                    InfoRow("Linux & installed tools", AppSettings.formatBytes(s.linuxBytes))
                    InfoRow("Free space available", AppSettings.formatBytes(s.freeBytes))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                InfoRow("PP Suite", "v${BuildConfig.VERSION_NAME}")
                linuxState.version?.takeIf { it.isNotBlank() }?.let { InfoRow("Engine", it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Edition.update != null) OutlinedButton({ app.updateTools() }, enabled = toolUpdate != App.UPDATING) { Text("Update Claude Code and tools") }
                    OutlinedButton({ repairing = true }, enabled = toolUpdate != App.UPDATING && backupBusy == null) { Text("Repair Linux") }
                }
                if (toolUpdate == App.UPDATING) { Text(linuxState.log.lastOrNull().orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 1); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else toolUpdate?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }

            // 5. Open-source credits & licences
            SectionCard("About & open-source licences") {
                Text(
                    "PP Suite is independent and is not made by or affiliated with Anthropic or Google. " + (if (Edition.PLAY) "It runs Claude Code, unmodified, under Anthropic's own terms." else "Claude Code and Antigravity are downloaded unmodified from their makers and used under each maker's own terms."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(privacy, contentPadding = PaddingValues(0.dp)) { Text("Privacy") }
                TextButton({ showLicences = !showLicences }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (showLicences) "Hide open-source components" else "Show open-source components (${AppSettings.CREDITS.size})")
                }
                if (showLicences) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (f in LICENCES) TextButton({ licence = f }) { Text(f.replace('-', ' ')) } }
                    for (credit in AppSettings.CREDITS) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(credit.url))) } }
                                .padding(vertical = 4.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(credit.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                Text(credit.license, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(credit.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (editingGitUser) {
        GitNameDialog(
            app = app,
            saved = {
                editingGitUser = false
                scope.launch { gitUser = withContext(Dispatchers.IO) { runCatching { app.projects.gitUser() }.getOrNull() } }
            },
            close = { editingGitUser = false },
        )
    }

    licence?.let { f ->
        val text = remember(f) { runCatching { context.assets.open("licences/$f.txt").use { it.readBytes().decodeToString() } }.getOrDefault("") }
        AlertDialog({ licence = null }, confirmButton = { TextButton({ licence = null }) { Text("Close") } }, title = { Text(f.replace('-', ' ')) }, text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = mono) })
    }

    if (repairing) Confirm(
        title = "Repair Linux?",
        text = "Puts in a clean copy and closes every chat, swarm and terminal. Your projects, chats, settings and sign-ins stay." + if (Edition.PLAY) "" else " It downloads the tools again, about 250 MB. Tools you added, such as Go or Rust, have to be added again.",
        yes = "Repair", onYes = { repairing = false; app.repairLinux() }, onNo = { repairing = false },
    )

    pendingRestore?.let { pending ->
        Confirm(
            title = "Restore ${pending.summary.projects.size} ${if (pending.summary.projects.size == 1) "project" else "projects"}?",
            text = "Includes ${pending.summary.files} files${if (pending.summary.chats > 0) " and ${pending.summary.chats} chats" else ""}:\n\n${pending.summary.projects.joinToString(", ")}\n\nExisting projects on this phone are never replaced. Any matching name gets a number added.",
            yes = "Restore",
            onYes = { runRestore(pending) },
            onNo = { pendingRestore = null },
        )
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun FontSizeRow(label: String, valueSp: Int, range: IntRange, defaultSp: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text("$valueSp sp" + if (valueSp == defaultSp) " (default)" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (valueSp != defaultSp) {
            TextButton({ onChange(defaultSp) }) { Text("Reset") }
        }
        OutlinedIconButton(onClick = { onChange(valueSp - 1) }, enabled = valueSp > range.first, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Remove, contentDescription = "Smaller $label", modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(8.dp))
        OutlinedIconButton(onClick = { onChange(valueSp + 1) }, enabled = valueSp < range.last, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Add, contentDescription = "Larger $label", modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

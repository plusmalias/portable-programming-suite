package com.ppsuite.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.App
import com.ppsuite.app.Projects
import com.ppsuite.core.RunChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun RunTab(app: App, project: String, modifier: Modifier, preview: () -> Unit, askClaude: (String) -> Unit) {
    val slot = remember(project) { app.runner.slot(project) }
    val kits by app.toolkits.state.collectAsStateWithLifecycle()
    var choices by remember { mutableStateOf<List<RunChoice>?>(null) }
    var command by rememberSaveable(project) { mutableStateOf(app.runner.savedCommand(project).orEmpty()) }
    var menu by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    LaunchedEffect(project) {
        app.toolkits.refresh()
        val c = withContext(Dispatchers.IO) { app.runner.choices(project) }
        if (command.isBlank()) command = c.firstOrNull { it.command.isNotEmpty() }?.command.orEmpty()
        choices = c
    }
    val run = slot.run
    val needs = choices.orEmpty().firstOrNull { it.command == command }?.needs?.takeIf { it !in kits.installed }
    Column(modifier) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(command, { command = it }, Modifier.weight(1f), label = { Text("Command") }, singleLine = true, textStyle = mono.copy(color = MaterialTheme.colorScheme.onSurface),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false),
                trailingIcon = if (choices.orEmpty().any { it.command.isNotEmpty() }) ({ Box {
                    IconButton({ menu = true }) { Icon(Icons.Default.ArrowDropDown, "Suggested commands") }
                    DropdownMenu(menu, { menu = false }) { for (c in choices.orEmpty().filter { it.command.isNotEmpty() }) DropdownMenuItem({ Text(c.label) }, { command = c.command; menu = false }) }
                } }) else null)
            Spacer(Modifier.width(8.dp))
            if (run?.running == true) FilledTonalButton({ app.runner.stop(project) }, Modifier.height(52.dp)) { Text(if (run.stopped) "Force stop" else "Stop") }
            else Button({ focus.clearFocus(); app.runner.start(project, command.trim()) }, Modifier.height(52.dp), enabled = command.isNotBlank() && needs == null) { Text("Run") }
        }
        val m = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        for (c in choices.orEmpty()) c.soon?.let { Text(it, m, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (choices?.isEmpty() == true && run == null) Text("PP Suite doesn't recognise this project yet. Type the command that runs it.", m, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (needs != null) Column(m) {
            if (kits.busy != null) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(kits.line, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
            else if (!app.toolkits.canAdd) Text("${needs.label} isn't part of this version of PP Suite.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else Button({ app.toolkits.add(needs) }) { Text("Add ${needs.label} (about ${needs.sizeMb} MB)") }
            kits.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (slot.address != null && run?.running == true) Row(m, verticalAlignment = Alignment.CenterVertically) {
            Text(slot.address!!, Modifier.weight(1f)); Button(preview) { Text("Open preview") }
        }
        if (run != null && !run.running) Row(m, verticalAlignment = Alignment.CenterVertically) {
            Text(when { run.stopped -> "Stopped"; run.exit == 0 -> "Finished"; else -> "Failed with exit code ${run.exit}" }, Modifier.weight(1f), color = if (run.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (run.failed) Button({ askClaude(run.fixRequest) }) { Text("Ask Claude to fix it") }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (run != null) TerminalScreen(app, "run:$project:${run.number}", Projects.guest(project), Modifier.weight(1f), attach = { run.session })
    }
}

@Composable
fun ToolkitsScreen(app: App, modifier: Modifier, back: (() -> Unit)? = null) {
    val s by app.toolkits.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.toolkits.refresh() }
    Column(modifier) {
        if (back != null) ScreenHeader("Tools", back)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (back == null) Text("Tools", style = MaterialTheme.typography.headlineMedium)
            Text(if (app.toolkits.canAdd) "JavaScript, Python and Git are always here. Add others when you need them." else "JavaScript, Python and Git are always here, and these come with PP Suite too. New versions arrive with updates of the app.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            for (t in com.ppsuite.core.Toolkit.entries.filter { app.toolkits.canAdd || it in s.installed }) ListItem(
                headlineContent = { Text(t.label) },
                supportingContent = { Text(if (s.busy == t) s.line else "${t.detail}, about ${t.sizeMb} MB", maxLines = 2) },
                trailingContent = {
                    when {
                        s.busy == t -> CircularProgressIndicator(Modifier.size(24.dp))
                        t in s.removable && app.toolkits.canAdd -> OutlinedButton({ app.toolkits.remove(t) }, enabled = s.busy == null) { Text("Remove") }
                        t in s.installed -> Text("Installed", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        else -> Button({ app.toolkits.add(t) }, enabled = s.busy == null) { Text("Add") }
                    }
                },
            )
        }
    }
}

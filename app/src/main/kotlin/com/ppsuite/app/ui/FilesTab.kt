package com.ppsuite.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ppsuite.app.App
import com.ppsuite.app.OpenFiles
import com.ppsuite.app.Projects
import com.ppsuite.core.Change
import com.ppsuite.core.DiffLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun FilesTab(app: App, project: String, modifier: Modifier = Modifier) {
    val root = remember(project) { File(app.linux.projects, project) }
    val open = remember(project) { app.openFiles(project) }
    var browsing by rememberSaveable(project) { mutableStateOf(open.current == null) }
    if (!browsing && open.current != null) { EditorPane(root, open, modifier) { browsing = true }; return }
    var path by rememberSaveable(project) { mutableStateOf("") }
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    /** What the name box is for: "file", "folder" or "rename". */
    var naming by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val dir = File(root, path)
    fun rel(f: File) = if (path.isEmpty()) f.name else "$path/${f.name}"
    val up = { path = path.substringBeforeLast('/', "") }
    fun edit(f: File) = scope.launch {
        val text = withContext(Dispatchers.IO) { Projects.readText(f) }
        if (text == null) error = "${f.name} isn't text, or it's too large to edit here." else { error = null; open.add(rel(f), text); browsing = false }
    }
    BackHandler(path.isNotEmpty()) { up() }
    LaunchedEffect(path, tick) {
        files = withContext(Dispatchers.IO) { dir.listFiles().orEmpty().filter { it.name != ".git" }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ target = null; naming = "file" }) { Text("New file") }
            TextButton({ target = null; naming = "folder" }) { Text("New folder") }
            Spacer(Modifier.weight(1f))
            if (open.files.isNotEmpty()) TextButton({ browsing = false }) { Text("Open files (${open.files.size})") }
        }
        error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (path.isNotEmpty()) item { ListItem({ Text(path) }, Modifier.clickable { up() }, leadingContent = { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up one folder") }) }
            items(files) { f ->
                var menu by remember(f) { mutableStateOf(false) }
                ListItem({ Text(f.name) }, Modifier.clickable { if (f.isDirectory) path = rel(f) else edit(f) },
                    leadingContent = { Icon(if (f.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile, if (f.isDirectory) "Folder" else "File") },
                    trailingContent = { Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More for ${f.name}") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Rename") }, { menu = false; target = f; naming = "rename" })
                            DropdownMenuItem({ Text("Delete") }, { menu = false; target = f; deleting = true })
                        }
                    } })
            }
            if (files.isEmpty()) item { Text("This folder is empty.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    naming?.let { kind ->
        var name by remember(kind, target) { mutableStateOf(target?.name.orEmpty()) }
        var wrong by remember { mutableStateOf<String?>(null) }
        AlertDialog({ naming = null }, title = { Text(when (kind) { "file" -> "New file"; "folder" -> "New folder"; else -> "Rename ${target?.name}" }) }, text = { Column {
            OutlinedTextField(name, { name = it; wrong = null }, label = { Text("Name") }, singleLine = true, isError = wrong != null, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false))
            wrong?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton({ scope.launch {
            val n = name.trim(); val f = File(dir, n)
            val from = target
            if (kind == "rename" && from != null && open.files.any { it.dirty && (it.path == rel(from) || it.path.startsWith(rel(from) + "/")) }) { wrong = "Save your changes to it first"; return@launch }
            wrong = withContext(Dispatchers.IO) {
                OpenFiles.problem(n, dir) ?: runCatching { when (kind) { "file" -> f.createNewFile(); "folder" -> f.mkdir(); else -> from!!.renameTo(f) } }.fold({ if (it) null else "That didn't work" }, { it.message ?: "That didn't work" })
            }
            if (wrong == null) { if (from != null) open.closeUnder(rel(from)); naming = null; tick++; if (kind == "file") edit(f) }
        } }) { Text(if (kind == "rename") "Rename" else "Create") } }, dismissButton = { TextButton({ naming = null }) { Text("Cancel") } })
    }
    if (deleting) target?.let { f ->
        Confirm("Delete ${f.name}?", if (f.isDirectory) "This deletes the folder and everything in it from this phone." else "This deletes the file from this phone.", "Delete", {
            deleting = false
            scope.launch { open.closeUnder(rel(f)); withContext(Dispatchers.IO) { app.linux.deleteTree(f) }; tick++ }
        }, { deleting = false }, danger = true)
    }
}

@Composable
fun ChangesTab(app: App, project: String, modifier: Modifier = Modifier) {
    var changes by remember { mutableStateOf<Result<List<Change>?>?>(null) }
    var selected by remember { mutableStateOf<Change?>(null) }
    var diff by remember { mutableStateOf<List<DiffLine>?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(tick) { changes = withContext(Dispatchers.IO) { runCatching { app.projects.changes(project) } } }
    LaunchedEffect(selected) { diff = null; selected?.let { c -> diff = withContext(Dispatchers.IO) { runCatching { app.projects.diff(project, c) }.getOrDefault(emptyList()) } } }
    BackHandler(selected != null) { selected = null }
    selected?.let { c ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { IconButton({ selected = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to changes") }; Text(c.path) }
            diff?.let { DiffView(it, limit = 400) } ?: Text("Loading", Modifier.padding(12.dp))
        }
        return
    }
    val r = changes
    LazyColumn(modifier) {
        item { Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when { r == null -> "Checking"; r.isFailure -> "Could not read changes"; r.getOrNull() == null -> "Not tracked by Git"; r.getOrNull()!!.isEmpty() -> "Nothing changed since the last commit"; else -> "${r.getOrNull()!!.size} changed since the last commit" }, Modifier.weight(1f))
            TextButton({ tick++ }) { Text("Refresh") }
        } }
        r?.exceptionOrNull()?.message?.let { item { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
        if (r != null && r.isSuccess && r.getOrNull() == null) item { Button({ scope.launch { withContext(Dispatchers.IO) { runCatching { app.projects.startGit(project) } }; tick++ } }, Modifier.padding(16.dp)) { Text("Start tracking") } }
        items(r?.getOrNull().orEmpty()) { c -> ListItem({ Text(c.path) }, Modifier.clickable { selected = c }, supportingContent = { Text(c.kind.label) }) }
    }
}

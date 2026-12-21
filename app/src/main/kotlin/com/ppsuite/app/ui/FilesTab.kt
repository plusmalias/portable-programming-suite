package com.ppsuite.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.ppsuite.app.App
import com.ppsuite.app.OpenFiles
import com.ppsuite.app.Projects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun FilesTab(app: App, project: String, modifier: Modifier = Modifier) {
    val root = remember(project) { File(app.linux.projects, project) }
    val open = remember(project) { app.openFiles(project) }
    var browsing by rememberSaveable(project) { mutableStateOf(open.current == null) }
    var searching by rememberSaveable(project) { mutableStateOf(false) }
    var fromSearch by rememberSaveable(project) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(project) { mutableStateOf("") }

    if (searching) {
        SearchPane(
            app = app,
            project = project,
            root = root,
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            modifier = modifier,
            onBack = { searching = false },
            onOpenHit = { hitPath, text, line ->
                open.add(hitPath, text, line)
                fromSearch = true
                searching = false
                browsing = false
            },
        )
        return
    }
    if (!browsing && open.current != null) {
        EditorPane(
            app = app,
            root = root,
            open = open,
            modifier = modifier,
            back = {
                if (fromSearch) { fromSearch = false; searching = true }
                else browsing = true
            },
            browse = { fromSearch = false; browsing = true },
        )
        return
    }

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
        if (text == null) error = "${f.name} isn't text, or it's too large to edit here."
        else { error = null; open.add(rel(f), text); fromSearch = false; browsing = false }
    }
    BackHandler(path.isNotEmpty()) { up() }
    LaunchedEffect(path, tick) {
        files = withContext(Dispatchers.IO) { dir.listFiles().orEmpty().filter { it.name != ".git" }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ target = null; naming = "file" }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("New file") }
            TextButton({ target = null; naming = "folder" }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("New folder") }
            TextButton({ searching = true }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Search")
            }
            Spacer(Modifier.weight(1f))
            if (open.files.isNotEmpty()) {
                val dirtyCount = open.files.count { it.dirty }
                TextButton({ fromSearch = false; browsing = false }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text("Open (${open.files.size})" + if (dirtyCount > 0) " •" else "")
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (path.isNotEmpty()) {
            val segments = remember(path) { path.split('/').filter { it.isNotEmpty() } }
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(up) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up one folder") }
                    Text(
                        project,
                        Modifier.clip(RoundedCornerShape(6.dp)).clickable { path = "" }.padding(horizontal = 6.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    segments.forEachIndexed { idx, seg ->
                        Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        val isLast = idx == segments.lastIndex
                        val targetPath = segments.take(idx + 1).joinToString("/")
                        Text(
                            seg,
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = !isLast) { path = targetPath }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isLast) FontWeight.SemiBold else null,
                            color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }

        error?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(files, key = { it.name }) { f ->
                var menu by remember(f) { mutableStateOf(false) }
                ListItem(
                    headlineContent = { Text(f.name) },
                    modifier = Modifier.clickable { if (f.isDirectory) path = rel(f) else edit(f) },
                    leadingContent = {
                        Icon(
                            if (f.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                            if (f.isDirectory) "Folder" else "File",
                            tint = if (f.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More for ${f.name}") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("Rename") }, { menu = false; target = f; naming = "rename" })
                                DropdownMenuItem({ Text("Delete") }, { menu = false; target = f; deleting = true })
                            }
                        }
                    },
                )
            }
            if (files.isEmpty()) item { Text("This folder is empty.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    naming?.let { kind ->
        var name by remember(kind, target) { mutableStateOf(target?.name.orEmpty()) }
        var wrong by remember { mutableStateOf<String?>(null) }
        val submit: () -> Unit = {
            scope.launch {
                val n = name.trim(); val f = File(dir, n)
                val from = target
                if (kind == "rename" && from != null && open.files.any { it.dirty && (it.path == rel(from) || it.path.startsWith(rel(from) + "/")) }) {
                    wrong = "Save your changes to it first"
                    return@launch
                }
                wrong = withContext(Dispatchers.IO) {
                    OpenFiles.problem(n, dir) ?: runCatching { when (kind) { "file" -> f.createNewFile(); "folder" -> f.mkdir(); else -> from!!.renameTo(f) } }.fold({ if (it) null else "That didn't work" }, { it.message ?: "That didn't work" })
                }
                if (wrong == null) {
                    if (from != null) open.closeUnder(rel(from))
                    naming = null
                    tick++
                    if (kind == "file") edit(f)
                }
            }
        }
        AlertDialog(
            onDismissRequest = { naming = null },
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
            title = { Text(when (kind) { "file" -> "New file"; "folder" -> "New folder"; else -> "Rename ${target?.name}" }) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; wrong = null },
                        label = { Text("Name") },
                        singleLine = true,
                        isError = wrong != null,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                    )
                    wrong?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(submit) { Text(if (kind == "rename") "Rename" else "Create") } },
            dismissButton = { TextButton({ naming = null }) { Text("Cancel") } },
        )
    }
    if (deleting) target?.let { f ->
        Confirm("Delete ${f.name}?", if (f.isDirectory) "This deletes the folder and everything in it from this phone." else "This deletes the file from this phone.", "Delete", {
            deleting = false
            scope.launch { open.closeUnder(rel(f)); withContext(Dispatchers.IO) { app.linux.deleteTree(f) }; tick++ }
        }, { deleting = false }, danger = true)
    }
}

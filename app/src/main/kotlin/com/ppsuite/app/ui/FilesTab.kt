package com.ppsuite.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.ppsuite.app.App
import com.ppsuite.app.OpenFiles
import com.ppsuite.app.Projects
import com.ppsuite.core.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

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
    var note by remember { mutableStateOf<String?>(null) }
    var picture by remember { mutableStateOf<File?>(null) }
    /** What the name box is for: "file", "folder", "rename" or "move". */
    var naming by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val dir = File(root, path)
    fun rel(f: File) = if (path.isEmpty()) f.name else "$path/${f.name}"
    val up = { path = path.substringBeforeLast('/', "") }
    val context = LocalContext.current
    val bringIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val into = dir
        scope.launch {
            val made = withContext(Dispatchers.IO) { uris.map { u -> runCatching { app.attachments.copyIn(u, into).name } } }
            error = made.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { it.message ?: "A file couldn't be added" }
            made.count { it.isSuccess }.let { note = if (it > 0) "Added $it ${if (it == 1) "file" else "files"}" else null }
            tick++
        }
    }
    val sendOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val f = target
        // Not tied to this screen: a large file goes on being written when the person looks elsewhere.
        if (uri != null && f != null) app.scope.launch {
            val r = runCatching { context.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } } }
            withContext(Dispatchers.Main) { r.onSuccess { note = "Saved ${f.name}"; error = null }.onFailure { error = "Could not save ${f.name}: ${it.message}" } }
        }
    }
    fun edit(f: File) = scope.launch {
        if (f.extension.lowercase() in PICTURES) { picture = f; return@launch }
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
            Box {
                var adding by remember { mutableStateOf(false) }
                TextButton({ adding = true }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Add") }
                DropdownMenu(adding, { adding = false }) {
                    DropdownMenuItem({ Text("New file") }, { adding = false; target = null; naming = "file" })
                    DropdownMenuItem({ Text("New folder") }, { adding = false; target = null; naming = "folder" })
                    DropdownMenuItem({ Text("From this phone") }, { adding = false; bringIn.launch(arrayOf("*/*")) })
                }
            }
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
        note?.let { LaunchedEffect(it) { delay(4000); note = null }; Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary) }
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
                                DropdownMenuItem({ Text("Move") }, { menu = false; target = f; naming = "move" })
                                DropdownMenuItem({ Text("Make a copy") }, { menu = false; scope.launch {
                                    withContext(Dispatchers.IO) { runCatching { copyOf(f) } }.onFailure { error = it.message ?: "That didn't work" }; tick++
                                } })
                                if (f.isFile) DropdownMenuItem({ Text("Save to this phone") }, { menu = false; target = f; sendOut.launch(f.name) })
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
        var name by remember(kind, target) { mutableStateOf(if (kind == "move") path else target?.name.orEmpty()) }
        var wrong by remember { mutableStateOf<String?>(null) }
        val submit: () -> Unit = {
            scope.launch {
                val n = name.trim(); val f = File(dir, n)
                val from = target
                if ((kind == "rename" || kind == "move") && from != null && open.files.any { it.dirty && (it.path == rel(from) || it.path.startsWith(rel(from) + "/")) }) {
                    wrong = "Save your changes to it first"
                    return@launch
                }
                wrong = withContext(Dispatchers.IO) {
                    if (kind == "move") runCatching { move(root, from!!, n) }.fold({ null }, { it.message ?: "That didn't work" })
                    else OpenFiles.problem(n, dir) ?: runCatching { when (kind) { "file" -> f.createNewFile(); "folder" -> f.mkdir(); else -> from!!.renameTo(f) } }.fold({ if (it) null else "That didn't work" }, { it.message ?: "That didn't work" })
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
            title = { Text(when (kind) { "file" -> "New file"; "folder" -> "New folder"; "move" -> "Move ${target?.name}"; else -> "Rename ${target?.name}" }) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; wrong = null },
                        label = { Text(if (kind == "move") "Folder in $project. Empty is the top" else "Name") },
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
            confirmButton = { TextButton(submit) { Text(when (kind) { "rename" -> "Rename"; "move" -> "Move"; else -> "Create" }) } },
            dismissButton = { TextButton({ naming = null }) { Text("Cancel") } },
        )
    }
    picture?.let { f -> PictureDialog(f) { picture = null } }
    if (deleting) target?.let { f ->
        Confirm("Delete ${f.name}?", if (f.isDirectory) "This deletes the folder and everything in it from this phone." else "This deletes the file from this phone.", "Delete", {
            deleting = false
            scope.launch { open.closeUnder(rel(f)); withContext(Dispatchers.IO) { app.linux.deleteTree(f) }; tick++ }
        }, { deleting = false }, danger = true)
    }
}

private val PICTURES = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")

/** Moves inside the project only, and never onto something that is already there. */
private fun move(root: File, from: File, folder: String) {
    val top = root.canonicalFile; val into = File(top, folder.trim('/')).canonicalFile
    if (into != top && !into.path.startsWith(top.path + "/")) throw IOException("That folder is outside the project")
    if (!into.isDirectory) throw IOException("There is no folder called $folder")
    if (into.path == from.canonicalPath || into.path.startsWith(from.canonicalPath + "/")) throw IOException("A folder can't go inside itself")
    val to = File(into, from.name)
    if (to.exists()) throw IOException("${from.name} already exists there")
    if (!from.renameTo(to)) throw IOException("That didn't work")
}

/** Beside the original, with a number. Links are copied as links. */
private fun copyOf(f: File) {
    val end = if (f.isFile && '.' in f.name.drop(1)) "." + f.name.substringAfterLast('.') else ""
    val name = Backup.freeName(f.name.removeSuffix(end) + "-copy", f.parentFile!!.list().orEmpty().map { it.removeSuffix(end) }) + end
    fun copy(a: File, b: File) {
        if (java.nio.file.Files.isDirectory(a.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) { b.mkdir(); a.listFiles().orEmpty().forEach { copy(it, File(b, it.name)) } }
        else java.nio.file.Files.copy(a.toPath(), b.toPath(), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES, java.nio.file.LinkOption.NOFOLLOW_LINKS)
    }
    copy(f, File(f.parentFile, name))
}

@Composable
private fun PictureDialog(f: File, close: () -> Unit) {
    var shown by remember(f) { mutableStateOf<Result<Bitmap>?>(null) }
    LaunchedEffect(f) {
        shown = withContext(Dispatchers.IO) { runCatching {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, size)
            var step = 1; while (maxOf(size.outWidth, size.outHeight) / step > 2048) step *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = step }) ?: throw IOException("This picture can't be shown")
        } }
    }
    AlertDialog(close, confirmButton = { TextButton(close) { Text("Close") } }, title = { Text(f.name, maxLines = 1) }, text = {
        val r = shown
        when { r == null -> Text("Loading"); r.isSuccess -> Image(r.getOrThrow().asImageBitmap(), f.name, Modifier.fillMaxWidth()); else -> Text(r.exceptionOrNull()?.message ?: "This picture can't be shown") }
    })
}

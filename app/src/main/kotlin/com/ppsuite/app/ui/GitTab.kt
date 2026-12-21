package com.ppsuite.app.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ppsuite.app.App
import com.ppsuite.app.GitHubAccount
import com.ppsuite.app.GitWork
import com.ppsuite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun GitTab(app: App, project: String, modifier: Modifier, gitHub: () -> Unit, askClaude: (String) -> Unit) {
    val w = remember(project) { app.gitWork(project) }
    var page by rememberSaveable(project) { mutableStateOf("") }
    var change by remember(project) { mutableStateOf<Change?>(null) }
    var commit by remember(project) { mutableStateOf<Commit?>(null) }
    LaunchedEffect(project) { w.refresh() }
    when {
        change != null -> ChangePage(app, w, change!!, modifier) { change = null }
        commit != null -> CommitPage(w, commit!!, modifier) { commit = null }
        page == "history" -> HistoryPage(w, modifier, { page = "" }) { commit = it }
        page == "branches" -> BranchPage(w, modifier) { page = "" }
        else -> StatusPage(app, w, modifier, gitHub, askClaude, { page = it }) { change = it }
    }
}

@Composable
private fun Header(title: String, back: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    ScreenHeader(title, back, actions)
}

private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

@Composable
private fun ChangeBadge(kind: Change.Kind) {
    val (label, bg, fg) = when (kind) {
        Change.Kind.NEW -> Triple("New", addedColor(), MaterialTheme.colorScheme.onSurface)
        Change.Kind.EDITED -> Triple("Modified", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        Change.Kind.RENAMED -> Triple("Renamed", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        Change.Kind.DELETED -> Triple("Deleted", removedColor(), MaterialTheme.colorScheme.onSurface)
        Change.Kind.CONFLICT -> Triple("Conflict", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
    }
    Text(
        label,
        Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp),
        color = fg,
        style = MaterialTheme.typography.labelSmall,
    )
}

@Composable
private fun StatusPage(app: App, w: GitWork, modifier: Modifier, gitHub: () -> Unit, askClaude: (String) -> Unit, go: (String) -> Unit, show: (Change) -> Unit) {
    val s = w.state
    var dialog by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val quiet = w.busy == null
    val m = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
    if (s == null) {
        Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (w.loaded && w.error == null) "Git isn't tracking this project yet. It keeps every version you commit, so you can always go back." else if (w.loaded) "Could not read this project's Git history." else "Checking")
            w.error?.let { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) }
            if (w.loaded && w.error == null) Button({ w.start() }, enabled = quiet) { Text("Start tracking") }
            if (w.error != null) OutlinedButton({ w.error = null; w.refresh() }) { Text("Try again") }
        }
        return
    }
    val branch = s.head.branch; val remote = s.remote
    val ticked = s.changes.filter { it.path !in w.skipped }
    val canPush = remote != null && branch != null && s.head.hasCommits && (s.unpushed > 0 || s.head.upstream == null)
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ go("branches") }, enabled = quiet && s.head.hasCommits) { Text(branch ?: "An old commit", maxLines = 1, overflow = TextOverflow.Ellipsis); Icon(Icons.Default.ArrowDropDown, "Branches") }
            Spacer(Modifier.weight(1f))
            TextButton({ go("history") }, enabled = s.head.hasCommits) { Text("History") }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Refresh") }, { menu = false; if (remote != null) w.fetch() else w.refresh() }, enabled = quiet)
                    if (remote?.isGitHub == true && branch != null) DropdownMenuItem({ Text("Open a pull request") }, { menu = false; dialog = "pull" }, enabled = quiet && s.head.hasCommits)
                    if (remote == null) DropdownMenuItem({ Text("Put on GitHub") }, { menu = false; dialog = "create" }, enabled = quiet && s.head.hasCommits && branch != null)
                    DropdownMenuItem({ Text("GitHub account") }, { menu = false; gitHub() })
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item { Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when {
                    !s.head.hasCommits -> "Nothing committed yet"
                    remote == null -> "Only on this phone"
                    else -> listOfNotNull(if (s.unpushed > 0) "${s.unpushed} to push" else null, if (s.head.behind > 0) "${s.head.behind} to pull" else null).joinToString(", ").ifEmpty { if (s.head.upstream == null) "This branch isn't on ${remote.label} yet" else "Same as ${remote.label}" }
                }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (remote != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ w.pull() }, enabled = quiet && s.head.upstream != null) { Text("Pull") }
                    OutlinedButton({ dialog = "push" }, enabled = quiet && canPush) { Text("Push") }
                }
                w.busy?.let { Text(it); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                w.message?.let { Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f)); val context = LocalContext.current
                    w.link?.let { l -> TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l))) } }) { Text("Open") } }
                } }
                w.error?.let { e ->
                    val other = e.problem == GitProblem.SIGN_IN && remote != null && !remote.isGitHub
                    Text(if (other) "${remote!!.label} needs a sign-in. Run git push in the Terminal tab to give it." else e.message.orEmpty(), color = MaterialTheme.colorScheme.error)
                    when (e.problem) {
                        GitProblem.SIGN_IN -> if (!other) Button(gitHub) { Text("GitHub account") }
                        GitProblem.PULL_FIRST -> Button({ w.pull() }) { Text("Pull") }
                        GitProblem.NEEDS_NAME -> Button({ dialog = "name" }) { Text("Add name and email") }
                        GitProblem.DIVERGED -> Button({ w.error = null; askClaude("The branch $branch and ${s.head.upstream} both have new commits. Combine them with a merge that keeps the work from both sides, and tell me what you decided for any conflict. Don't push.") }) { Text("Ask Claude to combine them") }
                        else -> {}
                    }
                }
                if (s.conflicts) {
                    Text("Some files have conflicts. They need fixing before you can commit.", color = MaterialTheme.colorScheme.error)
                    Button({ askClaude("These files have merge conflicts:\n\n${s.changes.filter { it.kind == Change.Kind.CONFLICT }.joinToString("\n") { "- ${it.path}" }}\n\nResolve them so the intent of both sides is kept, finish the merge commit, and tell me what you decided. Don't push.") }) { Text("Ask Claude to fix them") }
                } else if (s.changes.isNotEmpty()) {
                    OutlinedTextField(w.draft, { w.draft = it }, Modifier.fillMaxWidth(), label = { Text("What changed") }, maxLines = 5)
                    Button({ if (ticked.any { PrivateFiles.looksPrivate(it.path) }) dialog = "private" else w.commit(s.changes) }, enabled = quiet && ticked.isNotEmpty() && w.draft.isNotBlank()) { Text("Commit ${count(ticked.size, "file")}") }
                } else Text("Nothing changed since the last commit.")
            } }
            if (s.changes.isNotEmpty()) item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        count(s.changes.size, "changed file"),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!s.conflicts && s.changes.size > 1) {
                        val allSelected = ticked.size == s.changes.size
                        TextButton({
                            w.skipped = if (allSelected) s.changes.map { it.path }.toSet() else emptySet()
                        }) {
                            Text(if (allSelected) "Deselect all" else "Select all")
                        }
                    }
                }
            }
            items(s.changes, key = { "${it.kind}:${it.path}" }) { c ->
                ListItem(
                    headlineContent = { Text(c.path, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.clickable { show(c) },
                    supportingContent = {
                        Row(
                            Modifier.padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ChangeBadge(c.kind)
                            c.from?.let { Text("from $it", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
                        }
                    },
                    leadingContent = if (s.conflicts) null else ({
                        Checkbox(c.path !in w.skipped, { on -> w.skipped = if (on) w.skipped - c.path else w.skipped + c.path })
                    }),
                    trailingContent = {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "View changes in ${c.path}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                )
            }
        }
    }
    when (dialog) {
        "private" -> Confirm("Commit private files?", "These usually hold passwords or keys, and a commit keeps them for good:\n\n${ticked.filter { PrivateFiles.looksPrivate(it.path) }.joinToString("\n") { it.path }}", "Commit anyway", { dialog = null; w.commit(s.changes) }, { dialog = null }, danger = true)
        "push" -> if (remote != null && branch != null) Confirm("Push to ${remote.label}?", "This uploads ${count(s.unpushed, "commit")} to the branch $branch. Anyone who can see the repository can see them.", "Push", { dialog = null; w.push(remote.name, branch) }, { dialog = null }) else dialog = null
        "name" -> GitNameDialog(app, { dialog = null; w.error = null }) { dialog = null }
        "create" -> CreateDialog(w.project, s.head.branch.orEmpty(), s.unpushed, { name, private -> dialog = null; w.createRepository(name, private) }) { dialog = null }
        "pull" -> PullRequestDialog(w, remote!!.label, branch!!, canPush, { t, b -> dialog = null; w.openPullRequest(branch, t, b) }) { dialog = null }
    }
}

@Composable
private fun CreateDialog(project: String, branch: String, commits: Int, create: (String, Boolean) -> Unit, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(project) }
    var private by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = close,
        modifier = Modifier.imePadding(),
        properties = DialogProperties(decorFitsSystemWindows = false),
        title = { Text("Put on GitHub") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Repository name") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false))
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Private", Modifier.weight(1f)); Switch(private, { private = it }) }
                Text("This makes a repository in your GitHub account and uploads ${count(commits, "commit")} from $branch. " + if (private) "Only you and people you invite can see it." else "Anyone on the internet can see it, including everything in earlier commits.", color = if (private) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton({ create(name, private) }, enabled = Names.problem(name, emptyList()) == null) { Text("Create and upload") } },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@Composable
private fun PullRequestDialog(w: GitWork, where: String, branch: String, unpushed: Boolean, open: (String, String) -> Unit, close: () -> Unit) {
    if (unpushed) { AlertDialog(close, title = { Text("Push first") }, text = { Text("A pull request shows what is on GitHub, and $branch has commits that aren't there yet.") }, confirmButton = { TextButton(close) { Text("OK") } }); return }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { if (title.isEmpty()) title = withContext(Dispatchers.IO) { runCatching { w.repo.log(1).firstOrNull()?.subject }.getOrNull().orEmpty() } }
    AlertDialog(
        onDismissRequest = close,
        modifier = Modifier.imePadding(),
        properties = DialogProperties(decorFitsSystemWindows = false),
        title = { Text("Open a pull request") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Asks to add $branch to the main branch of $where. Everyone who can see the repository can see it.")
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") })
                OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth(), label = { Text("What it does") }, minLines = 3, maxLines = 8)
            }
        },
        confirmButton = { TextButton({ open(title.trim(), body.trim()) }, enabled = title.isNotBlank()) { Text("Open pull request") } },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@Composable
private fun ChangePage(app: App, w: GitWork, c: Change, modifier: Modifier, back: () -> Unit) {
    var diff by remember(c) { mutableStateOf<List<DiffLine>?>(null) }
    LaunchedEffect(c) { diff = withContext(Dispatchers.IO) { runCatching { app.projects.diff(w.project, c) }.getOrElse { listOf(DiffLine(LineKind.GAP, it.message ?: "Could not read it")) } } }
    Column(modifier) { Header(c.path, back); Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) { diff?.let { DiffView(it, limit = 400) } ?: Text("Loading") } }
}

@Composable
private fun HistoryPage(w: GitWork, modifier: Modifier, back: () -> Unit, open: (Commit) -> Unit) {
    var commits by remember { mutableStateOf<Result<List<Commit>>?>(null) }
    LaunchedEffect(w.version) { commits = withContext(Dispatchers.IO) { runCatching { w.repo.log() } } }
    Column(modifier) {
        Header("History", back)
        commits?.exceptionOrNull()?.let { Text(it.message.orEmpty(), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn { items(commits?.getOrNull().orEmpty(), key = { it.hash }) { c ->
            ListItem({ Text(c.subject) }, Modifier.clickable { open(c) }, supportingContent = { Text("${c.author}, ${DateUtils.getRelativeTimeSpanString(c.time * 1000)}") })
        } }
    }
}

@Composable
private fun CommitPage(w: GitWork, c: Commit, modifier: Modifier, back: () -> Unit) {
    var files by remember { mutableStateOf<Result<List<FileDiff>>?>(null) }
    LaunchedEffect(c) { files = withContext(Dispatchers.IO) { runCatching { w.repo.show(c.hash) } } }
    Column(modifier) { Header(c.subject, back); files?.let { FileDiffs(it, Modifier.weight(1f)) } ?: Text("Loading", Modifier.padding(16.dp)) }
}

@Composable
fun FileDiffs(files: Result<List<FileDiff>>, modifier: Modifier) = LazyColumn(modifier, contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    files.exceptionOrNull()?.let { item { Text(it.message.orEmpty(), color = MaterialTheme.colorScheme.error) } }
    if (files.getOrNull()?.isEmpty() == true) item { Text("No files changed.") }
    items(files.getOrNull().orEmpty()) { f -> Column { Text(f.path, Modifier.padding(4.dp), style = MaterialTheme.typography.titleSmall); DiffView(f.lines) } }
}

@Composable
private fun BranchPage(w: GitWork, modifier: Modifier, back: () -> Unit) {
    var branches by remember { mutableStateOf<List<Branch>>(emptyList()) }
    var making by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Branch?>(null) }
    LaunchedEffect(w.version) { branches = withContext(Dispatchers.IO) { runCatching { w.repo.branches() } }.getOrElse { emptyList() } }
    val quiet = w.busy == null
    Column(modifier) {
        Header("Branches", back) { TextButton({ making = true }, enabled = quiet) { Text("New branch") } }
        w.busy?.let { Text(it, Modifier.padding(horizontal = 16.dp)) }
        w.error?.let { Text(it.message.orEmpty(), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn { items(branches, key = { "${it.remote}/${it.name}" }) { b ->
            ListItem({ Text(b.name) }, Modifier.clickable(enabled = quiet && !b.current) { w.switch(b) }, supportingContent = { Text(when { b.current -> "You are here"; b.remote != null -> "Only on ${b.remote}"; else -> "On this phone" }) },
                trailingContent = if (!b.current && b.remote == null) ({ TextButton({ deleting = b }, enabled = quiet) { Text("Delete") } }) else null)
        } }
    }
    if (making) {
        var name by rememberSaveable { mutableStateOf("") }
        val wrong = if (name.isEmpty()) null else Names.branchProblem(name, branches.map { it.name })
        AlertDialog(
            onDismissRequest = { making = false },
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
            title = { Text("New branch") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Starts from where you are now. Changes you haven't committed come along.")
                    OutlinedTextField(name, { name = it.replace(' ', '-') }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, isError = wrong != null, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false))
                    wrong?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton({ making = false; w.create(name) }, enabled = name.isNotEmpty() && wrong == null) { Text("Create") } },
            dismissButton = { TextButton({ making = false }) { Text("Cancel") } },
        )
    }
    deleting?.let { b -> Confirm("Delete ${b.name}?", "Removes the branch from this phone. If it has commits that aren't anywhere else, Git keeps it.", "Delete", { deleting = null; w.delete(b.name) }, { deleting = null }, danger = true) }
}

@Composable
fun GitHubScreen(app: App, modifier: Modifier, back: () -> Unit) {
    val kits by app.toolkits.state.collectAsStateWithLifecycle()
    val account by app.gitHub.account.collectAsStateWithLifecycle()
    var signing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.toolkits.refresh() }
    val has = Toolkit.GITHUB in kits.installed
    LaunchedEffect(has) { if (has) app.gitHub.check() }
    if (signing) { SignIn(app, modifier) { signing = false; app.gitHub.check() }; return }
    Column(modifier) {
        Header("GitHub", back)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                !has -> {
                    Text("Pushing, private repositories and pull requests need GitHub's own tool, about ${Toolkit.GITHUB.sizeMb} MB.")
                    if (kits.busy != null) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(kits.line, maxLines = 1, style = MaterialTheme.typography.bodySmall) }
                    else Button({ app.toolkits.add(Toolkit.GITHUB) }) { Text("Add it") }
                    kits.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
                else -> when (val a = account) {
                    GitHubAccount.Checking -> Text("Checking")
                    is GitHubAccount.SignedIn -> { Text("Signed in as ${a.login}."); OutlinedButton({ app.gitHub.signOut(a.login) }) { Text("Sign out") } }
                    is GitHubAccount.Unknown -> { Text(a.why, color = MaterialTheme.colorScheme.error); OutlinedButton({ app.gitHub.check() }) { Text("Try again") } }
                    GitHubAccount.SignedOut -> {
                        Text("You sign in on GitHub's website. GitHub's tool keeps the sign-in on this phone, and PP Suite never sees your password.")
                        Button({ signing = true }) { Text("Sign in") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SignIn(app: App, modifier: Modifier, done: () -> Unit) {
    val context = LocalContext.current
    var code by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (code == null) { kotlinx.coroutines.delay(400); code = app.terminals.running("github")?.emulator?.screen?.transcriptText?.let(com.ppsuite.app.GitHub::code) } }
    Column(modifier) {
        ScreenHeader("GitHub", back = { app.terminals.close("github"); done() })
        code?.let { c -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("GitHub will ask for this code: $c", style = MaterialTheme.typography.titleMedium)
            Button({
                context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("code", c))
                app.terminals.running("github")?.write("\r")
            }) { Text("Copy code and open GitHub") }
        } }
        TerminalScreen(app, "github", "/root", Modifier.weight(1f), com.ppsuite.app.GitHub.SIGN_IN, onEnded = done)
    }
}

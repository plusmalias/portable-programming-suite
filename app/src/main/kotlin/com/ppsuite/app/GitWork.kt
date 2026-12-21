package com.ppsuite.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ppsuite.core.Change
import com.ppsuite.core.GitFailure
import com.ppsuite.core.GitProblem
import com.ppsuite.core.RepoState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One project's Git screen. Kept outside it, so a push goes on when the person looks at another tab. Main thread only. */
class GitWork(private val app: App, val project: String) {
    val repo = app.projects.repo(project)
    /** Null until read, and while the project isn't tracked by Git ([loaded] tells them apart). */
    var state by mutableStateOf<RepoState?>(null); private set
    var loaded by mutableStateOf(false); private set
    /** What is running now. Only one thing at a time. */
    var busy by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<GitFailure?>(null)
    var message by mutableStateOf<String?>(null)
    /** A web page that belongs to [message]. */
    var link by mutableStateOf<String?>(null); private set
    var draft by mutableStateOf("")
    /** Changes left out of the next commit, by path. */
    var skipped by mutableStateOf(setOf<String>())
    /** Goes up after every action, so open lists read again. */
    var version by mutableStateOf(0); private set

    private class Done(val message: String?, val link: String? = null)
    private var reading = false

    fun refresh() {
        if (busy != null || reading) return
        reading = true
        app.scope.launch(Dispatchers.Main) { read(); reading = false }
    }

    private suspend fun read() {
        runCatching { withContext(Dispatchers.IO) { repo.state() } }.onSuccess { s -> state = s; skipped = skipped.intersect(s?.changes.orEmpty().map { it.path }.toSet()) }.onFailure { error = failure(it) }
        loaded = true
    }

    private fun failure(e: Throwable) = e as? GitFailure ?: GitFailure(GitProblem.OTHER, e.message ?: "That didn't work")

    private fun act(label: String, online: Boolean = false, work: () -> Done) {
        if (busy != null) return
        busy = label; error = null; message = null; link = null
        if (online) KeepAliveService.hold(app, "git:$project", "$label in $project")
        app.scope.launch(Dispatchers.Main) {
            runCatching { withContext(Dispatchers.IO) { work() } }.onSuccess { message = it.message; link = it.link?.takeIf { l -> l.startsWith("https://") } }.onFailure { error = failure(it) }
            if (online) KeepAliveService.release(app, "git:$project")
            read(); busy = null; version++
        }
    }

    fun start() = act("Starting") { app.projects.startGit(project); Done(null) }
    fun commit(changes: List<Change>) {
        val text = draft; val out = changes.filter { it.path in skipped }
        act("Committing") { repo.commit(text, out); app.scope.launch(Dispatchers.Main) { if (draft == text) draft = "" }; Done("Committed") }
    }
    fun pull() = act("Pulling", true) { repo.pull(); Done("Up to date") }
    fun fetch() = act("Checking for new commits", true) { repo.fetch(); Done(null) }
    fun push(remote: String, branch: String) = act("Pushing", true) { repo.push(remote, branch); Done("Pushed") }
    fun switch(b: com.ppsuite.core.Branch) = act("Switching") { repo.switch(b); Done("Now on ${b.name}") }
    fun create(branch: String) = act("Making the branch") { repo.create(branch); Done("Now on $branch") }
    fun delete(branch: String) = act("Deleting") { repo.delete(branch); Done("Deleted $branch") }
    fun createRepository(name: String, private: Boolean) = act("Putting it on GitHub", true) { Done("On GitHub now", app.gitHub.createRepository(project, name, private)) }
    fun openPullRequest(branch: String, title: String, body: String) = act("Opening the pull request", true) { Done("Pull request opened", app.gitHub.openPullRequest(project, branch, title, body)) }
}

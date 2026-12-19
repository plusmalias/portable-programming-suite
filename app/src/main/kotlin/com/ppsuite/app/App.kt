package com.ppsuite.app

import android.app.Application
import com.ppsuite.app.linux.Account
import com.ppsuite.app.linux.Linux
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class App : Application() {
    val linux by lazy { Linux(this) }
    val terminals by lazy { Terminals(this) }
    val projects by lazy { Projects(linux) }
    val chats by lazy { Chats(this) }
    val runner by lazy { Runner(this) }
    val toolkits by lazy { Toolkits(this) }
    private val openFiles = HashMap<String, OpenFiles>()
    fun openFiles(project: String) = openFiles.getOrPut(project) { OpenFiles() }
    /** Stops everything that belongs to a project, before it is deleted. */
    suspend fun closeProject(name: String) { terminals.close(name); runner.forget(name); openFiles.remove(name); chats.forget(name) }
    /** Work that must outlive a screen. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Null until Claude Code has been asked. */
    val account = MutableStateFlow<Account?>(null)
    @Volatile var visible = false
    /** A project a notification asked to open. */
    val openProject = MutableStateFlow<String?>(null)

    fun startSetup() {
        KeepAliveService.hold(this, "setup", "Setting up Linux")
        scope.launch { try { linux.setup() } finally { KeepAliveService.release(this@App, "setup") } }
    }

    fun checkAccount() { if (linux.state.value.ready) scope.launch { runCatching { linux.account() }.onSuccess { account.value = it } } }
}

package com.ppsuite.app

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import com.ppsuite.app.linux.Account
import com.ppsuite.app.linux.Linux
import com.ppsuite.core.Drafts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

class App : Application() {
    val settings by lazy { SettingsStore(this) }
    val linux by lazy { Linux(this) }
    val terminals by lazy { Terminals(this) }
    val projects by lazy { Projects(linux) }
    val chats by lazy { Chats(this) }
    val runner by lazy { Runner(this) }
    val toolkits by lazy { Toolkits(this) }
    val gitHub by lazy { GitHub(this) }
    val attachments by lazy { Attachments(this) }
    private val swarms = HashMap<String, Swarm>()
    fun swarm(project: String) = swarms.getOrPut(project) { Swarm(this, project) }
    private val gitWork = HashMap<String, GitWork>()
    fun gitWork(project: String) = gitWork.getOrPut(project) { GitWork(this, project) }
    private val openFiles = HashMap<String, OpenFiles>()
    fun openFiles(project: String) = openFiles.getOrPut(project) { OpenFiles(File(linux.projects, project), Drafts(File(filesDir, "drafts/$project")), scope) { settings.state.value.autosave } }
    /** Android may close the app soon. */
    fun keepTyping() = openFiles.values.forEach { it.keepAll() }
    /** Stops everything that belongs to a project, before it is deleted. */
    suspend fun closeProject(name: String) { swarm(name).forget(); swarms.remove(name); terminals.close(name); runner.forget(name); openFiles.remove(name)?.forget(); gitWork.remove(name); chats.forget(name); File(filesDir, "drafts/$name").deleteRecursively() }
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

    /** Ends every chat, swarm, run and terminal. */
    private suspend fun stopEverything() { swarms.values.forEach { it.stopAll() }; terminals.closeAll(""); chats.stopAll() }

    /** Puts in a clean Linux and keeps projects, sign-ins, chats and settings. */
    fun repairLinux() = scope.launch(Dispatchers.Main) { stopEverything(); linux.reset(); startSetup() }

    /** What updating the tools is doing, or how it ended. Null before the first time. */
    val toolUpdate = MutableStateFlow<String?>(null)
    fun updateTools() {
        if (toolUpdate.value == UPDATING) return
        toolUpdate.value = UPDATING
        KeepAliveService.hold(this, "update", "Updating tools")
        scope.launch {
            toolUpdate.value = runCatching { linux.update() }.fold({ "Up to date" }, { "That didn't work: ${it.message}" })
            KeepAliveService.release(this@App, "update")
        }
    }

    fun checkAccount() { if (linux.state.value.ready) scope.launch { runCatching { linux.account() }.onSuccess { account.value = it } } }

    /** Tells the person something about a project, but only while they are somewhere else. */
    fun alert(project: String, id: Int, title: String, text: String) {
        if (visible) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("attention", "Claude needs you or has finished", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(this, project.hashCode(), Intent(this, MainActivity::class.java).putExtra("project", project), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(project, id, Notification.Builder(this, "attention").setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(true).build())
    }
    companion object { const val UPDATING = "Updating" }
}

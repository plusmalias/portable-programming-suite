package com.ppsuite.app

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import com.ppsuite.app.linux.Account
import com.ppsuite.app.linux.Linux
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class App : Application() {
    val settings by lazy { SettingsStore(this) }
    val linux by lazy { Linux(this) }
    val terminals by lazy { Terminals(this) }
    val projects by lazy { Projects(linux) }
    val chats by lazy { Chats(this) }
    val runner by lazy { Runner(this) }
    val toolkits by lazy { Toolkits(this) }
    val gitHub by lazy { GitHub(this) }
    private val swarms = HashMap<String, Swarm>()
    fun swarm(project: String) = swarms.getOrPut(project) { Swarm(this, project) }
    private val gitWork = HashMap<String, GitWork>()
    fun gitWork(project: String) = gitWork.getOrPut(project) { GitWork(this, project) }
    private val openFiles = HashMap<String, OpenFiles>()
    fun openFiles(project: String) = openFiles.getOrPut(project) { OpenFiles() }
    /** Stops everything that belongs to a project, before it is deleted. */
    suspend fun closeProject(name: String) { swarm(name).forget(); swarms.remove(name); terminals.close(name); runner.forget(name); openFiles.remove(name); gitWork.remove(name); chats.forget(name) }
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

    /** Tells the person something about a project, but only while they are somewhere else. */
    fun alert(project: String, id: Int, title: String, text: String) {
        if (visible) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("attention", "Claude needs you or has finished", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(this, project.hashCode(), Intent(this, MainActivity::class.java).putExtra("project", project), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(project, id, Notification.Builder(this, "attention").setSmallIcon(R.drawable.ic_note).setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(true).build())
    }
}

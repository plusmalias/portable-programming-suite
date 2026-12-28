package com.ppsuite.app

import android.app.NotificationManager
import android.util.Log
import com.ppsuite.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class SavedChat(val id: String, val title: String, val time: Long)

class Chats(private val app: App) {
    private val open = ConcurrentHashMap<String, Chat>()
    fun of(project: String): Chat = open.getOrPut(project) { Chat(app, project) }
    suspend fun stopAll() = open.values.forEach { it.stop() }

    /** The project is being deleted. Its chats go too, so a new project with this name never shows them. */
    suspend fun forget(project: String) {
        open.remove(project)?.stop()
        withContext(Dispatchers.IO) { folder(project).listFiles { f -> f.extension == "jsonl" }.orEmpty().filter { f -> runCatching { f.useLines { Transcript.belongs(it, Projects.guest(project), unsure = false) } }.getOrDefault(false) }.forEach { it.delete() }; app.attachments.forget(project) }
    }

    /** Where Claude Code keeps the chats of a project. Projects with similar names can share this folder. */
    fun folder(project: String) = File(app.linux.rootfs, "root/.claude/projects/${Transcript.folderName(Projects.guest(project))}")

    /** The saved chats of one project, newest first. */
    fun files(project: String): List<File> = folder(project).listFiles { f -> f.extension == "jsonl" }.orEmpty().sortedByDescending { it.lastModified() }
        .filter { f -> runCatching { f.useLines { Transcript.belongs(it, Projects.guest(project)) } }.getOrDefault(false) }
}

/** The chat of one project. Claude Code only runs while it's needed; the conversation is resumed by its id. */
class Chat(private val app: App, val project: String) {
    private val _state = MutableStateFlow(ChatState(mode = app.settings.state.value.defaultMode))
    val state: StateFlow<ChatState> = _state
    private val diffs = ConcurrentHashMap<String, List<DiffLine>>()
    private val lock = Mutex()
    private var session: ClaudeSession? = null
    private var process: Process? = null
    private var idle: Job? = null
    private val folder = app.chats.folder(project)
    /** Picked for the next message and not sent yet. Main thread only. */
    val attached = androidx.compose.runtime.mutableStateListOf<Attachment>()
    /** What the person picked, as Claude Code calls it. */
    private val _model = MutableStateFlow(app.settings.state.value.model)
    val model: StateFlow<String> = _model
    private val ready = app.scope.launch { lock.withLock { saved().firstOrNull()?.let { load(it.id) } } }

    fun saved(): List<SavedChat> = app.chats.files(project).take(50)
        .mapNotNull { f -> runCatching { f.useLines { Transcript.title(it) } }.getOrNull()?.let { SavedChat(f.nameWithoutExtension, it, f.lastModified()) } }

    private fun load(id: String) {
        val mode = _state.value.mode
        runCatching { File(folder, "$id.jsonl").useLines { Transcript.load(it, id) } }.onSuccess { _state.value = it.copy(mode = mode) }
            .onFailure { Log.e("PPSuite", "Could not read a saved chat", it) }
    }

    fun openSaved(id: String) = app.scope.launch { ready.join(); lock.withLock { end(); load(id) } }
    fun newChat() = app.scope.launch { ready.join(); lock.withLock { end(); _state.value = ChatState(mode = _state.value.mode) } }
    suspend fun stop() = lock.withLock { withContext(Dispatchers.IO) { end() } }

    /** Photos go along with the message. Other files are already where Claude can read them, so it only needs to know where. */
    fun send(text: String, with: List<Attachment> = emptyList()) = app.scope.launch {
        val files = with.mapNotNull { it.path }
        val full = if (files.isEmpty()) text else "$text\n\nAttached files:\n${files.joinToString("\n") { "- $it" }}".trim()
        ready.join()
        lock.withLock {
            idle?.cancel()
            KeepAliveService.hold(app, "chat:$project", "Claude is working in $project")
            attempt { (session ?: start()).send(full, with.mapNotNull { it.picture }) }
        }
    }

    fun answer(requestId: String, allow: Boolean, input: JsonObject? = null) = app.scope.launch { attempt { session?.answer(requestId, allow, input = input) } }
    fun interrupt() = app.scope.launch { attempt { session?.interrupt() } }
    fun setMode(mode: PermissionMode) = app.scope.launch { lock.withLock { session?.let { attempt { it.setMode(mode) } } ?: _state.update { it.copy(mode = mode) } } }

    /** Also what new chats use from now on. */
    fun setModel(m: String) = app.scope.launch { _model.value = m; app.settings.update { it.copy(model = m) }; lock.withLock { session?.let { attempt { it.setModel(m) } } } }

    private inline fun attempt(block: () -> Unit) = try { block() } catch (e: java.io.IOException) {
        Log.e("PPSuite", "Chat process", e)
        KeepAliveService.release(app, "chat:$project")
        _state.update { it.disconnected("Claude Code isn't responding. Send your message again.") }
    }

    private fun start(): ClaudeSession {
        val before = _state.value
        val p = app.linux.process(Protocol.launchArgs(before.sessionId, before.mode, _model.value, app.attachments.folder(project).also { app.linux.hostFile(it).mkdirs() }), Projects.guest(project)).start()
        val s = ClaudeSession(p.inputStream, p.outputStream, before, ::onEvent)
        process = p; session = s
        val errors = ArrayDeque<String>()
        app.scope.launch { runCatching { p.errorStream.bufferedReader().forEachLine { synchronized(errors) { errors += it; if (errors.size > 8) errors.removeFirst() } } } }
        val mirror = app.scope.launch { s.state.collect { _state.value = it } }
        app.scope.launch {
            s.run()
            val finished = p.waitFor(10, TimeUnit.SECONDS) || run { p.destroy(); false }
            mirror.cancelAndJoin()
            // Someone who already moved on to another chat must not get this one's ending.
            if (session === s) {
                session = null; process = null
                val failed = finished && p.exitValue() != 0
                val detail = synchronized(errors) { errors.joinToString("\n") }
                _state.value = s.state.value.let { if (failed && detail.isNotBlank()) it.copy(items = it.items + ChatItem.Notice(detail, true)) else it }
                KeepAliveService.release(app, "chat:$project")
            }
        }
        return s
    }

    private fun end() {
        idle?.cancel()
        val s = session ?: return
        val p = process
        session = null; process = null
        s.close()
        _state.value = s.state.value.disconnected(null)
        if (p != null && !p.waitFor(3, TimeUnit.SECONDS)) p.destroy()
        KeepAliveService.release(app, "chat:$project")
    }

    private fun onEvent(e: Event) {
        when (e) {
            is Event.Models -> app.settings.sawModels(e.list)
            is Event.ToolUse -> remember(e.id, e.name, e.input)
            is Event.PermissionRequest -> { remember(e.toolUseId ?: e.requestId, e.tool, e.input); notify("Claude needs your OK in $project", toolTitle(e.tool, e.input)) }
            is Event.TurnDone -> {
                KeepAliveService.release(app, "chat:$project")
                notify(if (e.isError) "Claude stopped in $project" else "Claude finished in $project", e.message.orEmpty().take(200))
                // Claude Code uses about 200 MB, so don't keep it around unused.
                idle?.cancel(); idle = app.scope.launch { delay(IDLE_MS); lock.withLock { if (!_state.value.busy) withContext(NonCancellable) { end() } } }
            }
            else -> {}
        }
    }

    /** Works the change out now, while the file still has its old content. */
    private fun remember(id: String, tool: String, input: JsonObject) {
        if (tool != "Write" && tool != "Edit") return
        val old = input.str("file_path")?.let { runCatching { Projects.readText(app.linux.hostFile(it)) }.getOrNull() }
        DiffModel.forTool(tool, input, old)?.let { diffs.putIfAbsent(id, it) }
    }

    fun diff(t: ChatItem.Tool): List<DiffLine>? = diffs[t.id] ?: DiffModel.forTool(t.name, t.input, null)

    fun toolTitle(tool: String, input: JsonObject): String {
        val path = (input.str("file_path") ?: input.str("notebook_path") ?: input.str("path"))?.removePrefix(Projects.guest(project) + "/")
        return when (tool) {
            "Bash" -> input.str("command").orEmpty().lineSequence().first()
            "Write" -> "Write $path"
            "Edit" -> "Change $path"
            "Read" -> "Read $path"
            "Glob", "Grep" -> "Search for ${input.str("pattern")}"
            "WebFetch" -> "Open ${input.str("url")}"
            "WebSearch" -> "Search the web for ${input.str("query")}"
            "ExitPlanMode" -> "Plan"
            Questions.TOOL -> "Question"
            else -> tool + (input.str("description")?.let { ": $it" } ?: "")
        }
    }

    private fun notify(title: String, text: String) {
        app.alert(project, 2, title, text)
    }

    fun clearNotification() = app.getSystemService(NotificationManager::class.java).cancel(project, 2)

    private companion object { const val IDLE_MS = 10 * 60 * 1000L }
}

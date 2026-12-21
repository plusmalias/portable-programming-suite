package com.ppsuite.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ppsuite.core.LocalUrl
import com.ppsuite.core.ProjectType
import com.ppsuite.core.RunChoice
import com.ppsuite.core.RunOutput
import com.termux.terminal.TerminalSession
import java.io.File

/** The latest run in a project. The screen reads it, so everything here is used on the main thread. */
class Run(val number: Int, val command: String, val session: TerminalSession) {
    var running by mutableStateOf(true)
    var exit by mutableStateOf<Int?>(null)
    var stopped by mutableStateOf(false)
    val failed get() = !running && !stopped && exit != 0
    val output: String get() = session.emulator?.screen?.transcriptText.orEmpty()
    val fixRequest: String get() = RunOutput.fixRequest(command, exit ?: -1, output)
}

/** Runs a project's command in a real terminal, so colours, questions and Ctrl-C work. */
class Runner(private val app: App) {
    class Slot { var run by mutableStateOf<Run?>(null); var address by mutableStateOf<String?>(null) }

    private val slots = HashMap<String, Slot>()
    private val prefs = app.getSharedPreferences("run", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val waiting = HashSet<TerminalSession>()
    private var count = 0

    init { app.terminals.watchers += ::changed }

    fun slot(project: String) = slots.getOrPut(project) { Slot() }
    private fun key(project: String) = "run:$project"

    fun savedCommand(project: String): String? = prefs.getString(project, null)

    /** Reads the project's files: use it off the main thread. */
    fun choices(project: String): List<RunChoice> {
        val dir = File(app.linux.projects, project)
        return ProjectType.choices(dir.list().orEmpty().toList(), File(dir, "package.json").takeIf { it.isFile }?.let(Projects::readText))
    }

    fun start(project: String, command: String) {
        prefs.edit().putString(project, command).apply()
        app.terminals.close(key(project))
        val session = app.terminals.open(key(project), Projects.guest(project), listOf("/bin/bash", "-lc", command), "Running $project")
        slot(project).apply { run = Run(++count, command, session); address = null }
    }

    /** Asks nicely with Ctrl-C first, then insists. */
    fun stop(project: String) {
        val r = slot(project).run?.takeIf { it.running } ?: return
        if (r.stopped) return app.terminals.end(r.session)
        r.stopped = true
        r.session.write("\u0003")
        main.postDelayed({ if (r.running) app.terminals.end(r.session) }, 3000)
    }

    fun forget(project: String) { app.terminals.close(key(project)); slots.remove(project); prefs.edit().remove(project).apply() }

    private fun changed(s: TerminalSession) {
        val slot = slots.values.firstOrNull { it.run?.session === s } ?: return
        val run = slot.run ?: return
        if (!s.isRunning) { run.running = false; run.exit = s.exitStatus }
        // Servers print their address once, near the start. Look a few times a second at most.
        if (slot.address == null && waiting.add(s)) main.postDelayed({
            waiting.remove(s)
            if (slot.run === run && run.running) LocalUrl.find(run.output)?.let { slot.address = it }
        }, 300)
    }
}

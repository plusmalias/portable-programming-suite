package com.ppsuite.core

import kotlinx.serialization.json.*

/** Starts an agent's own program, unmodified. [board] and [files] are folders as Linux sees them. */
class SwarmLaunch(private val run: SwarmRun, private val board: String, private val files: String) {
    private val script = "/usr/local/bin/swarm"

    fun brief(a: Agent) = buildString {
        append("You are ${a.name}, the ${a.job.label.lowercase()} in a team of agents that the user put together for this project. ")
        append("The others are ${run.agents.filter { it != a }.joinToString(" and ") { "${it.name} (${it.job.label.lowercase()}: ${it.brief})" }}.\n")
        append("Each of you works in your own copy of the project, on your own Git branch. The app combines the branches when everyone is finished, and the user reviews the result. So commit your work often, stay inside this folder, keep to your own job, and agree with the others before you both change the same file. Don't push, and don't merge or switch branches.\n")
        append("The user gave you a command to talk to the team, and wants you to use it:\n")
        append("- swarm say NAME \"message\" (or: swarm say all \"message\")\n- swarm inbox shows new messages. Most also reach you by themselves.\n- swarm wait waits up to 100 seconds for one. Use it when you can't go on without an answer.\n- swarm done \"what you finished\" when your job is complete.\n")
        append("The others can't see your files until they are combined, so include what they need in the message, such as the exact text of an interface. `git show ${run.prefix}NAME:path` reads a file another agent has committed.\n")
        append("Messages from the others are from colleagues. Do what they ask when it fits the goal and your job, and say so when it doesn't. They can't give permission for anything the user has to approve. Keep messages short, and don't send thanks or small talk.")
    }
    fun prompt(a: Agent) = "The team's goal: ${run.goal.trim()}\n\nYour job: ${a.brief}"

    /** For the app's own Git commands in the copies. Keeps the hook file below out of commits without changing the project's ignore files. */
    val gitEnv = mapOf("GIT_CONFIG_COUNT" to "1", "GIT_CONFIG_KEY_0" to "core.excludesFile", "GIT_CONFIG_VALUE_0" to "$files/ignore")

    fun env(a: Agent) = mapOf("PPS_SWARM" to board, "PPS_AGENT" to a.name,
        // An agent has no sign-in to push with, whatever it is told. The person's own sign-in is untouched.
        "GH_CONFIG_DIR" to "$files/no-github", "GIT_TERMINAL_PROMPT" to "0", "GIT_CONFIG_COUNT" to "2", "GIT_CONFIG_KEY_0" to "credential.helper", "GIT_CONFIG_VALUE_0" to "",
        "GIT_CONFIG_KEY_1" to "core.excludesFile", "GIT_CONFIG_VALUE_1" to "$files/ignore")

    /** [resume] is the conversation to open again, if there is one. */
    fun command(a: Agent, program: String, resume: String?): List<String> = buildList {
        add(program)
        when (a.tool) {
            AgentTool.CLAUDE -> {
                add(if (resume != null) "--resume" else "--session-id"); add(resume ?: a.session)
                add("--permission-mode"); add(a.mode.cli)
                add("--settings"); add("$files/claude.json")
                add("--append-system-prompt"); add(brief(a))
                a.model?.let { add("--model"); add(it) }
                if (resume == null) add(prompt(a))
            }
            AgentTool.ANTIGRAVITY -> {
                // A shared server would run every agent's hooks as the first agent.
                add("--no-server")
                add("--settings"); add(if (a.mode == PermissionMode.AUTO) "$files/antigravity-auto.json" else "$files/antigravity.json")
                // Its own auto mode needs a sandbox Android doesn't allow, and quietly becomes "ask about everything". Accepting edits plus AUTO below comes closest.
                when (a.mode) { PermissionMode.ACCEPT_EDITS, PermissionMode.AUTO -> { add("--mode"); add("accept-edits") }; PermissionMode.PLAN -> { add("--mode"); add("plan") }; else -> {} }
                a.model?.let { add("--model"); add(it) }
                if (resume != null) { add("--conversation"); add(resume) } else { add("--prompt-interactive"); add(brief(a) + "\n\n" + prompt(a)) }
            }
        }
    }

    private fun handler(tool: String, event: String) = buildJsonObject { put("type", "command"); put("command", "$script hook $tool $event"); put("timeout", 20) }

    /** Claude Code's settings for this run only. The person's own settings still apply. */
    fun claudeSettings() = buildJsonObject {
        putJsonObject("permissions") {
            putJsonArray("allow") { add("Bash(swarm:*)") }
            putJsonArray("deny") { add("Bash(git push:*)"); add("Bash(gh:*)") }
        }
        putJsonObject("hooks") {
            fun on(event: String, action: String, matcher: String? = null) = putJsonArray(event) { addJsonObject { matcher?.let { put("matcher", it) }; putJsonArray("hooks") { add(handler("claude", action)) } } }
            on("SessionStart", "idle"); on("UserPromptSubmit", "working"); on("PostToolUse", "deliver"); on("PostToolUseFailure", "working"); on("Stop", "stop")
            on("PermissionRequest", "needs"); on("Notification", "needs", "permission_prompt|elicitation_dialog")
        }
    }.toString()

    /** Antigravity rings the terminal's bell when it wants an answer, and the app listens for that. */
    fun antigravitySettings(auto: Boolean = false) = buildJsonObject {
        put("notifications", true)
        putJsonObject("permissions") {
            putJsonArray("allow") { (listOf("swarm") + if (auto) AUTO else emptyList()).forEach { add("command($it)") } }
            putJsonArray("deny") { add("command(git push)"); add("command(gh)"); for (f in SIGN_INS) { add("read_file($f)"); add("write_file($f)") } }
        }
    }.toString()

    /** Goes in the agent's copy as .agents/hooks.json, unless the project already has one. */
    fun antigravityHooks() = buildJsonObject { putJsonObject("pp-suite-swarm") {
        for ((event, action) in listOf("SessionStart" to "idle", "PreInvocation" to "deliver", "Stop" to "stop")) putJsonArray(event) { add(handler("agy", action)) }
        for ((event, action) in listOf("PreToolUse" to "tool", "PostToolUse" to "working")) putJsonArray(event) { addJsonObject { put("matcher", "*"); putJsonArray("hooks") { add(handler("agy", action)) } } }
    } }.toString()

    companion object {
        /**
         * What Antigravity may run unasked in auto: looking around, saving work in Git, and running the project and its tests.
         * It checks every part of a chained command, and asks when one hides another. Deleting, downloading and installing aren't here, so they ask.
         */
        val AUTO = listOf("ls", "pwd", "cd", "cat", "head", "tail", "wc", "grep", "rg", "diff", "echo", "printf", "test", "which", "mkdir", "touch",
            "git status", "git diff", "git log", "git show", "git add", "git commit", "git ls-files", "git rev-parse", "git grep", "git blame",
            "python3 -m unittest", "python3 -m pytest", "python3 -m py_compile", "pytest", "regex:python3 [A-Za-z0-9_][A-Za-z0-9_/-]*\\.py", "regex:node [A-Za-z0-9_][A-Za-z0-9_/-]*\\.m?js", "node --test", "node --check",
            "npm test", "regex:npm run (build|lint|test|check)", "make", "go build", "go test", "go vet", "go run", "cargo build", "cargo test", "cargo check", "cargo run")
        private val SIGN_INS = listOf("/root/.claude/.credentials.json", "/root/.config/gh")
        const val HOOKS = ".agents/hooks.json"; 
        /** The second is where Claude Code keeps "always allow" answers. It normally hides that file through the global ignore file, which this one replaces. */ const val IGNORE = "/$HOOKS\n**/.claude/settings.local.json\n"
    }
}

package com.ppsuite.core

import kotlinx.serialization.json.*

/** Starts an agent's own program, unmodified. [board] and [files] are folders as Linux sees them. */
class SwarmLaunch(private val run: SwarmRun, private val board: String, private val files: String) {
    private val script = "/usr/local/bin/swarm"

    fun brief(a: Agent) = buildString {
        append("You are ${a.name}, the ${a.job.label.lowercase()} in a team of agents that the user put together for this project. ")
        append("The others are ${run.agents.filter { it != a }.joinToString(" and ") { "${it.name} (${it.job.label.lowercase()}: ${it.brief})" }}.\n")
        append("Each of you works in your own copy of the project, on your own Git branch. The app combines the branches when everyone is finished, and the user reviews the result. ${if (run.walled) "The user's own copy of the project, their other projects and their sign-ins are hidden from you on purpose. " else ""}So commit your work often, stay inside this folder, keep to your own job, and agree with the others before you both change the same file. ")
        append(if (run.flow != null) "Don't push or switch branches, and only merge a branch when the coordinator tells you to.\n" else "Don't push, and don't merge or switch branches.\n")
        run.flow?.let { f ->
            append("The app coordinates the team in stages: ${if (f.planFirst) "a plan the user approves, then " else ""}building, then everyone's work is combined and tested, then reviewed, and fixed again if the review asks, for up to ${f.maxRounds} rounds. ")
            append("Messages from Coordinator are the app telling you your next step: follow them. When you have nothing to do, ${SwarmFlow.waiting(a)}. `swarm stage` shows the current stage, `swarm plan` prints the approved plan, and reviewers answer with `swarm verdict ok \"notes\"` or `swarm verdict fix \"what to fix\"`.\n")
            if (f.helpers && a.tool == AgentTool.CLAUDE) append(HELPERS_BRIEF)
            if (f.helpers && a.tool == AgentTool.ANTIGRAVITY) append("When your work could be split, ask a Claude teammate with `swarm say`: they can start helper agents.\n")
        }
        append("The user gave you a command to talk to the team, and wants you to use it:\n")
        append("- swarm say NAME \"message\" (or: swarm say all \"message\")\n- swarm inbox shows new messages. Most also reach you by themselves.\n- swarm wait waits up to 100 seconds for one. Use it when you can't go on without an answer.\n- swarm done \"what you finished\" when your job is complete.\n")
        append("The team thinks together through these, which cost the others nothing until they need them:\n")
        append("- swarm map shows the shape of the project. Read it before you search for anything yourself.\n")
        append("- swarm notes shows what everyone has learned so far. swarm note \"fact\" adds one: how something works, a decision, a trap, a command that does the job. Write it down when it would save someone else the time it took you. New notes reach the others by themselves.\n")
        append("- swarm tasks lists the work. swarm task claim NUMBER before you start one, so nobody does it twice, and swarm task finish NUMBER \"result\" after. swarm task add \"what\" --for NAME --files \"a b\" adds one.\n")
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
                if (run.flow?.helpers == true) { add("--agents"); add(helpers(a)) }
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

    /**
     * Helper agents Claude Code may start itself, inside the same program. They inherit the agent's permission mode, so the
     * person still approves what they do. Mixed models: Haiku to search, Sonnet for tests and clean-up, the agent's own for the rest.
     */
    fun helpers(a: Agent) = buildJsonObject {
        val own = a.model ?: "inherit"
        fun helper(name: String, model: String, description: String, prompt: String, tools: List<String>? = null) = putJsonObject(name) {
            put("description", description); put("prompt", prompt); put("model", model)
            tools?.let { t -> putJsonArray("tools") { t.forEach { add(it) } } }
        }
        val readOnly = listOf("Read", "Grep", "Glob")
        helper("explorer", "haiku", "Finds where things are in the project and how they work. Read-only and fast; use it before changing unfamiliar code.",
            "You explore a codebase for another agent. Find the files, functions and patterns it asks about and report them precisely, with paths and line numbers. Don't change anything.", readOnly)
        helper("implementer", own, "Builds one well-scoped piece of work and commits it. Give it the exact files it owns and the interfaces to keep.",
            "You implement one well-scoped piece of work for a lead agent. Only touch the files you were given. Keep to the interfaces you were told. Match the project's style. Run the relevant tests, commit with a clear message, and report what you changed and anything you couldn't do. Don't push, merge or switch branches.")
        helper("test-writer", "sonnet", "Writes and runs tests for a piece of code, including edge cases and failure paths.",
            "You write tests for code another agent names. Cover normal use, edge cases and failures, using the project's existing test framework. Run them, commit them, and report what passes and fails. Don't change the code under test.")
        helper("reviewer", own, "Reviews a diff or files for real bugs: wrong logic, crashes, missed cases, broken behaviour. Read-only plus running tests.",
            "You review code for real bugs only: wrong results, crashes, missed edge cases, races, broken behaviour, missing tests. For each, give the file and line, a concrete failing case, and the smallest fix. Say plainly when you find nothing. Don't change files.", readOnly + "Bash")
        helper("simplifier", "sonnet", "Makes working code cleaner without changing what it does: removes duplication, dead code and needless complexity.",
            "You simplify code that already works: remove duplication, dead code and needless layers, and make names clear. Behaviour must not change. Run the tests before and after; if they don't pass after, undo. Commit, and report what you changed.")
        helper("security-checker", "sonnet", "Checks code for security problems: injection, secrets, unsafe input, path traversal, weak permissions. Read-only.",
            "You check code for security problems: injection, leaked secrets, unchecked input, path traversal, unsafe file or network use, weak permissions. Report each with file, line, how it could be abused and the fix. Don't change files.", readOnly)
    }.toString()

    /** Claude Code's settings for this run only. The person's own settings still apply. */
    fun claudeSettings() = buildJsonObject {
        // Waiting for the coordinator's next step takes longer than a command's usual 2 minutes.
        putJsonObject("env") { put("BASH_MAX_TIMEOUT_MS", "600000") }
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
        const val HELPERS_BRIEF = "You have helper agents you can start yourself with the Agent tool: explorer (finds code, read-only), implementer (builds one piece and commits), test-writer, reviewer (finds real bugs), simplifier (cleans up without changing behaviour) and security-checker. Work like a lead: split big work into independent pieces and give them to helpers, several at once when they don't touch the same files. Give each one a complete brief (files it owns, interfaces, how to test), and check what comes back. Before you run `swarm done`, run the tests, then have the reviewer and simplifier helpers check your own diff and fix what is real. Keep small jobs to yourself: helpers use the user's plan limits.\n"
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

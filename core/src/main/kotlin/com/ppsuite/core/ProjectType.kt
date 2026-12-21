package com.ppsuite.core

import kotlinx.serialization.json.JsonObject

/** Optional tools, added when a project needs them. [program] exists once they are installed. */
enum class Toolkit(val label: String, val detail: String, val packages: String, val program: String, val sizeMb: Int) {
    C("C and C++", "gcc, make and cmake", "build-base cmake", "usr/bin/gcc", 250),
    GO("Go", "The Go compiler and tools", "go", "usr/bin/go", 250),
    GITHUB("GitHub", "Private repositories, pushing and pull requests", "github-cli", "usr/bin/gh", 40),
    RUST("Rust", "rustc and cargo", "rust cargo", "usr/bin/cargo", 700),
}

/** [needs] is missing from a fresh setup. [soon] marks project types PP Suite recognises but can't build yet. */
data class RunChoice(val label: String, val command: String, val needs: Toolkit? = null, val soon: String? = null)

object ProjectType {
    /** Ways to run a project, best guess first. [names] are the files at its top level; [packageJson] is that file's text. */
    fun choices(names: Collection<String>, packageJson: String? = null): List<RunChoice> = buildList {
        val files = names.toSet()
        if ("package.json" in files) {
            val scripts = runCatching { (Protocol.json.parseToJsonElement(packageJson.orEmpty()) as JsonObject).obj("scripts")?.keys }.getOrNull().orEmpty()
            val order = listOf("dev", "start", "serve", "test", "build")
            for (s in scripts.sortedBy { order.indexOf(it).let { i -> if (i < 0) order.size else i } })
                if (SCRIPT.matches(s)) add(RunChoice("npm run $s", "[ -d node_modules ] || npm install; npm run $s"))
            if (scripts.isEmpty()) listOf("index.js", "server.js", "main.js").firstOrNull { it in files }?.let { add(RunChoice("Node: $it", "[ -d node_modules ] || npm install; node $it")) }
        }
        if ("application.fam" in files) add(RunChoice("Flipper app", "", soon = "Building Flipper apps on the phone is coming in a later update."))
        if ("gradlew" in files || "settings.gradle.kts" in files || "settings.gradle" in files) add(RunChoice("Android or Gradle", "", soon = "Building Android apps on the phone is coming in a later update."))
        if ("Cargo.toml" in files) add(RunChoice("Rust", "cargo run", Toolkit.RUST))
        if ("go.mod" in files) add(RunChoice("Go", "go run .", Toolkit.GO))
        if ("manage.py" in files) add(RunChoice("Django", "python3 manage.py runserver 127.0.0.1:8000"))
        val python = files.filter { it.endsWith(".py") && it != "manage.py" }
        val main = listOf("main.py", "app.py", "run.py")
        for (f in python.sortedWith(compareBy({ main.indexOf(it).let { i -> if (i < 0) main.size else i } }, { it }))) add(RunChoice("Python: $f", "python3 ${quote(f)}"))
        if ("Makefile" in files || "makefile" in files) add(RunChoice("make", "make", Toolkit.C))
        if ("package.json" !in files) for (f in files.filter { it.endsWith(".js") || it.endsWith(".mjs") }.sorted()) if ("index.html" !in files) add(RunChoice("Node: $f", "node ${quote(f)}"))
        if ("package.json" !in files && "index.html" in files) add(RunChoice("Website", "python3 -u -m http.server 8000 --bind 127.0.0.1"))
        if ("Makefile" !in files) for (f in files.filter { it.endsWith(".c") || it.endsWith(".cpp") }.sorted()) {
            val cc = if (f.endsWith(".c")) "gcc" else "g++"
            if ("application.fam" !in files) add(RunChoice("C: $f", "$cc -Wall -o /tmp/pps-run ${quote(f)} -lm && /tmp/pps-run", Toolkit.C))
        }
        for (f in files.filter { it.endsWith(".sh") }.sorted()) add(RunChoice("Script: $f", "bash ${quote(f)}"))
        if (python.isNotEmpty() && ("tests" in files || "pytest.ini" in files)) add(RunChoice("Python tests", "python3 -m unittest discover -s tests"))
    }

    /** Safe to put in a shell command, whatever the file is called. A leading dash must not become an option. */
    fun quote(name: String): String {
        val n = if (name.startsWith("-")) "./$name" else name
        return if (PLAIN.matches(n)) n else "'" + n.replace("'", "'\\''") + "'"
    }

    private val PLAIN = Regex("[A-Za-z0-9_./-]+")
    private val SCRIPT = Regex("[A-Za-z0-9_:.][A-Za-z0-9_:.-]*")
}

/** Addresses the Preview tab may show: only servers on this phone. */
object LocalUrl {
    private val HOSTS = setOf("localhost", "127.0.0.1", "0.0.0.0", "[::1]", "[::]")
    private val URL = Regex("""(?:(https?)://)?([A-Za-z0-9.\[\]:-]*?)(?::(\d{1,5}))?([/?#]\S*)?""")
    private val IN_TEXT = Regex("""https?://(?:localhost|127\.0\.0\.1|0\.0\.0\.0|\[::1?])(?::\d{1,5})?(?:/[^\s"'<>)\]]*)?""")
    private val PYTHON = Regex("""Serving HTTP on \S+ port (\d{1,5})""")

    /** Understands "3000", ":3000/page", "localhost:3000" and full links. Null for anything that isn't on this phone. */
    fun of(text: String): String? {
        val t = text.trim()
        Regex(""":?(\d{1,5})([/?#]\S*)?""").matchEntire(t)?.let { return build("http", it.groupValues[1], it.groupValues[2]) }
        val m = URL.matchEntire(t) ?: return null
        if (m.groupValues[2].lowercase() !in HOSTS) return null
        return build(m.groupValues[1].ifEmpty { "http" }, m.groupValues[3], m.groupValues[4])
    }

    /** The newest address a program printed, such as "Local: http://localhost:5173/". */
    fun find(output: String): String? {
        val link = IN_TEXT.findAll(output).lastOrNull()
        val python = PYTHON.findAll(output).lastOrNull()
        return if (python != null && python.range.first > (link?.range?.first ?: -1) - 80) of(python.groupValues[1]) else link?.let { of(it.value.trimEnd('.', ',')) }
    }

    private fun build(scheme: String, port: String, rest: String): String? {
        if (port.isNotEmpty() && port.toInt() !in 1..65535) return null
        return "$scheme://localhost" + (if (port.isEmpty()) "" else ":$port") + when { rest.isEmpty() -> "/"; rest.startsWith("/") -> rest; else -> "/$rest" }
    }
}

object RunOutput {
    /** The end of a failed run, ready to hand to Claude. */
    fun fixRequest(command: String, exit: Int, output: String): String {
        val lines = output.trimEnd().lines().map { it.trimEnd() }.dropLastWhile { it.isBlank() || it.startsWith("[Process completed") }
        val tail = lines.takeLast(120).joinToString("\n").takeLast(8000)
        return "I ran this and it failed with exit code $exit:\n\n$command\n\nThe end of the output:\n\n```\n$tail\n```\n\nFind the cause and fix it."
    }
}

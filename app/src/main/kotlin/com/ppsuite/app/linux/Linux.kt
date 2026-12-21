package com.ppsuite.app.linux

import android.content.Context
import android.net.ConnectivityManager
import android.os.StatFs
import android.util.Log
import com.ppsuite.core.Output
import com.ppsuite.core.Proot
import com.ppsuite.core.Protocol
import com.ppsuite.core.Rootfs
import com.ppsuite.core.bool
import com.ppsuite.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest

enum class Step(val label: String) {
    UNPACK("Unpack Linux"), TOOLS("Install programming tools"), CLAUDE("Download Claude Code"), CHECK("Check it runs"),
}

data class SetupState(
    val done: Set<Step> = emptySet(), val running: Step? = null, val error: String? = null,
    val version: String? = null, val log: List<String> = emptyList(),
) {
    val ready get() = Step.CHECK in done
}

data class Account(val loggedIn: Boolean, val email: String?, val plan: String?)

/** The Alpine Linux system inside the app's private storage. */
class Linux(private val context: Context) {
    private val base = context.filesDir
    val rootfs = File(base, "alpine")
    val projects = File(base, "projects")
    private val tmp = File(context.cacheDir, "proot")
    private val marks = File(base, "setup")
    private val standInDir = File(base, "proc")

    private val _state = MutableStateFlow(SetupState())
    val state: StateFlow<SetupState> = _state

    init {
        // "Check" runs again after each app start only if it never passed.
        val done = Step.entries.filter { File(marks, it.name).exists() }.toSet()
        _state.value = SetupState(done = done, version = File(marks, Step.CHECK.name).takeIf { it.exists() }?.readText())
    }

    private val proot: Proot by lazy {
        val libs = context.applicationInfo.nativeLibraryDir
        Proot(
            "$libs/libproot.so", "$libs/libproot-loader.so", rootfs.path, projects.path, tmp.path,
            standIns = makeStandIns(), noSeccomp = File(base, "no-seccomp").exists(),
        )
    }

    fun command(guest: List<String>, cwd: String = "/root", env: Map<String, String> = emptyMap()): List<String> {
        tmp.mkdirs(); projects.mkdirs(); writeDns(); fixTmp()
        return proot.command(guest, cwd, env)
    }
    val hostEnv get() = proot.hostEnv

    fun process(guest: List<String>, cwd: String = "/root", env: Map<String, String> = emptyMap()): ProcessBuilder =
        ProcessBuilder(command(guest, cwd, env)).directory(base).apply { environment().putAll(hostEnv) }

    /** Runs to the end, passing each output line on. Returns the exit code. */
    fun run(guest: List<String>, onLine: (String) -> Unit): Int {
        val p = process(guest).redirectErrorStream(true).start()
        p.outputStream.close()
        p.inputStream.bufferedReader().forEachLine(onLine)
        return p.waitFor()
    }

    fun freeMb() = StatFs(base.path).availableBytes / 1_000_000

    /** Runs to the end and returns what it printed. */
    fun capture(guest: List<String>, cwd: String = "/root", env: Map<String, String> = emptyMap()): Output {
        val p = process(guest, cwd, mapOf("GIT_OPTIONAL_LOCKS" to "0", "GIT_TERMINAL_PROMPT" to "0") + env).start()
        p.outputStream.close()
        var error = ""
        val t = kotlin.concurrent.thread { error = runCatching { p.errorStream.bufferedReader().readText() }.getOrDefault("") }
        val text = p.inputStream.bufferedReader().readText()
        t.join()
        return Output(p.waitFor(), text, error.trim())
    }

    /** Asks Claude Code who is signed in. The sign-in itself is never read. */
    fun account(): Account {
        val o = capture(listOf("claude", "auth", "status"))
        val j = runCatching { Protocol.json.parseToJsonElement(o.text) as JsonObject }.getOrNull() ?: return Account(false, null, null)
        return Account(j.bool("loggedIn") ?: false, j.str("email"), j.str("planTier") ?: j.str("subscriptionType"))
    }

    /** The phone's file behind a path inside Linux. */
    fun hostFile(guestPath: String): File =
        if (guestPath.startsWith(Proot.GUEST_PROJECTS + "/")) File(projects, guestPath.removePrefix(Proot.GUEST_PROJECTS + "/"))
        else File(rootfs, guestPath.trimStart('/'))

    /** Installs whatever is missing. Safe to call again after a failure: finished steps are kept. */
    @Synchronized
    fun setup() {
        _state.update { it.copy(error = null) }
        for (step in Step.entries) {
            if (File(marks, step.name).exists()) continue
            _state.update { it.copy(running = step) }
            log("== ${step.label}")
            try {
                var note = ""
                when (step) {
                    Step.UNPACK -> unpack()
                    Step.TOOLS -> sh("apk update && apk add bash curl git less nodejs npm openssh-client-default python3 py3-pip ripgrep ca-certificates tzdata")
                    Step.CLAUDE -> installClaude()
                    Step.CHECK -> note = check()
                }
                marks.mkdirs(); File(marks, step.name).writeText(note)
                _state.update { it.copy(done = it.done + step, running = null, version = note.ifEmpty { it.version }) }
            } catch (e: Exception) {
                Log.e(TAG, "Setup step ${step.name} failed", e)
                log("Failed: ${e.message}")
                _state.update { it.copy(running = null, error = "${step.label} failed: ${e.message}") }
                return
            }
        }
    }

    private fun unpack() {
        val free = StatFs(base.path).availableBytes
        if (free < NEEDED_BYTES) throw IOException("needs about ${NEEDED_BYTES / GB_TENTH / 10.0} GB free, this phone has ${free / GB_TENTH / 10.0} GB")
        // Unpack beside the final place, so a cut-off attempt is never mistaken for a working system.
        val partial = File(base, "alpine.partial")
        deleteTree(partial)
        context.assets.open("alpine-rootfs.bin").use { Rootfs.unpack(it, partial.toPath()) }
        File(partial, "root/projects").mkdirs()
        // Programs inside open web pages by handing the link to the app.
        File(partial, "usr/local/bin/xdg-open").apply {
            parentFile!!.mkdirs()
            writeText("#!/bin/sh\nprintf '%s\\n' \"\$1\" > /root/.open-url.tmp && mv /root/.open-url.tmp /root/.open-url\n")
            setExecutable(true)
        }
        if (rootfs.exists()) throw IOException("a Linux folder already exists")
        if (!partial.renameTo(rootfs)) throw IOException("could not move the Linux folder into place")
    }

    /** Anthropic's signed Alpine repository, stable channel. The key is checked against the published fingerprint. */
    private fun installClaude() {
        val key = URL(KEY_URL).openConnection().apply { connectTimeout = 20_000; readTimeout = 20_000 }.getInputStream().use { it.readBytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02x".format(it) }
        if (sha != KEY_SHA256) throw IOException("the signing key doesn't match the one Anthropic publishes")
        File(rootfs, "etc/apk/keys/claude-code.rsa.pub").writeBytes(key)
        val repos = File(rootfs, "etc/apk/repositories")
        if (REPO !in repos.readText().lines()) repos.appendText("\n$REPO\n")
        sh("apk update && apk add claude-code")
    }

    private fun check(): String {
        val out = ArrayList<String>()
        val code = run(listOf("claude", "--version")) { out += it; log(it) }
        if (code != 0) throw IOException("claude exited with code $code")
        return out.lastOrNull { it.contains("Claude Code") } ?: throw IOException("unexpected answer: ${out.lastOrNull()}")
    }

    private fun sh(script: String) {
        val code = run(listOf("/bin/sh", "-c", script), ::log)
        if (code != 0) throw IOException("exit code $code")
    }

    fun log(line: String) {
        Log.i(TAG, line)
        _state.update { it.copy(log = (it.log + line).takeLast(400)) }
    }

    /** Unpacking can't set the sticky bit, and Claude Code turns features off when /tmp lacks it. */
    private fun fixTmp() {
        for (dir in listOf("tmp", "var/tmp")) File(rootfs, dir).takeIf { it.isDirectory }?.let { d ->
            runCatching { android.system.Os.chmod(d.path, 0b001_111_111_111) }.onFailure { Log.w(TAG, "chmod ${d.path}", it) }
        }
    }

    /** Uses the phone's current DNS servers, with public ones as a fallback. */
    private fun writeDns() {
        val etc = File(rootfs, "etc")
        if (!etc.isDirectory) return
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val own = cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
            .filter { !it.isLinkLocalAddress }.mapNotNull { it.hostAddress }
        val text = (own + listOf("1.1.1.1", "8.8.8.8")).distinct().take(3).joinToString("") { "nameserver $it\n" }
        val file = File(etc, "resolv.conf")
        if (!file.exists() || file.readText() != text) file.writeText(text)
    }

    private fun makeStandIns(): Map<String, String> {
        val cpus = Runtime.getRuntime().availableProcessors()
        val fake = mapOf(
            "/proc/stat" to buildString {
                append("cpu  1000 0 1000 10000 0 0 0 0 0 0\n")
                repeat(cpus) { append("cpu$it 100 0 100 1000 0 0 0 0 0 0\n") }
                append("intr 1\nctxt 1\nbtime 1700000000\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n")
            },
            "/proc/loadavg" to "0.10 0.10 0.10 1/100 1000\n",
            "/proc/uptime" to "10000.00 10000.00\n",
            "/proc/version" to "Linux version ${System.getProperty("os.version")} (android)\n",
            "/proc/vmstat" to "nr_free_pages 100000\n",
        )
        standInDir.mkdirs()
        return fake.filterKeys { runCatching { File(it).inputStream().use { s -> s.read() } }.isFailure }.mapValues { (path, text) ->
            File(standInDir, path.substringAfterLast('/')).apply { writeText(text) }.path
        }
    }

    fun deleteTree(f: File) {
        // Don't follow links: they may point anywhere.
        if (!java.nio.file.Files.isSymbolicLink(f.toPath())) f.listFiles()?.forEach(::deleteTree)
        f.delete()
    }

    companion object {
        const val TAG = "PPSuite"
        private const val GB_TENTH = 100_000_000L
        private const val NEEDED_BYTES = 1_500_000_000L
        private const val REPO = "https://downloads.claude.ai/claude-code/apk/stable"
        private const val KEY_URL = "https://downloads.claude.ai/keys/claude-code.rsa.pub"
        private const val KEY_SHA256 = "395759c1f7449ef4cdef305a42e820f3c766d6090d142634ebdb049f113168b6"
    }
}

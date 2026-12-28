package com.ppsuite.app

import android.content.Context
import com.ppsuite.app.linux.Linux
import com.ppsuite.app.linux.Step
import com.ppsuite.core.Toolkit
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest

/**
 * The full version, for downloading outside Google Play. It fetches its tools from their makers and can add more later.
 * Google Play doesn't allow that, so everything that downloads a program lives in this file, and the Play version has its
 * own (app/src/play) without any of it.
 */
object Edition {
    const val PLAY = false
    val steps = Step.entries.toList()
    const val SETUP_NOTE = "Set up (downloads about 250 MB)"

    /** The Linux packed in the app is only a start here, so a new one never replaces it by itself. */
    @Suppress("UNUSED_PARAMETER") fun image(c: Context): String? = null

    fun installTools(l: Linux) = l.sh("apk update && apk add bash curl git less nodejs npm openssh-client-default python3 py3-pip ripgrep ca-certificates tzdata")

    /** Anthropic's signed Alpine repository, stable channel. The key is checked against the published fingerprint. */
    fun installClaude(l: Linux) {
        val key = URL(KEY_URL).openConnection().apply { connectTimeout = 20_000; readTimeout = 20_000 }.getInputStream().use { it.readBytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02x".format(it) }
        if (sha != KEY_SHA256) throw IOException("the signing key doesn't match the one Anthropic publishes")
        File(l.rootfs, "etc/apk/keys/claude-code.rsa.pub").writeBytes(key)
        val repos = File(l.rootfs, "etc/apk/repositories")
        if (REPO !in repos.readText().lines()) repos.appendText("\n$REPO\n")
        l.sh("apk update && apk add claude-code")
    }

    /** Newer versions of Claude Code and every tool. Null where the app itself brings them. */
    val update: String? = "apk update && apk upgrade"

    // The packages hang off one named group, so removing it keeps anything installed by hand.
    fun add(t: Toolkit, group: String): String? = "apk update && apk add -t $group ${t.packages}"
    fun remove(group: String): String? = "apk del $group"

    /** Antigravity only opens a browser when it thinks there is a screen. The link then goes through xdg-open to the phone's browser. */
    val antigravity: List<String>? = Antigravity.PROGRAM.let { p -> listOf("/bin/bash", "-lc", "{ [ -x $p ] || { curl -fsSL -o /tmp/agy-install.sh https://antigravity.google/cli/install.sh && bash /tmp/agy-install.sh; }; } && { $p login --status || DISPLAY=:0 $p login; } || { echo; read -rp 'That did not work. Press Enter to go back. '; }") }

    private const val REPO = "https://downloads.claude.ai/claude-code/apk/stable"
    private const val KEY_URL = "https://downloads.claude.ai/keys/claude-code.rsa.pub"
    private const val KEY_SHA256 = "395759c1f7449ef4cdef305a42e820f3c766d6090d142634ebdb049f113168b6"
}

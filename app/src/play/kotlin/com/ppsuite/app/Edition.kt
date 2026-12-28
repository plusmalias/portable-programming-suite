package com.ppsuite.app

import android.content.Context
import com.ppsuite.app.linux.Linux
import com.ppsuite.app.linux.Step
import com.ppsuite.core.Toolkit

/**
 * The Google Play version. Linux, Claude Code and the tools are all inside the app (native/build-play-image.sh packs them),
 * and it never downloads a program: Google's rules don't allow it. Updates come with updates of the app.
 */
object Edition {
    const val PLAY = true
    val steps = listOf(Step.UNPACK, Step.CHECK)
    const val SETUP_NOTE = "Set up"

    /** Changes with every new packed Linux, so an update of the app brings its tools along. */
    fun image(c: Context): String? = runCatching { c.assets.open("linux.version").use { it.readBytes().decodeToString().trim() } }.getOrNull()

    @Suppress("UNUSED_PARAMETER") fun installTools(l: Linux): Unit = error("packed in the app")
    @Suppress("UNUSED_PARAMETER") fun installClaude(l: Linux): Unit = error("packed in the app")
    val update: String? = null
    @Suppress("UNUSED_PARAMETER") fun add(t: Toolkit, group: String): String? = null
    @Suppress("UNUSED_PARAMETER") fun remove(group: String): String? = null
    val antigravity: List<String>? = null
}

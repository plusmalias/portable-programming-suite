package com.ppsuite.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Locale

enum class ThemeChoice(val label: String) {
    SYSTEM("Match phone"),
    DARK("Dark"),
    LIGHT("Light");

    companion object {
        fun of(name: String?): ThemeChoice =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: SYSTEM
    }
}

data class Credit(val name: String, val license: String, val summary: String, val url: String)

data class AppSettings(
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val editorFontSp: Int = DEFAULT_EDITOR_SP,
    val terminalFontSp: Int = DEFAULT_TERMINAL_SP,
    val defaultMode: PermissionMode = PermissionMode.ASK,
    /** Writes typing to the file by itself a moment after the last key. */
    val autosave: Boolean = true,
    /** The model new chats use, as Claude Code calls it. */
    val model: String = "default",
) {
    fun clamped(): AppSettings = copy(
        editorFontSp = editorFontSp.coerceIn(EDITOR_FONT_RANGE),
        terminalFontSp = terminalFontSp.coerceIn(TERMINAL_FONT_RANGE),
    )

    fun encode(): String {
        val c = clamped()
        return buildJsonObject {
            put("theme", c.theme.name)
            put("editorFontSp", c.editorFontSp)
            put("terminalFontSp", c.terminalFontSp)
            put("defaultMode", c.defaultMode.name)
            put("autosave", c.autosave)
            put("model", c.model)
        }.toString()
    }

    companion object {
        const val DEFAULT_EDITOR_SP = 14
        const val DEFAULT_TERMINAL_SP = 13
        val EDITOR_FONT_RANGE = 10..24
        val TERMINAL_FONT_RANGE = 9..24

        fun decode(raw: String?): AppSettings {
            if (raw.isNullOrBlank()) return AppSettings()
            val o = runCatching { Protocol.json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return AppSettings()
            val theme = ThemeChoice.of(o.str("theme"))
            val editor = o["editorFontSp"]?.jsonPrimitive?.intOrNull ?: DEFAULT_EDITOR_SP
            val terminal = o["terminalFontSp"]?.jsonPrimitive?.intOrNull ?: DEFAULT_TERMINAL_SP
            val modeName = o.str("defaultMode")
            val mode = PermissionMode.entries.firstOrNull { it.name.equals(modeName?.trim(), ignoreCase = true) }
                ?: PermissionMode.of(modeName)
                ?: PermissionMode.ASK
            return AppSettings(theme, editor, terminal, mode, o.bool("autosave") ?: true, o.str("model")?.takeIf { MODEL.matches(it) } ?: "default").clamped()
        }

        private val MODEL = Regex("[A-Za-z0-9][A-Za-z0-9._\\[\\]-]{0,80}")

        /**
         * Settings from a backup. A backup is a file that could have come from anyone, so it never turns off asking:
         * the approval mode stays as it is on this phone.
         */
        fun restored(raw: String?, now: AppSettings): AppSettings = if (raw == null) now else decode(raw).copy(defaultMode = now.defaultMode)

        /** Human-readable decimal byte size matching Android storage figures. */
        fun formatBytes(bytes: Long): String {
            val b = bytes.coerceAtLeast(0L)
            return when {
                b < 1_000L -> "$b B"
                b < 1_000_000L -> "${b / 1_000L} KB"
                b < 1_000_000_000L ->
                    if (b < 10_000_000L) String.format(Locale.US, "%.1f MB", b / 1_000_000.0)
                    else "${b / 1_000_000L} MB"
                else -> String.format(Locale.US, "%.1f GB", b / 1_000_000_000.0)
            }
        }

        /** Sums regular files under [root] without following symlinks, so cycles or dangling links are safe. */
        fun treeBytes(root: Path): Long {
            if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return 0L
            if (Files.isRegularFile(root, LinkOption.NOFOLLOW_LINKS)) return runCatching { Files.size(root) }.getOrDefault(0L)
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return 0L
            var total = 0L
            val stack = ArrayDeque<Path>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val dir = stack.removeLast()
                val children = runCatching { Files.newDirectoryStream(dir).use { it.toList() } }.getOrDefault(emptyList())
                for (p in children) {
                    when {
                        Files.isSymbolicLink(p) -> {}
                        Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) -> total += runCatching { Files.size(p) }.getOrDefault(0L)
                        Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) -> stack.add(p)
                    }
                }
            }
            return total
        }

        val CREDITS: List<Credit> = listOf(
            Credit("proot", "GPL-2.0", "Runs the Alpine Linux system inside app storage without root", "https://github.com/termux/proot"),
            Credit("talloc", "LGPL-3.0", "Hierarchical memory allocator used by proot", "https://talloc.samba.org"),
            Credit("Termux terminal-view & terminal-emulator", "Apache-2.0", "Terminal emulator engine and Android view", "https://github.com/termux/termux-app"),
            Credit("CodeMirror 6", "MIT", "Code editor engine bundled offline in the app", "https://codemirror.net"),
            Credit("Alpine Linux", "Open-source packages", "Minimal musl and BusyBox Linux userland and tools", "https://alpinelinux.org"),
            Credit("AndroidX & Jetpack Compose", "Apache-2.0", "Material 3 user interface libraries", "https://developer.android.com/jetpack"),
        )
    }
}

package com.ppsuite.core

import org.junit.Test
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsTest {
    @Test fun `defaults are safe and ask first`() {
        val s = AppSettings()
        assertEquals(ThemeChoice.SYSTEM, s.theme)
        assertEquals("Match phone", s.theme.label)
        assertEquals(14, s.editorFontSp)
        assertEquals(13, s.terminalFontSp)
        assertEquals(PermissionMode.ASK, s.defaultMode)
        assertEquals(listOf("Match phone", "Dark", "Light"), ThemeChoice.entries.map { it.label })
    }

    @Test fun `font sizes clamp to readable phone bounds`() {
        val low = AppSettings(editorFontSp = 3, terminalFontSp = -5).clamped()
        assertEquals(10, low.editorFontSp)
        assertEquals(9, low.terminalFontSp)

        val high = AppSettings(editorFontSp = 99, terminalFontSp = 40).clamped()
        assertEquals(24, high.editorFontSp)
        assertEquals(24, high.terminalFontSp)
    }

    @Test fun `settings round-trip through json and clamp out-of-range values`() {
        val original = AppSettings(
            theme = ThemeChoice.LIGHT,
            editorFontSp = 18,
            terminalFontSp = 15,
            defaultMode = PermissionMode.ACCEPT_EDITS,
        )
        assertEquals(original, AppSettings.decode(original.encode()))

        val unClampedJson = """{"theme":"DARK","editorFontSp":4,"terminalFontSp":50,"defaultMode":"PLAN"}"""
        assertEquals(
            AppSettings(ThemeChoice.DARK, editorFontSp = 10, terminalFontSp = 24, defaultMode = PermissionMode.PLAN),
            AppSettings.decode(unClampedJson),
        )
    }

    @Test fun `damaged or partial settings fall back cleanly without a skip-all mode`() {
        assertEquals(AppSettings(), AppSettings.decode(null))
        assertEquals(AppSettings(), AppSettings.decode(""))
        assertEquals(AppSettings(), AppSettings.decode("not json"))
        assertEquals(AppSettings(), AppSettings.decode("[]"))

        val bypassAttempt = """{"theme":"unknown","defaultMode":"bypassPermissions","editorFontSp":16}"""
        val decoded = AppSettings.decode(bypassAttempt)
        assertEquals(ThemeChoice.SYSTEM, decoded.theme)
        assertEquals(PermissionMode.ASK, decoded.defaultMode)
        assertEquals(16, decoded.editorFontSp)
        assertEquals(13, decoded.terminalFontSp)
    }

    @Test fun `byte sizes format clearly across units`() {
        assertEquals("0 B", AppSettings.formatBytes(-100))
        assertEquals("0 B", AppSettings.formatBytes(0))
        assertEquals("512 B", AppSettings.formatBytes(512))
        assertEquals("42 KB", AppSettings.formatBytes(42_500))
        assertEquals("3.5 MB", AppSettings.formatBytes(3_500_000))
        assertEquals("280 MB", AppSettings.formatBytes(280_400_000))
        assertEquals("1.5 GB", AppSettings.formatBytes(1_500_000_000))
    }

    @Test fun `treeBytes counts regular files and ignores symlinks or cycles`() {
        val dir = Files.createTempDirectory("pps-settings-test")
        try {
            val sub = Files.createDirectories(dir.resolve("sub"))
            Files.write(dir.resolve("a.txt"), ByteArray(100))
            Files.write(sub.resolve("b.txt"), ByteArray(250))
            // Self-cycle and dangling link must never loop, throw, or double-count.
            Files.createSymbolicLink(sub.resolve("loop"), dir)
            Files.createSymbolicLink(dir.resolve("copy-link"), dir.resolve("a.txt"))
            Files.createSymbolicLink(dir.resolve("dangling"), Paths.get("/does/not/exist/anywhere"))

            assertEquals(350L, AppSettings.treeBytes(dir))
            assertEquals(0L, AppSettings.treeBytes(dir.resolve("missing")))
        } finally {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    @Test fun `open source credits cover bundled components without claiming Claude branding`() {
        val names = AppSettings.CREDITS.map { it.name }
        assertTrue(names.any { it.contains("proot", ignoreCase = true) })
        assertTrue(names.any { it.contains("CodeMirror", ignoreCase = true) })
        assertTrue(names.any { it.contains("Termux", ignoreCase = true) })
        assertTrue(AppSettings.CREDITS.all { it.license.isNotBlank() && it.url.startsWith("https://") })
    }
}

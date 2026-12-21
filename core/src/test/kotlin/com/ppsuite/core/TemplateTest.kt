package com.ppsuite.core

import org.junit.Test
import java.io.File
import kotlin.test.*

class TemplateTest {
    private val names = listOf("My.App-1", "fun", "9lives", "a")

    @Test fun `templates are whole and safe to write`() {
        for (t in Template.entries) for (n in names) for ((path, text) in t.files(n)) {
            assertFalse(path.startsWith("/") || ".." in path, path); assertFalse(text.startsWith(" ") || text.startsWith("\n"), "$t $path")
        }
        assertTrue("\n\t./build/main\n" in Template.C.files("a").getValue("Makefile"))
        assertTrue("`Pressed \${presses} times`" in Template.WEBSITE.files("a").getValue("app.js"))
        Protocol.json.parseToJsonElement(Template.NODE.files("My.App-1").getValue("package.json"))
    }

    @Test fun `package and app ids are ones the tools accept`() {
        fun pkg(n: String) = Regex("namespace = \"(.+)\"").find(Template.ANDROID.files(n).getValue("app/build.gradle.kts"))!!.groupValues[1]
        assertEquals(listOf("com.example.my_app_1", "com.example.fun_app", "com.example.app_9lives", "com.example.a"), names.map(::pkg))
        assertTrue("appid=\"app_9lives\"" in Template.FLIPPER.files("9lives").getValue("application.fam"))
    }

    @Test fun `every template that can run offers something to run`() {
        for (t in Template.entries.filter { !it.later && it != Template.BLANK }) {
            val f = t.files("x"); assertTrue(ProjectType.choices(f.keys.map { it.substringBefore('/') }, f["package.json"]).first().command.isNotEmpty(), t.name)
        }
        for (t in Template.entries.filter { it.later }) assertNotNull(ProjectType.choices(t.files("x").keys.map { it.substringBefore('/') }).first().soon, t.name)
    }

    /** Writes them out so they can be built with the real tools: PPS_TEMPLATES=/some/folder ./gradle.sh :core:test */
    @Test fun `write out`() {
        val to = System.getenv("PPS_TEMPLATES") ?: return
        for (t in Template.entries) for ((path, text) in t.files("My.App-1")) File(to, "${t.name}/$path").apply { parentFile.mkdirs(); writeText(text) }
    }
}

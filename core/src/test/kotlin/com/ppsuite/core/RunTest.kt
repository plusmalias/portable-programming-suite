package com.ppsuite.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunTest {
    private fun first(vararg names: String, pkg: String? = null) = ProjectType.choices(names.toList(), pkg).first()

    @Test fun `each kind of project gets a sensible first choice`() {
        assertEquals("npm run dev", first("package.json", "index.html", pkg = """{"scripts":{"build":"x","test":"y","dev":"vite"}}""").label)
        assertTrue(first("package.json", "server.js", pkg = "{}").command.endsWith("node server.js"))
        assertEquals("python3 main.py", first("zeta.py", "main.py", "a.py").command)
        assertEquals("Website", first("index.html", "style.css", "app.js").label)
        assertEquals(Toolkit.GO, first("go.mod", "main.go").needs)
        assertEquals(Toolkit.RUST, first("Cargo.toml").needs)
        assertEquals("make", first("Makefile", "main.c").command)
        assertEquals(Toolkit.C, first("main.c").needs)
        assertTrue(ProjectType.choices(listOf("README.md")).isEmpty())
    }

    @Test fun `projects that can't be built yet say so instead of offering a broken command`() {
        for (c in listOf(first("application.fam", "app.c"), first("gradlew", "app"))) { assertNotNull(c.soon); assertEquals("", c.command) }
        assertTrue(ProjectType.choices(listOf("application.fam", "app.c")).none { it.needs == Toolkit.C })
    }

    @Test fun `a damaged package json doesn't crash`() = assertTrue(ProjectType.choices(listOf("package.json"), "{oops").isEmpty())

    @Test fun `file and script names can't inject commands`() {
        assertEquals("python3 'a b; rm -rf x.py'", first("a b; rm -rf x.py").command)
        assertEquals("""python3 'it'\''s.py'""", first("it's.py").command)
        assertEquals("python3 ./-c.py", first("-c.py").command)
        val names = ProjectType.choices(listOf("package.json"), """{"scripts":{"x; rm -rf /":"a","--help":"b","ok":"c"}}""").map { it.label }
        assertEquals(listOf("npm run ok"), names)
    }

    @Test fun `preview only opens servers on this phone`() {
        assertEquals("http://localhost:3000/", LocalUrl.of("3000"))
        assertEquals("http://localhost:3000/a?b=1", LocalUrl.of(":3000/a?b=1"))
        assertEquals("http://localhost:5173/", LocalUrl.of("http://127.0.0.1:5173"))
        assertEquals("http://localhost:8080/x", LocalUrl.of("0.0.0.0:8080/x"))
        assertEquals("https://localhost:8443/", LocalUrl.of("https://localhost:8443/"))
        for (bad in listOf("https://example.com", "http://localhost.evil.com:80/", "http://localhost@evil.com/", "http://evil.com/#localhost:3000", "99999", "file:///etc/passwd", "javascript:alert(1)", "192.168.0.1:80", ""))
            assertNull(LocalUrl.of(bad), bad)
    }

    @Test fun `finds the address a server printed`() {
        assertEquals("http://localhost:5173/", LocalUrl.find("  VITE ready\n  Local:   http://localhost:5173/\n  Network: use --host"))
        assertEquals("http://localhost:8000/", LocalUrl.find("Serving HTTP on 127.0.0.1 port 8000 (http://127.0.0.1:8000/) ..."))
        assertEquals("http://localhost:8000/", LocalUrl.find("Serving HTTP on 127.0.0.1 port 8000"))
        assertEquals("http://localhost:3001/", LocalUrl.find("http://localhost:3000 is busy\nrunning at http://localhost:3001."))
        assertNull(LocalUrl.find("see https://example.com:3000/"))
    }

    @Test fun `a failed run is passed on with its ending, not its beginning`() {
        val t = RunOutput.fixRequest("make", 2, (1..500).joinToString("\n") { "line $it" } + "\n\n[Process completed (code 2) - press Enter]\n")
        assertTrue("line 500" in t && "exit code 2" in t)
        assertFalse("line 380\n" in t); assertFalse("press Enter" in t)
    }
}

package com.ppsuite.core

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

/** Runs the real git against throwaway repositories. */
class RepoTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun exec(dir: File, cmd: List<String>): Output {
        val b = ProcessBuilder(cmd).directory(dir)
        b.environment().apply { put("HOME", tmp.root.path); put("GIT_CONFIG_NOSYSTEM", "1"); put("GIT_TERMINAL_PROMPT", "0"); put("LANG", "C") }
        val p = b.start(); p.outputStream.close()
        var err = ""; val t = kotlin.concurrent.thread { err = p.errorStream.bufferedReader().readText() }
        val out = p.inputStream.bufferedReader().readText(); t.join()
        return Output(p.waitFor(), out, err.trim())
    }
    private fun sh(dir: File, vararg c: String) = exec(dir, c.toList()).also { assertEquals(0, it.code, it.error) }.text
    private fun repo(dir: File) = Repo { exec(dir, it) }
    private fun name() { sh(tmp.root, "git", "config", "--global", "user.name", "T"); sh(tmp.root, "git", "config", "--global", "user.email", "t@example.com") }
    private fun start(n: String) = File(tmp.root, n).apply { mkdirs(); sh(this, "git", "init", "-q", "-b", "main") }
    private fun problem(block: () -> Unit) = assertFailsWith<GitFailure> { block() }.problem

    @Test fun `a project from its first commit to a shared branch`() {
        name()
        val a = start("a"); val r = repo(a)
        File(a, "one.txt").writeText("1\n")
        r.state()!!.let { assertFalse(it.head.hasCommits); assertEquals("main", it.head.branch); assertNull(it.remote); assertEquals(0, it.unpushed); assertEquals(1, it.changes.size) }
        assertTrue(r.log().isEmpty())
        r.commit("First \"quoted\" \$(touch x) ünïcode\n\n# not a comment")
        assertEquals("First \"quoted\" \$(touch x) ünïcode", r.log().single().subject); assertEquals("T", r.log()[0].author)
        assertFalse(File(a, "x").exists())
        assertEquals(1, r.state()!!.unpushed)

        sh(tmp.root, "git", "init", "-q", "--bare", "-b", "main", "hub.git"); sh(a, "git", "remote", "add", "origin", File(tmp.root, "hub.git").path)
        r.push("origin", "main")
        r.state()!!.let { assertEquals("origin/main", it.head.upstream); assertEquals(0, it.unpushed); assertEquals("origin", it.remote!!.name) }

        sh(tmp.root, "git", "clone", "-q", "hub.git", "b")
        val b = File(tmp.root, "b"); val s = repo(b)
        r.create("feature/x"); File(a, "two.txt").writeText("2\n"); r.commit("Two"); assertEquals(1, r.state()!!.unpushed); r.push("origin", "feature/x")
        s.fetch(); assertEquals(listOf(Branch("main", true), Branch("feature/x", remote = "origin")), s.branches())
        s.switch(s.branches()[1]); assertTrue(File(b, "two.txt").exists()); assertEquals("origin/feature/x", s.state()!!.head.upstream)
        s.switch(Branch("main")); assertFalse(File(b, "two.txt").exists())
        // Not merged anywhere, so Git must keep it... but it is on the remote, so the phone's copy may go.
        s.delete("feature/x"); assertEquals(1, s.branches().count { it.remote == null })
    }

    @Test fun `two phones with different commits are never mixed or overwritten`() {
        name()
        val a = start("a"); val r = repo(a); File(a, "f").writeText("1\n"); r.commit("1")
        sh(tmp.root, "git", "init", "-q", "--bare", "-b", "main", "hub.git"); sh(a, "git", "remote", "add", "origin", File(tmp.root, "hub.git").path); r.push("origin", "main")
        sh(tmp.root, "git", "clone", "-q", "hub.git", "b"); val b = File(tmp.root, "b"); val s = repo(b)
        File(a, "f").writeText("2\n"); r.commit("2"); r.push("origin", "main")
        File(b, "f").writeText("mine\n")
        assertEquals(GitProblem.WOULD_OVERWRITE, problem { s.pull() }); assertEquals("mine\n", File(b, "f").readText())
        s.commit("mine")
        assertEquals(GitProblem.PULL_FIRST, problem { s.push("origin", "main") })
        assertEquals(GitProblem.DIVERGED, problem { s.pull() })
        s.state()!!.let { assertEquals(1, it.head.ahead); assertEquals(1, it.head.behind) }
        assertEquals("2", r.log()[0].subject)
        // A conflict can't be committed by accident.
        exec(b, listOf("git", "merge", "origin/main"))
        assertTrue(s.state()!!.conflicts); assertFailsWith<GitFailure> { s.commit("oops") }; assertTrue(s.state()!!.conflicts)
    }

    @Test fun `leaves out the files that were unticked, whatever they are called`() {
        name()
        val a = start("a"); val r = repo(a)
        File(a, "old name.txt").writeText("same\ncontent\nhere\n"); File(a, "keep").writeText("k\n"); r.commit("1")
        for (n in listOf(".env", "*.txt", "-n", "é b.txt")) File(a, n).writeText("$n\n")
        File(a, "keep").writeText("k2\n")
        val out = r.state()!!.changes.filter { it.path == ".env" || it.path == "-n" || it.path == "*.txt" }; assertEquals(3, out.size)
        r.commit("2", out)
        assertEquals(setOf("keep", "é b.txt"), r.show(r.log()[0].hash).map { it.path }.toSet())
        assertEquals(setOf(".env", "-n", "*.txt"), r.state()!!.changes.map { it.path }.toSet())
        sh(a, "git", "mv", "old name.txt", "new name.txt")
        val moved = r.state()!!.changes.first { it.kind == Change.Kind.RENAMED }; assertEquals("old name.txt", moved.from)
        r.commit("3", listOf(moved))
        assertTrue(r.show(r.log()[0].hash).none { "name" in it.path })
        assertEquals("There is nothing to commit.", assertFailsWith<GitFailure> { r.commit("4", r.state()!!.changes) }.message)
    }

    @Test fun `shows a commit file by file`() {
        name()
        val a = start("a"); val r = repo(a)
        File(a, "a.txt").writeText("1\n2\n"); File(a, "gone").writeText("x\n"); File(a, "moved").writeText("a\nb\nc\n"); r.commit("1")
        File(a, "a.txt").writeText("1\n3\n-- diff --git a/x b/x\n"); File(a, "gone").delete(); File(a, "moved").renameTo(File(a, "to")); File(a, "empty").writeText(""); File(a, "bin").writeBytes(byteArrayOf(0, 1)); r.commit("2")
        val d = r.show(r.log()[0].hash).associate { it.path to it.lines }
        assertEquals(setOf("a.txt", "gone", "to", "empty", "bin"), d.keys)
        assertEquals(listOf("3", "-- diff --git a/x b/x"), d["a.txt"]!!.filter { it.kind == LineKind.ADDED }.map { it.text })
        assertEquals("Renamed from moved", d["to"]!!.single().text); assertEquals("Binary file changed", d["bin"]!!.single().text)
        assertFailsWith<IllegalArgumentException> { r.show("--output=x") }
    }

    @Test fun `explains what is missing`() {
        val a = start("a"); val r = repo(a); File(a, "f").writeText("1")
        sh(a, "git", "config", "user.useConfigOnly", "true")
        assertEquals(GitProblem.NEEDS_NAME, problem { r.commit("1") })
        assertNull(repo(File(tmp.root, "plain").apply { mkdirs() }).state())
        fun of(s: String) = GitText.explain(s).problem
        assertEquals(GitProblem.SIGN_IN, of("fatal: could not read Username for 'https://github.com': terminal prompts disabled"))
        assertEquals(GitProblem.SIGN_IN, of("remote: Repository not found.\nfatal: repository 'https://github.com/a/b/' not found"))
        assertEquals(GitProblem.OFFLINE, of("fatal: unable to access 'https://github.com/a/b/': Could not resolve host: github.com"))
        assertEquals("pathspec 'x' did not match", GitText.explain("error: pathspec 'x' did not match\nhint: try y").message)
    }

    @Test fun `remote addresses never show a password`() {
        for (u in listOf("https://github.com/o/r.git", "https://me:ghp_secret@github.com/o/r", "git@github.com:o/r.git", "ssh://git@github.com/o/r.git", "github.com:o/r")) {
            val x = Remote("origin", u); assertEquals("github.com/o/r", x.label, u); assertTrue(x.isGitHub)
        }
        assertFalse(Remote("o", "https://evil.com/github.com/x").isGitHub)
    }

    @Test fun `branch names, short clone links and private files`() {
        for (ok in listOf("main", "feature/x-1", "v1.2")) assertNull(Names.branchProblem(ok, emptyList()), ok)
        for (bad in listOf("", "-d", "a b", "a..b", "/a", "a/", "a.lock", "a/.b", "a\$b", "a.")) assertNotNull(Names.branchProblem(bad, emptyList()), bad)
        assertNotNull(Names.branchProblem("Main", listOf("main")))
        assertEquals("https://github.com/o/r.x", Names.cloneUrl(" o/r.x ")); assertEquals("https://x.y/z", Names.cloneUrl("https://x.y/z")); assertEquals("git@github.com:o/r", Names.cloneUrl("git@github.com:o/r"))
        for (p in listOf(".env", "a/.env.local", "k/release.jks", "id_rsa", "server.PEM")) assertTrue(PrivateFiles.looksPrivate(p), p)
        for (p in listOf(".env.example", "env.js", "keys.txt", "src/monkey.kt")) assertFalse(PrivateFiles.looksPrivate(p), p)
    }
}

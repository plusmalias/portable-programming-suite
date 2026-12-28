package com.ppsuite.core

import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

/** Runs real programs behind the wall, where proot is installed. Skipped elsewhere. */
class WallTest {
    @get:Rule val tmp = TemporaryFolder()
    private val projects by lazy { tmp.newFolder("projects") }
    private val rootfs by lazy { tmp.newFolder("alpine").also { File(it, "root/projects").mkdirs() } }
    private val guest = "/root/.pps/swarm/demo"
    private val host by lazy { File(rootfs, guest.trimStart('/')).apply { mkdirs() } }
    /** The desktop proot lacks three options that Termux's has. None matters here. */
    private val proot by lazy {
        val real = System.getenv("PATH").split(':').map { File(it, "proot") }.firstOrNull { it.canExecute() }; assumeTrue("proot isn't installed", real != null)
        File(tmp.root, "proot.sh").apply { writeText("#!/bin/bash\na=(); for x in \"\$@\"; do case \"\$x\" in --kill-on-exit|--link2symlink|--sysvipc) ;; *) a+=(\"\$x\") ;; esac; done; exec $real \"\${a[@]}\"\n"); setExecutable(true) }.path
    }
    private fun run(script: String, wall: Map<String, String>, cwd: String = "/root"): Output {
        val system = listOf("/usr", "/bin", "/lib", "/lib64", "/etc").filter { File(it).exists() }.associateWith { it }
        val p = Proot(proot, "", rootfs.path, projects.path, tmp.root.path, standIns = system)
        val c = ProcessBuilder(p.command(listOf("/bin/sh", "-c", script), cwd, wall = wall)).start(); c.outputStream.close()
        var err = ""; val t = kotlin.concurrent.thread { err = c.errorStream.bufferedReader().readText() }
        val out = c.inputStream.bufferedReader().readText(); t.join(); return Output(c.waitFor(), out, err.trim())
    }

    @Test fun `an agent sees its own swarm and none of the person's things`() {
        proot
        File(projects, "demo").mkdirs(); File(projects, "demo/secret.txt").writeText("mine")
        for ((f, t) in mapOf("root/.config/gh/hosts.yml" to "token", "root/.ssh/id" to "key", "root/.netrc" to "pw", "root/.claude/projects/-root-projects-demo/1.jsonl" to "chat", "root/.pps/swarm/other/board/plan.md" to "plan", "root/.claude.json" to "claude")) File(rootfs, f).apply { parentFile.mkdirs(); writeText(t) }
        File(host, "board").mkdirs(); File(host, "board/agents").writeText("Ada\n"); File(host, "run.json").writeText("{}")
        val wall = SwarmWall(host, guest, rootfs, File(tmp.root, "wall"))
        val see = run("cat /root/projects/demo/secret.txt /root/.config/gh/hosts.yml /root/.ssh/id /root/.netrc /root/.claude/projects/*/* /root/.pps/swarm/other/board/plan.md $guest/run.json; ls -A /root/projects; cat $guest/board/agents /root/.claude.json", wall.binds())
        assertEquals("Ada\nclaude", see.text.trim(), see.error)
        // The team's own script works from in there.
        SwarmBoard(File(host, "board")).create(listOf("Ada", "Bob")); File("../app/src/main/assets/swarm").copyTo(File(rootfs, "root/swarm"))
        run("export PPS_SWARM=$guest/board PPS_AGENT=Ada; sh /root/swarm say Bob hi && sh /root/swarm note known && sh /root/swarm task add x && sh /root/swarm task claim 1 && sh /root/swarm done all", wall.binds()).let { assertEquals(0, it.code, it.error) }
        SwarmBoard(File(host, "board")).let { b -> assertEquals(2, b.unread("Bob")); assertEquals("known", b.notes().single().text); assertEquals("Ada", b.tasks().single().owner); assertEquals(setOf("Ada"), b.done()) }
        File(host, "board/agents").writeText("Ada\n")
        // Without the wall, everything is there: the test would notice if hiding did nothing.
        assertTrue("mine" in run("cat /root/projects/demo/secret.txt", emptyMap()).text)
        run("echo x > /root/projects/demo; echo x >> /root/.netrc; rm -rf /root/projects/* /root/.ssh/*; echo hi > $guest/board/note; mkdir -p /root/.claude/projects/a; echo c > /root/.claude/projects/a/2.jsonl", wall.binds())
        assertEquals("mine", File(projects, "demo/secret.txt").readText()); assertEquals("pw", File(rootfs, "root/.netrc").readText()); assertEquals("key", File(rootfs, "root/.ssh/id").readText())
        assertEquals("hi\n", File(host, "board/note").readText()); assertEquals("c\n", File(wall.chats, "a/2.jsonl").readText())
    }

    @Test fun `a whole swarm works in Git from behind the wall`() {
        proot
        val home = File(projects, "demo").apply { mkdirs() }
        File(rootfs, "root/.gitconfig").writeText("[user]\n\tname = T\n\temail = t@example.com\n[init]\n\tdefaultBranch = main\n")
        val wall = SwarmWall(host, guest, rootfs, File(tmp.root, "wall"))
        fun quote(a: List<String>) = a.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
        // Exactly what the app does: the person's project in the open, everything of the swarm's behind the wall.
        fun at(folder: String) = Repo { c -> run(quote(c), if (folder.startsWith("$guest/")) wall.binds() else emptyMap(), folder) }
        val mine = at("/root/projects/demo"); run("git init -q", emptyMap(), "/root/projects/demo"); File(home, "f").writeText("1\n"); mine.commit("start")
        val a = Agent("Ada", AgentJob.BUILDER, "", AgentTool.CLAUDE, null, PermissionMode.AUTO, "s"); val r = SwarmRun("r1", "demo", "g", "main", mine.commitId(), listOf(a, a.copy(name = "Bob")), 1, walled = true)
        val g = SwarmGit(r, "/root/projects/demo", "$guest/copies", "$guest/${SwarmWall.HUB}", ::at); g.makeCopies()
        for (n in listOf("Ada", "Bob")) run("echo $n > $n.txt && git add -A && git commit -q -m $n && git show swarm/r1/Ada:f", wall.binds(), "$guest/copies/$n").let { assertEquals("1\n", it.text, it.error) }
        File(home, "own").writeText("o"); mine.commit("own")
        assertEquals(setOf("Ada.txt", "Bob.txt"), assertIs<SwarmGit.Result.Ready>(g.combine()).files.map { it.path }.toSet())
        assertFalse(File(home, "Ada.txt").exists()); g.accept(); assertTrue(File(home, "Ada.txt").exists() && File(home, "Bob.txt").exists() && File(home, "own").exists())
    }
}

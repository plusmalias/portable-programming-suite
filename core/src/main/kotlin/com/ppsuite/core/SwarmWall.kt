package com.ppsuite.core

import java.io.File

/**
 * What a swarm's programs see instead of the person's own things. proot shows an empty folder in place of each one, so
 * an agent can't read or change them whatever it is told. The team gets its own copy of the project's history to work in.
 *
 * It keeps agents to their job. It is not a cage for hostile programs: they still share the Linux system, the network and
 * Claude's own sign-in, which Claude Code needs to work.
 */
class SwarmWall(/** The swarm's folder on the phone, and where Linux sees it. */ private val host: File, private val guest: String, private val rootfs: File,
    /** Where the stand-ins are kept. It has to be outside [rootfs]: proot would mistake a folder in there for the place it really has. */ private val wall: File) {
    init { require(!wall.path.startsWith(rootfs.path + "/")) }
    /** Claude Code's saved conversations of this swarm's agents. The person's other chats aren't there. */
    val chats = File(wall, "chats")

    /** Folder or file inside Linux -> what is shown in its place. Makes whatever has to exist first, so call it before every start. */
    fun binds(): Map<String, String> {
        val nothing = File(wall, "empty").apply { mkdirs() }; val blank = File(wall, "blank").apply { if (!exists()) createNewFile() }
        val out = LinkedHashMap<String, String>()
        out[Proot.GUEST_PROJECTS] = File(wall, "projects").apply { mkdirs() }.path
        // Other swarms are hidden too. This one's own folders are put back inside, one by one.
        out[PPS] = File(wall, "pps").apply { mkdirs() }.path
        for (d in OWN) { File(wall, "pps${guest.removePrefix(PPS)}/$d").mkdirs(); out["$guest/$d"] = File(host, d).apply { mkdirs() }.path }
        for (d in SECRET_FOLDERS) { inside(d).mkdirs(); out[d] = nothing.path }
        for (f in SECRET_FILES) { inside(f).let { if (!it.exists()) { it.parentFile!!.mkdirs(); it.createNewFile() } }; out[f] = blank.path }
        inside(CHATS).mkdirs(); out[CHATS] = chats.apply { mkdirs() }.path
        return out
    }
    private fun inside(path: String) = File(rootfs, path.trimStart('/'))

    companion object {
        const val HUB = "hub.git"
        private const val PPS = "/root/.pps"
        private const val CHATS = "/root/.claude/projects"
        private val OWN = listOf("board", "copies", "files", HUB)
        val SECRET_FOLDERS = listOf("/root/.config/gh", "/root/.ssh", "/root/.gnupg")
        val SECRET_FILES = listOf("/root/.netrc", "/root/.git-credentials", "/root/.npmrc", "/root/.pypirc", "/root/.bash_history")
    }
}

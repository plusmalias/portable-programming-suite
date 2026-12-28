package com.ppsuite.core

/** Builds the command that runs something inside the Alpine system. */
data class Proot(
    val proot: String, val loader: String,
    val rootfs: String, val projects: String, val tmp: String,
    /** Android hides some /proc files; readable stand-ins are bound over them: guest path -> host file. */
    val standIns: Map<String, String> = emptyMap(),
) {
    /** Environment for proot itself, not for programs inside. */
    val hostEnv: Map<String, String> = mapOf("PROOT_LOADER" to loader, "PROOT_TMP_DIR" to tmp)

    /** [wall] shows something else in place of parts of the system: guest path -> host path. See [SwarmWall]. */
    fun command(guest: List<String>, cwd: String = "/root", env: Map<String, String> = emptyMap(), wall: Map<String, String> = emptyMap()): List<String> = buildList {
        add(proot)
        add("--kill-on-exit"); add("--link2symlink"); add("--sysvipc"); add("-0")
        add("-r"); add(rootfs)
        listOf("/dev", "/proc", "/sys", "/proc/self/fd:/dev/fd", "$tmp:/dev/shm").forEach { add("-b"); add(it) }
        (mapOf(GUEST_PROJECTS to projects) + wall).forEach { (guestPath, host) -> add("-b"); add("$host:$guestPath") }
        standIns.forEach { (guestPath, host) -> add("-b"); add("$host:$guestPath") }
        add("-w"); add(cwd)
        // Start clean: Android's own variables (LD_PRELOAD, BOOTCLASSPATH...) make no sense inside.
        add("/usr/bin/env"); add("-i")
        (BASE_ENV + env).forEach { (k, v) -> add("$k=$v") }
        addAll(guest)
    }

    companion object {
        const val GUEST_PROJECTS = "/root/projects"
        val BASE_ENV = mapOf(
            "HOME" to "/root", "USER" to "root", "SHELL" to "/bin/bash", "TERM" to "xterm-256color", "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8", "TMPDIR" to "/tmp",
            "PATH" to "/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
        )
    }
}

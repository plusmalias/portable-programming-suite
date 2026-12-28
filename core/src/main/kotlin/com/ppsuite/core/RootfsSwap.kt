package com.ppsuite.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/**
 * Puts a freshly unpacked Linux in place of the old one and keeps the person's home folder: sign-ins, chats, settings and swarms.
 * Every step is one rename, and [finish] can go on from any of them, so losing power halfway never loses the home folder.
 */
class RootfsSwap(private val base: File, private val delete: (File) -> Unit) {
    val now = File(base, "alpine")
    /** Unpack here, then call [start]. */
    val next = File(base, "alpine.partial")
    private val old = File(base, "alpine.old")
    private val mark = File(base, "alpine.swap")

    fun start() {
        if (!next.isDirectory) throw IOException("There is no new Linux to put in place")
        mark.createNewFile(); finish()
    }

    /** Call it when the app starts, too. Does nothing unless a swap was cut short. */
    fun finish() {
        if (!mark.exists()) return
        if (next.exists()) {
            if (!old.exists() && now.exists()) move(now, old)
            val home = File(old, "root")
            if (there(home)) { delete(File(next, "root")); move(home, File(next, "root")) }
            move(next, now)
        }
        // Never throw away a home folder that didn't make it across.
        if (there(File(old, "root"))) throw IOException("Your Linux home folder is still in ${old.name}")
        delete(old); mark.delete()
    }
    private fun there(f: File) = Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)
    private fun move(from: File, to: File) { Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE) }
}

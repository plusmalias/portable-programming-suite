package com.ppsuite.core

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Writes a file so that a crash, a full disk or a flat battery leaves either the old content or the new, never half. */
object SafeFile {
    fun write(file: File, text: String) = write(file, text.toByteArray())

    fun write(file: File, bytes: ByteArray) {
        // Through a link, to the file it stands for: replacing the link itself would cut it off from the others.
        val path = file.toPath()
        val real: Path = if (Files.exists(path)) path.toRealPath() else path
        val tmp = Files.createTempFile(real.parent, ".pps-save", null)
        try {
            FileOutputStream(tmp.toFile()).use { it.write(bytes); it.fd.sync() }
            if (Files.exists(real)) Files.setPosixFilePermissions(tmp, Files.getPosixFilePermissions(real))
            else Files.setPosixFilePermissions(tmp, NEW)
            Files.move(tmp, real, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(tmp) }
    }
    private val NEW = java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--")
}

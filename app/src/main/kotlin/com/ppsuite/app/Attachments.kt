package com.ppsuite.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.ppsuite.core.Picture
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Something the person picked to go with their next message. A photo is sent as it is; any other file is put where Claude can read it. */
class Attachment(val name: String, val picture: Picture? = null, /** Where Linux sees it. */ val path: String? = null)

/** Files coming in from the phone. Blocking: use it off the main thread. */
class Attachments(private val app: App) {
    fun folder(project: String) = "/root/.pps/attachments/$project"

    /** The file's own name, made safe for a folder. */
    fun nameOf(uri: Uri): String {
        val shown = runCatching { app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
        return (shown ?: uri.lastPathSegment ?: "file").substringAfterLast('/').filter { !it.isISOControl() }.trim().trimStart('.').take(120).ifEmpty { "file" }
    }

    fun take(project: String, uri: Uri): Attachment {
        val name = nameOf(uri)
        if (app.contentResolver.getType(uri)?.startsWith("image/") == true) shrink(uri)?.let { return Attachment(name, picture = it) }
        val dir = app.linux.hostFile(folder(project)).apply { mkdirs() }
        val f = copyIn(uri, dir, name)
        return Attachment(f.name, path = "${folder(project)}/${f.name}")
    }

    /** Never replaces a file: a name that is taken gets a number. */
    fun copyIn(uri: Uri, dir: File, name: String = nameOf(uri)): File {
        val end = name.substringAfterLast('.', "").let { if (it.isEmpty() || it.length == name.length - 1) "" else ".$it" }
        val taken = dir.list().orEmpty().toList()
        val f = File(dir, if (taken.none { it.equals(name, ignoreCase = true) }) name else generateSequence(2) { it + 1 }.map { "${name.removeSuffix(end)}-$it$end" }.first { n -> taken.none { it.equals(n, ignoreCase = true) } })
        try {
            (app.contentResolver.openInputStream(uri) ?: throw IOException("That file can't be opened")).use { i ->
                f.outputStream().use { o ->
                    val b = ByteArray(1 shl 16); var total = 0L
                    while (true) { val n = i.read(b); if (n < 0) break; total += n; if (total > MAX_BYTES) throw IOException("$name is larger than ${MAX_BYTES / 1_000_000} MB"); o.write(b, 0, n) }
                }
            }
        } catch (e: Exception) { f.delete(); throw e }
        return f
    }

    /** Claude sees nothing more in a larger picture, and it would use up more of the plan. Null when it isn't a picture Android can read. */
    private fun shrink(uri: Uri): Picture? {
        val r = app.contentResolver
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }; r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
        val long = maxOf(size.outWidth, size.outHeight); if (long <= 0) return null
        var step = 1; while (long / (step * 2) >= LONG_SIDE) step *= 2
        val raw = r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = step }) } ?: return null
        val turn = runCatching { r.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } }.getOrNull().let { when (it) { ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f } }
        val scale = minOf(1f, LONG_SIDE.toFloat() / maxOf(raw.width, raw.height))
        val fit = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postScale(scale, scale); postRotate(turn) }, true)
        // Screenshots stay sharp as PNG when they're small. Photos are far smaller as JPEG.
        val png = ByteArrayOutputStream().also { fit.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val (type, bytes) = if (png.size() < 600_000 || fit.hasAlpha() && png.size() < MAX_PICTURE) "image/png" to png.toByteArray()
            else "image/jpeg" to ByteArrayOutputStream().also { fit.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        return Picture(type, Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    fun forget(project: String) = app.linux.deleteTree(app.linux.hostFile(folder(project)))

    companion object {
        const val MOST = 10
        private const val LONG_SIDE = 1568
        private const val MAX_PICTURE = 3_000_000
        private const val MAX_BYTES = 100_000_000L
    }
}

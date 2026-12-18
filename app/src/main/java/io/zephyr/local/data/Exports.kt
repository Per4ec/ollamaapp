package io.zephyr.local.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Exports files from the Linux workspace to the phone's public Downloads folder.
 * Only MediaStore is used — no MANAGE_EXTERNAL_STORAGE, no raw /sdcard paths.
 */
object Exports {

    const val RELATIVE_DIR = "Download/${Folders.APP_DIR_NAME}"

    fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "txt", "md", "log", "csv", "json", "xml", "yaml", "yml", "ini", "conf", "sh", "py", "kt", "java", "c", "cpp", "h" -> if (ext == "json") "application/json" else if (ext == "md") "text/markdown" else "text/plain"
            "html", "htm" -> "text/html"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            "mp3" -> "audio/mpeg"
            "mp4" -> "video/mp4"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun existingNames(context: Context, dir: String): Set<String> {
        val names = HashSet<String>()
        runCatching {
            val resolver = context.contentResolver
            val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/${Folders.APP_DIR_NAME}%")
            resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, selection, args, null)?.use { c ->
                while (c.moveToNext()) c.getString(0)?.let { names += it }
            }
        }
        return names
    }

    /** Picks `name`, then `name(1).ext`, `name(2).ext`… if a file with that name exists. */
    fun uniqueName(name: String, existing: Set<String>): String {
        if (name !in existing) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$base($i)$ext"
            if (candidate !in existing) return candidate
            i++
        }
    }

    data class ExportResult(val uri: Uri, val displayName: String, val relativePath: String)

    /** Copies [file] into Download/Lumen through MediaStore. Throws on failure. */
    fun exportFile(context: Context, file: File, name: String = file.name, mime: String = mimeOf(name)): ExportResult {
        val resolver = context.contentResolver
        val dir = RELATIVE_DIR
        val display = uniqueName(name, existingNames(context, dir))
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, display)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore отклонил запись")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out, 1024 * 1024) }
            } ?: throw IllegalStateException("Нет потока записи")
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        AppLog.log("[Export] $display -> $dir")
        return ExportResult(uri, display, dir)
    }

    /** Zips a whole folder into a temporary archive and exports that archive. */
    fun exportFolderZip(context: Context, folder: File): ExportResult {
        val safeBase = folder.name.ifBlank { "workspace" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val tmp = File(Folders.cache(context), "export-${System.currentTimeMillis()}.zip")
        try {
            ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
                val root = folder.toPath()
                folder.walkTopDown().forEach { f ->
                    if (f == folder) return@forEach
                    val rel = folder.toURI().relativize(f.toURI()).path
                    if (f.isDirectory) {
                        zip.putNextEntry(ZipEntry("$safeBase/$rel/".replace("//", "/")))
                        zip.closeEntry()
                    } else if (f.isFile) {
                        zip.putNextEntry(ZipEntry("$safeBase/$rel"))
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
            return exportFile(context, tmp, "$safeBase.zip", "application/zip")
        } finally {
            runCatching { tmp.delete() }
        }
    }

    fun openExported(context: Context, uri: Uri, mime: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Открыть").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)
}

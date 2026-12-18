package io.zephyr.local.data

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Read-only view of the Linux filesystem for the Tools browser.
 *
 * The whole Alpine tree lives in `<filesDir>/rootfs`; the browser therefore
 * never starts proot and never needs Linux to be running. Guest paths are plain
 * absolute Linux paths ("/", "/workspace", "/workspace/notes.txt"), and every
 * one of them is mapped to a canonical file inside the rootfs. Absolute
 * symlinks are resolved by [File.canonicalFile]; a link that escapes the rootfs
 * or loops forever is reported as broken instead of being followed.
 */
object Workspace {

    const val ROOT = "/"

    data class Entry(
        val name: String,
        val guestPath: String,
        val isDir: Boolean,
        val size: Long,
        val modified: Long,
        val isSymlink: Boolean,
        val broken: Boolean
    ) {
        val isWorkspace: Boolean get() = guestPath == Folders.GUEST_WORKSPACE ||
            guestPath.startsWith("${Folders.GUEST_WORKSPACE}/")
    }

    data class Crumb(val label: String, val guestPath: String)

    private fun root(context: Context): File = Folders.rootfs(context)

    /** Guest path -> canonical file inside the rootfs, or null if it escapes the tree. */
    fun resolve(context: Context, guestPath: String): File? {
        val root = root(context)
        if (!root.isDirectory) return null
        val clean = normalize(guestPath)
        val raw = if (clean == ROOT) root else File(root, clean.trimStart('/'))
        val canonical = try {
            raw.canonicalFile
        } catch (_: IOException) {
            return null // symlink loop
        } catch (_: SecurityException) {
            return null
        }
        val base = try {
            root.canonicalFile
        } catch (_: IOException) {
            root.absoluteFile
        }
        return if (canonical.path == base.path || canonical.path.startsWith(base.path + File.separator)) {
            canonical
        } else {
            null
        }
    }

    /** Physical path for the model's /workspace, used by the chat playground. */
    fun workspaceFile(context: Context): File = Folders.workspace(context)

    /** Normalises "workspace//notes/../a" into "/workspace/a" without touching disk. */
    fun normalize(path: String): String {
        val parts = ArrayList<String>()
        for (part in path.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += part
            }
        }
        return if (parts.isEmpty()) ROOT else "/" + parts.joinToString("/")
    }

    /** Guest path of a physical file, or null when it is outside the rootfs. */
    fun guestPath(context: Context, file: File): String? = guestPathFor(root(context), file)

    internal fun guestPathFor(root: File, file: File): String? {
        val base = try {
            root.canonicalFile
        } catch (_: IOException) {
            root.absoluteFile
        } catch (_: SecurityException) {
            root.absoluteFile
        }
        val target = try {
            file.canonicalFile
        } catch (_: IOException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        val basePath = base.path
        val prefix = if (basePath.endsWith(File.separator)) basePath else basePath + File.separator
        if (target.path != basePath && !target.path.startsWith(prefix)) return null
        val rel = target.path.removePrefix(basePath).trimStart(File.separatorChar)
        return if (rel.isEmpty()) ROOT else "/" + rel.replace(File.separatorChar, '/')
    }

    /** True when [path] is /workspace itself or anything below it. */
    fun isWritableGuest(path: String): Boolean {
        val p = normalize(path)
        return p == Folders.GUEST_WORKSPACE || p.startsWith("${Folders.GUEST_WORKSPACE}/")
    }

    fun list(context: Context, guestPath: String): List<Entry> {
        val dir = resolve(context, guestPath) ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        val guestBase = normalize(guestPath)
        val result = ArrayList<Entry>(children.size)
        for (child in children) {
            val link = isSymlink(child)
            val target = try {
                child.canonicalFile
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            val inside = target != null && isInside(context, target)
            val isDir = inside && target!!.isDirectory
            val size = if (inside && !isDir) runCatching { target!!.length() }.getOrDefault(0L) else 0L
            val modified = runCatching { child.lastModified() }.getOrDefault(0L)
            val path = if (guestBase == ROOT) "/${child.name}" else "$guestBase/${child.name}"
            result += Entry(
                name = child.name,
                guestPath = normalize(path),
                isDir = isDir,
                size = size,
                modified = modified,
                isSymlink = link,
                broken = target == null || !inside
            )
        }
        return result.sortedWith(
            compareByDescending<Entry> { it.isDir }
                .thenByDescending { it.modified }
                .thenBy { it.name.lowercase() }
        )
    }

    private fun isInside(context: Context, file: File): Boolean {
        val base = runCatching { root(context).canonicalFile }.getOrElse { root(context).absoluteFile }
        return file.path == base.path || file.path.startsWith(base.path + File.separator)
    }

    private fun isSymlink(file: File): Boolean = runCatching {
        java.nio.file.Files.isSymbolicLink(file.toPath())
    }.getOrDefault(false)

    fun crumbs(guestPath: String): List<Crumb> {
        val p = normalize(guestPath)
        val out = ArrayList<Crumb>()
        out += Crumb("Linux", ROOT)
        if (p == ROOT) return out
        var acc = ""
        for (seg in p.trim('/').split('/')) {
            if (seg.isBlank()) continue
            acc = "$acc/$seg"
            out += Crumb(seg, acc)
        }
        return out
    }

    /** Name of the most recently modified top-level entry in /workspace (0 if empty). */
    fun newestStamp(context: Context): Long = runCatching {
        val dir = Folders.workspace(context)
        dir.listFiles()?.maxOfOrNull { runCatching { it.lastModified() }.getOrDefault(0L) } ?: 0L
    }.getOrDefault(0L)

    /**
     * Reads up to [limit] bytes for the preview sheet. Returns null for binary
     * files unless [allowBinary] is set (images are decoded by the caller).
     */
    fun readText(file: File, limit: Int = 200 * 1024): String? = runCatching {
        if (!file.isFile || file.length() > 8L * 1024 * 1024) return null
        val bytes = file.inputStream().use { input ->
            val buffer = ByteArray(limit)
            var read = 0
            while (read < limit) {
                val n = input.read(buffer, read, limit - read)
                if (n <= 0) break
                read += n
            }
            buffer.copyOf(read)
        }
        if (bytes.isEmpty()) return ""
        val text = String(bytes, Charsets.UTF_8)
        val bad = text.count { it == '\u0000' || (it.code in 1..8) }
        if (bad > 0) null else text
    }.getOrNull()
}

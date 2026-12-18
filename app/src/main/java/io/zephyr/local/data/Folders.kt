package io.zephyr.local.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File

/**
 * All app folders. Since 2.0 the whole Linux tree lives in app-private storage:
 *
 *  - `<filesDir>/rootfs`          – Alpine root filesystem
 *  - `<filesDir>/rootfs/models`   – GGUF weights, visible in Linux as `/models`
 *  - `<filesDir>/rootfs/workspace`– the model's working folder, `/workspace`
 *
 * Nothing is bind-mounted any more: `/workspace` and `/models` are ordinary
 * directories inside the rootfs, so the file browser can read them directly
 * without proot. Phone exports go through MediaStore (`Download/Lumen`).
 */
object Folders {

    const val APP_DIR_NAME = "Lumen"
    const val GUEST_WORKSPACE = "/workspace"
    const val GUEST_MODELS = "/models"

    private fun external(context: Context): File =
        context.getExternalFilesDir(null) ?: context.filesDir

    /** Pure path helper (does not create the directory). */
    fun rootfs(context: Context): File = File(context.filesDir, "rootfs")

    fun rootfsDir(context: Context): File = rootfs(context).apply { mkdirs() }

    fun workspace(context: Context): File = File(rootfs(context), "workspace").apply { mkdirs() }

    fun models(context: Context): File = File(rootfs(context), "models").apply { mkdirs() }

    /** Workspace sub-folder selected by the user, e.g. `/workspace/projects`. */
    fun workspaceDir(context: Context, guestPath: String): File =
        workspaceDirFor(workspace(context), guestPath)

    internal fun workspaceDirFor(root: File, guestPath: String): File {
        val trimmed = guestPath.trim().replace('\\', '/').trim('/')
        val relative = when {
            trimmed == "workspace" -> ""
            trimmed.startsWith("workspace/") -> trimmed.removePrefix("workspace/")
            else -> trimmed
        }
        val segments = relative.split('/').filter { it.isNotBlank() && it != "." }
        val candidate = if (segments.isEmpty() || segments.any { it == ".." }) {
            root
        } else {
            File(root, segments.joinToString(File.separator))
        }
        val base = runCatching { root.canonicalFile }.getOrElse { root.absoluteFile }
        val basePath = base.path
        val prefix = if (basePath.endsWith(File.separator)) basePath else basePath + File.separator
        val safeDir = runCatching {
            val canonical = candidate.canonicalFile
            if (canonical.path == basePath || canonical.path.startsWith(prefix)) canonical else null
        }.getOrNull()
        val dir = safeDir ?: root
        dir.mkdirs()
        return dir
    }

    /** Old external workspace (`<externalFilesDir>/workspace`); migrated into rootfs. */
    fun legacyWorkspace(context: Context): File = File(external(context), "workspace")

    fun legacyModelsDirs(context: Context): List<File> = listOf(
        File(legacyWorkspace(context), "models"),
        File(context.filesDir, "models")
    )

    /** Logs stay in external app files so they can be pulled with adb for diagnostics. */
    fun logs(context: Context): File = File(external(context), "logs").apply { mkdirs() }

    fun cache(context: Context): File = File(context.filesDir, "cache").apply { mkdirs() }

    fun temp(context: Context): File = File(context.filesDir, "tmp").apply { mkdirs() }

    /** Rootfs download cache (resumable .part + unpacked archive). */
    fun linuxDownloads(context: Context): File = File(context.filesDir, "linux").apply { mkdirs() }

    fun icons(context: Context): File = File(external(context), "icons").apply { mkdirs() }

    fun displayName(context: Context, uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        return runCatching {
            DocumentFile.fromTreeUri(context, Uri.parse(uriString))?.name
        }.getOrNull()
    }
}

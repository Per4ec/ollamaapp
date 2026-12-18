package io.zephyr.local.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class MigrationState(
    val running: Boolean = false,
    val fraction: Float = 0f,
    val note: String = "",
    val done: Boolean = false
)

/**
 * One-time move of 1.x data into the new layout:
 *
 *  - `<filesDir>/tools/alpine`     -> `<filesDir>/rootfs` (same filesystem, rename)
 *  - `<external>/workspace/models` -> `<rootfs>/models` (move, else copy + delete)
 *  - `<filesDir>/models`           -> `<rootfs>/models`
 *  - other `<external>/workspace`  -> `<rootfs>/workspace`
 *
 * Nothing is ever re-downloaded. Multi-GB weights on FUSE external storage are
 * copied byte-for-byte with progress publishing; a rename is attempted first so
 * files already on internal storage move instantly.
 */
object Migration {

    private val _state = MutableStateFlow(MigrationState())
    val state: StateFlow<MigrationState> = _state.asStateFlow()

    /** Called from a background thread at app start (idempotent). */
    fun migrateBlocking(context: Context) {
        val app = context.applicationContext
        _state.value = MigrationState(running = true, fraction = 0f, note = "Проверяю данные")
        try {
            val rootfs = Folders.rootfs(app)
            moveRootfs(app, rootfs)

            val modelsDest = Folders.models(app)
            val workspaceDest = Folders.workspace(app)
            val sources = Folders.legacyModelsDirs(app).filter { it.isDirectory }
            val legacyWorkspace = Folders.legacyWorkspace(app)

            // Plan: list every file that has to move (weights/sidecars + other workspace files).
            data class Item(val file: File, val dest: File, val family: String)
            val items = ArrayList<Item>()
            for (dir in sources) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile) items += Item(f, File(modelsDest, f.name), "models")
                }
            }
            if (legacyWorkspace.isDirectory) {
                legacyWorkspace.listFiles()?.forEach { top ->
                    if (top.name == "models") return@forEach
                    if (top.isFile) {
                        items += Item(top, File(workspaceDest, top.name), "workspace")
                    } else if (top.isDirectory) {
                        top.walkTopDown().filter { it.isFile }.forEach { f ->
                            val rel = f.relativeTo(legacyWorkspace).path.replace('\\', '/')
                            items += Item(f, File(workspaceDest, rel), "workspace")
                        }
                    }
                }
            }
            val totalBytes = items.sumOf { it.file.length() }.coerceAtLeast(1L)
            var doneBytes = 0L
            var index = 0
            for (item in items) {
                index++
                val src = item.file
                val dst = item.dest
                if (!src.isFile) continue
                dst.parentFile?.mkdirs()
                if (dst.isFile && dst.length() == src.length()) {
                    // Already copied earlier (e.g. process died after copy, before delete).
                    src.delete()
                    doneBytes += src.length().coerceAtLeast(0L)
                    continue
                }
                val size = src.length()
                _state.value = MigrationState(
                    running = true,
                    fraction = ((doneBytes.toDouble() / totalBytes) * 0.95 + (size.toDouble() / totalBytes) * 0.05).toFloat().coerceIn(0f, 0.95f),
                    note = if (item.family == "models") "Переношу модели · ${index}/${items.size}" else "Переношу файлы · ${index}/${items.size}",
                    done = false
                )
                moveFile(src, dst)
                doneBytes += size
                _state.value = MigrationState(
                    running = true,
                    fraction = (doneBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 0.95f),
                    note = if (item.family == "models") "Переношу модели" else "Переношу файлы",
                    done = false
                )
            }
            // Clean up now-empty legacy folders.
            runCatching { Folders.legacyModelsDirs(app).forEach { it.delete() } }
            runCatching {
                if (legacyWorkspace.isDirectory && legacyWorkspace.listFiles()?.isEmpty() == true) legacyWorkspace.delete()
            }
            _state.value = MigrationState(running = false, fraction = 1f, note = "Готово", done = true)
            if (items.isNotEmpty()) AppLog.log("[Migration] перенесено файлов: ${items.size}")
        } catch (t: Throwable) {
            AppLog.log("[Migration] ошибка: ${t.javaClass.simpleName}: ${t.message}")
            _state.value = MigrationState(running = false, fraction = 1f, note = "Ошибка переноса", done = true)
        }
    }

    private fun moveRootfs(app: Context, rootfs: File) {
        val old = File(app.filesDir, "tools/alpine")
        val newReady = File(rootfs, "etc/alpine-release").isFile || File(rootfs, "bin/sh").isFile
        if (newReady) {
            // New rootfs already in place: remove the obsolete copy to free space.
            runCatching { if (old.isDirectory) old.deleteRecursively() }
            runCatching { File(app.filesDir, "tools/proot").delete() }
            return
        }
        if (!old.isDirectory || (!File(old, "etc/alpine-release").isFile && !File(old, "bin/sh").isFile)) return
        // Remove the empty placeholder created by earlier Folder calls, then rename in place.
        if (rootfs.isDirectory && rootfs.listFiles()?.isEmpty() == true) rootfs.delete()
        if (!rootfs.exists() && old.renameTo(rootfs)) {
            AppLog.log("[Migration] rootfs перенесён: ${old.absolutePath} -> ${rootfs.absolutePath}")
        } else {
            _state.value = MigrationState(running = true, fraction = 0f, note = "Переношу Linux", done = false)
            if (!rootfs.isDirectory && !rootfs.mkdirs() && !rootfs.isDirectory) {
                AppLog.log("[Migration] не удалось создать ${rootfs.absolutePath} — исходный rootfs сохранён")
                return
            }
            var failedRel: String? = null
            for (src in old.walkTopDown()) {
                val rel = src.relativeTo(old).path
                val dst = File(rootfs, rel)
                if (src.isDirectory) {
                    if (!dst.isDirectory && !dst.mkdirs() && !dst.isDirectory) {
                        failedRel = rel
                        break
                    }
                } else if (src.isFile) {
                    if (dst.isFile && dst.length() == src.length()) continue
                    val copied = runCatching {
                        dst.parentFile?.mkdirs()
                        src.copyTo(dst, overwrite = true)
                        check(dst.isFile && dst.length() == src.length()) {
                            "размер не совпал: ${dst.length()} != ${src.length()}"
                        }
                    }
                    if (copied.isFailure) {
                        failedRel = rel
                        runCatching { if (dst.isFile) dst.delete() }
                        break
                    }
                }
            }
            if (failedRel == null) {
                runCatching { old.deleteRecursively() }
            } else {
                AppLog.log("[Migration] rootfs не перенесён полностью ($failedRel) — исходная копия сохранена")
            }
        }
        runCatching { File(app.filesDir, "tools/proot").delete() }
    }

    private fun moveFile(src: File, dst: File) {
        if (dst.exists()) dst.delete()
        if (src.renameTo(dst)) return
        src.inputStream().use { input ->
            dst.outputStream().use { out -> input.copyTo(out, 1024 * 1024) }
        }
        src.delete()
    }
}

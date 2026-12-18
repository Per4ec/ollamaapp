package io.zephyr.local.engine

import android.content.Context
import io.zephyr.local.data.AppLog
import io.zephyr.local.data.Folders
import io.zephyr.local.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class ShellResult(
    val ok: Boolean,
    val output: String,
    val backend: String,
    val exitCode: Int
)

/**
 * Runs one command inside the app's own Linux (proot executed from
 * `nativeLibraryDir/libproot.so` with the rootfs in `<filesDir>/rootfs`).
 * `/workspace` and `/models` are real directories of that rootfs — no bind
 * mounts are needed. `--kill-on-exit` guarantees no guest process survives a
 * session; if the proot session is killed from outside, the command is retried
 * once and the output tells the user the session was restarted.
 */
class TerminalBridge(
    private val context: Context,
    private val prefs: Prefs,
    private val installer: ToolInstaller
) {

    private val app: Context = context.applicationContext

    @Volatile
    private var prootBlocked: String? = null

    private val autoInstallStarted = AtomicBoolean(false)

    fun prootInstalled(): Boolean = installer.isInstalled()

    fun backendInUse(): String = if (prootInstalled() && prootBlocked == null) "proot" else "none"

    suspend fun run(command: String, timeoutSec: Int = 60): ShellResult =
        withContext(Dispatchers.IO) {
            val cmd = command.trim()
            if (cmd.isEmpty()) return@withContext ShellResult(false, header("none", -1, "Пустая команда"), "none", -1)
            val notes = mutableListOf<String>()
            runProot(cmd, timeoutSec, notes, retry = true)?.let { return@withContext withNotes(it, notes) }
            withNotes(ShellResult(false, header("none", -1, "Встроенный Linux ещё не готов"), "none", -1), notes)
        }

    private fun runProot(
        command: String,
        timeoutSec: Int,
        notes: MutableList<String>,
        retry: Boolean
    ): ShellResult? {
        if (!installer.isInstalled()) {
            if (autoInstallStarted.compareAndSet(false, true)) {
                AppLog.log("Терминал: Linux ещё не установлен — ставлю окружение в фоне")
                installer.start()
                notes += "Linux (proot + Alpine) ещё устанавливается — команду можно повторить через минуту"
            } else {
                notes += "Linux (proot + Alpine) ещё устанавливается"
            }
            return null
        }
        prootBlocked?.let { reason ->
            notes += reason
            return null
        }

        val proot = installer.prootFile
        val rootfs = installer.rootfsDir
        val guestWorkspace = prefs.linuxWorkspace
        val hostCwd = rootfs.resolve(guestWorkspace.trimStart('/')).let { if (it.isDirectory) it else Folders.workspace(app) }
        val prootTmp = Folders.temp(app)
        prootTmp.mkdirs()
        runCatching { installer.refreshGuestResolvConf() }

        val argv = listOf(
            proot.absolutePath,
            "-r", rootfs.absolutePath,
            "-0",
            "-w", guestWorkspace,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "/dev/urandom:/dev/random",
            "--link2symlink",
            "--kill-on-exit",
            "/bin/sh", "-lc", command
        )
        AppLog.log("Терминал(proot): ${argv.joinToString(" ") { quote(it) }}")

        val env = LinuxGuest.guestEnvironment(
            base = System.getenv(),
            prootTmp = prootTmp.absolutePath,
            loaderPath = installer.loaderFile.takeIf { it.isFile }?.absolutePath
        ).toMutableMap()
        env["LUMEN_WORKSPACE"] = "/workspace"
        env["WORKSPACE"] = "/workspace"
        env["LUMEN_MODELS"] = "/models"

        val process = try {
            ProcessBuilder(argv)
                .directory(hostCwd)
                .redirectErrorStream(true)
                .apply {
                    // PRoot's own seccomp acceleration stays enabled: the
                    // Termux build handles Android's inherited zygote filter
                    // (including outer SIGSYS and statx/statfs emulation).
                    environment().clear()
                    environment().putAll(env)
                }
                .start()
        } catch (t: Throwable) {
            notes += "Не удалось запустить proot: ${t.message ?: t.javaClass.simpleName}"
            return null
        }

        val collected = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { br ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val read = br.read(buffer)
                        if (read < 0) break
                        synchronized(collected) {
                            if (collected.length < MAX_BUFFER) collected.append(buffer, 0, read)
                        }
                    }
                }
            }
        }
        reader.isDaemon = true
        reader.start()

        val finished = process.waitFor(timeoutSec.coerceAtLeast(1).toLong(), TimeUnit.SECONDS)
        if (!finished) {
            // --kill-on-exit tears down every guest process when proot dies.
            process.destroyForcibly()
            reader.join(1500)
            val partial = synchronized(collected) { collected.toString() }.trim()
            val body = "⏱ Таймаут $timeoutSec с. Вывод до остановки:\n" + partial.take(MAX_REPLY)
            return ShellResult(false, header("proot", -1, body), "proot", -1)
        }
        reader.join(1500)
        val exit = runCatching { process.exitValue() }.getOrDefault(-1)
        val text = synchronized(collected) { collected.toString() }.trim()
        AppLog.log(
            "[Tool] proot: exit=$exit" +
                (if (text.isNotBlank()) " · ${text.replace('\n', ' ').take(200)}" else " · (нет вывода)")
        )

        // proot session killed from outside (LMK / exit 137 / signal 9): restart once.
        val killed = exit == 137 || exit == 143 || exit == 9
        if (killed && retry) {
            AppLog.log("Терминал: сессия proot была прервана (exit=$exit) — перезапускаю")
            notes += "Сессия Linux была прервана и перезапущена"
            return runProot(command, timeoutSec, notes, retry = false)
        }

        if ((exit == 126 || exit == 127) && text.contains(proot.absolutePath)) {
            val reason = if (exit == 126) {
                "Android не разрешает запуск proot из nativeLibraryDir"
            } else {
                "proot не найден или не исполняется — переустановите Linux"
            }
            prootBlocked = "Linux не запускается: $reason"
            notes += "Linux не запускается: $reason"
            AppLog.log("Терминал(proot): $reason")
            return null
        }

        val body = when {
            text.length > MAX_REPLY -> text.take(MAX_REPLY) + "\n…[обрезано]"
            text.isBlank() -> "(нет вывода)"
            else -> text
        }
        return ShellResult(exit == 0, header("proot", exit, body), "proot", exit)
    }

    private fun header(backend: String, exit: Int, body: String): String =
        "backend=$backend\nexit=$exit\n" + body.trim()

    private fun withNotes(result: ShellResult, notes: List<String>): ShellResult {
        if (notes.isEmpty()) return result
        val parts = result.output.split('\n', limit = 3)
        val head = parts.take(2).joinToString("\n")
        val body = parts.getOrNull(2).orEmpty()
        val noteBlock = notes.joinToString("\n") { "· $it" }
        val text = buildString {
            append(head)
            if (head.isNotEmpty()) append('\n')
            append(noteBlock)
            if (body.isNotBlank()) {
                append('\n')
                append(body)
            }
        }
        return result.copy(output = text.trim())
    }

    private fun quote(arg: String): String {
        if (arg.isEmpty()) return "''"
        val safe = arg.all { it.isLetterOrDigit() || it in "-_./:=,@+%" }
        return if (safe) arg else "'" + arg.replace("'", "'\\''") + "'"
    }

    private companion object {
        const val MAX_BUFFER = 200_000
        const val MAX_REPLY = 8_000
    }
}

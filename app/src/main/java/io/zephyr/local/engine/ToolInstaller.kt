package io.zephyr.local.engine

import android.content.Context
import android.net.ConnectivityManager
import io.zephyr.local.data.AppLog
import io.zephyr.local.data.Folders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** One-shot progress of the terminal toolchain installer (proot + Alpine rootfs). */
data class ToolInstallState(
    val running: Boolean = false,
    val stage: String = "",
    val progress: Float = 0f,
    val error: String? = null,
    val done: Boolean = false,
    val installedBytes: Long = 0L,
    /** Bytes of the artefact currently being transferred. */
    val receivedBytes: Long = 0L,
    val totalBytes: Long = 0L
) {
    val transferFraction: Float
        get() = if (totalBytes > 0L) (receivedBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else 0f
}

/**
 * Prepares the built-in Linux environment on first launch:
 *
 *  - proot is NOT downloaded any more. It ships inside the APK as
 *    `lib/arm64-v8a/libproot.so` and is executed straight from
 *    `ApplicationInfo.nativeLibraryDir` (the only app-owned place where
 *    Android 10+ allows executing a binary). The static proot build needs no
 *    separate dynamic loader.
 *  - Alpine minirootfs is downloaded to the device with HTTP Range resume and
 *    unpacked into `<filesDir>/rootfs`. `/models` and `/workspace` are plain
 *    directories of that rootfs, no bind mounts are required.
 */
class ToolInstaller(private val context: Context) {

    private val app: Context = context.applicationContext

    /** Visible-in-app cache for the Alpine tarball; plain data, can live internally. */
    private val cacheDir: File = Folders.linuxDownloads(app)

    /** Static proot shipped as a JNI library. */
    val prootFile: File
        get() = File(app.applicationInfo.nativeLibraryDir, "libproot.so")

    /**
     * proot's embedded ELF loader, shipped next to proot as a JNI library because
     * Android 10+ forbids executing files from app-private storage. proot runs
     * this loader from nativeLibraryDir when PROOT_LOADER is set; without it the
     * loader would be written to PROOT_TMP_DIR and execve would fail with EACCES.
     */
    val loaderFile: File
        get() = File(app.applicationInfo.nativeLibraryDir, "libproot-loader.so")

    /** Alpine root filesystem passed to `proot -r <rootfs>`. */
    val rootfsDir: File get() = Folders.rootfs(app)

    private val partFile: File get() = File(cacheDir, "alpine-minirootfs.part")

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val sharedState: StateFlow<ToolInstallState> = Hub.state.asStateFlow()
    val state: StateFlow<ToolInstallState> get() = sharedState

    // ------------------------------------------------------------ public API

    fun isInstalled(): Boolean =
        rootfsPresent() && prootFile.isFile && prootFile.length() > 0L && loaderFile.isFile &&
            bootstrapMarker.isFile

    private val bootstrapMarker: File get() = File(rootfsDir, ".lumen-bootstrap")

    fun start(reinstall: Boolean = false) {
        synchronized(Hub.lock) {
            if (Hub.job?.isActive == true) {
                AppLog.log("Терминал: установка уже идёт — повторный запуск пропущен")
                return
            }
            if (!reinstall && isInstalled()) {
                AppLog.log("Терминал: инструменты уже установлены")
                Hub.state.update {
                    ToolInstallState(
                        running = false,
                        stage = "Готово",
                        progress = 1f,
                        error = null,
                        done = true,
                        installedBytes = installedBytes()
                    )
                }
                return
            }
            Hub.state.update {
                ToolInstallState(running = true, stage = "Подготовка", progress = 0f, error = null, done = false)
            }
            Hub.job = Hub.scope.launch { runInstall(reinstall) }
        }
    }

    /** Cancels a running install. The partial archive is kept so the next start resumes. */
    fun cancel() {
        val job = synchronized(Hub.lock) { Hub.job } ?: return
        if (!job.isActive) return
        runCatching { synchronized(Hub.lock) { Hub.call }?.cancel() }
        job.cancel()
        Hub.state.update {
            ToolInstallState(running = false, stage = "Отменено", progress = it.progress, error = null, done = false)
        }
        AppLog.log("Терминал: установка отменена пользователем")
    }

    // ------------------------------------------------------------- install

    private suspend fun runInstall(reinstall: Boolean) {
        val startedAt = System.currentTimeMillis()
        AppLog.log("Терминал: старт установки (rootfs ${rootfsDir.absolutePath}, proot ${prootFile.absolutePath})")
        try {
            if (!reinstall && isInstalled()) {
                finishInstalled()
                return
            }
            if (!prootFile.isFile || prootFile.length() <= 0L) {
                throw InstallError("В сборке нет proot (${prootFile.absolutePath})")
            }
            if (!loaderFile.isFile || loaderFile.length() <= 0L) {
                throw InstallError("В сборке нет proot-loader (${loaderFile.absolutePath})")
            }
            // A retry after an interrupted package setup: clear the stale marker
            // so isInstalled() only becomes true once setup really succeeds.
            runCatching { if (bootstrapMarker.isFile) bootstrapMarker.delete() }
            cacheDir.mkdirs()
            if (rootfsDir.usableSpace < REQUIRED_FREE_BYTES) {
                throw InstallError("Недостаточно места во внутренней памяти: нужно около 120 МБ свободно")
            }

            if (!rootfsPresent()) {
                val expected = ALPINE.expectedBytes
                var have = if (partFile.isFile) partFile.length() else 0L
                if (have > expected) {
                    partFile.delete()
                    have = 0L
                }
                if (have < expected) {
                    downloadResumable(partFile, have, expected)
                    have = partFile.length()
                }
                if (have != expected) {
                    throw InstallError("Загрузка прервана (${formatMb(have)} из ${formatMb(expected)}). Можно продолжить")
                }
                publish(stage = "Проверка Alpine", progress = 0.86f)
                val digest = sha256(partFile)
                if (!digest.equals(ALPINE.sha256, ignoreCase = true)) {
                    partFile.delete()
                    throw InstallError("Контрольная сумма Alpine не совпала. Файл удалён — повторите установку")
                }

                publish(stage = "Распаковка Alpine", progress = 0.88f)
                // Never wipe the rootfs: <rootfs>/models and <rootfs>/workspace
                // are user data (downloaded GGUF files, created documents) and a
                // fresh Alpine archive contains neither. tar merges into the
                // existing tree, so extraction is safe over a prepared rootfs.
                rootfsDir.mkdirs()
                extract(partFile)
                publish(stage = "Проверка rootfs", progress = 0.94f)
                if (!rootfsPresent()) {
                    throw InstallError("Alpine распаковался не полностью — повторите установку")
                }
                partFile.delete()
            } else {
                // Rootfs is already unpacked (e.g. the previous run died during
                // package setup): reuse it, never re-download multi-MB again.
                publish(stage = "Проверка rootfs", progress = 0.94f)
            }
            refreshGuestResolvConf()
            prepareGuest()
            if (!File(rootfsDir, "workspace").isDirectory || !File(rootfsDir, "etc/alpine-release").exists()) {
                throw InstallError("Каталог Linux повреждён — повторите установку")
            }
            publish(stage = "Проверка rootfs", progress = 0.95f)
            fixRootfsPermissions()
            // Throws InstallError with the concrete reason on any failure; the
            // marker below is written only after packages are really present.
            bootstrapGuest()
            // apk may have installed binaries while Android's app seccomp kept
            // chmod from applying the archive modes, so restore modes again.
            fixRootfsPermissions()
            bootstrapMarker.writeText(System.currentTimeMillis().toString())
            if (!isInstalled()) {
                throw InstallError("Linux установлен не полностью — повторите установку")
            }
            publish(stage = "Готово", progress = 1f, done = true)
            AppLog.log(
                "Терминал: установка завершена за ${(System.currentTimeMillis() - startedAt) / 1000} с, " +
                    "занято ${installedBytes()} байт"
            )
        } catch (ce: CancellationException) {
            AppLog.log("Терминал: установка прервана (частичная загрузка сохранена)")
            Hub.state.update {
                ToolInstallState(running = false, stage = "Отменено", progress = it.progress, done = false)
            }
            throw ce
        } catch (ie: InstallError) {
            fail(ie.message ?: "Не удалось установить инструменты")
        } catch (io: IOException) {
            AppLog.log("Терминал: сетевая ошибка — ${io.javaClass.simpleName}: ${io.message}")
            fail(networkMessage(io))
        } catch (t: Throwable) {
            AppLog.log("Терминал: ошибка установки — ${t.javaClass.simpleName}: ${t.message}")
            fail(t.message ?: "Неизвестная ошибка установки")
        } finally {
            // No destructive cleanup here. A failed install leaves a partial
            // rootfs next to <rootfs>/models with already downloaded weights;
            // the next run reuses the tree and continues from the marker.
            synchronized(Hub.lock) { Hub.job = null }
        }
    }

    private fun finishInstalled() {
        Hub.state.update {
            ToolInstallState(
                running = false,
                stage = "Готово",
                progress = 1f,
                error = null,
                done = true,
                installedBytes = installedBytes()
            )
        }
        AppLog.log("Терминал: инструменты уже на месте — повторная установка не нужна")
    }

    // ------------------------------------------------------------ download

    /** Resumable download of the Alpine tarball into [target] (`Range: bytes=have-`). */
    private suspend fun downloadResumable(target: File, have: Long, expected: Long) {
        publish(stage = "Скачивание Alpine", progress = progressFor(have, expected), received = have, total = expected)
        AppLog.log("Терминал: качаю ${ALPINE.title} из ${ALPINE.url} (уже ${formatMb(have)})")
        val request = Request.Builder()
            .url(ALPINE.url)
            .header("User-Agent", UA)
            .header("Accept", "application/octet-stream")
            .apply { if (have > 0L) header("Range", "bytes=$have-") }
            .build()
        val call = client.newCall(request)
        synchronized(Hub.lock) { Hub.call = call }
        try {
            call.execute().use { response ->
                if (response.code == 416) {
                    target.delete()
                    throw InstallError("Файл Alpine на сервере изменился — повторите установку")
                }
                if (!response.isSuccessful) {
                    throw InstallError("Сервер отдал HTTP ${response.code} для Alpine. Повторите установку позже")
                }
                val body = response.body ?: throw InstallError("Пустой ответ сервера для Alpine")
                val append = response.code == 206 && have > 0L
                if (!append && have > 0L) target.delete()
                var received = if (append) have else 0L
                var lastPublish = 0L
                body.byteStream().use { input ->
                    FileOutputStream(target, append).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (!currentCoroutineContext().isActive) throw CancellationException("Установка отменена")
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            received += read
                            val now = System.currentTimeMillis()
                            if (now - lastPublish >= 200L) {
                                lastPublish = now
                                publish(
                                    stage = "Скачивание Alpine",
                                    progress = progressFor(received, expected),
                                    received = received,
                                    total = expected
                                )
                            }
                        }
                        runCatching { out.fd.sync() }
                    }
                }
            }
        } catch (io: IOException) {
            if (!currentCoroutineContext().isActive) throw CancellationException("Установка отменена")
            throw io
        } finally {
            synchronized(Hub.lock) { if (Hub.call === call) Hub.call = null }
        }
        if (target.length() <= 0L) {
            target.delete()
            throw InstallError("Файл Alpine скачался пустым — повторите установку")
        }
        AppLog.log("Терминал: Alpine скачан (${target.length()} байт)")
    }

    private fun progressFor(doneBytes: Long, expected: Long): Float =
        if (expected <= 0L) 0.05f else ((doneBytes.toDouble() / expected.toDouble()) * 0.85).coerceIn(0.0, 0.85).toFloat()

    private fun formatMb(bytes: Long): String = String.format(java.util.Locale.US, "%.1f МБ", bytes / 1_048_576.0)

    // ----------------------------------------------------------- extraction

    private fun extract(archive: File) {
        val tarCommand = when {
            File(SYSTEM_TAR).exists() ->
                listOf(SYSTEM_TAR, "-xzf", archive.absolutePath, "-C", rootfsDir.absolutePath)
            File(SYSTEM_TOYBOX).exists() ->
                listOf(SYSTEM_TOYBOX, "tar", "-xzf", archive.absolutePath, "-C", rootfsDir.absolutePath)
            else -> listOf("tar", "-xzf", archive.absolutePath, "-C", rootfsDir.absolutePath)
        }
        AppLog.log("Терминал: распаковка ${archive.name} -> ${rootfsDir.absolutePath}")
        val process = try {
            ProcessBuilder(tarCommand).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            throw InstallError("Не удалось запустить tar: ${t.message ?: "нет доступа"}")
        }
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { br ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val read = br.read(buffer)
                        if (read < 0) break
                        synchronized(output) { if (output.length < MAX_BUFFER) output.append(buffer, 0, read) }
                    }
                }
            }
        }
        reader.isDaemon = true
        reader.start()
        val finished = process.waitFor(EXTRACT_TIMEOUT_SEC, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            reader.join(1500)
            throw InstallError("Распаковка Alpine прервана по таймауту $EXTRACT_TIMEOUT_SEC с")
        }
        reader.join(1500)
        val exit = runCatching { process.exitValue() }.getOrDefault(-1)
        val text = synchronized(output) { output.toString() }.trim()
        if (exit == 126 || exit == 127) {
            throw InstallError("В системе нет tar (toybox) — Alpine распаковать нечем. Обновите прошивку")
        }
        if (exit != 0) {
            throw InstallError("tar завершился с кодом $exit: ${text.take(300).ifBlank { "без вывода" }}")
        }
        if (!rootfsPresent()) {
            throw InstallError("Alpine распаковался не полностью — повторите установку")
        }
    }

    /**
     * System `tar` runs inside the app sandbox, where the zygote seccomp filter
     * rejects the chmod syscalls toybox uses to restore archive modes. Files
     * therefore end up as 0600/0700 (the app umask) and busybox can even lose
     * its execute bit, so proot refuses to start `/bin/sh`. Restore sane modes
     * here with plain `Os.chmod` (allowed for the app's own files).
     */
    private fun fixRootfsPermissions() {
        runCatching {
            val root = rootfsDir
            if (!root.isDirectory) return
            var fixed = 0
            fun visit(dir: File) {
                val children = dir.listFiles() ?: return
                for (child in children) {
                    val path = child.absolutePath
                    val st = runCatching { android.system.Os.lstat(path) }.getOrNull() ?: continue
                    val mode = st.st_mode
                    when {
                        android.system.OsConstants.S_ISLNK(mode) -> Unit
                        android.system.OsConstants.S_ISDIR(mode) -> {
                            runCatching { android.system.Os.chmod(path, 0b111_101_101) }
                            fixed++
                            visit(child)
                        }
                        android.system.OsConstants.S_ISREG(mode) -> {
                            val target = when {
                                child.name == "shadow" || child.name == "gshadow" -> 0b110_000_000
                                isExecutableGuestFile(child) -> 0b111_101_101
                                else -> 0b110_100_100
                            }
                            runCatching { android.system.Os.chmod(path, target) }
                            fixed++
                        }
                    }
                }
            }
            visit(root)
            AppLog.log("Терминал: права rootfs восстановлены ($fixed объектов)")
        }.onFailure {
            AppLog.log("Терминал: не удалось восстановить права rootfs — ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    /** Guest binaries (ELF) and scripts (`#!`) must be executable; plain data files must not. */
    private fun isExecutableGuestFile(file: File): Boolean = runCatching {
        if (!file.isFile) return false
        val head = ByteArray(4)
        val read = file.inputStream().use { it.read(head) }
        if (read >= 2 && head[0] == '#'.code.toByte() && head[1] == '!'.code.toByte()) return true
        read >= 4 && head[0] == 0x7f.toByte() && head[1] == 'E'.code.toByte() &&
            head[2] == 'L'.code.toByte() && head[3] == 'F'.code.toByte()
    }.getOrDefault(false)

    /** Creates /workspace, /models and the shell profile inside the rootfs. No bind mounts. */
    private fun prepareGuest() {
        runCatching {
            File(rootfsDir, "workspace").mkdirs()
            File(rootfsDir, "models").mkdirs()
            File(rootfsDir, "tmp").mkdirs()
            val profileDir = File(rootfsDir, "etc/profile.d").apply { mkdirs() }
            File(profileDir, "lumen.sh").writeText(
                buildString {
                    appendLine("export LUMEN_WORKSPACE=/workspace")
                    appendLine("export WORKSPACE=/workspace")
                    appendLine("export LUMEN_MODELS=/models")
                    appendLine("export PATH=${LinuxGuest.GUEST_PATH}")
                }
            )
            val profile = File(rootfsDir, "etc/profile")
            if (profile.isFile) {
                val text = profile.readText()
                if (!text.contains("profile.d/lumen.sh")) {
                    profile.appendText("\n[ -f /etc/profile.d/lumen.sh ] && . /etc/profile.d/lumen.sh\n")
                }
            }
            AppLog.log("Терминал: каталоги /workspace и /models готовы")
        }.onFailure {
            AppLog.log("Терминал: не удалось подготовить гостевые папки — ${it.message}")
        }
    }

    /**
     * Installs bash/curl/ca-certificates inside the Alpine rootfs with the
     * bundled Termux PRoot. Throws [InstallError] with the concrete reason
     * (timeout, launch failure, DNS/apk error) instead of returning a bare
     * false, so the UI and AppLog show why package setup failed.
     */
    private fun bootstrapGuest() {
        if (!prootFile.isFile || prootFile.length() <= 0L) {
            throw InstallError("В сборке нет proot (${prootFile.absolutePath})")
        }
        if (!loaderFile.isFile || loaderFile.length() <= 0L) {
            throw InstallError("В сборке нет proot-loader (${loaderFile.absolutePath})")
        }
        publish(stage = "Настройка Linux (bash, curl)", progress = 0.97f)
        val prootTmp = Folders.temp(app)
        prootTmp.mkdirs()
        val argv = LinuxGuest.bootstrapArgv(prootFile.absolutePath, rootfsDir.absolutePath)
        val env = LinuxGuest.guestEnvironment(
            base = System.getenv(),
            prootTmp = prootTmp.absolutePath,
            loaderPath = loaderFile.takeIf { it.isFile }?.absolutePath
        )
        AppLog.log(
            "Терминал: запуск proot (loader=" +
                (env["PROOT_LOADER"]?.let { File(it).name } ?: "встроенный") +
                ", rootfs=${rootfsDir.absolutePath})"
        )
        val process = try {
            ProcessBuilder(argv)
                .redirectErrorStream(true)
                .apply {
                    environment().clear()
                    environment().putAll(env)
                }
                .start()
        } catch (t: Throwable) {
            AppLog.log(
                "Терминал: не удалось запустить proot — ${t.javaClass.simpleName}: ${t.message}"
            )
            throw InstallError(
                "Не удалось запустить proot (${t.message ?: t.javaClass.simpleName})"
            )
        }
        val tail = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { br ->
                    val buffer = CharArray(2048)
                    while (true) {
                        val read = br.read(buffer)
                        if (read < 0) break
                        synchronized(tail) {
                            tail.append(buffer, 0, read)
                            val overflow = tail.length - MAX_BOOTSTRAP_OUTPUT
                            if (overflow > 0) tail.delete(0, overflow)
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val finished = process.waitFor(LinuxGuest.BOOTSTRAP_TIMEOUT_SEC, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
        }
        reader.join(1500)
        val exit = if (finished) runCatching { process.exitValue() }.getOrDefault(-1) else -1
        val output = synchronized(tail) { tail.toString() }
        val compact = LinuxGuest.logTail(output)
        AppLog.log(
            "Терминал: настройка пакетов " +
                (if (finished) "exit=$exit" else "таймаут ${LinuxGuest.BOOTSTRAP_TIMEOUT_SEC} с") +
                (if (compact.isNotBlank()) " · $compact" else " · (нет вывода)")
        )
        if (!finished || exit != 0) {
            throw InstallError(LinuxGuest.describeBootstrapFailure(exit, !finished, output))
        }
        val missing = guestToolMissing()
        if (missing != null) {
            throw InstallError(
                "Пакеты Linux установились не полностью (нет $missing). Повторите установку"
            )
        }
    }

    /** Sanity check that apk really unpacked the executables the terminal needs. */
    private fun guestToolMissing(): String? = when {
        !File(rootfsDir, "bin/bash").exists() && !File(rootfsDir, "usr/bin/bash").exists() -> "/bin/bash"
        !File(rootfsDir, "usr/bin/curl").exists() && !File(rootfsDir, "bin/curl").exists() -> "/usr/bin/curl"
        !File(rootfsDir, "etc/ssl/certs/ca-certificates.crt").exists() -> "ca-certificates.crt"
        else -> null
    }

    /**
     * Rewrites `<rootfs>/etc/resolv.conf` from the active Android network.
     * Android often reports IPv6 DNS addresses with a `%wlan0` scope suffix;
     * musl's resolver cannot parse those, so they are normalized/filtered (see
     * [LinuxGuest.normalizeDnsServers]). Called before bootstrap and again
     * before every terminal command so a network change refreshes DNS.
     */
    internal fun refreshGuestResolvConf() {
        runCatching {
            val target = File(rootfsDir, "etc/resolv.conf")
            val detected = linkDnsServers()
            val servers = LinuxGuest.normalizeDnsServers(detected)
            val content = LinuxGuest.resolvConfContent(servers)
            val previous = if (target.isFile) runCatching { target.readText() }.getOrNull() else null
            if (previous != content) {
                target.parentFile?.mkdirs()
                target.writeText(content)
                runCatching { android.system.Os.chmod(target.absolutePath, 0b110_100_100) }
                val source = if (detected.isNotEmpty()) {
                    "сеть: ${detected.joinToString(", ")}"
                } else {
                    "сеть не дала DNS"
                }
                AppLog.log("Терминал: DNS для Alpine — ${servers.joinToString(", ")} ($source)")
            }
        }.onFailure {
            AppLog.log(
                "Терминал: resolv.conf не записан — ${it.javaClass.simpleName}: ${it.message}"
            )
        }
    }

    private fun linkDnsServers(): List<String> = try {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = cm?.activeNetwork
        if (cm == null || network == null) emptyList()
        else cm.getLinkProperties(network)?.dnsServers
            ?.mapNotNull { address -> address.hostAddress?.takeIf { it.isNotBlank() } }.orEmpty()
    } catch (t: Throwable) {
        AppLog.log("Терминал: DNS активной сети недоступен — ${t.javaClass.simpleName}")
        emptyList()
    }

    // -------------------------------------------------------------- helpers

    private fun rootfsPresent(): Boolean = File(rootfsDir, "etc/alpine-release").exists() || File(rootfsDir, "bin/sh").exists()

    private fun installedBytes(): Long = runCatching {
        val proot = if (prootFile.isFile) prootFile.length() else 0L
        val rootfs = if (rootfsDir.isDirectory) rootfsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
        proot + rootfs
    }.getOrDefault(0L)

    private fun publish(
        stage: String,
        progress: Float,
        done: Boolean = false,
        received: Long = 0L,
        total: Long = 0L
    ) {
        val bytes = if (done) installedBytes() else Hub.state.value.installedBytes
        Hub.state.update { current ->
            ToolInstallState(
                running = !done,
                stage = stage,
                progress = progress.coerceIn(0f, 1f),
                error = null,
                done = done,
                installedBytes = if (done) bytes else current.installedBytes,
                receivedBytes = if (total > 0L) received else if (done) 0L else current.receivedBytes,
                totalBytes = if (total > 0L) total else if (done) 0L else current.totalBytes
            )
        }
    }

    private fun fail(message: String) {
        val bytes = installedBytes()
        Hub.state.update { current ->
            ToolInstallState(
                running = false,
                stage = current.stage,
                progress = current.progress,
                error = message,
                done = false,
                installedBytes = bytes
            )
        }
        AppLog.log("Терминал: ошибка установки — $message")
    }

    private fun networkMessage(t: Throwable): String = when {
        t is java.net.UnknownHostException -> NO_NETWORK
        t is java.net.SocketTimeoutException -> NO_NETWORK
        t is java.net.ConnectException -> NO_NETWORK
        t is javax.net.ssl.SSLException -> "Безопасное соединение не установлено. Повторите установку позже"
        else -> t.message?.takeIf { it.isNotBlank() } ?: NO_NETWORK
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    // ---------------------------------------------------------------- data

    private class InstallError(message: String) : Exception(message)

    private data class Artifact(
        val title: String,
        val fileName: String,
        val url: String,
        val sha256: String,
        val expectedBytes: Long
    )

    private object Hub {
        val state = MutableStateFlow(ToolInstallState())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val lock = Any()
        var job: Job? = null
        var call: Call? = null
    }

    private companion object {
        const val UA = "Lumen/2.2 (Android; terminal-installer)"
        const val NO_NETWORK = "Нет сети. Повторите установку позже"
        const val REQUIRED_FREE_BYTES = 120L * 1024 * 1024
        const val EXTRACT_TIMEOUT_SEC = 240L
        const val MAX_BUFFER = 200_000
        const val MAX_BOOTSTRAP_OUTPUT = 16_000
        const val SYSTEM_TAR = "/system/bin/tar"
        const val SYSTEM_TOYBOX = "/system/bin/toybox"

        /** Alpine minirootfs 3.20.3 aarch64: 3 947 906 bytes, SHA-256 verified. */
        val ALPINE = Artifact(
            title = "Alpine minirootfs 3.20.3",
            fileName = "alpine-minirootfs-3.20.3-aarch64.tar.gz",
            url = "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/alpine-minirootfs-3.20.3-aarch64.tar.gz",
            sha256 = "041fa34a81788242df9e78fa69b97ab45b8ec47ddbf88864755610414a7bf3de",
            expectedBytes = 3_947_906L
        )
    }
}

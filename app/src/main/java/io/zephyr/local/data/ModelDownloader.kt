package io.zephyr.local.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class DownloadStatus { IDLE, RUNNING, VERIFYING, COMPLETED, FAILED, CANCELLED }

data class DownloadProgress(
    val modelId: String,
    val downloaded: Long = 0L,
    val total: Long = 0L,
    val speedBps: Long = 0L,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val error: String? = null,
    /** No bytes arrived for >5 s while RUNNING: the UI shows a reconnect hint. */
    val stalled: Boolean = false
) {
    val fraction: Float
        get() = if (total > 0L) (downloaded.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f

    val etaSeconds: Long
        get() = if (speedBps > 0L && total > downloaded) (total - downloaded) / speedBps else 0L

    val remainingBytes: Long
        get() = (total - downloaded).coerceAtLeast(0L)

    val isActive: Boolean
        get() = status == DownloadStatus.RUNNING || status == DownloadStatus.VERIFYING
}

/**
 * Mutable, thread-safe-enough carrier for the numbers of one in-flight transfer.
 * The download coroutine writes it, the 500 ms ticker reads it and turns it into
 * a [DownloadProgress] snapshot, so the UI/notification never sees a half-written
 * pair of values and the stall flag can be raised while `read()` is blocked.
 */
private class LiveDownload(val modelId: String) {
    @Volatile var total: Long = 0L
    @Volatile var downloaded: Long = 0L
    @Volatile var speedBps: Long = 0L
    @Volatile var lastByteAtMs: Long = System.currentTimeMillis()
    @Volatile var status: DownloadStatus = DownloadStatus.RUNNING
    @Volatile var error: String? = null
    @Volatile var stalled: Boolean = false
}

class ModelDownloader(context: Context) {

    private val app = context.applicationContext
    // Weights live physically inside the Linux rootfs: <filesDir>/rootfs/models,
    // visible inside Linux at /models and opened directly by the native engine.
    // Old 1.x folders (external workspace/models, filesDir/models) are checked
    // until the one-time migration has moved them.
    val modelsDir: File = Folders.models(app)
    private val legacyDirs: List<File> get() = Folders.legacyModelsDirs(app)

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val calls = ConcurrentHashMap<String, Call>()

    /** Guards [live] + the publish/stop transitions of the foreground service. */
    private val lock = Any()
    private val live = ConcurrentHashMap<String, LiveDownload>()
    private var tickerRunning = false
    private var serviceActive = false
    private var serviceRetryAtMs = 0L

    private val _states = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val states: StateFlow<Map<String, DownloadProgress>> = _states.asStateFlow()

    private val _aggregateSpeedBps = MutableStateFlow(0L)
    /** Sum of [DownloadProgress.speedBps] over every RUNNING/VERIFYING download; 0 when idle. */
    val aggregateSpeedBps: StateFlow<Long> = _aggregateSpeedBps.asStateFlow()

    fun fileFor(id: String): File {
        val current = File(modelsDir, "$id.gguf")
        if (current.exists()) return current
        legacyDirs.forEach { dir -> File(dir, "$id.gguf").takeIf { it.exists() }?.let { return it } }
        return current
    }

    /** Sidecar with the quant label and the actual file size (Content-Length). */
    fun quantFileFor(id: String): File {
        val current = File(modelsDir, "$id.gguf.quant")
        if (current.exists()) return current
        legacyDirs.forEach { dir -> File(dir, "$id.gguf.quant").takeIf { it.exists() }?.let { return it } }
        return current
    }

    private fun modelCandidates(id: String): List<File> =
        (listOf(modelsDir) + legacyDirs).flatMap { dir ->
            listOf(
                File(dir, "$id.gguf"),
                File(dir, "$id.gguf.quant"),
                File(dir, "$id.gguf.part")
            )
        }

    private fun deleteModelFiles(id: String) {
        modelCandidates(id).forEach { it.delete() }
        (listOf(modelsDir) + legacyDirs).forEach { dir ->
            dir.listFiles()
                ?.filter { it.name.startsWith("$id-") && it.name.endsWith(".part") }
                ?.forEach { it.delete() }
        }
    }

    fun installedQuant(id: String): String? = runCatching {
        quantFileFor(id).readText().lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * Quant of a model file that is already on disk.
     *
     * Files downloaded by 1.x have no sidecar. They were always the catalogued
     * Q4_K_M, so assuming that label lets 1.x installs keep working instead of
     * being treated as a different quant and re-downloaded. A missing sidecar on
     * a file that is too small to load is caught by the size check in [isInstalled].
     */
    fun installedQuantOrDefault(id: String, fallback: String = "Q4_K_M"): String =
        installedQuant(id)?.takeIf { it.isNotBlank() } ?: fallback

    fun installedSize(id: String): Long? = runCatching {
        quantFileFor(id).readText().lineSequence().drop(1).firstOrNull()?.trim()?.toLongOrNull()
    }.getOrNull()

    fun hasModelFile(id: String): Boolean {
        val f = fileFor(id)
        return f.isFile && f.length() > 32L * 1024 * 1024
    }

    fun isInstalled(spec: ModelSpec): Boolean {
        val f = fileFor(spec.id)
        if (!f.isFile || f.length() <= 0L) return false
        val sidecar = installedQuant(spec.id)
        if (sidecar != null) {
            if (!sidecar.equals(spec.quant, ignoreCase = true)) return false
            val recorded = installedSize(spec.id)
            return when {
                recorded != null -> recorded == f.length()
                spec.sizeExact -> f.length() == spec.sizeBytes
                else -> f.length() > 32L * 1024 * 1024
            }
        }
        // Files downloaded by 1.x have no sidecar; they are always the catalogued
        // Q4_K_M. Do not demand a byte-exact size here: catalogue sizes can be
        // corrected between releases, and deleting a working 300–800 MB file over
        // a 1 % size difference is worse than loading it and letting the native
        // GGUF parser report a real truncation. A grossly truncated file still
        // fails the tolerance and is downloaded again.
        if (spec.quant != "Q4_K_M") return false
        if (!spec.sizeExact) return true
        val tolerance = maxOf(8L * 1024 * 1024, spec.sizeBytes / 100)
        return kotlin.math.abs(f.length() - spec.sizeBytes) <= tolerance
    }

    fun installedIds(): Set<String> {
        val bundled = ModelCatalog.all.filter { hasModelFile(it.id) }.map { it.id }
        val onDisk = (listOf(modelsDir) + legacyDirs).flatMap { dir ->
            dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".gguf") && it.length() > 32L * 1024 * 1024 }
                ?.map { it.name.removeSuffix(".gguf") }
                ?: emptyList()
        }
        return (bundled + onDisk).toSet()
    }

    fun progressFor(id: String): DownloadProgress? = _states.value[id]

    fun start(spec: ModelSpec) {
        if (isInstalled(spec)) {
            publish(DownloadProgress(spec.id, spec.sizeBytes, spec.sizeBytes, 0L, DownloadStatus.COMPLETED))
            return
        }
        synchronized(lock) {
            if (jobs[spec.id]?.isActive == true) return
            // A different quant is already on disk: it cannot be reused, remove it.
            if (hasModelFile(spec.id) && !isInstalled(spec)) {
                deleteModelFiles(spec.id)
            }
            // LAZY lets us publish the job into [jobs] before the body inspects
            // its own identity, making cancellation/restart races harmless.
            val job = scope.launch(start = CoroutineStart.LAZY) { runDownload(spec) }
            jobs[spec.id] = job
            job.start()
        }
    }

    fun cancel(id: String) {
        val call = synchronized(lock) {
            jobs.remove(id)?.cancel()
            val currentCall = calls.remove(id)
            live.remove(id)
            val current = _states.value[id]
            publish(
                DownloadProgress(
                    id,
                    current?.downloaded ?: 0L,
                    current?.total ?: 0L,
                    0L,
                    DownloadStatus.CANCELLED
                )
            )
            currentCall
        }
        call?.cancel()
    }

    fun delete(spec: ModelSpec) {
        cancel(spec.id)
        deleteModelFiles(spec.id)
        _states.update { it - spec.id }
    }

    fun dismissError(id: String) {
        _states.update { it - id }
    }

    private fun publish(p: DownloadProgress) {
        synchronized(lock) {
            _states.update { it + (p.modelId to p) }
            _aggregateSpeedBps.value = aggregateOf(_states.value)
            syncServiceLocked()
        }
    }

    private fun aggregateOf(map: Map<String, DownloadProgress>): Long =
        map.values
            .filter { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.VERIFYING }
            .sumOf { it.speedBps }

    /**
     * Starts the 500 ms publisher that keeps ETA/speed and the stall flag fresh.
     * It lives for the lifetime of this downloader and does nothing while idle, so a
     * transfer that starts right as another one ends can never miss its updates.
     */
    private fun ensureTicker() {
        synchronized(lock) {
            if (tickerRunning) return
            tickerRunning = true
            scope.launch {
                while (currentCoroutineContext().isActive) {
                    delay(PUBLISH_INTERVAL_MS)
                    tick()
                }
            }
        }
    }

    /**
     * Re-publishes every in-flight transfer with a freshly computed stall flag and
     * pushes the same snapshot to the foreground service.
     */
    private fun tick() {
        synchronized(lock) {
            if (live.isEmpty()) return
            val now = System.currentTimeMillis()
            val snapshot = HashMap<String, DownloadProgress>(live.size)
            for (entry in live.values) {
                val stalled = entry.status == DownloadStatus.RUNNING &&
                    now - entry.lastByteAtMs > STALL_TIMEOUT_MS
                if (stalled != entry.stalled) {
                    entry.stalled = stalled
                    if (stalled) {
                        AppLog.log(
                            "[Net] stall ${entry.modelId}: no bytes for ${STALL_TIMEOUT_MS / 1000} s"
                        )
                    } else {
                        AppLog.log("[Net] resumed ${entry.modelId} · ${formatSpeed(entry.speedBps)}")
                    }
                }
                snapshot[entry.modelId] = DownloadProgress(
                    modelId = entry.modelId,
                    downloaded = entry.downloaded,
                    total = entry.total,
                    speedBps = if (entry.status == DownloadStatus.RUNNING) entry.speedBps else 0L,
                    status = entry.status,
                    error = entry.error,
                    stalled = stalled
                )
            }
            _states.update { it + snapshot }
            _aggregateSpeedBps.value = aggregateOf(_states.value)
            syncServiceLocked()
        }
    }

    /**
     * Foreground service lifecycle: start when the first transfer goes active, stop
     * when the last one leaves RUNNING/VERIFYING. Also feeds the notification
     * snapshot (throttled by the service's own 500 ms ticker).
     */
    private fun syncServiceLocked() {
        val active = _states.value.values.filter { it.isActive }
        if (active.isEmpty()) {
            if (serviceActive) {
                serviceActive = false
                serviceRetryAtMs = 0L
                DownloadService.stop(app)
            }
            return
        }

        val total = active.sumOf { it.total }
        val done = active.sumOf { it.downloaded }
        val speed = active.sumOf { it.speedBps }
        val percent = if (total > 0L) {
            ((done.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val primary = active.filter { it.status == DownloadStatus.RUNNING }.maxByOrNull { it.speedBps }
            ?: active.first()
        val name = ModelCatalog.find(primary.modelId)?.name ?: primary.modelId

        DownloadService.setNotice(
            DownloadNotice(
                title = name,
                percent = percent,
                downloaded = done,
                total = total,
                speedBps = speed,
                etaSeconds = if (speed > 0L && total > done) (total - done) / speed else 0L,
                verifying = active.all { it.status == DownloadStatus.VERIFYING },
                stalled = active.any { it.stalled },
                activeCount = active.size
            )
        )

        if (!serviceActive || !DownloadService.isRunning) {
            // A start can legitimately be refused (background start limits). Do not
            // retry on every publish — once every 30 s is enough.
            val now = System.currentTimeMillis()
            if (serviceActive && now < serviceRetryAtMs) return
            serviceActive = true
            serviceRetryAtMs = now + SERVICE_RETRY_MS
            DownloadService.start(app)
        }
    }

    private suspend fun runDownload(spec: ModelSpec) {
        val selfJob = currentCoroutineContext()[Job] ?: return
        // New downloads always land in the Linux-visible folder (or its fallback).
        val finalFile = File(modelsDir, "${spec.id}.gguf")
        val quantFile = File(modelsDir, "${spec.id}.gguf.quant")
        val part = File(modelsDir, "${spec.id}-${spec.quant}.part")
        // Known only for the verified catalogue file; derived quants learn it from HTTP.
        val expectedSize = if (spec.sizeExact) spec.sizeBytes else 0L
        var existing = 0L
        val liveEntry = LiveDownload(spec.id)
        var startedAt = 0L
        var sessionStartOffset = 0L
        synchronized(lock) {
            if (!selfJob.isActive || jobs[spec.id] !== selfJob) return
            if (finalFile.exists() && isInstalled(spec)) {
                publish(DownloadProgress(spec.id, finalFile.length(), finalFile.length(), 0L, DownloadStatus.COMPLETED))
                return
            }
            if (finalFile.exists()) {
                finalFile.delete()
                quantFile.delete()
            }

            existing = if (part.exists()) part.length() else 0L
            if (expectedSize > 0L && existing > expectedSize) {
                part.delete()
                existing = 0L
            }

            val freeNeeded = if (expectedSize > 0L) expectedSize - existing + 128L * 1024 * 1024
            else 512L * 1024 * 1024
            if (modelsDir.usableSpace < freeNeeded) {
                publish(
                    DownloadProgress(
                        spec.id, existing, expectedSize, 0L, DownloadStatus.FAILED,
                        "Недостаточно места: нужно ${formatBytes(if (expectedSize > 0) expectedSize - existing else freeNeeded)} свободно"
                    )
                )
                return
            }

            startedAt = System.currentTimeMillis()
            sessionStartOffset = existing

            liveEntry.total = expectedSize
            liveEntry.downloaded = existing
            liveEntry.status = DownloadStatus.RUNNING
            liveEntry.lastByteAtMs = startedAt
            live[spec.id] = liveEntry
            publish(DownloadProgress(spec.id, existing, expectedSize, 0L, DownloadStatus.RUNNING))
        }
        ensureTicker()

        AppLog.log(
            "[Net] start ${spec.id} · ${spec.quant} · ${hostOf(spec.downloadUrl)} · " +
                if (expectedSize > 0) formatBytes(expectedSize) else "размер узнаю у сервера"
        )

        fun finish(p: DownloadProgress) {
            synchronized(lock) {
                // A cancelled/restarted job must never overwrite the state of
                // its replacement or publish FAILED after cancel().
                if (jobs[spec.id] === selfJob && live[spec.id] === liveEntry) {
                    live.remove(spec.id)
                    publish(p)
                }
            }
        }

        var activeCall: Call? = null
        try {
            val request = Request.Builder()
                .url(spec.downloadUrl)
                .header("User-Agent", "Lumen/2.2 (Android; local-llm)")
                .header("Accept", "application/octet-stream")
                .apply { if (existing > 0L) header("Range", "bytes=$existing-") }
                .build()

            val call = client.newCall(request)
            activeCall = call
            val accepted = synchronized(lock) {
                if (!selfJob.isActive || jobs[spec.id] !== selfJob || live[spec.id] !== liveEntry) {
                    false
                } else {
                    calls[spec.id] = call
                    true
                }
            }
            if (!accepted) {
                call.cancel()
                throw CancellationException("Download canceled")
            }

            call.execute().use { response ->
                if (response.code == 416) {
                    part.delete()
                    finish(
                        DownloadProgress(
                            spec.id, 0, expectedSize, 0, DownloadStatus.FAILED,
                            "Файл на сервере изменился — скачайте заново"
                        )
                    )
                    return@use
                }
                if (!response.isSuccessful) {
                    AppLog.log("[Net] fail ${spec.id}: HTTP ${response.code}")
                    finish(
                        DownloadProgress(
                            spec.id, existing, expectedSize, 0, DownloadStatus.FAILED,
                            if (response.code == 404)
                                "Этого варианта ${spec.quant} нет на сервере — выберите другой квант"
                            else "Сервер ответил ${response.code}. Проверьте интернет"
                        )
                    )
                    return@use
                }

                val body = response.body ?: run {
                    finish(
                        DownloadProgress(
                            spec.id, existing, expectedSize, 0, DownloadStatus.FAILED,
                            "Пустой ответ сервера"
                        )
                    )
                    return@use
                }

                val resuming = response.code == 206 && existing > 0L
                val startAt = if (resuming) existing else 0L
                if (!resuming && existing > 0L) {
                    part.delete()
                }
                sessionStartOffset = startAt
                val total = if (expectedSize > 0L) expectedSize
                else body.contentLength().takeIf { it > 0 }?.plus(startAt) ?: 0L

                liveEntry.total = total
                liveEntry.downloaded = startAt
                liveEntry.lastByteAtMs = System.currentTimeMillis()

                var downloaded = startAt
                var windowStart = System.currentTimeMillis()
                var windowBytes = 0L
                var speed = 0L

                body.byteStream().use { input ->
                    FileOutputStream(part, resuming).use { out ->
                        val buffer = ByteArray(256 * 1024)
                        while (selfJob.isActive) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            windowBytes += read
                            val now = System.currentTimeMillis()
                            if (now - windowStart >= SPEED_WINDOW_MS) {
                                val instant = windowBytes * 1000L / (now - windowStart).coerceAtLeast(1L)
                                speed = if (speed == 0L) instant else (speed * 2 + instant) / 3
                                windowStart = now
                                windowBytes = 0L
                            }
                            liveEntry.downloaded = downloaded
                            liveEntry.speedBps = speed
                            liveEntry.lastByteAtMs = now
                        }
                        out.fd.sync()
                    }
                }
                liveEntry.downloaded = downloaded
                liveEntry.speedBps = speed
            }
            calls.remove(spec.id, call)

            if (!selfJob.isActive) {
                finish(DownloadProgress(spec.id, 0, expectedSize, 0, DownloadStatus.CANCELLED))
                return
            }

            val size = part.length()
            val total = if (expectedSize > 0L) expectedSize else liveEntry.total
            if (expectedSize > 0L && size != expectedSize) {
                AppLog.log("[Net] fail ${spec.id}: interrupted at ${formatBytes(size)}")
                finish(
                    DownloadProgress(
                        spec.id, size, expectedSize, 0, DownloadStatus.FAILED,
                        "Загрузка прервана (${formatBytes(size)} из ${formatBytes(expectedSize)})"
                    )
                )
                return
            }
            if (size <= 0L) {
                part.delete()
                finish(
                    DownloadProgress(
                        spec.id, 0, total, 0, DownloadStatus.FAILED,
                        "Сервер вернул пустой файл — попробуйте другой квант"
                    )
                )
                return
            }

            if (spec.sha256.isNotBlank()) {
                val verifying = synchronized(lock) {
                    if (!selfJob.isActive || jobs[spec.id] !== selfJob || live[spec.id] !== liveEntry) {
                        false
                    } else {
                        liveEntry.status = DownloadStatus.VERIFYING
                        liveEntry.speedBps = 0L
                        publish(
                            DownloadProgress(spec.id, size, total, 0, DownloadStatus.VERIFYING)
                        )
                        true
                    }
                }
                if (!verifying) {
                    throw CancellationException("Download canceled")
                }
                val digest = sha256(part)
                if (!selfJob.isActive || jobs[spec.id] !== selfJob) {
                    throw CancellationException("Download canceled")
                }
                if (!digest.equals(spec.sha256, ignoreCase = true)) {
                    part.delete()
                    AppLog.log("[Net] fail ${spec.id}: SHA-256 mismatch")
                    finish(
                        DownloadProgress(
                            spec.id, 0, total, 0, DownloadStatus.FAILED,
                            "SHA-256 не совпал. Файл повреждён, попробуйте снова"
                        )
                    )
                    return
                }
            }

            val completed = synchronized(lock) {
                if (!selfJob.isActive || jobs[spec.id] !== selfJob || live[spec.id] !== liveEntry) {
                    false
                } else {
                    if (finalFile.exists()) finalFile.delete()
                    if (!part.renameTo(finalFile)) {
                        part.copyTo(finalFile, overwrite = true)
                        part.delete()
                    }
                    // Remember which quant this file actually is; all future loads read this.
                    quantFile.writeText("${spec.quant}\n${finalFile.length()}\n")
                    val elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                    val transferred = (size - sessionStartOffset).coerceAtLeast(0L)
                    val averageBps = transferred * 1000L / elapsedMs
                    AppLog.log(
                        "[Net] done ${spec.id} · ${spec.quant} · avg ${formatSpeed(averageBps)} · " +
                            "${formatBytes(size)} за ${formatDuration(elapsedMs)}"
                    )
                    finish(DownloadProgress(spec.id, size, size, 0L, DownloadStatus.COMPLETED))
                    true
                }
            }
            if (!completed) {
                throw CancellationException("Download canceled")
            }
        } catch (ce: CancellationException) {
            AppLog.log("[Net] cancel ${spec.id}")
            finish(DownloadProgress(spec.id, 0, expectedSize, 0, DownloadStatus.CANCELLED))
            throw ce
        } catch (io: IOException) {
            if (!selfJob.isActive) {
                // cancel() unblocks OkHttp's blocking read with IOException("Canceled").
                // It must stay CANCELLED and must not clobber a restarted download.
                AppLog.log("[Net] cancel ${spec.id}")
                finish(DownloadProgress(spec.id, 0, expectedSize, 0, DownloadStatus.CANCELLED))
                return
            }
            val partLen = if (part.exists()) part.length() else 0L
            AppLog.log("[Net] fail ${spec.id}: ${io.javaClass.simpleName} ${io.message ?: ""}".trim())
            finish(
                DownloadProgress(
                    spec.id, partLen, expectedSize, 0, DownloadStatus.FAILED,
                    "Обрыв сети: ${io.message ?: "проверьте подключение"}. Можно продолжить"
                )
            )
        } catch (t: Throwable) {
            if (!selfJob.isActive) {
                AppLog.log("[Net] cancel ${spec.id}")
                finish(DownloadProgress(spec.id, 0, expectedSize, 0, DownloadStatus.CANCELLED))
                return
            }
            AppLog.log("[Net] fail ${spec.id}: ${t.javaClass.simpleName} ${t.message ?: ""}".trim())
            finish(
                DownloadProgress(
                    spec.id, 0, expectedSize, 0, DownloadStatus.FAILED,
                    t.message ?: "Неизвестная ошибка загрузки"
                )
            )
        } finally {
            // Belt and braces: whatever ended the coroutine, stop watching the model
            // so the ticker cannot keep republishing a dead transfer.
            activeCall?.let { calls.remove(spec.id, it) }
            synchronized(lock) { live.remove(spec.id, liveEntry) }
            jobs.remove(spec.id, selfJob)
        }
    }

    private fun hostOf(url: String): String =
        runCatching { java.net.URI(url).host }.getOrNull()
            ?: url.substringAfter("://").substringBefore('/')

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        /** Publishing cadence for UI + notification: twice a second, never faster. */
        const val PUBLISH_INTERVAL_MS = 500L
        const val SPEED_WINDOW_MS = 400L
        const val STALL_TIMEOUT_MS = 5_000L
        const val SERVICE_RETRY_MS = 30_000L
    }
}

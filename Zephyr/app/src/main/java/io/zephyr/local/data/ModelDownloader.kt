package io.zephyr.local.data

import android.content.Context
import io.zephyr.local.log.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.currentCoroutineContext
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

enum class DownloadStatus { IDLE, RUNNING, VERIFYING, COMPLETED, FAILED, CANCELLED }

data class DownloadProgress(
    val modelId: String,
    val downloaded: Long = 0L,
    val total: Long = 0L,
    val speedBps: Long = 0L,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val error: String? = null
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

class ModelDownloader(context: Context) {

    private val app = context.applicationContext
    val modelsDir: File = File(app.filesDir, "models").apply { mkdirs() }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()
    private val calls = mutableMapOf<String, Call>()

    private val _states = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val states: StateFlow<Map<String, DownloadProgress>> = _states.asStateFlow()

    fun fileFor(id: String): File = File(modelsDir, "$id.gguf")

    fun isInstalled(spec: ModelSpec): Boolean {
        val f = fileFor(spec.id)
        return f.exists() && f.length() == spec.sizeBytes
    }

    fun installedIds(): Set<String> = ModelCatalog.all.filter { isInstalled(it) }.map { it.id }.toSet()

    fun progressFor(id: String): DownloadProgress? = _states.value[id]

    fun start(spec: ModelSpec) {
        if (isInstalled(spec)) {
            publish(DownloadProgress(spec.id, spec.sizeBytes, spec.sizeBytes, 0L, DownloadStatus.COMPLETED))
            return
        }
        if (jobs[spec.id]?.isActive == true) return
        // Прогресс-уведомление в фоне: foreground service типа dataSync.
        io.zephyr.local.service.DownloadService.ensureStarted(app)
        AppLog.log("Download", "старт загрузки ${spec.id} (${formatBytes(spec.sizeBytes)})")
        jobs[spec.id] = scope.launch { runDownload(spec) }
    }

    fun cancel(id: String) {
        calls.remove(id)?.cancel()
        jobs.remove(id)?.cancel()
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
    }

    fun delete(spec: ModelSpec) {
        cancel(spec.id)
        fileFor(spec.id).delete()
        File(modelsDir, "${spec.id}.gguf.part").delete()
        _states.update { it - spec.id }
    }

    fun dismissError(id: String) {
        _states.update { it - id }
    }

    private fun publish(p: DownloadProgress) {
        _states.update { it + (p.modelId to p) }
    }

    private suspend fun runDownload(spec: ModelSpec) {
        val finalFile = fileFor(spec.id)
        val part = File(modelsDir, "${spec.id}.gguf.part")

        if (finalFile.exists() && finalFile.length() == spec.sizeBytes) {
            publish(DownloadProgress(spec.id, spec.sizeBytes, spec.sizeBytes, 0L, DownloadStatus.COMPLETED))
            return
        }
        if (finalFile.exists()) finalFile.delete()

        var existing = if (part.exists()) part.length() else 0L
        if (existing > spec.sizeBytes) {
            part.delete()
            existing = 0L
        }

        if (modelsDir.usableSpace < (spec.sizeBytes - existing) + 128L * 1024 * 1024) {
            publish(
                DownloadProgress(
                    spec.id, existing, spec.sizeBytes, 0L, DownloadStatus.FAILED,
                    "Недостаточно места: нужно ${formatBytes(spec.sizeBytes - existing)} свободно"
                )
            )
            return
        }

        publish(DownloadProgress(spec.id, existing, spec.sizeBytes, 0L, DownloadStatus.RUNNING))

        try {
            val request = Request.Builder()
                .url(spec.downloadUrl)
                .header("User-Agent", "Zephyr/1.0 (Android; local-llm)")
                .header("Accept", "application/octet-stream")
                .apply { if (existing > 0L) header("Range", "bytes=$existing-") }
                .build()

            val call = client.newCall(request)
            calls[spec.id] = call

            call.execute().use { response ->
                if (response.code == 416) {
                    part.delete()
                    publish(
                        DownloadProgress(
                            spec.id, 0, spec.sizeBytes, 0, DownloadStatus.FAILED,
                            "Файл на сервере изменился — скачайте заново"
                        )
                    )
                    return@use
                }
                if (!response.isSuccessful) {
                    publish(
                        DownloadProgress(
                            spec.id, existing, spec.sizeBytes, 0, DownloadStatus.FAILED,
                            "Сервер ответил ${response.code}. Проверьте интернет"
                        )
                    )
                    return@use
                }

                val body = response.body ?: run {
                    publish(
                        DownloadProgress(
                            spec.id, existing, spec.sizeBytes, 0, DownloadStatus.FAILED,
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
                val total = if (spec.sizeBytes > 0) spec.sizeBytes
                else body.contentLength().takeIf { it > 0 }?.plus(startAt) ?: 0L

                var downloaded = startAt
                var windowStart = System.currentTimeMillis()
                var windowBytes = 0L
                var speed = 0L
                var lastPublish = 0L

                body.byteStream().use { input ->
                    FileOutputStream(part, resuming).use { out ->
                        val buffer = ByteArray(256 * 1024)
                        while (currentCoroutineContext().isActive) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            windowBytes += read
                            val now = System.currentTimeMillis()
                            if (now - windowStart >= 400L) {
                                val instant = windowBytes * 1000L / (now - windowStart).coerceAtLeast(1L)
                                speed = if (speed == 0L) instant else (speed * 2 + instant) / 3
                                windowStart = now
                                windowBytes = 0L
                            }
                            if (now - lastPublish >= 200L) {
                                lastPublish = now
                                publish(
                                    DownloadProgress(
                                        spec.id, downloaded, total, speed, DownloadStatus.RUNNING
                                    )
                                )
                            }
                        }
                        out.fd.sync()
                    }
                }
                publish(DownloadProgress(spec.id, downloaded, total, speed, DownloadStatus.RUNNING))
            }
            calls.remove(spec.id)

            if (!currentCoroutineContext().isActive) return

            val size = part.length()
            if (spec.sizeBytes > 0 && size != spec.sizeBytes) {
                publish(
                    DownloadProgress(
                        spec.id, size, spec.sizeBytes, 0, DownloadStatus.FAILED,
                        "Загрузка прервана (${formatBytes(size)} из ${formatBytes(spec.sizeBytes)})"
                    )
                )
                return
            }

            if (spec.sha256.isNotBlank()) {
                publish(DownloadProgress(spec.id, size, spec.sizeBytes, 0, DownloadStatus.VERIFYING))
                val digest = sha256(part)
                if (!digest.equals(spec.sha256, ignoreCase = true)) {
                    part.delete()
                    publish(
                        DownloadProgress(
                            spec.id, 0, spec.sizeBytes, 0, DownloadStatus.FAILED,
                            "SHA-256 не совпал. Файл повреждён, попробуйте снова"
                        )
                    )
                    return
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!part.renameTo(finalFile)) {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            }
            publish(DownloadProgress(spec.id, spec.sizeBytes, spec.sizeBytes, 0L, DownloadStatus.COMPLETED))
        } catch (ce: CancellationException) {
            publish(DownloadProgress(spec.id, 0, spec.sizeBytes, 0, DownloadStatus.CANCELLED))
            throw ce
        } catch (io: IOException) {
            val partLen = if (part.exists()) part.length() else 0L
            publish(
                DownloadProgress(
                    spec.id, partLen, spec.sizeBytes, 0, DownloadStatus.FAILED,
                    "Обрыв сети: ${io.message ?: "проверьте подключение"}. Можно продолжить"
                )
            )
        } catch (t: Throwable) {
            publish(
                DownloadProgress(
                    spec.id, 0, spec.sizeBytes, 0, DownloadStatus.FAILED,
                    t.message ?: "Неизвестная ошибка загрузки"
                )
            )
        } finally {
            calls.remove(spec.id)
        }
    }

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
}

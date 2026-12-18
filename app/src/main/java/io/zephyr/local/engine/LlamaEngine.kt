package io.zephyr.local.engine

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.zephyr.local.data.AppLog
import io.zephyr.local.data.HardwareProfiler
import io.zephyr.local.data.NativeGuard
import io.zephyr.local.data.NativeLog
import io.zephyr.local.data.PerformanceModel
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class GenStats(
    val promptTokens: Int,
    val generatedTokens: Int,
    val elapsedMs: Long,
    val firstTokenMs: Long,
    /** Time spent processing the prompt part of this call. */
    val promptMs: Long = 0,
    /** Prompt tokens that were already in the KV cache and did not need reprocessing. */
    val reusedTokens: Int = 0,
    /** Prompt tokens actually decoded in this call. */
    val promptDecodedTokens: Int = 0,
    /** Time spent on the generation loop only (excludes prompt processing). */
    val genMs: Long = 0
) {
    /** Output speed: tokens per second of the generation phase. */
    val tokPerSec: Float
        get() = when {
            genMs > 0 -> generatedTokens * 1000f / genMs
            elapsedMs > 0 -> generatedTokens * 1000f / elapsedMs
            else -> 0f
        }

    /** Prompt ingestion speed, useful to spot a slow prefilling phase. */
    val promptTokPerSec: Float
        get() = if (promptMs > 0) promptDecodedTokens * 1000f / promptMs else 0f
}

/**
 * Kotlin wrapper around the native llama.cpp bridge (libzephyrllm.so).
 * One instance = one loaded model. All heavy calls must run off the main thread.
 *
 * Every generation is logged here (not in the ViewModel) so the advisor, chat and
 * memory-compaction calls all produce the same `[Gen]` lines. Long native calls are
 * surrounded by [NativeGuard] markers, so a native abort is visible on the next run.
 */
class LlamaEngine {

    private val busy = AtomicBoolean(false)
    private val nativeLock = Any()

    /** Set by AppContainer; used only for the generation wake lock and ADPF. */
    @Volatile
    var appContext: Context? = null

    fun attachContext(context: Context) {
        appContext = context.applicationContext
        AdpfHint.currentAppContext = appContext
    }

    val isBusy: Boolean get() = busy.get()

    @Volatile
    var handle: Long = 0L
        private set

    var contextSize: Int = 0
        private set

    /** Load parameters as actually passed to llama.cpp (logged next to every prompt). */
    @Volatile
    var batchSize: Int = 512
        private set

    @Volatile
    var threadCount: Int = 4
        private set

    @Volatile
    var flashAttention: Boolean = true
        private set

    var modelDescription: String = ""
        private set

    /**
     * Human-readable reason the last [load] failed. Native load failures are only
     * visible in logcat (the prebuilt bridge has no error channel), so this is
     * filled with everything Kotlin can verify itself: missing/empty file, wrong
     * magic, clamped parameters and the fact that nativeLoadModel returned 0.
     */
    @Volatile
    var lastError: String? = null
        private set

    /** Performance-cluster clock snapshot taken around the last native call. */
    @Volatile
    var lastBigFreqStartMhz: Int = 0
        private set

    @Volatile
    var lastBigFreqEndMhz: Int = 0
        private set

    val isLoaded: Boolean get() = handle != 0L

    fun load(
        file: File,
        contextSize: Int,
        threads: Int,
        batch: Int,
        flashAttn: Boolean = true
    ): Boolean {
        lastError = null
        if (!nativeAvailable) {
            Log.e(TAG, "native library is not available on this ABI")
            lastError = "нативная библиотека libzephyrllm недоступна для этого ABI"
            AppLog.log("[Load] ошибка: $lastError")
            return false
        }
        if (!file.isFile || file.length() <= 0L) {
            lastError = "файл модели не найден или пуст: ${file.absolutePath}"
            AppLog.log("[Load] ошибка: $lastError")
            return false
        }
        // A truncated .part renamed by a killed download, or an HTML error page
        // saved under a .gguf name, fails deep inside llama.cpp with only a logcat
        // line. Checking the 4-byte GGUF magic here produces a precise app log.
        val magic = ByteArray(4)
        val magicRead = runCatching { file.inputStream().use { it.read(magic) } }.getOrDefault(0)
        if (magicRead < 4 || magic.decodeToString() != "GGUF") {
            lastError = "файл модели повреждён (нет заголовка GGUF): ${file.name}, ${file.length()} Б"
            AppLog.log("[Load] ошибка: $lastError")
            return false
        }

        // Defensive clamps: llama.cpp asserts on n_batch < 1 and silently fails on
        // a context smaller than 2048. Never let a bad preference value reach JNI.
        val ctx = contextSize.coerceIn(2048, PerformanceModel.MAX_CHAT_CONTEXT)
        val nThreads = threads.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        val nBatch = batch.coerceIn(1, ctx)

        unload()
        if (handle != 0L) {
            lastError = "предыдущая модель всё ещё занята генерацией — выгрузка не завершилась"
            AppLog.log("[Load] ошибка: $lastError")
            return false
        }
        val started = System.currentTimeMillis()
        NativeGuard.enter("load")
        val h = try {
            nativeLoadModel(file.absolutePath, ctx, nThreads, nBatch, flashAttn)
        } catch (t: Throwable) {
            AppLog.error("[Load] nativeLoadModel упал", t)
            lastError = "исключение в nativeLoadModel: ${t.message ?: t.javaClass.simpleName}"
            0L
        } finally {
            NativeGuard.exit()
        }
        handle = h
        if (h == 0L) {
            if (lastError == null) {
                // The native loader logs the real reason to logcat (ZephyrLLM):
                // "failed to load model" for a bad file, "context alloc failed" for
                // an out-of-memory KV cache.
                lastError = "nativeLoadModel вернул 0 (файл или память; подробности в logcat LumenLLM)"
            }
            // Copy the native line into the in-app journal; logcat alone is not
            // reachable on a user's phone without adb.
            NativeLog.lastLoadFailure()?.let { native ->
                lastError = "$lastError · native: $native"
                AppLog.log("[Load] native: $native")
            }
            AppLog.log(
                "[Load] ошибка nativeLoadModel: модель не создана " +
                    "(path=${file.absolutePath}, n_ctx=$ctx, n_batch=$nBatch, threads=$nThreads) · $lastError"
            )
            return false
        }
        this.contextSize = runCatching { nativeContextSize(h) }.getOrDefault(ctx)
        if (this.contextSize <= 0) {
            lastError = "nativeLoadModel создал контекст с n_ctx=0"
            AppLog.log("[Load] ошибка: $lastError")
            unload()
            return false
        }
        this.modelDescription = runCatching { nativeModelDesc(h) ?: "" }.getOrDefault("")
        this.batchSize = nBatch
        this.threadCount = nThreads
        this.flashAttention = flashAttn
        Log.i(TAG, "model load took ${System.currentTimeMillis() - started} ms")
        return true
    }

    fun unload() {
        // Never free the native context while a generation call still owns it.
        if (busy.get()) {
            stop()
            val deadline = System.currentTimeMillis() + 5_000L
            while (busy.get() && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L)
            }
            if (busy.get()) {
                AppLog.log("[Load] unload отложен: движок ещё генерирует")
                return
            }
        }
        val h = handle
        handle = 0L
        contextSize = 0
        if (h != 0L) {
            synchronized(nativeLock) {
                NativeGuard.enter("free")
                try {
                    nativeFreeModel(h)
                } catch (t: Throwable) {
                    AppLog.error("[Load] nativeFreeModel упал", t)
                } finally {
                    NativeGuard.exit()
                }
            }
        }
    }

    fun generate(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topK: Int = 40,
        topP: Float = 0.95f,
        repeatPenalty: Float = 1.1f,
        onToken: (String) -> Unit
    ): GenStats? {
        val h = handle
        if (h == 0L) {
            AppLog.log("[Gen] ошибка: модель не загружена, генерация не запущена")
            return null
        }
        if (!busy.compareAndSet(false, true)) {
            AppLog.log("[Gen] ошибка: движок занят другой генерацией")
            return null
        }
        userStopped = false
        try {
            val promptTokens = countTokens(prompt)
            AppLog.log(
                "[Gen] промпт: $promptTokens токенов, n_batch=$batchSize, " +
                    "n_ctx=$contextSize, threads=$threadCount" +
                    (if (flashAttention) " flash_attn=1" else " flash_attn=0")
            )

            val callback = object : TokenCallback {
                override fun onToken(token: String) {
                    onToken(token)
                }
            }
            val started = SystemClock.elapsedRealtime()
            lastBigFreqStartMhz = runCatching { HardwareProfiler.bigCoreFreqMhz() }.getOrDefault(0)
            val wakeLock = acquireGenerationWakeLock()
            val hint = AdpfHint.start()
            NativeGuard.enter("generate")
            val stats = try {
                synchronized(nativeLock) {
                    nativeGenerate(h, prompt, maxTokens, temperature, topK, topP, repeatPenalty, callback)
                }
            } catch (t: Throwable) {
                AppLog.error("[Gen] ошибка нативного вызова nativeGenerate", t)
                null
            } finally {
                NativeGuard.exit()
                lastBigFreqEndMhz = runCatching { HardwareProfiler.bigCoreFreqMhz() }.getOrDefault(0)
                val took = SystemClock.elapsedRealtime() - started
                runCatching { hint?.report(took * 1_000_000L); hint?.close() }
                runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
            }
            if (stats == null) {
                AppLog.error(
                    "[Gen] ошибка: nativeGenerate вернул null " +
                        "(prompt=$promptTokens ток, max_new=$maxTokens, n_batch=$batchSize, n_ctx=$contextSize); " +
                        "подробности в logcat с тегом ZephyrLLM"
                )
                return null
            }
            if (stats.size < 8) {
                AppLog.log("[Gen] ошибка: nativeGenerate вернул ${stats.size} значений вместо 8")
                return null
            }
            fun at(index: Int): Long = if (index < stats.size) stats[index] else 0L
            val result = GenStats(
                promptTokens = at(0).toInt(),
                generatedTokens = at(1).toInt(),
                elapsedMs = at(2),
                firstTokenMs = at(3),
                promptMs = at(4),
                reusedTokens = at(5).toInt(),
                promptDecodedTokens = at(6).toInt(),
                genMs = at(7)
            )

            val promptRate = if (result.promptMs > 0) {
                result.promptDecodedTokens * 1000f / result.promptMs
            } else 0f
            AppLog.log(
                "[Gen] prompt processing: ${result.promptDecodedTokens} токенов за ${result.promptMs} мс " +
                    "(${speed(promptRate)} ток/с) · всего ${result.promptTokens}, из кэша ${result.reusedTokens}"
            )
            AppLog.log(
                "[Gen] генерация: ${result.generatedTokens} токенов за ${result.genMs} мс " +
                    "(${speed(result.tokPerSec)} ток/с), TTFT ${result.firstTokenMs} мс"
            )
            if (userStopped) {
                AppLog.log("[Gen] остановлено пользователем после ${result.generatedTokens} токенов")
            } else {
                AppLog.log(
                    "[Gen] итог: всего ${result.generatedTokens} токенов, " +
                        "${speed(result.tokPerSec)} ток/с, время ${result.elapsedMs} мс " +
                        "(из них native-ожидание ${SystemClock.elapsedRealtime() - started} мс)"
                )
            }
            return result
        } finally {
            busy.set(false)
        }
    }

    fun stop() {
        userStopped = true
        val h = handle
        if (h != 0L) runCatching { nativeStop(h) }
    }

    /** Re-tunes thread counts on the loaded context (first-launch benchmark). */
    fun setThreads(threads: Int, batchThreads: Int = threads) {
        val h = handle
        if (h == 0L) return
        runCatching { nativeSetThreads(h, threads, batchThreads) }
        threadCount = threads
    }

    /** Grammar-constrained greedy generation (only the tiny JSON search query uses it). */
    fun generateGrammar(prompt: String, grammar: String, maxChars: Int = 512, maxTokens: Int = 96): String? {
        val h = handle
        if (h == 0L || busy.compareAndSet(false, true).not()) return null
        return try {
            synchronized(nativeLock) {
                nativeGenerateGrammar(h, prompt, grammar, maxChars, maxTokens)
            }
        } catch (t: Throwable) {
            AppLog.error("[Gen] ошибка nativeGenerateGrammar", t)
            null
        } finally {
            busy.set(false)
        }
    }

    private fun acquireGenerationWakeLock(): PowerManager.WakeLock? {
        val ctx = appContext ?: return null
        return runCatching {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Lumen:generation")
            lock.setReferenceCounted(false)
            lock.acquire(10 * 60 * 1000L)
            lock
        }.getOrNull()
    }

    /** API 31+ ADPF hint session for the thread driving inference. */
    private class AdpfHint(private val session: Any?, private val update: (Long) -> Unit, private val close: () -> Unit) {
        fun report(actualNanos: Long) = runCatching { update(actualNanos) }.let { }
        fun close() = runCatching { close.invoke() }.let { }

        companion object {
            fun start(): AdpfHint? {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
                return runCatching {
                    val ctx = currentAppContext ?: return null
                    val mgr = ctx.getSystemService(android.os.PerformanceHintManager::class.java) ?: return null
                    val tid = Process.myTid()
                    val s = mgr.createHintSession(intArrayOf(tid), 33_000_000L) ?: return null
                    AdpfHint(
                        session = s,
                        update = { nanos -> s.reportActualWorkDuration(nanos) },
                        close = { s.close() }
                    )
                }.getOrNull()
            }

            @Volatile
            var currentAppContext: Context? = null
        }
    }

    fun countTokens(text: String): Int {
        val h = handle
        if (h == 0L) return text.length / 4
        return runCatching { nativeCountTokens(h, text) }.getOrDefault(text.length / 4)
    }

    /** Native load parameters as one log-friendly line. */
    fun modelInfo(): String {
        val h = handle
        if (h == 0L) return ""
        return runCatching { nativeModelInfo(h) ?: "" }.getOrDefault("")
    }

    /**
     * One compact diagnostics block attached to the per-reply `[Gen]` line:
     * thread count, thermal status, battery saver and the performance-cluster
     * clock at the start and end of the call. A falling clock explains a sudden
     * tok/s drop without needing a second log source.
     */
    fun diagnostics(): String {
        val ctx = appContext
        val thermal = ctx?.let { HardwareProfiler.thermalStatus(it) } ?: 0
        val saver = ctx?.let { HardwareProfiler.powerSaver(it) } ?: false
        return "threads=$threadCount, thermal=${thermalName(thermal)}, " +
            "saver=${if (saver) "on" else "off"}, " +
            "bigFreq=$lastBigFreqStartMhz→${lastBigFreqEndMhz}МГц"
    }

    private fun thermalName(status: Int): String = when {
        status >= 6 -> "выключение($status)"
        status >= 4 -> "критический($status)"
        status >= 3 -> "серьёзный($status)"
        status >= 2 -> "умеренный($status)"
        status >= 1 -> "лёгкий($status)"
        else -> "нет(0)"
    }

    /** Forgets the cached prompt so the next call re-reads the whole history. */
    fun resetPromptCache() {
        val h = handle
        if (h != 0L) synchronized(nativeLock) { runCatching { nativeResetPromptCache(h) } }
    }

    fun applyChatTemplate(messages: List<Pair<String, String>>, addAssistant: Boolean = true): String? {
        val h = handle
        if (h == 0L || messages.isEmpty()) return null
        val roles = Array(messages.size) { messages[it].first }
        val contents = Array(messages.size) { messages[it].second }
        return runCatching { nativeApplyChatTemplate(h, roles, contents, addAssistant) }.getOrNull()
    }

    interface TokenCallback {
        fun onToken(token: String)
    }

    private external fun nativeLoadModel(
        path: String,
        nCtx: Int,
        threads: Int,
        batch: Int,
        flashAttn: Boolean
    ): Long
    private external fun nativeFreeModel(handle: Long)
    private external fun nativeStop(handle: Long)
    private external fun nativeSetThreads(handle: Long, nThreads: Int, nThreadsBatch: Int)
    private external fun nativeGenerateGrammar(
        handle: Long,
        prompt: String,
        grammar: String,
        maxChars: Int,
        maxTokens: Int
    ): String?
    private external fun nativeContextSize(handle: Long): Int
    private external fun nativeModelDesc(handle: Long): String?
    private external fun nativeModelInfo(handle: Long): String?
    private external fun nativeResetPromptCache(handle: Long)
    private external fun nativeCountTokens(handle: Long, text: String): Int
    private external fun nativeApplyChatTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean
    ): String?

    private external fun nativeGenerate(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repeatPenalty: Float,
        callback: TokenCallback
    ): LongArray?

    companion object {
        private const val TAG = "ZephyrEngine"

        private fun speed(value: Float): String = String.format(Locale.US, "%.1f", value)

        /** True when libzephyrllm loaded; surfaced in About so the build can be verified. */
        @Volatile
        var nativeAvailable: Boolean = false
            private set

        init {
            nativeAvailable = loadBestVariant()
        }

        /**
         * Picks the fastest CPU variant this device supports, decided at runtime
         * from the kernel HWCAP bits (dotprod / i8mm / fp16), never from the
         * model name. Falls back to the armv8-a baseline library.
         */
        private fun loadBestVariant(): Boolean {
            val canI8mm = supportsI8mm() && supportsDotProd() && supportsFp16()
            if (canI8mm) {
                val ok = runCatching {
                    System.loadLibrary("zephyrllm_i8mm")
                    true
                }.getOrDefault(false)
                if (ok) {
                    Log.i(TAG, "native variant: i8mm+dotprod+fp16")
                    return true
                }
            }
            return runCatching {
                System.loadLibrary("zephyrllm")
                Log.i(TAG, "native variant: baseline armv8-a")
                true
            }.getOrElse {
                Log.e(TAG, "cannot load libzephyrllm: ${it.message}")
                false
            }
        }

        private fun auxv(): Map<Long, Long> = runCatching {
            val map = HashMap<Long, Long>()
            java.io.File("/proc/self/auxv").inputStream().use { input ->
                val buf = java.io.DataInputStream(input)
                while (true) {
                    val type = buf.readLong()
                    val value = buf.readLong()
                    if (type == 0L) break
                    map[type] = value
                }
            }
            map
        }.getOrDefault(emptyMap())

        private fun supportsDotProd(): Boolean = ((auxv()[16L] ?: 0L) and (1L shl 20)) != 0L
        private fun supportsFp16(): Boolean = ((auxv()[16L] ?: 0L) and (1L shl 10)) != 0L
        private fun supportsI8mm(): Boolean = ((auxv()[26L] ?: 0L) and (1L shl 13)) != 0L
    }

    @Volatile
    private var userStopped = false
}

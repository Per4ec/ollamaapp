package io.zephyr.local.data

import io.zephyr.local.engine.GenStats
import io.zephyr.local.engine.LlamaEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * First-launch micro-benchmark of the starter model.
 *
 * The starter 0.5B model cannot estimate its own speed, so the app measures it
 * once: a short warm-up, then two runs of [RUN_TOKENS] tokens over a fixed prompt.
 * llama.cpp returns prompt-eval and decode timings separately, and only the decode
 * figure is used for the bandwidth estimate:
 *
 *     BW ≈ decode_tps × starter_weights_bytes
 *
 * Every candidate forecast is then `BW / candidate_active_bytes × quant_correction`
 * (see [PerformanceModel.fit]). The whole thing is time-boxed twice:
 *  - [TOTAL_BUDGET_MS] for warm-up + measurements + thread tuning, so even a very
 *    slow device cannot hold the launch flow for long;
 *  - [TRIAL_BUDGET_MS] per thread trial, so one pathological configuration cannot
 *    consume the whole budget.
 *
 * It runs on [Dispatchers.IO] and never blocks the analysis cards or a download.
 */
object ModelBenchmark {

    private const val PROMPT = "Коротко опиши, что такое Луна. Ответь одним предложением."
    private const val WARMUP_TOKENS = 8
    private const val RUN_TOKENS = 48
    private const val TOTAL_BUDGET_MS = 15_000L
    private const val TRIAL_BUDGET_MS = 3_000L
    private const val MIN_TOKENS = 6

    private val running = AtomicBoolean(false)

    /**
     * Runs the benchmark unless a usable number is already stored. Returns the
     * measured decode speed, or null when another generation took the engine,
     * the model is not loaded, or the hard budget expired before enough tokens.
     */
    suspend fun run(
        engine: LlamaEngine,
        prefs: Prefs,
        starter: ModelSpec,
        hw: HardwareProfile
    ): Float? =
        withContext(Dispatchers.IO) {
            if (prefs.benchmarkDone && prefs.starterDecodeTps > 0f) {
                return@withContext prefs.starterDecodeTps
            }
            if (!engine.isLoaded) return@withContext null
            if (engine.isBusy) {
                AppLog.log("[Bench] движок занят — пропускаю без ожидания")
                return@withContext null
            }
            if (!running.compareAndSet(false, true)) return@withContext null
            val deadline = System.currentTimeMillis() + TOTAL_BUDGET_MS
            try {
                AppLog.log("[Bench] старт · ${starter.name} · ${starter.quant} · бюджет ${TOTAL_BUDGET_MS / 1000} с")

                // Warm-up is thrown away: it pays for mmap page faults and the
                // first-touch cost of the compute buffers. It is capped too.
                runOnce(engine, WARMUP_TOKENS, minOf(TRIAL_BUDGET_MS, remaining(deadline)))

                val runs = (1..2)
                    .mapNotNull {
                        if (remaining(deadline) < 800L) null
                        else runOnce(engine, RUN_TOKENS, minOf(TRIAL_BUDGET_MS, remaining(deadline)))
                    }
                    .filter { it.generatedTokens >= MIN_TOKENS }
                if (runs.isEmpty()) {
                    AppLog.log("[Bench] без результата: движок занят, мало токенов или истёк бюджет")
                    persistFallback(prefs, hw, starter)
                    return@withContext null
                }
                // The best run is the least disturbed by Android scheduling.
                val decode = runs.maxOf { it.tokPerSec }
                val prompt = runs.map { it.promptTokPerSec }.filter { it > 0f }.maxOrNull() ?: 0f
                if (!decode.isFinite() || decode <= 0f) {
                    persistFallback(prefs, hw, starter)
                    return@withContext null
                }

                // Thread tuning is prompt-ingestion only: cheap, and it does not
                // need another full decode. Each trial has a hard 3 s cap.
                val threads = tuneThreads(engine, hw, deadline)

                prefs.starterDecodeTps = decode
                prefs.starterPromptTps = prompt
                prefs.threads = threads
                prefs.benchmarkDone = true
                prefs.tuningDone = true
                AppLog.log(
                    "[Bench] готово: decode=${formatTokensPerSec(decode)} ток/с, " +
                        "prompt=${formatTokensPerSec(prompt)} ток/с, " +
                        "потоков=$threads, " +
                        "полоса≈${formatBandwidth(starter.sizeBytes * decode)}"
                )
                decode
            } finally {
                running.set(false)
            }
        }

    /**
     * Tries the recommended thread count and its neighbours on prompt ingestion
     * (the dominant cost of a real chat turn) and keeps the fastest. Saved so the
     * app does not need to repeat this on later launches. The fallback is the
     * big-core (recommended) count, never a single little core.
     */
    private suspend fun tuneThreads(engine: LlamaEngine, hw: HardwareProfile, deadline: Long): Int {
        val recommended = HardwareProfiler.recommendedThreads(hw)
        val mid = (recommended - 1).coerceAtLeast(2).coerceAtMost(hw.cores)
        val candidates = listOf(
            recommended,
            mid,
            (recommended + 1).coerceAtMost(hw.cores)
        ).distinct()
        var best = recommended
        var bestScore = -1f
        for (threads in candidates) {
            val left = remaining(deadline)
            if (left < 900L) break
            engine.setThreads(threads, threads)
            val stats = runOnce(engine, 1, minOf(TRIAL_BUDGET_MS, left)) ?: continue
            val score = stats.promptTokPerSec
            AppLog.log("[Bench] потоков=$threads · prompt ${formatTokensPerSec(score)} ток/с")
            if (score > bestScore) {
                bestScore = score
                best = threads
            }
        }
        engine.setThreads(best, best)
        return best
    }

    /** Persists a safe big/mid-core fallback when measurement is impossible. */
    private fun persistFallback(prefs: Prefs, hw: HardwareProfile, starter: ModelSpec) {
        if (prefs.threads <= 0) prefs.threads = HardwareProfiler.recommendedThreads(hw)
        // Do not mark benchmarkDone: the analysis may retry once after the device
        // is idle, while the UI already has a usable SoC profile.
        AppLog.log("[Bench] запасной профиль: потоков=${prefs.threads}, ${starter.name}")
    }

    private suspend fun runOnce(engine: LlamaEngine, maxTokens: Int, budgetMs: Long): GenStats? {
        if (budgetMs < 500L || engine.isBusy) return null
        return coroutineScope {
            val result = CompletableDeferred<GenStats?>()
            val job = launch(Dispatchers.IO) {
                result.complete(
                    runCatching {
                        engine.generate(
                            prompt = PROMPT,
                            maxTokens = maxTokens,
                            temperature = 0.2f,
                            topK = 20,
                            topP = 0.9f,
                            repeatPenalty = 1.05f,
                            onToken = {}
                        )
                    }.getOrNull()
                )
            }
            // Stop a run that exceeds the trial budget instead of blocking for
            // minutes on a very slow emulator. The native loop returns partial
            // stats, which are still a valid decode measurement once enough
            // tokens were produced.
            val deadline = System.currentTimeMillis() + budgetMs
            while (job.isActive && System.currentTimeMillis() < deadline) delay(50L)
            if (job.isActive) {
                engine.stop()
                job.join()
            }
            result.await()
        }
    }

    private fun remaining(deadline: Long): Long = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)

    private fun formatBandwidth(bytesPerSec: Float): String =
        when {
            bytesPerSec >= 1_073_741_824f -> String.format(
                java.util.Locale.US, "%.1f ГБ/с", bytesPerSec / 1_073_741_824f
            )
            else -> String.format(
                java.util.Locale.US, "%.0f МБ/с", bytesPerSec / 1_048_576f
            )
        }
}

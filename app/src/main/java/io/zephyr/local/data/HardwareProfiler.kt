package io.zephyr.local.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

data class HardwareProfile(
    val manufacturer: String,
    val model: String,
    val soc: String,
    val socManufacturer: String,
    val hardware: String,
    val board: String,
    val totalRamBytes: Long,
    val availRamBytes: Long,
    val cores: Int,
    val abi: String,
    val sdkInt: Int,
    val gpu: String,
    /** Physical performance ("big") cores, detected from cpufreq. 0 = unknown. */
    val perfCores: Int = 0
) {
    val ramGb: Int get() = (totalRamBytes / 1_073_741_824.0).roundToInt().coerceAtLeast(2)

    /** Threads worth using: running a small model on little cores only slows it down. */
    val bigCores: Int
        get() = if (perfCores > 0) perfCores.coerceIn(1, cores) else (cores / 2).coerceIn(1, cores)

    val socLabel: String
        get() = listOf(soc, hardware, board)
            .firstOrNull { it.isNotBlank() && !it.equals("unknown", true) }
            ?.replace('_', ' ')
            ?: "Неизвестный SoC"

    val isKnownSoc: Boolean
        get() {
            val s = "$soc $hardware $board".lowercase()
            return listOf(
                "snapdragon", "sm8", "sm7", "sm6", "mt6", "mt8", "dimensity", "天玑",
                "exynos", "tensor", "kirin", "helio", "unisoc", "ryzen"
            ).any { s.contains(it) }
        }

    val displayName: String get() = "$manufacturer $model".trim()

    val summary: String
        get() = "$socLabel · $ramGb ГБ ОЗУ · $cores ядер ($bigCores больших)"
}

object HardwareProfiler {

    fun read(context: Context): HardwareProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
        val socMaker = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else ""
        val gl = runCatching { am.deviceConfigurationInfo.glEsVersion }.getOrDefault("")
        return HardwareProfile(
            manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            model = Build.MODEL,
            soc = soc ?: "",
            socManufacturer = socMaker ?: "",
            hardware = Build.HARDWARE ?: "",
            board = Build.BOARD ?: "",
            totalRamBytes = mi.totalMem,
            availRamBytes = mi.availMem,
            cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a",
            sdkInt = Build.VERSION.SDK_INT,
            gpu = if (gl.isBlank()) "GPU" else "OpenGL ES $gl",
            perfCores = detectBigCores(Runtime.getRuntime().availableProcessors())
        )
    }

    /**
     * Counts the performance cores by comparing `cpuinfo_max_freq` across CPUs:
     * on a 4+4 SoC the four faster ones are the big cluster, and using the small
     * cores for inference only adds contention. Falls back to cores/2 when the
     * files are not readable (some OEM kernels hide cpufreq).
     */
    fun detectBigCores(cores: Int): Int {
        if (cores <= 1) return 1
        val freqs = (0 until cores).mapNotNull { index ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$index/cpufreq/cpuinfo_max_freq")
                    .readText().trim().toLong()
            }.getOrNull()
        }.filter { it > 0 }
        if (freqs.size < 2) return (cores / 2).coerceIn(1, cores)
        val max = freqs.max()
        val big = freqs.count { it >= max * 0.85 }
        return big.coerceIn(1, cores)
    }

    /**
     * Relative throughput of the SoC family for a 4-thread Q4_K_M matmul.
     * Values are anchored to a Snapdragon 8 Gen 2 = 1.0.
     */
    fun socFactor(profile: HardwareProfile): Float {
        val s = "${profile.soc} ${profile.hardware} ${profile.board}".lowercase()
        val known = when {
            s.contains("8 gen 4") || s.contains("8 elite") -> 1.28f
            s.contains("8 gen 3") -> 1.18f
            s.contains("8 gen 2") -> 1.08f
            s.contains("8+ gen 1") -> 1.00f
            s.contains("8 gen 1") || s.contains("888") -> 0.88f
            s.contains("87") || s.contains("860") -> 0.80f
            s.contains("7+ gen") -> 0.78f
            s.contains("7 gen") || s.contains("778") || s.contains("782") -> 0.63f
            s.contains("6 gen") || s.contains("695") || s.contains("690") -> 0.48f
            s.contains("4 gen") || s.contains("4+ gen") -> 0.38f
            s.contains("dimensity 9") || s.contains("天玑9") || s.contains("mt69") -> 1.02f
            s.contains("dimensity 8") || s.contains("天玑8") || s.contains("mt68") -> 0.72f
            s.contains("dimensity 7") || s.contains("天玑7") || s.contains("mt67") -> 0.55f
            s.contains("dimensity 6") || s.contains("天玑6") || s.contains("mt66") -> 0.40f
            s.contains("tensor g4") -> 0.92f
            s.contains("tensor g3") -> 0.86f
            s.contains("tensor g2") -> 0.80f
            s.contains("tensor") -> 0.72f
            s.contains("exynos 2400") || s.contains("exynos 2500") -> 0.92f
            s.contains("exynos 2200") || s.contains("exynos 2100") -> 0.76f
            s.contains("exynos") -> 0.60f
            s.contains("kirin 90") || s.contains("kirin 9") -> 0.86f
            s.contains("kirin") -> 0.58f
            s.contains("helio g99") || s.contains("helio g9") -> 0.36f
            s.contains("helio") -> 0.32f
            s.contains("unisoc") || s.contains("t6") -> 0.34f
            s.contains("snapdragon") || s.contains("sm8") -> 0.66f
            else -> 0.55f
        }
        val coreAdj = when {
            profile.cores >= 8 -> 1.0f
            profile.cores >= 6 -> 0.88f
            profile.cores >= 4 -> 0.70f
            else -> 0.55f
        }
        return known * coreAdj
    }

    fun recommendedThreads(profile: HardwareProfile): Int {
        // n_threads = number of performance ("big") cores. A single detected
        // core is treated as a cpufreq artifact, so the top half of the cluster
        // is used instead of serialising inference on one CPU.
        if (profile.perfCores >= 2) return profile.perfCores.coerceIn(1, profile.cores)
        val fallback = when {
            profile.cores >= 8 -> 4
            profile.cores >= 6 -> 3
            profile.cores >= 4 -> 2
            else -> 1
        }
        return fallback.coerceIn(1, profile.cores)
    }

    /**
     * Current thermal status (0 none .. 6 shutdown). Used to pull a thread or two
     * out of inference when the phone already throttles; keeping all big cores
     * busy at MODERATE+ only makes the scheduler slower.
     */
    fun thermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.currentThermalStatus ?: 0
        }.getOrDefault(0)
    }

    /** Energy saver is another signal to reduce pressure and star count. */
    fun powerSaver(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isPowerSaveMode == true
    }.getOrDefault(false)

    /**
     * Current clock of the performance cluster in MHz (max across big cores).
     * Logged at the start and end of a reply: a falling clock is the clearest
     * sign that the phone throttled, which explains a sudden tok/s drop.
     */
    fun bigCoreFreqMhz(): Int {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        // Keep the CPU index paired with its frequency: filtering nulls earlier
        // shifted the indices whenever an OEM kernel hid one core's cpufreq node.
        val maxFreqs = (0 until cores).map { index ->
            index to runCatching {
                File("/sys/devices/system/cpu/cpu$index/cpufreq/cpuinfo_max_freq")
                    .readText().trim().toLong()
            }.getOrNull()
        }.filter { it.second != null && it.second!! > 0 }
        if (maxFreqs.isEmpty()) return 0
        val top = maxFreqs.maxOf { it.second!! }
        return maxFreqs.mapNotNull { (index, max) ->
            if (max!! < top * 0.85) return@mapNotNull null
            runCatching {
                File("/sys/devices/system/cpu/cpu$index/cpufreq/scaling_cur_freq")
                    .readText().trim().toLong() / 1000L
            }.getOrNull()
        }.maxOrNull()?.toInt() ?: 0
    }

    fun usableFraction(ramGb: Int): Float = when {
        ramGb <= 3 -> 0.36f
        ramGb <= 4 -> 0.42f
        ramGb <= 6 -> 0.52f
        ramGb <= 8 -> 0.58f
        ramGb <= 12 -> 0.62f
        else -> 0.66f
    }

    /**
     * Memory Android can hand out right now, in bytes. Unlike the startup
     * snapshot in [HardwareProfile.availRamBytes] this is read at load time, so
     * the KV-cache size follows the real memory pressure instead of a value
     * captured minutes earlier. Null when the service is unavailable.
     */
    fun availableBytes(context: Context): Long? = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return null
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.availMem
    }.getOrNull()

    /**
     * RAM a model may occupy, per the Android 17 rules: whatever is smaller —
     * 60% of total RAM, or MemAvailable minus a 1.2 GB reserve for the app and
     * the system. Weights + KV cache + 15% must fit inside it.
     *
     * A cold start on some OEM kernels reports almost no free pages before the
     * first reclaim; in that case the 60% cap is the only trustworthy number.
     */
    fun memoryBudget(hw: HardwareProfile): Double {
        val totalCap = hw.totalRamBytes * 0.60
        val availCap = (hw.availRamBytes - 1_200_000_000L)
            .coerceAtLeast(0L)
            .toDouble()
        return if (availCap < totalCap * 0.5) totalCap else minOf(totalCap, availCap)
    }
}

data class ModelFit(
    val spec: ModelSpec,
    val tokPerSec: Float,
    val maxContext: Int,
    val fits: Boolean,
    val score: Float,
    val note: String
)

object PerformanceModel {

    /** Reference context used to estimate the KV budget when choosing a quant. */
    const val DEFAULT_CHAT_CONTEXT = 8192

    /**
     * Ceiling for the dynamically sized context.
     *
     * It used to be 131072 ("no cap"), but a KV cache that large (up to ~4 GB for
     * a 128K-token model) is sized from 60 % of the *total* RAM, which a phone
     * does not actually have free. The native allocation was then killed by the
     * LMK before llama.cpp could report a failure and step the context down, so
     * the app died and no model ever loaded. 32K is the largest window that fits
     * comfortably next to the weights on a modern phone; 8K stays the target on
     * smaller devices through [safeContext]/[fit].
     */
    const val MAX_CHAT_CONTEXT = 32_768

    /** Reserve kept free for Android, the JVM and llama.cpp's compute buffer. */
    private const val ANDROID_RESERVE_BYTES = 768L * 1024 * 1024

    /** Realistic phone speed correction applied to nominal catalogue throughput. */
    const val SPEED_CALIBRATION = 0.26f

    /** 8192-token context is the target; smaller phones get what their RAM allows. */
    fun recommendedContext(spec: ModelSpec, hw: HardwareProfile): Int =
        fit(spec, hw).maxContext

    /**
     * Largest context that can be allocated *right now* without the low-memory
     * killer ending the process.
     *
     * [fit] sizes the KV cache from 60 % of the installed RAM, which on a freshly
     * booted phone can be several times the memory that is actually available. A
     * multi-gigabyte KV allocation at that size is killed by the LMK (SIGKILL)
     * instead of returning null, so the native "halve the context and retry" loop
     * never runs. This helper caps the KV cache by the memory Android reports as
     * available minus a reserve, and never asks for more than [MAX_CHAT_CONTEXT].
     */
    fun safeContext(spec: ModelSpec, hw: HardwareProfile, availableBytes: Long?): Int {
        val weights = spec.sizeBytes * 1.06
        val staticBudget = HardwareProfiler.memoryBudget(hw)
        val liveBudget = availableBytes?.let { (it - ANDROID_RESERVE_BYTES).toDouble() }
        val budget = if (liveBudget != null) {
            minOf(staticBudget, liveBudget.coerceAtLeast(0.0))
        } else {
            staticBudget
        }
        val kvBudget = (budget - weights).coerceAtLeast(0.0)
        var ctx = if (kvBudget <= 0.0) 2048 else (kvBudget / spec.kvBytesPerToken).toInt()
        ctx = minOf(ctx, spec.contextTrain, MAX_CHAT_CONTEXT)
        ctx = (ctx / 2048) * 2048
        return ctx.coerceIn(2048, MAX_CHAT_CONTEXT)
    }

    /**
     * Picks a quantisation level for this exact device. The preferred level grows
     * with RAM (Q3 on 4 GB, Q4 on 6–8 GB, Q5/Q6 on flagships), then the highest
     * level that still leaves room for the KV cache and Android is used.
     *
     * `Q4_K_M` therefore stays the typical "оптимум" on an 8 GB phone, while a
     * 4 GB device automatically drops to a smaller file instead of failing to load.
     */
    fun autoQuant(spec: ModelSpec, hw: HardwareProfile): String {
        val preferred = when {
            hw.ramGb <= 3 -> "Q2_K"
            hw.ramGb <= 5 -> "Q3_K_M"
            hw.ramGb <= 7 -> "Q4_K_S"
            hw.ramGb <= 8 -> "Q4_K_M"
            hw.ramGb <= 12 -> "Q5_K_M"
            hw.ramGb <= 16 -> "Q6_K"
            else -> "Q8_0"
        }
        val usable = HardwareProfiler.memoryBudget(hw)
        val reserve = minOf(1024.0 * 1024 * 1024, usable * 0.15)
        val kv = min(spec.contextTrain, DEFAULT_CHAT_CONTEXT).toLong() * spec.kvBytesPerToken
        // Only offer AND auto-select quant files that actually exist in the repo.
        val available = spec.quantOptions.mapNotNull { v -> Quants.all.firstOrNull { it.label == v.label } }
            .sortedByDescending { it.quality }
        if (available.isEmpty()) return spec.quant
        val ceiling = Quants.find(preferred).quality
        val preferredPool = available.filter { it.quality <= ceiling }
        val candidates = preferredPool.ifEmpty { available }
        return candidates.firstOrNull { q ->
            val weights = spec.sizeAt(q.label) * 1.06
            hw.ramGb >= spec.minRamGb && weights + kv + reserve <= usable
        }?.label ?: available.last().label
    }

    /** A catalogue entry with the quant that will actually be downloaded and loaded. */
    fun effectiveSpec(
        spec: ModelSpec,
        hw: HardwareProfile,
        quantOverride: String? = null
    ): ModelSpec {
        val wanted = quantOverride?.takeIf { it.isNotBlank() && spec.hasQuant(it) }
        return spec.withQuant(wanted ?: autoQuant(spec, hw))
    }

    /** n_batch used for prompt ingestion: 1024 when the phone has RAM for it. */
    fun recommendedBatch(hw: HardwareProfile): Int = if (hw.ramGb >= 8) 1024 else 512

    /**
     * Bytes touched per decoded token. Dense models read their whole weight file;
     * for a MoE entry the catalogue would carry the active-parameter size here.
     */
    fun activeWeightBytes(spec: ModelSpec): Double = spec.sizeBytes.toDouble()

    /**
     * Effective memory bandwidth from the starter micro-benchmark:
     * `BW ≈ decode_tps × starter_weights_bytes`. 0 when no benchmark ran yet.
     */
    fun bandwidthBytesPerSec(starterDecodeTps: Float, starterBytes: Long): Double =
        if (starterDecodeTps > 0f) starterDecodeTps.toDouble() * starterBytes else 0.0

    /** Dequantisation overhead of a quant, Q4_K_M = 1.0. */
    fun quantCorrection(label: String): Float = when (Quants.find(label).quality) {
        1 -> 1.06f
        2 -> 1.04f
        3 -> 1.02f
        4 -> 1.0f
        5 -> 0.94f
        6 -> 0.88f
        else -> 0.80f
    }

    fun fit(
        spec: ModelSpec,
        hw: HardwareProfile,
        quantOverride: String? = null,
        bandwidth: Double = 0.0
    ): ModelFit {
        val quant = quantOverride?.takeIf { it.isNotBlank() && spec.hasQuant(it) }
            ?.let { Quants.labelOf(it) } ?: autoQuant(spec, hw)
        val effective = spec.withQuant(quant)
        val usable = HardwareProfiler.memoryBudget(hw)
        val weights = effective.sizeBytes * 1.06
        // KV cache lives next to the weights; keep a reserve for the compute buffer and Android.
        val reserve = minOf(1024.0 * 1024 * 1024, usable * 0.15)
        val kvBudget = (usable - weights - reserve).coerceAtLeast(64.0 * 1024 * 1024)

        var ctx = min(effective.contextTrain, (kvBudget / effective.kvBytesPerToken).toInt())
        ctx = min(ctx, MAX_CHAT_CONTEXT)
        ctx = (ctx / 2048) * 2048
        if (ctx < 2048) ctx = 2048

        val kvNeeded = min(ctx, 4096) * effective.kvBytesPerToken.toLong()
        val fits = hw.ramGb >= effective.minRamGb && weights + kvNeeded <= usable

        // Calibrated against real phone decode speeds: the old nominal values
        // ("52 tok/s" for a 0.5B model) were 5–8× too optimistic and promised
        // ~40 tok/s where a mid-range phone really produces ~6–12 tok/s.
        var tps = effective.baseTokPerSec * HardwareProfiler.socFactor(hw) * SPEED_CALIBRATION
        // A smaller quant is a little faster; a larger one a little slower.
        tps *= when (Quants.find(quant).quality) {
            1 -> 1.12f
            2 -> 1.07f
            3 -> 1.03f
            4 -> 1.0f
            5 -> 0.95f
            6 -> 0.90f
            else -> 0.84f
        }
        tps *= when {
            hw.ramGb >= 12 -> 1.05f
            hw.ramGb >= 8 -> 1.0f
            hw.ramGb >= 6 -> 0.92f
            else -> 0.82f
        }
        // Once the starter benchmark exists, the forecast comes from measured
        // memory bandwidth instead of the SoC table: a candidate reads its own
        // weight file once per token, so tps ≈ BW / active_bytes × correction.
        if (bandwidth > 0.0) {
            val fromBandwidth = bandwidth / activeWeightBytes(effective) * quantCorrection(quant)
            // A measured phone never reaches the theoretical bandwidth exactly;
            // 0.85 is the usual gap caused by dequant and attention work.
            tps = (fromBandwidth * 0.85).toFloat().coerceAtLeast(0.2f)
        }
        if (!fits) tps = (tps * 0.28f).coerceIn(0.4f, 2.4f)

        val score = tps * 2f + effective.quality * 3.2f + (ctx / 4096f) * 0.8f + if (fits) 18f else 0f
        val note = when {
            !fits && hw.ramGb < effective.minRamGb -> "Нужно ${effective.minRamGb}+ ГБ ОЗУ"
            !fits -> "Не хватит свободной памяти"
            tps >= 25f -> "Летит на этом телефоне"
            tps >= 12f -> "Комфортная скорость"
            else -> "Запустится, но неспешно"
        }
        return ModelFit(effective, tps, ctx, fits, score, note)
    }

    fun fitsAll(hw: HardwareProfile, onlyMine: Boolean, bandwidth: Double = 0.0): List<ModelFit> {
        val fits = ModelCatalog.all.map { fit(it, hw, null, bandwidth) }
        return if (onlyMine) fits.filter { it.fits }.sortedByDescending { it.score }
        else fits.sortedWith(compareByDescending<ModelFit> { it.fits }.thenByDescending { it.score })
    }

    /** Deterministic fallback if the on-device model cannot answer with valid JSON. */
    fun heuristicSelection(
        hw: HardwareProfile,
        bandwidth: Double = 0.0
    ): Triple<List<ModelSpec>, List<ModelSpec>, List<ModelSpec>> {
        val fits = ModelCatalog.all.map { fit(it, hw, null, bandwidth) }.filter { it.fits }
        val pool = if (fits.size >= 6) fits else ModelCatalog.all.map { fit(it, hw, null, bandwidth) }

        // SPEED: light (<=3B), fastest first. Tools/reasoning not required.
        val speed = pool
            .filter { it.spec.paramsB <= 3.2 }
            .sortedWith(
                compareByDescending<ModelFit> { it.tokPerSec }
                    .thenBy { it.spec.paramsB }
            )
            .distinctBy { it.spec.id }
            .take(3)
            .map { it.spec }
            .ifEmpty { pool.sortedByDescending { it.tokPerSec }.take(3).map { it.spec } }

        // BRAIN: smartest (7-8B preferred), quality first. Tools not required.
        val brain = pool
            .sortedWith(
                compareByDescending<ModelFit> { if (it.spec.paramsB >= 7.0) 1 else 0 }
                    .thenByDescending { it.spec.quality }
                    .thenByDescending { it.tokPerSec }
                    .thenByDescending { it.spec.paramsB }
            )
            .distinctBy { it.spec.id }
            .take(3)
            .map { it.spec }

        // CODING: code models, tools required/preferred, 7-8B preferred, >=20 tok/s preferred.
        val coding = pool
            .sortedWith(
                compareByDescending<ModelFit> { if (it.spec.isCoder) 2 else if (it.spec.supportsTools) 1 else 0 }
                    .thenByDescending { if (it.spec.supportsTools) 1 else 0 }
                    .thenByDescending { if (it.spec.paramsB >= 7.0) 1 else 0 }
                    .thenByDescending { it.spec.quality }
                    .thenByDescending { it.tokPerSec }
            )
            .distinctBy { it.spec.id }
            .take(3)
            .map { it.spec }

        return Triple(speed, brain, coding)
    }
}

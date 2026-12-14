package io.zephyr.local.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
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
    val gpu: String
) {
    val ramGb: Int get() = (totalRamBytes / 1_073_741_824.0).roundToInt().coerceAtLeast(2)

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
        get() = "$socLabel · $ramGb ГБ ОЗУ · $cores ядер"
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
            gpu = if (gl.isBlank()) "GPU" else "OpenGL ES $gl"
        )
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

    fun recommendedThreads(profile: HardwareProfile): Int =
        (profile.cores / 2).coerceIn(2, 6)

    fun usableFraction(ramGb: Int): Float = when {
        ramGb <= 3 -> 0.36f
        ramGb <= 4 -> 0.42f
        ramGb <= 6 -> 0.52f
        ramGb <= 8 -> 0.58f
        ramGb <= 12 -> 0.62f
        else -> 0.66f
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

    fun fit(spec: ModelSpec, hw: HardwareProfile): ModelFit {
        val usable = hw.totalRamBytes * HardwareProfiler.usableFraction(hw.ramGb)
        val weights = spec.sizeBytes * 1.06
        // KV cache lives next to the weights; keep a reserve for the compute buffer and Android.
        val reserve = minOf(1024.0 * 1024 * 1024, usable * 0.15)
        val kvBudget = (usable - weights - reserve).coerceAtLeast(64.0 * 1024 * 1024)

        var ctx = min(spec.contextTrain, (kvBudget / spec.kvBytesPerToken).toInt())
        ctx = (ctx / 2048) * 2048
        if (ctx < 2048) ctx = 2048

        val kvNeeded = min(ctx, 4096) * spec.kvBytesPerToken.toLong()
        val fits = hw.ramGb >= spec.minRamGb && weights + kvNeeded <= usable

        var tps = spec.baseTokPerSec * HardwareProfiler.socFactor(hw)
        tps *= when {
            hw.ramGb >= 12 -> 1.05f
            hw.ramGb >= 8 -> 1.0f
            hw.ramGb >= 6 -> 0.92f
            else -> 0.82f
        }
        if (!fits) tps = (tps * 0.28f).coerceIn(0.4f, 2.4f)

        val score = tps * 2f + spec.quality * 3.2f + (ctx / 4096f) * 0.8f + if (fits) 18f else 0f
        val note = when {
            !fits && hw.ramGb < spec.minRamGb -> "Нужно ${spec.minRamGb}+ ГБ ОЗУ"
            !fits -> "Не хватит свободной памяти"
            tps >= 25f -> "Летит на этом телефоне"
            tps >= 12f -> "Комфортная скорость"
            else -> "Запустится, но неспешно"
        }
        return ModelFit(spec, tps, ctx, fits, score, note)
    }

    fun fitsAll(hw: HardwareProfile, onlyMine: Boolean): List<ModelFit> {
        val fits = ModelCatalog.all.map { fit(it, hw) }
        return if (onlyMine) fits.filter { it.fits }.sortedByDescending { it.score }
        else fits.sortedWith(compareByDescending<ModelFit> { it.fits }.thenByDescending { it.score })
    }

    /** Deterministic fallback if the on-device model cannot answer with valid JSON. */
    fun heuristicSelection(hw: HardwareProfile): Triple<List<ModelSpec>, List<ModelSpec>, List<ModelSpec>> {
        val fits = ModelCatalog.all.map { fit(it, hw) }.filter { it.fits }
        val pool = if (fits.size >= 6) fits else ModelCatalog.all.map { fit(it, hw) }
        val sortedSpeed = pool.filter { it.spec.isFast }.sortedByDescending { it.tokPerSec }
        val speed = (sortedSpeed + pool.sortedByDescending { it.tokPerSec })
            .distinctBy { it.spec.id }.take(3).map { it.spec }

        val brainPool = pool.filter { it.spec.isSmart }.sortedByDescending { it.spec.quality * 10f + it.tokPerSec }
        val brain = (brainPool + pool.sortedByDescending { it.spec.quality })
            .distinctBy { it.spec.id }.take(3).map { it.spec }

        val coderPool = pool.filter { it.spec.isCoder }.sortedByDescending { it.spec.quality * 10f + it.tokPerSec }
        val coding = (coderPool + pool.filter { it.spec.supportsTools }.sortedByDescending { it.spec.quality })
            .distinctBy { it.spec.id }.take(3).map { it.spec }
        return Triple(speed, brain, coding)
    }
}

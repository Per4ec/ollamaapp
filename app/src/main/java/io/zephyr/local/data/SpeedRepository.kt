package io.zephyr.local.data

/**
 * The single source of truth for speed numbers across chat, model cards,
 * settings and the store.
 *
 * Before a model has ever run, the number is an estimate derived from the
 * device memory-bandwidth profile and shown as a range. After the first real
 * generation the median of the last five runs replaces it, marked as measured.
 */
object SpeedRepository {

    data class Estimate(
        val spec: ModelSpec,
        val low: Float,
        val high: Float,
        val measured: Float?,
        val fits: Boolean
    ) {
        /** Midpoint used for sorting and scoring only — never shown raw. */
        val midpoint: Float get() = measured ?: (low + high) / 2f

        val isMeasured: Boolean get() = measured != null

        /** "≈ 18 ток/с · замер" or "≈ 14–18 ток/с". */
        fun label(): String = if (measured != null) {
            "≈ ${formatTokensPerSec(measured)} ток/с · замер"
        } else {
            "≈ ${formatTokensPerSec(low)}–${formatTokensPerSec(high)} ток/с"
        }

        /** Compact form for pills: "≈ 14–18" / "18 замер". */
        fun short(): String = if (measured != null) {
            "≈ ${formatTokensPerSec(measured)} замер"
        } else {
            "≈ ${formatTokensPerSec(low)}–${formatTokensPerSec(high)}"
        }
    }

    /**
     * Effective bandwidth for this device, from the stored starter benchmark.
     * 0 until the benchmark has completed, in which case [PerformanceModel]
     * falls back to its SoC table.
     */
    fun bandwidth(prefs: Prefs): Double = PerformanceModel.bandwidthBytesPerSec(
        prefs.starterDecodeTps,
        ModelCatalog.starter.sizeBytes
    )

    /** Builds the displayed range from an already computed fit. */
    fun fromFit(fit: ModelFit, measured: Float? = null): Estimate {
        val base = fit.tokPerSec.coerceAtLeast(0.2f)
        val low = (base * 0.82f).coerceAtLeast(0.2f)
        val high = (base * 1.18f).coerceAtLeast(low + 0.3f)
        return Estimate(
            spec = fit.spec,
            low = low,
            high = high,
            measured = measured?.takeIf { it.isFinite() && it > 0f },
            fits = fit.fits
        )
    }

    fun estimate(
        spec: ModelSpec,
        hardware: HardwareProfile,
        quantOverride: String? = null,
        measured: Float? = null,
        bandwidth: Double = 0.0
    ): Estimate {
        val fit = PerformanceModel.fit(spec, hardware, quantOverride, bandwidth)
        return fromFit(fit, measured)
    }

    /** Convenience overload using the "modelId|quant" measured map and prefs. */
    fun estimate(
        spec: ModelSpec,
        hardware: HardwareProfile,
        prefs: Prefs,
        measuredMap: Map<String, Float>,
        quantOverride: String? = null
    ): Estimate {
        val effective = PerformanceModel.effectiveSpec(spec, hardware, quantOverride)
        return estimate(
            spec = spec,
            hardware = hardware,
            quantOverride = quantOverride,
            measured = measuredMap["${effective.id}|${effective.quant}"],
            bandwidth = bandwidth(prefs)
        )
    }
}

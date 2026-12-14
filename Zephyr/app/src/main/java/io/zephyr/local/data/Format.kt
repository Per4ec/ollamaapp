package io.zephyr.local.data

import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 Б"
    val gb = bytes / 1_073_741_824.0
    val mb = bytes / 1_048_576.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f ГБ", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.0f МБ", mb)
        else -> "${bytes / 1024} КБ"
    }
}

fun formatGigabytes(bytes: Long): String =
    String.format(Locale.US, "%.2f", bytes / 1_073_741_824.0)

fun formatEta(seconds: Long): String {
    if (seconds <= 0L || seconds > 60L * 60L * 24L) return "—"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return when {
        h > 0 -> "${h} ч ${m} мин"
        m > 0 -> "${m} мин ${s} с"
        else -> "${s} с"
    }
}

fun formatDuration(ms: Long): String = when {
    ms < 1000 -> "${ms} мс"
    ms < 60_000 -> String.format(Locale.US, "%.2f с", ms / 1000.0)
    else -> "${ms / 60000} мин ${(ms % 60000) / 1000} с"
}

fun formatSpeed(bps: Long): String = when {
    bps <= 0 -> "—"
    bps > 1_048_576 -> String.format(Locale.US, "%.1f МБ/с", bps / 1_048_576.0)
    else -> "${bps / 1024} КБ/с"
}

fun formatContext(tokens: Int): String = when {
    tokens >= 1024 -> "${tokens / 1024}K"
    else -> tokens.toString()
}

fun formatTokensPerSec(v: Float): String =
    if (v >= 10f) "${v.toInt()}" else String.format(Locale.US, "%.1f", v)

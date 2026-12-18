package io.zephyr.local.data

import java.util.Locale

private fun ruDecimal(value: Double, digits: Int): String =
    String.format(Locale.US, "%.${digits}f", value).replace('.', ',')

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 Б"
    val gb = bytes / 1_073_741_824.0
    val mb = bytes / 1_048_576.0
    return when {
        gb >= 1.0 -> "${ruDecimal(gb, 2)} ГБ"
        mb >= 1.0 -> "${ruDecimal(mb, 0)} МБ"
        bytes >= 1024 -> "${bytes / 1024} КБ"
        else -> "$bytes Б"
    }
}

fun formatGigabytes(bytes: Long): String =
    ruDecimal(bytes / 1_073_741_824.0, 2)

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
    ms < 60_000 -> "${ruDecimal(ms / 1000.0, 2)} с"
    else -> "${ms / 60000} мин ${(ms % 60000) / 1000} с"
}

fun formatSpeed(bps: Long): String = when {
    bps <= 0 -> "—"
    bps > 1_048_576 -> "${ruDecimal(bps / 1_048_576.0, 1)} МБ/с"
    else -> "${bps / 1024} КБ/с"
}

fun formatContext(tokens: Int): String = when {
    tokens >= 1024 -> "${tokens / 1024}K"
    else -> tokens.toString()
}

fun formatTokensPerSec(v: Float): String =
    if (v >= 10f) "${v.toInt()}" else ruDecimal(v.toDouble(), 1)

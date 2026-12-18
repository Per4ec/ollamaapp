package io.zephyr.local.data

import java.util.concurrent.TimeUnit

/**
 * Best-effort reader for the native bridge's own logcat lines.
 *
 * The prebuilt `libzephyrllm.so` reports a failed model/context load only through
 * `__android_log_print` (`ZephyrLLM`); it has no JNI error channel. When a load
 * returns 0 Kotlin has no reason to show, so the last native lines are copied
 * into the app log (and therefore into the in-app journal) instead of staying
 * visible only in `adb logcat`.
 *
 * Apps may read their own process logs without `READ_LOGS`; anything else (missing
 * binary, denied access, timeout) silently yields null and never breaks a load.
 */
object NativeLog {

    private const val NATIVE_TAG = "ZephyrLLM"

    fun lastLoadFailure(limit: Int = 160): String? = runCatching {
        val process = ProcessBuilder(
            "logcat", "-d", "-t", limit.toString(), "-s", "$NATIVE_TAG:V"
        ).redirectErrorStream(true).start()
        val finished = process.waitFor(700, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            if (!process.waitFor(300, TimeUnit.MILLISECONDS)) {
                runCatching { process.inputStream.close() }
                return@runCatching null
            }
        }
        val text = process.inputStream.bufferedReader().use { it.readText() }
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("---") }
            .filter {
                it.contains("failed", true) ||
                    it.contains("alloc", true) ||
                    it.contains("load model", true) ||
                    it.contains("error", true)
            }
            .toList()
            .takeLast(3)
            .joinToString(" | ")
            .ifBlank { null }
    }.getOrNull()
}

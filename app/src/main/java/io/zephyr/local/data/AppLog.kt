package io.zephyr.local.data

import android.content.Context
import android.util.Log
import io.zephyr.local.engine.LlamaEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tiny append-only log that survives restarts: every line lands in
 * `/sdcard/Android/data/<package>/files/logs/app_<day>.log` and in an in-memory
 * ring buffer the Settings -> Logs screen reads.
 */
object AppLog {

    private const val MAX_LINES = 500
    private const val TAG = "Lumen"

    @Volatile
    private var dir: File? = null

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    fun init(context: Context) {
        if (dir != null) return
        dir = Folders.logs(context)
    }

    @Synchronized
    fun log(message: String) {
        val stamp = "${timeFormat.format(Date())}  $message"
        Log.i(TAG, message)
        _lines.value = (_lines.value + stamp).takeLast(MAX_LINES)
        val target = dir ?: return
        runCatching {
            val file = File(target, "app_${dateFormat.format(Date())}.log")
            file.appendText(stamp + "\n")
        }
    }

    /**
     * Logs a failure together with its full stack trace. The trace is written to the
     * file as plain lines (one frame per line) so a crash can be read without adb.
     */
    fun error(message: String, throwable: Throwable? = null) {
        log(message)
        if (throwable == null) return
        val header = "причина: ${throwable.javaClass.name}: ${throwable.message}"
        val trace = throwable.stackTraceToString()
            .lineSequence()
            .filter { it.isNotBlank() }
            .take(40)
            .joinToString("\n") { if (it.startsWith("at ")) "    at ${it.removePrefix("at ")}" else "    $it" }
        log("$message · $header\n$trace")
        Log.e(TAG, message, throwable)
    }

    fun clear() {
        _lines.value = emptyList()
    }

    /** Device + tuning snapshot written once per launch (requirement: full startup context). */
    fun logStartup(hardware: HardwareProfile, prefs: Prefs) {
        log(
            "[Load] устройство: ${hardware.manufacturer} ${hardware.model} · SoC ${hardware.socLabel} · " +
                "ОЗУ ${hardware.ramGb} ГБ (свободно ${hardware.availRamBytes / 1_073_741_824.0} ГБ) · " +
                "ядер ${hardware.cores} (больших ${hardware.bigCores}) · ${hardware.abi} · " +
                "SDK ${hardware.sdkInt} · ${hardware.gpu}"
        )
        log(
            "[Load] тюнинг: threads=${HardwareProfiler.recommendedThreads(hardware)} " +
                "batch=${PerformanceModel.recommendedBatch(hardware)} " +
                "ctx≤${PerformanceModel.MAX_CHAT_CONTEXT} (по свободной ОЗУ) " +
                "mmap=1 mlock=0 flash_attn=1 · native=${LlamaEngine.nativeAvailable} · " +
                "выбранная модель ${ModelCatalog.find(prefs.selectedModelId)?.name ?: "-"}"
        )
    }

    fun logFiles(context: Context): List<File> =
        Folders.logs(context).listFiles { f -> f.isFile }?.sortedByDescending { it.name } ?: emptyList()

    fun snapshot(context: Context, limit: Int = 400): String {
        val fromMemory = _lines.value.takeLast(limit)
        if (fromMemory.isNotEmpty()) return fromMemory.joinToString("\n")
        val latest = logFiles(context).firstOrNull() ?: return "Логи пока пусты"
        return latest.readLines().takeLast(limit).joinToString("\n")
    }
}

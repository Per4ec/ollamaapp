package io.zephyr.local.log

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.FileProvider
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Файловое логирование Zephyr.
 *
 * Путь: getExternalFilesDir("logs") → /sdcard/Android/data/<package>/files/logs/
 * (fallback: filesDir/logs, если внешнее хранилище недоступно).
 *
 * Файлы:
 *  - app_YYYY-MM-DD_HH-mm.log  — обычные логи текущего запуска;
 *  - crash_YYYY-MM-DD_HH-mm.log — полный stacktrace фатальных ошибок.
 *
 * Ставит Thread.setDefaultUncaughtExceptionHandler: пишет crash-лог, сбрасывает
 * его на диск, показывает Toast с полным путём ДО падения и только потом
 * завершает приложение.
 */
object AppLog {

    private const val TAG = "ZephyrLog"
    private const val CRASH_TOAST_DELAY_MS = 2600L

    private val fileStamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US)
    private val timeStamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var installed = false

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var stream: FileOutputStream? = null

    @Volatile
    private var appContext: Context? = null

    /** Папка логов: /sdcard/Android/data/<package>/files/logs/ (или fallback). */
    fun dir(context: Context): File {
        val base = runCatching { context.getExternalFilesDir("logs") }.getOrNull()
        val dir = base ?: File(context.filesDir, "logs")
        runCatching { dir.mkdirs() }
        return dir
    }

    /** Инициализация при старте приложения (вызывается в Application.onCreate). */
    @Synchronized
    fun init(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        appContext = app
        val file = File(dir(app), "app_${fileStamp.format(Date())}.log")
        runCatching {
            val out = FileOutputStream(file, true)
            stream = out
            writer = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        }
        installCrashHandler(app)
        log("AppLog", "логи приложения: ${file.absolutePath}")
    }

    /** Запись строки в текущий app_*.log + logcat. Никогда не бросает исключений. */
    @Synchronized
    fun log(tag: String, message: String, error: Throwable? = null) {
        val line = buildString {
            append(timeStamp.format(Date()))
            append(" [").append(tag).append("] ")
            append(message)
            if (error != null) {
                append(" :: ").append(error.javaClass.name)
                append(": ").append(error.message ?: "no message")
            }
        }
        runCatching { Log.i(TAG, line) }
        if (error != null) {
            runCatching { Log.e(TAG, "$tag: ${Log.getStackTraceString(error)}") }
        }
        runCatching {
            writer?.let { w ->
                w.write(line)
                w.newLine()
                if (error != null) {
                    w.write(Log.getStackTraceString(error))
                    w.newLine()
                }
                w.flush()
                stream?.fd?.sync()
            }
        }
    }

    /** Лог шага процесса поиска моделей (тег шага: A…E). */
    fun step(stage: String, message: String, error: Throwable? = null) =
        log("ModelSearch/$stage", message, error)

    /** Лог жизненного цикла экранов и ViewModel. */
    fun lifecycle(who: String, event: String) = log("Lifecycle", "$who#$event")

    /** Есть ли crash_*.log от предыдущих запусков. */
    fun hasCrashLogs(context: Context): Boolean = crashLogs(context).isNotEmpty()

    fun crashLogs(context: Context): List<File> = runCatching {
        dir(context).listFiles { f ->
            f.isFile && f.name.startsWith("crash_") && f.name.endsWith(".log")
        }?.sortedByDescending { it.lastModified() } ?: emptyList()
    }.getOrDefault(emptyList())

    /**
     * Открывает файловый менеджер на папке с логами.
     * Возвращает null, если открыли, либо сообщение-фолбэк (путь скопирован в буфер).
     */
    fun openLogsFolder(context: Context): String? {
        val dir = dir(context)

        // 1. ACTION_VIEW на директории через FileProvider (Documents UI и большинство
        //    файловых менеджеров понимают content:// URI с EXTRA_INITIAL_URI).
        val uri = runCatching {
            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", dir)
        }.getOrNull()
        if (uri != null) {
            val viewDir = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri)
            }
            if (viewDir.resolveActivity(context.packageManager) != null) {
                runCatching { context.startActivity(viewDir) }
                    .onSuccess { return null }
                    .onFailure { AppLog.log("AppLog", "не удалось открыть папку", it) }
            }
        }

        // 2. Попробовать известные файловые менеджеры.
        val managers = listOf(
            "com.android.documentsui" to "com.android.documentsui.files.FilesActivity",
            "com.google.android.documentsui" to "com.google.android.documentsui.files.FilesActivity",
            "com.miui.fileexplorer" to "com.miui.fileexplorer.FileExplorerTabActivity",
            "com.sec.android.app.myfiles" to "com.sec.android.app.myfiles.MainActivity",
            "com.totaloffice.totalcmd" to "com.ghisler.android.TotalCommander.MainLauncher",
            "com.ghisler.android.TotalCommander" to "com.ghisler.android.TotalCommander.MainLauncher"
        )
        for ((pkg, cls) in managers) {
            val i = Intent(Intent.ACTION_VIEW).apply {
                setClassName(pkg, cls)
                if (uri != null) {
                    data = uri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri)
                } else {
                    putExtra("initial_path", dir.absolutePath)
                    putExtra("path", dir.absolutePath)
                }
            }
            if (i.resolveActivity(context.packageManager) != null) {
                runCatching { context.startActivity(i) }
                    .onSuccess { return null }
                    .onFailure { AppLog.log("AppLog", "менеджер $pkg не открыл папку", it) }
            }
        }

        // 3. Фолбэк: копируем путь в буфер обмена и сообщаем его.
        return runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Zephyr logs", dir.absolutePath))
            "Не найден файловый менеджер. Путь скопирован: ${dir.absolutePath}"
        }.getOrDefault("Папка с логами: ${dir.absolutePath}")
    }

    private fun installCrashHandler(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val path = runCatching {
                val file = File(dir(context), "crash_${fileStamp.format(Date())}.log")
                val text = buildString {
                    appendLine("=== Zephyr crash ${timeStamp.format(Date())} ===")
                    appendLine("thread: ${thread.name}")
                    appendLine(
                        "device: ${Build.MANUFACTURER} ${Build.MODEL} " +
                            "(API ${Build.VERSION.SDK_INT}, ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"})"
                    )
                    appendLine("----------------------------------------")
                    appendLine(Log.getStackTraceString(throwable))
                    appendLine("=== конец crash-лога ===")
                }
                // Полный stacktrace + flush на диск до показа Toast.
                FileOutputStream(file, true).use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                    out.fd.sync()
                }
                runCatching { writer?.flush() }
                runCatching { stream?.fd?.sync() }
                Log.e(TAG, "CRASH сохранён: ${file.absolutePath}")
                file.absolutePath
            }.getOrNull()

            // Toast ДО падения: показываем со своего looper (главный поток уже может
            // быть мёртв после uncaught exception) и завершаем приложение только после
            // задержки, чтобы пользователь успел прочитать полный путь к логу.
            val toastThread = HandlerThread("zephyr-crash-toast").apply { start() }
            val handler = Handler(toastThread.looper)
            val app = appContext ?: context.applicationContext
            handler.post {
                runCatching {
                    val msg = if (path != null) {
                        "Приложение упало. Лог сохранён: $path"
                    } else {
                        "Приложение упало. Не удалось сохранить лог."
                    }
                    android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            handler.postDelayed({
                runCatching { toastThread.quitSafely() }
                runCatching {
                    if (previous != null) previous.uncaughtException(thread, throwable)
                    else exitProcess(10)
                }.getOrElse { exitProcess(10) }
            }, CRASH_TOAST_DELAY_MS)
        }
    }
}

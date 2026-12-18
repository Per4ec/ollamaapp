package io.zephyr.local.data

import android.content.Context
import java.io.File

/**
 * Last-resort tracer for native crashes.
 *
 * A SIGSEGV/SIGABRT inside libzephyrllm.so cannot be caught by Kotlin: the process
 * dies before the JVM can run a handler. So before every long-running native call
 * the operation name is written to `filesDir/native_inflight.txt` and removed when
 * the call returns. On the next launch the leftover file tells us exactly which
 * native call killed the previous process, and it shows up in the normal app log.
 *
 * Only calls that can take longer than a few microseconds and involve llama.cpp
 * state are marked: model load, generation and free. Tokenization/chat-template
 * calls are short and are not worth an fsync on every chat message.
 */
object NativeGuard {

    private const val FILE_NAME = "native_inflight.txt"

    @Volatile
    private var dir: File? = null

    fun init(context: Context) {
        dir = context.filesDir
    }

    private fun file(): File? = dir?.let { File(it, FILE_NAME) }

    /** Marks [op] as running. Best effort: tracing must never break generation. */
    fun enter(op: String) {
        runCatching {
            file()?.writeText("$op|${System.currentTimeMillis()}\n")
        }
    }

    /** Clears the marker after a successful (or failed but survived) native call. */
    fun exit() {
        runCatching { file()?.delete() }
    }

    /**
     * Called once at startup. A marker here means the previous process died inside
     * a native call, which is the strongest signal we can get without a tombstone.
     */
    fun checkPrevious() {
        val marker = file() ?: return
        if (!marker.isFile || marker.length() == 0L) return
        val text = runCatching { marker.readText().trim() }.getOrNull().orEmpty()
        if (text.isNotEmpty()) {
            val op = text.substringBefore('|')
            AppLog.log(
                "[Crash] предыдущий запуск завершился внутри нативного вызова native:$op — " +
                    "это нативный сбой (SIGABRT/SIGSEGV), а не исключение Kotlin. " +
                    "Маркер: $text"
            )
        }
        runCatching { marker.delete() }
    }
}

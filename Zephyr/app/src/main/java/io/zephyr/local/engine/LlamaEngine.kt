package io.zephyr.local.engine

import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class GenStats(
    val promptTokens: Int,
    val generatedTokens: Int,
    val elapsedMs: Long,
    val firstTokenMs: Long
) {
    val tokPerSec: Float
        get() = if (elapsedMs > 0) generatedTokens * 1000f / elapsedMs else 0f
}

/**
 * Kotlin wrapper around the native llama.cpp bridge (libzephyrllm.so).
 * One instance = one loaded model. All heavy calls must run off the main thread.
 */
class LlamaEngine {

    private val busy = AtomicBoolean(false)
    private val nativeLock = Any()

    val isBusy: Boolean get() = busy.get()

    @Volatile
    var handle: Long = 0L
        private set

    var contextSize: Int = 0
        private set

    var modelDescription: String = ""
        private set

    val isLoaded: Boolean get() = handle != 0L

    fun load(file: File, contextSize: Int, threads: Int, batch: Int): Boolean {
        if (!nativeAvailable) {
            Log.e(TAG, "native library is not available on this ABI")
            return false
        }
        if (!file.exists()) return false

        unload()
        val h = runCatching {
            nativeLoadModel(file.absolutePath, contextSize, threads, batch)
        }.getOrElse {
            Log.e(TAG, "nativeLoadModel failed", it)
            0L
        }
        handle = h
        if (h == 0L) return false
        this.contextSize = runCatching { nativeContextSize(h) }.getOrDefault(contextSize)
        this.modelDescription = runCatching { nativeModelDesc(h) ?: "" }.getOrDefault("")
        return true
    }

    fun unload() {
        val h = handle
        handle = 0L
        contextSize = 0
        if (h != 0L) {
            synchronized(nativeLock) {
                runCatching { nativeFreeModel(h) }
            }
        }
    }

    fun generate(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topK: Int = 40,
        topP: Float = 0.95f,
        repeatPenalty: Float = 1.1f,
        onToken: (String) -> Unit
    ): GenStats? {
        val h = handle
        if (h == 0L) return null
        if (!busy.compareAndSet(false, true)) return null
        try {
            val callback = object : TokenCallback {
                override fun onToken(token: String) {
                    onToken(token)
                }
            }
            val stats = synchronized(nativeLock) {
                nativeGenerate(h, prompt, maxTokens, temperature, topK, topP, repeatPenalty, callback)
            } ?: return null
            if (stats.size < 4) return null
            return GenStats(
                promptTokens = stats[0].toInt(),
                generatedTokens = stats[1].toInt(),
                elapsedMs = stats[2],
                firstTokenMs = stats[3]
            )
        } finally {
            busy.set(false)
        }
    }

    fun stop() {
        val h = handle
        if (h != 0L) runCatching { nativeStop(h) }
    }

    fun countTokens(text: String): Int {
        val h = handle
        if (h == 0L) return text.length / 4
        return runCatching { nativeCountTokens(h, text) }.getOrDefault(text.length / 4)
    }

    fun applyChatTemplate(messages: List<Pair<String, String>>, addAssistant: Boolean = true): String? {
        val h = handle
        if (h == 0L || messages.isEmpty()) return null
        val roles = Array(messages.size) { messages[it].first }
        val contents = Array(messages.size) { messages[it].second }
        return runCatching { nativeApplyChatTemplate(h, roles, contents, addAssistant) }.getOrNull()
    }

    interface TokenCallback {
        fun onToken(token: String)
    }

    private external fun nativeLoadModel(path: String, nCtx: Int, threads: Int, batch: Int): Long
    private external fun nativeFreeModel(handle: Long)
    private external fun nativeStop(handle: Long)
    private external fun nativeContextSize(handle: Long): Int
    private external fun nativeModelDesc(handle: Long): String?
    private external fun nativeCountTokens(handle: Long, text: String): Int
    private external fun nativeApplyChatTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean
    ): String?

    private external fun nativeGenerate(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repeatPenalty: Float,
        callback: TokenCallback
    ): LongArray?

    companion object {
        private const val TAG = "ZephyrEngine"

        var nativeAvailable: Boolean = false
            private set

        init {
            nativeAvailable = runCatching {
                System.loadLibrary("zephyrllm")
                true
            }.getOrElse {
                Log.e(TAG, "cannot load libzephyrllm: ${it.message}")
                false
            }
        }
    }
}

package io.zephyr.local.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

@Serializable
data class Attachment(
    val name: String,
    val kind: String,
    val text: String = "",
    val sizeBytes: Long = 0L
)

@Serializable
data class ToolEvent(
    val id: String = "",
    val name: String,
    val args: String,
    val result: String,
    val durationMs: Long,
    val ok: Boolean,
    /** True while the tool is still executing (live stream only, never persisted as running). */
    val running: Boolean = false
)

@Serializable
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val text: String,
    val thinking: String = "",
    /** Wall-clock time spent producing [thinking], for the collapsed label. */
    val thinkingMs: Long = 0L,
    val tools: List<ToolEvent> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    val ts: Long = System.currentTimeMillis(),
    val tokens: Int = 0,
    val tokPerSec: Float = 0f,
    val error: Boolean = false,
    /** Human-readable model name at generation time, for the quiet message header. */
    val model: String = ""
)

@Serializable
data class ChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "Новый чат",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val messages: List<ChatMessage> = emptyList(),
    val memory: String = "",
    val systemPrompt: String = "",
    val summarizedCount: Int = 0,
    /** Messages already folded into [memory] by background extraction. */
    val memoryCoveredCount: Int = 0
)

class ChatStore(context: Context) {

    private val dir = File(context.filesDir, "chats").apply { mkdirs() }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val _sessions = MutableStateFlow<List<ChatSession>>(emptyList())
    val sessions: StateFlow<List<ChatSession>> = _sessions.asStateFlow()
    private val ioMutex = Mutex()

    init {
        reload()
    }

    fun reload() {
        val loaded = dir.listFiles { f -> f.extension == "json" }
            ?.mapNotNull { f -> runCatching { json.decodeFromString<ChatSession>(f.readText()) }.getOrNull() }
            ?: emptyList()
        _sessions.value = loaded.sortedByDescending { it.updatedAt }
    }

    suspend fun save(session: ChatSession) = ioMutex.withLock {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val updated = session.copy(updatedAt = System.currentTimeMillis())
                val target = chatSessionFile(dir, updated.id) ?: error("некорректный id диалога")
                val tmp = File.createTempFile("chat-", ".tmp", dir)
                try {
                    tmp.writeText(json.encodeToString(ChatSession.serializer(), updated))
                    try {
                        Files.move(
                            tmp.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE
                        )
                    } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                        Files.move(
                            tmp.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    }
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
                updated
            }
        }
        result.onSuccess { updated ->
            val rest = _sessions.value.filterNot { it.id == updated.id }
            _sessions.value = (listOf(updated) + rest).sortedByDescending { it.updatedAt }
        }.onFailure { t ->
            AppLog.error("[Chats] не удалось сохранить диалог: ${t.message ?: t.javaClass.simpleName}", t)
        }
    }

    fun load(id: String): ChatSession? = _sessions.value.firstOrNull { it.id == id }
        ?: chatSessionFile(dir, id)
            ?.takeIf { it.isFile }
            ?.let { runCatching { json.decodeFromString<ChatSession>(it.readText()) }.getOrNull() }

    suspend fun delete(id: String) = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching { chatSessionFile(dir, id)?.delete() }
        }
        _sessions.value = _sessions.value.filterNot { it.id == id }
    }

    fun create(systemPrompt: String): ChatSession =
        ChatSession(systemPrompt = systemPrompt)

    fun titleFrom(text: String): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= 42) clean.ifBlank { "Новый чат" } else clean.take(40).trimEnd() + "…"
    }
}

internal fun chatSessionFile(dir: File, id: String): File? {
    if (id.isBlank() || id == "." || id == ".." ||
        id.any { it == '/' || it == '\\' || it == '\u0000' }
    ) {
        return null
    }
    val base = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
    val target = runCatching { File(dir, "$id.json").canonicalFile }.getOrNull() ?: return null
    return if (target.parentFile == base && target.name == "$id.json") target else null
}

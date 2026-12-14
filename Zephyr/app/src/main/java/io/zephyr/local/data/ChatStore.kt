package io.zephyr.local.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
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
    val name: String,
    val args: String,
    val result: String,
    val durationMs: Long,
    val ok: Boolean
)

@Serializable
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val text: String,
    val thinking: String = "",
    val tools: List<ToolEvent> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    val ts: Long = System.currentTimeMillis(),
    val tokens: Int = 0,
    val tokPerSec: Float = 0f,
    val error: Boolean = false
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
    val summarizedCount: Int = 0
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

    init {
        reload()
    }

    fun reload() {
        val loaded = dir.listFiles { f -> f.extension == "json" }
            ?.mapNotNull { f -> runCatching { json.decodeFromString<ChatSession>(f.readText()) }.getOrNull() }
            ?: emptyList()
        _sessions.value = loaded.sortedByDescending { it.updatedAt }
    }

    fun save(session: ChatSession) {
        runCatching {
            val updated = session.copy(updatedAt = System.currentTimeMillis())
            val target = File(dir, "${updated.id}.json")
            val tmp = File(dir, "${updated.id}.tmp")
            tmp.writeText(json.encodeToString(ChatSession.serializer(), updated))
            if (target.exists()) target.delete()
            tmp.renameTo(target)
            val rest = _sessions.value.filterNot { it.id == updated.id }
            _sessions.value = (listOf(updated) + rest).sortedByDescending { it.updatedAt }
        }
    }

    fun load(id: String): ChatSession? = _sessions.value.firstOrNull { it.id == id }
        ?: dir.listFiles { f -> f.name == "$id.json" }
            ?.firstOrNull()
            ?.let { runCatching { json.decodeFromString<ChatSession>(it.readText()) }.getOrNull() }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
        _sessions.value = _sessions.value.filterNot { it.id == id }
    }

    fun create(systemPrompt: String): ChatSession =
        ChatSession(systemPrompt = systemPrompt)

    fun titleFrom(text: String): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= 42) clean.ifBlank { "Новый чат" } else clean.take(40).trimEnd() + "…"
    }
}

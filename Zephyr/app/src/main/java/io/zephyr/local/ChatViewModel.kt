package io.zephyr.local

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.zephyr.local.data.Attachment
import io.zephyr.local.data.ChatMessage
import io.zephyr.local.data.ChatSession
import io.zephyr.local.data.FileIngest
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.engine.ReasoningParser
import io.zephyr.local.engine.ToolCallParser
import io.zephyr.local.data.ToolEvent
import io.zephyr.local.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

data class ChatUiState(
    val session: ChatSession = ChatSession(),
    val generating: Boolean = false,
    val ingesting: Boolean = false,
    val liveContent: String = "",
    val liveThinking: String = "",
    val liveTools: List<ToolEvent> = emptyList(),
    val currentTool: String? = null,
    val engineReady: Boolean = false,
    val engineLoading: Boolean = false,
    val contextMax: Int = 0,
    val contextUsed: Int = 0,
    val tokensPerSec: Float = 0f,
    val compacting: Boolean = false,
    val error: String? = null
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val container = (app as ZephyrApp).container
    private val prefs = container.prefs
    private val store = container.chatStore
    private val engine = container.engine
    private val toolDispatcher = container.tools

    private val _ui = MutableStateFlow(ChatUiState())
    val ui: StateFlow<ChatUiState> = _ui.asStateFlow()

    private var genJob: Job? = null
    private var compactionJob: Job? = null

    @Volatile
    private var stopRequested = false

    init {
        AppLog.lifecycle("ChatViewModel", "init")
        val session = runCatching {
            prefs.lastChatId?.let { store.load(it) }
                ?: store.sessions.value.firstOrNull()
                ?: ChatSession(systemPrompt = prefs.systemPrompt)
        }.getOrElse { t ->
            AppLog.log("ChatViewModel", "восстановление чата сорвалось — новый чат", t)
            ChatSession(systemPrompt = prefs.systemPrompt)
        }
        _ui.value = ChatUiState(
            session = session,
            engineReady = engine.isLoaded,
            contextMax = engine.contextSize
        )
        AppLog.log("ChatViewModel", "чат восстановлен: ${session.id}, сообщений ${session.messages.size}")
        viewModelScope.launch {
            runCatching { ensureEngine() }
                .onFailure { AppLog.log("ChatViewModel", "ensureEngine сорвался", it) }
        }
    }

    fun refreshEngine() {
        viewModelScope.launch { ensureEngine() }
    }

    private suspend fun ensureEngine(): Boolean {
        if (engine.isLoaded) {
            _ui.update { it.copy(engineReady = true, contextMax = engine.contextSize) }
            return true
        }
        val spec = ModelCatalog.find(prefs.selectedModelId) ?: ModelCatalog.starter
        if (!container.downloader.fileFor(spec.id).exists()) {
            _ui.update { it.copy(engineReady = false, engineLoading = false) }
            return false
        }
        _ui.update { it.copy(engineLoading = true, error = null) }
        val ok = withContext(Dispatchers.IO) { container.loadModel(spec) }
        _ui.update {
            it.copy(
                engineLoading = false,
                engineReady = ok,
                contextMax = engine.contextSize,
                error = if (ok) null else "Не удалось загрузить модель"
            )
        }
        return ok
    }

    fun send(text: String, uris: List<Uri> = emptyList()) {
        val state = _ui.value
        if (state.generating || state.ingesting) return
        genJob = viewModelScope.launch {
            // A background memory compaction must not fight over the native context.
            compactionJob?.cancel()
            if (engine.isBusy) {
                engine.stop()
                withTimeoutOrNull(4000) {
                    while (engine.isBusy) delay(60)
                }
            }
            val attachments: List<Attachment> = if (uris.isEmpty()) emptyList() else {
                _ui.update { it.copy(ingesting = true) }
                uris.mapNotNull { uri ->
                    runCatching { FileIngest.ingest(getApplication(), uri) }.getOrNull()
                }
            }
            _ui.update { it.copy(ingesting = false) }

            val cleanText = text.trim()
            val content = buildUserContent(cleanText, attachments)
            if (content.isBlank()) return@launch

            var session = _ui.value.session
            val userMessage = ChatMessage(
                role = "user",
                text = cleanText.ifBlank { attachments.firstOrNull()?.name ?: "Вложение" },
                attachments = attachments
            )
            session = session.copy(messages = session.messages + userMessage)
            if (session.messages.count { it.role == "user" } == 1) {
                session = session.copy(title = store.titleFrom(userMessage.text))
            }
            if (session.systemPrompt.isBlank()) session = session.copy(systemPrompt = prefs.systemPrompt)
            store.save(session)
            prefs.lastChatId = session.id

            _ui.update {
                it.copy(
                    session = session,
                    generating = true,
                    liveContent = "",
                    liveThinking = "",
                    liveTools = emptyList(),
                    currentTool = null,
                    error = null,
                    tokensPerSec = 0f
                )
            }
            try {
                generate(session, content)
            } catch (t: Throwable) {
                _ui.update {
                    it.copy(
                        generating = false,
                        liveContent = "",
                        liveThinking = "",
                        liveTools = emptyList(),
                        currentTool = null,
                        error = t.message ?: "Ошибка генерации"
                    )
                }
            }
        }
    }

    private suspend fun generate(session: ChatSession, userContent: String) {
        if (!ensureEngine()) {
            _ui.update { it.copy(generating = false, error = "Сначала скачайте модель в магазине") }
            return
        }
        stopRequested = false
        val spec = ModelCatalog.find(prefs.selectedModelId) ?: ModelCatalog.starter
        val ctx = engine.contextSize.coerceAtLeast(2048)
        val startInThinking = spec.reasoning

        val history = mutableListOf<Pair<String, String>>()
        session.messages.drop(session.summarizedCount).dropLast(1).forEach { m ->
            when (m.role) {
                "user" -> history += "user" to promptContent(m)
                "assistant" -> if (m.text.isNotBlank()) history += "assistant" to m.text
            }
        }
        history += "user" to userContent

        val toolEvents = mutableListOf<ToolEvent>()
        val content = StringBuilder()
        val thinking = StringBuilder()
        var generatedTotal = 0
        var elapsedTotal = 0L
        var round = 0
        var finalError: String? = null

        try {
            while (round <= 3) {
                val system = buildSystemBlock(session, spec)
                val promptBudget = if (prefs.maxTokens > 0) ctx - prefs.maxTokens else ctx - 96
                val (prompt, promptTokens) = buildPrompt(system, history, promptBudget.coerceAtLeast(192))
                _ui.update { it.copy(contextUsed = promptTokens, contextMax = ctx) }

                val maxNew = if (prefs.maxTokens > 0) {
                    prefs.maxTokens.coerceAtMost(ctx - promptTokens - 8).coerceAtLeast(32)
                } else {
                    (ctx - promptTokens - 8).coerceAtLeast(32)
                }

                val parser = ReasoningParser(startInThinking)
                val raw = StringBuilder()
                var lastEmit = 0L

                val stats = withContext(Dispatchers.Default) {
                    engine.generate(
                        prompt = prompt,
                        maxTokens = maxNew,
                        temperature = prefs.temperature,
                        topK = 40,
                        topP = 0.95f,
                        repeatPenalty = 1.08f
                    ) { token ->
                        raw.append(token)
                        val delta = parser.feed(token)
                        if (delta.content.isNotEmpty()) content.append(delta.content)
                        if (delta.thinking.isNotEmpty()) thinking.append(delta.thinking)
                        val now = System.currentTimeMillis()
                        if (now - lastEmit > 70L) {
                            lastEmit = now
                            _ui.update {
                                it.copy(
                                    liveContent = content.toString(),
                                    liveThinking = thinking.toString()
                                )
                            }
                        }
                    }
                }

                val tail = parser.finish()
                content.append(tail.content)
                thinking.append(tail.thinking)

                if (stats == null) {
                    if (stopRequested) break
                    if (round == 0) throw IllegalStateException("Движок не смог начать генерацию")
                    break
                }

                generatedTotal += stats.generatedTokens
                elapsedTotal += stats.elapsedMs
                val tps = if (elapsedTotal > 0) generatedTotal * 1000f / elapsedTotal else 0f
                _ui.update {
                    it.copy(
                        liveContent = content.toString(),
                        liveThinking = thinking.toString(),
                        tokensPerSec = tps
                    )
                }

                val calls = if (prefs.toolsEnabled && !stopRequested) {
                    ToolCallParser.extract(raw.toString())
                } else {
                    emptyList()
                }
                if (calls.isEmpty() || round == 3 || stopRequested) break

                val results = StringBuilder()
                for (call in calls) {
                    _ui.update { it.copy(currentTool = toolLabel(call.name)) }
                    val outcome = toolDispatcher.execute(call.name, call.args)
                    val event = ToolEvent(
                        name = call.name,
                        args = call.args.toString(),
                        result = outcome.output,
                        durationMs = outcome.durationMs,
                        ok = outcome.ok
                    )
                    toolEvents += event
                    _ui.update { it.copy(liveTools = toolEvents.toList()) }
                    results.append("\n[").append(call.name).append("] ")
                        .append(if (outcome.ok) "OK" else "ОШИБКА")
                        .append(" за ").append(outcome.durationMs).append(" мс\n")
                        .append(outcome.output.take(6000)).append("\n")
                }
                _ui.update { it.copy(currentTool = null) }

                history += "assistant" to ToolCallParser.stripToolBlocks(raw.toString())
                history += "user" to "Результаты инструментов:$results"
                content.append("\n\n")
                thinking.append("\n")
                _ui.update { it.copy(liveContent = content.toString(), liveThinking = thinking.toString()) }
                round++
            }

            val finalContent = ToolCallParser.stripToolBlocks(content.toString()).trim()
            val finalThinking = thinking.toString().trim()
            val tps = if (elapsedTotal > 0) generatedTotal * 1000f / elapsedTotal else 0f

            if (finalContent.isBlank() && toolEvents.isEmpty()) {
                finalError = "Модель не вернула текст"
            }

            val assistant = ChatMessage(
                role = "assistant",
                text = if (finalContent.isBlank() && finalError != null) finalError else finalContent,
                thinking = finalThinking,
                tools = toolEvents,
                tokens = generatedTotal,
                tokPerSec = tps,
                error = finalContent.isBlank() && finalError != null
            )
            val latest = _ui.value.session
            val updated = latest.copy(messages = latest.messages + assistant)
            store.save(updated)
            _ui.update {
                it.copy(
                    session = updated,
                    generating = false,
                    liveContent = "",
                    liveThinking = "",
                    liveTools = emptyList(),
                    currentTool = null,
                    tokensPerSec = tps,
                    error = finalError
                )
            }
            if (prefs.memoryEnabled) launchCompaction(updated)
        } catch (t: Throwable) {
            val message = t.message ?: "Ошибка генерации"
            val latest = _ui.value.session
            val updated = latest.copy(
                messages = latest.messages + ChatMessage(role = "assistant", text = message, error = true)
            )
            store.save(updated)
            _ui.update {
                it.copy(
                    session = updated,
                    generating = false,
                    liveContent = "",
                    liveThinking = "",
                    liveTools = emptyList(),
                    currentTool = null,
                    error = message
                )
            }
        }
    }

    fun stop() {
        stopRequested = true
        engine.stop()
        compactionJob?.cancel()
    }

    fun newChat() {
        stop()
        val session = ChatSession(systemPrompt = prefs.systemPrompt)
        prefs.lastChatId = null
        _ui.value = ChatUiState(
            session = session,
            engineReady = engine.isLoaded,
            contextMax = engine.contextSize
        )
    }

    fun openChat(id: String) {
        stop()
        val session = store.load(id) ?: return
        prefs.lastChatId = id
        _ui.value = ChatUiState(
            session = session,
            engineReady = engine.isLoaded,
            contextMax = engine.contextSize
        )
    }

    fun deleteChat(id: String) {
        store.delete(id)
        if (_ui.value.session.id == id) newChat()
    }

    fun clearError() {
        _ui.update { it.copy(error = null) }
    }

    private fun buildUserContent(text: String, attachments: List<Attachment>): String {
        if (attachments.isEmpty()) return text.take(20_000)
        return buildString {
            if (text.isNotBlank()) append(text).append("\n\n")
            attachments.forEach { a ->
                append("[Вложение: ").append(a.name).append("]\n")
                append(a.text.take(8000)).append("\n\n")
            }
        }.take(24_000)
    }

    private fun promptContent(message: ChatMessage): String {
        if (message.attachments.isEmpty()) return message.text
        return buildString {
            append(message.text)
            message.attachments.forEach { a ->
                append("\n\n[Вложение: ").append(a.name).append("]\n").append(a.text.take(8000))
            }
        }.take(24_000)
    }

    private fun buildSystemBlock(session: ChatSession, spec: ModelSpec): String {
        val hw = container.hardware
        val dateFormat = SimpleDateFormat("d MMMM yyyy, HH:mm", Locale("ru"))
        return buildString {
            append(session.systemPrompt.ifBlank { prefs.systemPrompt })
            append("\n\n[Устройство] ").append(hw.summary)
            append(". Модель: ").append(spec.name)
            append(". Сейчас: ").append(dateFormat.format(Date())).append(".")
            if (prefs.memoryEnabled && session.memory.isNotBlank()) {
                append("\n\n[Долговременная память]\n").append(session.memory)
            }
            if (prefs.toolsEnabled) {
                append("\n\n[Инструменты] Ты можешь вызывать инструменты. Формат строго такой:\n")
                append("<tool_call>{\"tool\":\"имя\",\"args\":{...}}</tool_call>\n")
                append("После вызова придёт результат, затем продолжи ответ пользователю.\n")
                append("Не выдумывай результаты инструментов. Схемы:\n")
                append(toolDispatcher.schemas)
            }
        }
    }

    private fun buildPrompt(
        system: String,
        history: MutableList<Pair<String, String>>,
        budget: Int
    ): Pair<String, Int> {
        var start = 0
        var text = ""
        var tokens = 0
        while (true) {
            val slice = history.subList(start, history.size).toList()
            val messages = listOf("system" to system) + slice
            text = formatChat(messages)
            tokens = engine.countTokens(text)
            if (tokens <= budget || start >= history.size - 1) break
            start = (start + 2).coerceAtMost(history.size - 1)
        }
        if (tokens > budget) {
            // Last resort: shrink the newest message so the system prompt survives.
            val last = history.last()
            val keep = (last.second.length * budget.toFloat() / tokens.toFloat() * 0.82f)
                .toInt()
                .coerceIn(200, last.second.length)
            val shortened = listOf("system" to system, last.first to last.second.take(keep))
            text = formatChat(shortened)
            tokens = engine.countTokens(text)
        }
        return text to tokens
    }

    private fun formatChat(messages: List<Pair<String, String>>): String {
        val templated = engine.applyChatTemplate(messages, true)
        if (!templated.isNullOrBlank()) return templated
        return buildString {
            messages.forEach { (role, text) ->
                append("<|im_start|>").append(role).append('\n')
                append(text).append("<|im_end|>\n")
            }
            append("<|im_start|>assistant\n")
        }
    }

    private fun launchCompaction(session: ChatSession) {
        compactionJob?.cancel()
        compactionJob = viewModelScope.launch(Dispatchers.Default) {
            if (!prefs.memoryEnabled || !engine.isLoaded || _ui.value.generating) return@launch
            val kept = session.messages.drop(session.summarizedCount)
            val approxTokens = kept.sumOf { it.text.length + it.thinking.length } / 3
            if (approxTokens < engine.contextSize * 0.55) return@launch
            val toSummarize = kept.dropLast(6)
            if (toSummarize.isEmpty()) return@launch

            _ui.update { it.copy(compacting = true) }
            val dialogue = toSummarize.joinToString("\n") { m ->
                "${m.role}: ${m.text.take(1500)}"
            }
            val userBlock = buildString {
                if (session.memory.isNotBlank()) {
                    append("Уже известно:\n").append(session.memory.take(1800)).append("\n\n")
                }
                append("Новые сообщения:\n").append(dialogue.take(6000))
            }
            val prompt = formatChat(
                listOf(
                    "system" to "Ты сжимаешь диалог в долговременную память. Выпиши только ключевые факты, " +
                        "договорённости, имена, числа и незакрытые задачи. Без вступлений и markdown.",
                    "user" to userBlock
                )
            )
            val summary = StringBuilder()
            val stats = engine.generate(prompt, 300, 0.2f, 40, 0.9f, 1.05f) { summary.append(it) }
            val text = summary.toString().trim()
            if (stats != null && text.isNotBlank() && _ui.value.session.id == session.id) {
                val merged = (session.memory + "\n" + text).trim().takeLast(5000)
                val updated = _ui.value.session.copy(
                    memory = merged,
                    summarizedCount = session.summarizedCount + toSummarize.size
                )
                store.save(updated)
                _ui.update { it.copy(session = updated, compacting = false) }
            } else {
                _ui.update { it.copy(compacting = false) }
            }
        }
    }

    private fun toolLabel(name: String): String = when (name) {
        "web_search" -> "Ищу в интернете"
        "web_fetch" -> "Открываю страницу"
        "file_read" -> "Читаю файл"
        "file_write" -> "Пишу файл"
        "file_list" -> "Смотрю папку"
        "file_delete" -> "Удаляю файл"
        "file_find" -> "Ищу файл"
        "shell" -> "Выполняю команду"
        "calc" -> "Считаю"
        "now" -> "Смотрю время"
        else -> name
    }

    override fun onCleared() {
        super.onCleared()
        AppLog.lifecycle("ChatViewModel", "onCleared")
        engine.stop()
        genJob?.cancel()
    }
}

package io.zephyr.local

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.zephyr.local.data.Attachment
import io.zephyr.local.data.AppLog
import io.zephyr.local.data.ChatMessage
import io.zephyr.local.data.ChatSession
import io.zephyr.local.data.FileIngest
import io.zephyr.local.data.Folders
import io.zephyr.local.data.MemoryNotes
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.Prefs
import io.zephyr.local.data.Presets
import io.zephyr.local.data.PromptTemplate
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.engine.ReasoningParser
import io.zephyr.local.engine.ToolCallParser
import io.zephyr.local.engine.ToolOutcome
import io.zephyr.local.data.ToolEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max

data class ChatUiState(
    val session: ChatSession = ChatSession(),
    val generating: Boolean = false,
    val ingesting: Boolean = false,
    val liveContent: String = "",
    val liveThinking: String = "",
    /** Elapsed thought time while the answer is still streaming. */
    val liveThinkingMs: Long = 0L,
    val liveTools: List<ToolEvent> = emptyList(),
    val currentTool: String? = null,
    val engineReady: Boolean = false,
    val engineLoading: Boolean = false,
    val contextMax: Int = 0,
    val contextUsed: Int = 0,
    val tokensPerSec: Float = 0f,
    val thinkingEnabled: Boolean = false,
    val compacting: Boolean = false,
    val error: String? = null,
    val presetId: String = Presets.DEFAULT_ID,
    val templateId: String? = null,
    val templateTitle: String? = null
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val container = (app as LumenApp).container
    private val prefs = container.prefs
    private val store = container.chatStore
    private val engine = container.engine
    private val toolDispatcher = container.tools

    private val _ui = MutableStateFlow(ChatUiState())
    val ui: StateFlow<ChatUiState> = _ui.asStateFlow()

    private var genJob: Job? = null
    private var compactionJob: Job? = null
    private var activeTemplate: PromptTemplate? = null
    private val loadMutex = Mutex()

    @Volatile
    private var stopRequested = false

    /** Tokens produced in the current native call, for the "stopped after N" log line. */
    @Volatile
    private var liveGenerated = 0

    /** Cached chat-template probe: does the template pre-open a thought block? */
    @Volatile
    private var templateProbeKey: String = ""

    @Volatile
    private var templateProbeValue: Boolean = false

    init {
        val session = prefs.lastChatId?.let { store.load(it) }
            ?: store.sessions.value.firstOrNull()
            ?: ChatSession(systemPrompt = prefs.userSystemPrompt)
        _ui.value = idleState(session)
    }

    private fun idleState(session: ChatSession): ChatUiState = ChatUiState(
        session = session,
        engineReady = engine.isLoaded,
        contextMax = engine.contextSize,
        thinkingEnabled = thinkingFor(container.selectedSpec()),
        presetId = Presets.byId(prefs.presetId).id,
        templateId = activeTemplate?.id,
        templateTitle = activeTemplate?.title
    )

    /** Active response style preset; persisted globally and applied to the next turn. */
    fun setPreset(id: String) {
        val preset = Presets.byId(id)
        prefs.presetId = preset.id
        _ui.update { it.copy(presetId = preset.id) }
    }

    /** Applies a prompt template addon to the current chat; `null` clears it. */
    fun applyTemplate(template: PromptTemplate?) {
        activeTemplate = template
        _ui.update { it.copy(templateId = template?.id, templateTitle = template?.title) }
    }

    /** Ids of templates currently available (built-in + custom), used by the chat picker. */
    fun availableTemplates(): List<PromptTemplate> = prefs.allPromptTemplates()

    /** «Мысли» default: on for reasoning models, off otherwise; user override wins. */
    private fun thinkingFor(spec: ModelSpec): Boolean =
        prefs.thinkingChoice(spec.id) ?: spec.reasoning

    /** Toggle from the chat drawer. Persisted per model, not globally. */
    fun setThinking(enabled: Boolean) {
        val spec = container.selectedSpec()
        prefs.setThinkingChoice(spec.id, enabled)
        _ui.update { it.copy(thinkingEnabled = enabled) }
    }

    fun refreshEngine() {
        viewModelScope.launch { ensureEngine() }
    }

    /** Re-syncs UI flags after the selected model changed or was deleted. */
    fun refreshSelectedModel() {
        val spec = container.selectedSpec()
        val ready = engine.isLoaded && engine.contextSize > 0 &&
            container.loadedModelId == spec.id && container.loadedQuant == spec.quant
        _ui.update {
            it.copy(
                engineReady = ready,
                contextMax = engine.contextSize,
                thinkingEnabled = thinkingFor(spec)
            )
        }
    }

    private suspend fun ensureEngine(): Boolean = loadMutex.withLock {
        val spec = container.selectedSpec()
        // A different model may already be resident: swap it instead of reusing it.
        if (engine.isLoaded && engine.contextSize > 0 &&
            container.loadedModelId == spec.id && container.loadedQuant == spec.quant
        ) {
            _ui.update {
                it.copy(
                    engineReady = true,
                    contextMax = engine.contextSize,
                    thinkingEnabled = thinkingFor(spec)
                )
            }
            return true
        }
        if (!container.downloader.isInstalled(spec)) {
            val file = container.downloader.fileFor(spec.id)
            AppLog.log(
                "[Load] ${spec.name}: файл не готов — ${file.absolutePath}, " +
                    "${file.length()} Б, sidecar=${container.downloader.installedQuant(spec.id) ?: "нет"}"
            )
            _ui.update {
                it.copy(
                    engineReady = false,
                    engineLoading = false,
                    error = "Модель «${spec.name}» не скачана. Откройте магазин и скачайте её."
                )
            }
            return false
        }
        _ui.update { it.copy(engineLoading = true, error = null) }
        val ok = loadWithFallback(spec)
        if (!ok) {
            AppLog.log(
                "[Load] не удалось загрузить ${spec.name}: " +
                    (engine.lastError ?: "причина неизвестна; подробности в logcat LumenLLM")
            )
        }
        _ui.update {
            it.copy(
                engineLoading = false,
                engineReady = ok,
                contextMax = engine.contextSize,
                thinkingEnabled = thinkingFor(spec),
                error = if (ok) null else
                    "Не удалось загрузить «${spec.name}». Попробуйте модель поменьше или перезапустите приложение."
            )
        }
        return ok
    }

    /**
     * Loads the model with the largest context that works, stepping down to 4K
     * and 2K before giving up. A device that ran out of memory once used to lock
     * the chat forever ("модель не отвечает"); now it degrades the window instead.
     */
    private suspend fun loadWithFallback(spec: ModelSpec): Boolean = withContext(Dispatchers.IO) {
        if (container.loadModel(spec) && engine.isLoaded && engine.contextSize > 0) {
            return@withContext true
        }
        for (ctx in intArrayOf(4096, 2048)) {
            container.unload()
            if (container.loadModel(spec, ctx) && engine.isLoaded && engine.contextSize > 0) {
                AppLog.log("[Load] ${spec.name}: загружено с меньшим контекстом $ctx")
                return@withContext true
            }
        }
        false
    }

    /** Hard restart after a native call returned null: unload, then reload. */
    private suspend fun restartEngine(spec: ModelSpec, preferredCtx: Int): Boolean =
        withContext(Dispatchers.IO) {
            container.unload()
            val attempts = listOf(preferredCtx, 4096, 2048)
                .filter { it >= 2048 }
                .distinct()
            for (ctx in attempts) {
                if (container.loadModel(spec, ctx) && engine.isLoaded && engine.contextSize > 0) {
                    AppLog.log("[Load] движок перезапущен · ctx=$ctx")
                    return@withContext true
                }
            }
            false
        }

    /** True when the model's chat template already opens the thought block. */
    private fun templateOpensThinking(spec: ModelSpec): Boolean {
        val key = "${spec.id}:${spec.quant}"
        if (templateProbeKey == key) return templateProbeValue
        val sample = engine.applyChatTemplate(
            listOf("system" to "s", "user" to "u"),
            true
        ).orEmpty()
        val tail = sample.takeLast(400).lowercase()
        val opens = tail.contains("<think") ||
            tail.contains("<|channel|>analysis") ||
            tail.contains("<|start|>assistant<|channel|>analysis")
        templateProbeKey = key
        templateProbeValue = opens
        return opens
    }

    /**
     * Queues a message for generation. Returns `false` only when the draft cannot
     * be accepted, so the composer can keep the text instead of losing it.
     */
    fun send(text: String, uris: List<Uri> = emptyList()): Boolean {
        val state = _ui.value
        if (state.generating || state.ingesting) return false
        val cleanText = text.trim()
        if (cleanText.isBlank() && uris.isEmpty()) return false
        // Reset before any suspend point: a Stop tap during loading/ingestion wins.
        stopRequested = false
        val originId = state.session.id
        // A background memory pass must not fight over the native context when
        // the user sends the next message. Stop it proactively instead of
        // blocking the new request for seconds.
        val hadCompaction = compactionJob?.isActive == true
        compactionJob?.cancel()
        compactionJob = null
        genJob = viewModelScope.launch {
            if (hadCompaction && engine.isBusy) {
                AppLog.log("[Mem] останавливаю фоновое обновление памяти перед новым запросом")
                engine.stop()
                withTimeoutOrNull(1600) {
                    while (engine.isBusy) delay(25)
                }
            }
            if (engine.isBusy) {
                engine.stop()
                withTimeoutOrNull(4000) {
                    while (engine.isBusy) delay(60)
                }
                if (engine.isBusy) {
                    _ui.update {
                        it.copy(
                            generating = false,
                            ingesting = false,
                            error = "Модель ещё завершает предыдущую задачу. Попробуйте ещё раз через пару секунд."
                        )
                    }
                    return@launch
                }
            }
            val attachments: List<Attachment> = if (uris.isEmpty()) emptyList() else {
                _ui.update { it.copy(ingesting = true) }
                uris.mapNotNull { uri ->
                    runCatching { FileIngest.ingest(getApplication(), uri) }.getOrNull()
                }
            }
            _ui.update { it.copy(ingesting = false) }
            if (stopRequested) {
                _ui.update { it.copy(generating = false) }
                return@launch
            }

            val content = buildUserContent(cleanText, attachments)
            if (content.isBlank()) {
                _ui.update {
                    it.copy(
                        generating = false,
                        error = if (uris.isNotEmpty()) "Не удалось прочитать вложения. Попробуйте другой файл." else null
                    )
                }
                return@launch
            }
            if (_ui.value.session.id != originId) return@launch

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
            if (session.systemPrompt.isBlank()) session = session.copy(systemPrompt = prefs.userSystemPrompt)
            if (prefs.memoryEnabled) {
                val facts = MemoryNotes.extractUserFacts(userMessage.text)
                if (facts.isNotEmpty()) {
                    val nextSessionMemory = MemoryNotes.merge(session.memory, facts)
                    val nextGlobalMemory = MemoryNotes.merge(prefs.globalMemory, facts)
                    if (nextSessionMemory != session.memory) {
                        session = session.copy(memory = nextSessionMemory)
                    }
                    if (nextGlobalMemory != prefs.globalMemory) prefs.globalMemory = nextGlobalMemory
                    AppLog.log("[Mem] сохранены факты: ${facts.joinToString("; ").take(240)}")
                }
            }
            store.save(session)
            if (_ui.value.session.id != originId || stopRequested) return@launch
            prefs.lastChatId = session.id

            _ui.update {
                it.copy(
                    session = session,
                    generating = true,
                    liveContent = "",
                    liveThinking = "",
                    liveThinkingMs = 0L,
                    liveTools = emptyList(),
                    currentTool = null,
                    error = null,
                    tokensPerSec = 0f
                )
            }
            try {
                generate(session, content)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (_ui.value.session.id != session.id) return@launch
                AppLog.error("[Gen] ошибка вне цикла генерации: ${t.message ?: t.javaClass.simpleName}", t)
                _ui.update {
                    it.copy(
                        generating = false,
                        liveContent = "",
                        liveThinking = "",
                        liveThinkingMs = 0L,
                        liveTools = emptyList(),
                        currentTool = null,
                        error = t.message ?: "Ошибка генерации"
                    )
                }
            }
        }
        return true
    }

    private suspend fun generate(session: ChatSession, userContent: String) {
        if (!ensureEngine()) {
            // ensureEngine already wrote a precise message (not downloaded vs. failed
            // to load); keep it instead of replacing it with the generic hint.
            val message = _ui.value.error ?: "Модель не загружена."
            _ui.update { it.copy(generating = false, error = message) }
            return
        }
        if (stopRequested) {
            _ui.update { it.copy(generating = false) }
            return
        }
        liveGenerated = 0
        // Effective spec (auto/manual quant) so the prompt and logs match the file
        // that is actually loaded, not the raw Q4_K_M catalogue entry.
        val spec = container.selectedSpec()
        val ctx = engine.contextSize.coerceAtLeast(2048)
        val thinkingEnabled = thinkingFor(spec)
        // Reasoning models think inside their template block; ordinary models get
        // a separate short planning pass instead of a fake «Мысли» label.
        val preThink = thinkingEnabled && !spec.reasoning
        val startInThinking = spec.reasoning && thinkingEnabled
        val templateOpens = if (startInThinking) templateOpensThinking(spec) else false
        // Templates that do not open the block need a literal prefill, otherwise
        // the model answers immediately and the panel would stay empty.
        val thinkingPrefill = if (startInThinking && !templateOpens) "<think>" else ""
        // Thermal-aware thread count: MODERATE+ pulls workers out instead of
        // making the scheduler thrash the throttled big cluster.
        container.applyThermalThreads()

        // Deterministic file-creation intent: tiny local models often answer
        // "чемодан…" instead of calling file_write. The router extracts a real
        // file name and writes actual content, then shows the fixed confirmation.
        if (FileIntent.detect(userContent)) {
            generateFile(session, spec, userContent, thinkingEnabled)
            return
        }

        val history = mutableListOf<Pair<String, String>>()
        session.messages.drop(session.summarizedCount).dropLast(1).forEach { m ->
            when (m.role) {
                "user" -> history += "user" to promptContent(m)
                "assistant" -> if (m.text.isNotBlank()) history += "assistant" to m.text
            }
        }
        history += "user" to userContent

        val shortPrompt = userContent.trim().length <= 28
        // Calm sampling for short greetings unless the active preset overrides it.
        val preset = Presets.byId(_ui.value.presetId)
        val sampling = Presets.effectiveSampling(
            preset,
            if (shortPrompt) 0.7f else prefs.temperature
        )
        val effectiveTemp = sampling.temperature
        val effectiveTopP = sampling.topP
        val repeatPenalty = sampling.repeatPenalty

        AppLog.log(
            "[Gen] запрос · ${spec.name} · ${spec.quant} · ctx=$ctx · сообщений ${history.size} · " +
                "tools=${if (prefs.toolsEnabled) "on" else "off"} · " +
                "reasoning=${if (startInThinking) "on" else "off"} · " +
                "пресет=${preset.id} · температура $effectiveTemp"
        )

        val toolEvents = mutableListOf<ToolEvent>()
        val content = StringBuilder()
        val thinking = StringBuilder()
        var generatedTotal = 0
        var elapsedTotal = 0L
        var genMsTotal = 0L
        var promptTokensTotal = 0
        var promptMsTotal = 0L
        var promptDecodedTotal = 0
        var reusedTotal = 0
        var thinkStartedAt = 0L
        var thinkLastAt = 0L
        var round = 0
        var finalError: String? = null
        var textSinceTool = true
        // True when the last round stopped inside an unclosed thought block; the
        // buffered text is then promoted to the answer (see below).
        var endedInThinking = false
        // One automatic recovery per reply when a native call comes back null.
        var nativeRecovered = false
        // Set by the wall-clock watchdog. Declared outside the round loop so the
        // timeout can also suppress the forced final pass and produce an honest
        // answer instead of a second blocked native call.
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)

        fun updateLive() {
            val thinkMs = if (thinking.isNotBlank() && thinkStartedAt > 0L) {
                // While no visible answer exists the timer runs on the wall clock,
                // so «Думаю… N с» ticks even between tokens; once the answer
                // starts it freezes at the moment the last thought arrived.
                val ended = if (content.isNotBlank() && thinkLastAt > 0L) {
                    thinkLastAt
                } else {
                    System.currentTimeMillis()
                }
                (ended - thinkStartedAt).coerceAtLeast(1L)
            } else {
                0L
            }
            _ui.update {
                it.copy(
                    liveContent = content.toString(),
                    liveThinking = thinking.toString(),
                    liveThinkingMs = thinkMs
                )
            }
        }

        // The timer label has to tick even while the native call is silent
        // (prompt prefill), otherwise «Думаю…» looks frozen at 0 с.
        val thinkingTicker = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                if (thinkStartedAt > 0L && thinking.isNotEmpty() && content.isEmpty()) {
                    val ms = (System.currentTimeMillis() - thinkStartedAt).coerceAtLeast(1L)
                    _ui.update { it.copy(liveThinkingMs = ms) }
                }
            }
        }

        // Real pre-think pass for models that do not reason on their own. The
        // user asked for thoughts; instead of a fake label we run one short
        // planning generation and show exactly what the model produced. It is
        // skipped when there is nothing to plan (greetings) to keep them fast.
        if (preThink && !shortPrompt) {
            AppLog.log("[Gen] предварительное размышление: ${spec.name}")
            val planPrompt = withContext(Dispatchers.Default) {
                formatChat(
                    listOf(
                        "system" to (
                            "Ты — внутренний голос ассистента Lumen. Не отвечай пользователю. " +
                                "Коротко набросай план ответа: что нужно учесть и что сказать. " +
                                "2–5 коротких пунктов, по-русски, без markdown и без вступлений."
                            ),
                        "user" to userContent.take(2000)
                    )
                )
            }
            val planParser = ReasoningParser(false)
            val planWatchdog = viewModelScope.launch {
                delay(45_000L)
                if (engine.isBusy) {
                    AppLog.log("[Gen] watchdog предварительного размышления")
                    engine.stop()
                }
            }
            thinkStartedAt = System.currentTimeMillis()
            var lastPlanEmit = 0L
            try {
                withContext(Dispatchers.Default) {
                    engine.generate(
                        prompt = planPrompt,
                        maxTokens = 160,
                        temperature = 0.45f,
                        topK = 20,
                        topP = 0.85f,
                        repeatPenalty = 1.05f
                    ) { token ->
                        val delta = planParser.feed(token)
                        val add = delta.thinking.ifBlank { delta.content }
                        if (add.isNotBlank()) {
                            thinking.append(add)
                            thinkLastAt = System.currentTimeMillis()
                            val now = System.currentTimeMillis()
                            if (now - lastPlanEmit > 90L) {
                                lastPlanEmit = now
                                updateLive()
                            }
                        }
                    }
                }
            } finally {
                planWatchdog.cancel()
            }
            val planTail = planParser.finish()
            thinking.append(planTail.content).append(planTail.thinking)
            thinkLastAt = System.currentTimeMillis()
            updateLive()
            if (stopRequested) {
                thinkingTicker.cancel()
                _ui.update { it.copy(generating = false) }
                return
            }
        }

        try {
            while (round <= MAX_TOOL_ROUNDS) {
                // Last round and the forced-answer pass never expose tools, so the
                // model cannot end the conversation on a bare tool call. A short
                // greeting also skips the schema block: it is pure prefill cost and
                // slows "Привет" down for nothing.
                val toolsAllowed = prefs.toolsEnabled &&
                    round < MAX_TOOL_ROUNDS &&
                    (!shortPrompt || needsTools(userContent))
                val system = buildSystemBlock(session, toolsAllowed, startInThinking)
                // Keep a slice of the window free for the visible answer even when
                // the history is long; older turns are dropped/summarised instead.
                val reserve = (ctx / 8).coerceIn(512, 2048)
                val promptBudget = if (prefs.maxTokens > 0) {
                    ctx - prefs.maxTokens.coerceAtMost(ctx / 2) - 8
                } else {
                    ctx - reserve
                }
                // Token counting walks the whole history, so keep it off the main thread too.
                var (prompt, promptTokens) = withContext(Dispatchers.Default) {
                    buildPrompt(system, history, promptBudget.coerceAtLeast(192))
                }
                // Some reasoning templates do not open the block themselves; a
                // literal prefill puts the model straight into its thoughts.
                if (thinkingPrefill.isNotEmpty()) {
                    prompt += thinkingPrefill
                    promptTokens += 1
                }
                // Fresh round: only text produced after the latest tool result counts
                // as the final answer to the user.
                textSinceTool = false
                if (promptTokens > ctx * 0.90f) {
                    AppLog.log("[Gen] контекст почти заполнен: $promptTokens / $ctx — старые сообщения сокращены")
                }
                _ui.update { it.copy(contextUsed = promptTokens, contextMax = ctx) }

                // The old code let a confused model generate until the whole
                // context was full. Cap it: a greeting is a few dozen tokens,
                // a normal answer a couple of thousand at most.
                val hardCap = if (shortPrompt) 384 else 2048
                val maxNew = (if (prefs.maxTokens > 0) {
                    prefs.maxTokens.coerceAtMost(ctx - promptTokens - 8).coerceAtLeast(32)
                } else {
                    (ctx - promptTokens - 8).coerceAtLeast(32)
                }).coerceAtMost(hardCap)

                val parser = ReasoningParser(startInThinking)
                val raw = StringBuilder()
                var lastEmit = 0L
                // Roll-back point for a failed native call: partial text from a
                // crash is discarded before the single automatic retry.
                val contentAtRoundStart = content.length
                val thinkingAtRoundStart = thinking.length

                // Wall-clock watchdog: a native loop that ignores EOS can no
                // longer hold the phone for minutes. stop() flips the native
                // abort flag; the loop unwinds on the next token.
                val watchdog = viewModelScope.launch {
                    delay(if (shortPrompt) 45_000L else 180_000L)
                    if (engine.isBusy) {
                        timedOut.set(true)
                        AppLog.log("[Gen] watchdog: остановка после ${if (shortPrompt) 45 else 180} с")
                        engine.stop()
                    }
                }
                val stats = try {
                    withContext(Dispatchers.Default) {
                        liveGenerated = 0
                        engine.generate(
                            prompt = prompt,
                            maxTokens = maxNew,
                            temperature = effectiveTemp,
                            topK = 20,
                            topP = effectiveTopP,
                            repeatPenalty = repeatPenalty
                        ) { token ->
                            liveGenerated += 1
                            raw.append(token)
                            val delta = parser.feed(token)
                            if (delta.content.isNotEmpty()) {
                                content.append(delta.content)
                                textSinceTool = true
                            }
                            if (delta.thinking.isNotEmpty()) {
                                thinking.append(delta.thinking)
                                val nowThink = System.currentTimeMillis()
                                if (thinkStartedAt == 0L) thinkStartedAt = nowThink
                                thinkLastAt = nowThink
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 66L) {
                                lastEmit = now
                                updateLive()
                            }
                        }
                    }
                } finally {
                    watchdog.cancel()
                }

                val tail = parser.finish()
                content.append(tail.content)
                thinking.append(tail.thinking)
                if (tail.content.isNotBlank()) textSinceTool = true
                endedInThinking = parser.endedInThinking

                if (stats == null) {
                    if (stopRequested) break
                    if (timedOut.get()) {
                        finalError = "Модель не ответила за отведённое время. Попробуйте ещё раз."
                        AppLog.log("[Gen] watchdog сработал до первого токена — выходим без ошибки движка")
                        break
                    }
                    // A native null used to be fatal ("модель не отвечает"). One
                    // hard restart with the same prompt recovers most cases.
                    if (!nativeRecovered) {
                        nativeRecovered = true
                        AppLog.log("[Gen] nativeGenerate вернул null — перезапуск модели и повтор")
                        content.setLength(contentAtRoundStart)
                        thinking.setLength(thinkingAtRoundStart)
                        if (restartEngine(spec, ctx)) {
                            updateLive()
                            continue
                        }
                        AppLog.log("[Gen] перезапуск не помог: модель не загрузилась")
                    }
                    finalError = "Модель не отвечает. Перезапустите приложение или выберите модель поменьше."
                    break
                }

                generatedTotal += stats.generatedTokens
                genMsTotal += if (stats.genMs > 0) stats.genMs else stats.elapsedMs
                elapsedTotal += stats.elapsedMs
                promptTokensTotal += stats.promptTokens
                promptMsTotal += stats.promptMs
                promptDecodedTotal += stats.promptDecodedTokens
                reusedTotal += stats.reusedTokens
                // User-facing speed is generation-only; prompt ingestion is logged separately.
                val tps = if (genMsTotal > 0) generatedTotal * 1000f / genMsTotal else 0f
                AppLog.log(
                    "[Gen] prompt · round=$round · ${stats.promptTokens} ток · новых ${stats.promptDecodedTokens} · " +
                        "из кэша ${stats.reusedTokens} · ${stats.promptMs} мс · " +
                        "${formatTokensPerSec(stats.promptTokPerSec)} ток/с"
                )
                _ui.update {
                    it.copy(
                        liveContent = content.toString(),
                        liveThinking = thinking.toString(),
                        tokensPerSec = tps
                    )
                }

                if (timedOut.get()) {
                    // Keep the partial answer and stop cleanly; no tool round on a
                    // watchdog abort.
                    finalError = "Ответ остановлен: превышено время ожидания"
                    AppLog.log("[Gen] watchdog: генерация остановлена после ${stats.generatedTokens} токенов")
                    break
                }

                val calls = if (toolsAllowed && !stopRequested) {
                    ToolCallParser.extract(raw.toString())
                } else {
                    emptyList()
                }
                if (calls.isEmpty() || stopRequested) break

                val results = StringBuilder()
                for (call in calls) {
                    val eventId = UUID.randomUUID().toString()
                    val argsLine = call.args.toString()
                    val placeholder = ToolEvent(
                        id = eventId,
                        name = call.name,
                        args = argsLine,
                        result = "",
                        durationMs = 0,
                        ok = true,
                        running = true
                    )
                    toolEvents += placeholder
                    _ui.update {
                        it.copy(liveTools = toolEvents.toList(), currentTool = toolLabel(call.name))
                    }
                    AppLog.log("[Tool] → ${call.name} ${truncate(argsLine, 280)}")

                    val outcome = try {
                        toolDispatcher.execute(call.name, call.args)
                    } catch (t: Throwable) {
                        AppLog.error("[Tool] ${call.name} упал", t)
                        ToolOutcome(false, t.message ?: t.javaClass.simpleName, 0)
                    }

                    val index = toolEvents.indexOfLast { it.id == eventId }
                    if (index >= 0) {
                        toolEvents[index] = placeholder.copy(
                            result = outcome.output,
                            durationMs = outcome.durationMs,
                            ok = outcome.ok,
                            running = false
                        )
                    }
                    _ui.update { it.copy(liveTools = toolEvents.toList()) }
                    AppLog.log(
                        "[Tool] ${if (outcome.ok) "OK" else "FAIL"} ${call.name} · ${outcome.durationMs} мс · " +
                            "${outcome.output.length} симв · " +
                            truncate(outcome.output.replace('\n', ' '), 160)
                    )
                    results.append("\n[").append(call.name).append("] ")
                        .append(if (outcome.ok) "OK" else "ОШИБКА")
                        .append(" за ").append(outcome.durationMs).append(" мс\n")
                        .append(outcome.output.take(6000)).append("\n")
                }
                _ui.update { it.copy(currentTool = null) }

                // Feed back exactly what the model produced: the KV cache already holds
                // those tokens, so the next round only has to process the tool results.
                history += "assistant" to raw.toString()
                history += "user" to "Результаты инструментов:$results"
                content.append("\n\n")
                thinking.append("\n")
                // Any text produced before the tool call was a status line, not the
                // final answer. The next round has to produce the real reply.
                textSinceTool = false
                updateLive()
                round++
            }

            var finalContent = ToolCallParser.stripToolBlocks(content.toString()).trim()

            // A tool round can stop right after the call, leaving no user-facing text.
            // One extra tool-free pass forces a readable final answer. Even when the
            // model wrote a short status line before the call, that is not an answer:
            // textSinceTool stays false until new text arrives after the result.
            if ((finalContent.isBlank() || (toolEvents.isNotEmpty() && !textSinceTool)) &&
                !stopRequested && !timedOut.get()
            ) {
                AppLog.log("[Gen] после инструментов нет финального текста — принудительный финальный проход")
                val forcedStart = content.length
                // The forced pass must produce a plain answer: no thought block,
                // no tools. Otherwise a reasoning model leaks its plan into text.
                val system = buildSystemBlock(session, toolsAllowed = false, thinking = false)
                val extraHistory = (history + (
                    "user" to "Дай финальный ответ пользователю по-русски, кратко и по делу. " +
                        "Не вызывай инструменты. Скажи, что получилось и что делать дальше."
                    )).toMutableList()
                var (prompt, promptTokens) = withContext(Dispatchers.Default) {
                    buildPrompt(system, extraHistory, (ctx - (ctx / 8).coerceIn(512, 2048)).coerceAtLeast(192))
                }
                // A template that pre-opens the thought block would make the model
                // think again here; close it so the forced pass answers directly.
                if (startInThinking && templateOpens) {
                    prompt += "</think>\n"
                    promptTokens += 2
                }
                _ui.update { it.copy(contextUsed = promptTokens, contextMax = ctx) }
                val maxNew = (ctx - promptTokens - 8).coerceAtLeast(64).coerceAtMost(700)
                val parser = ReasoningParser(false)
                val forcedTimedOut = java.util.concurrent.atomic.AtomicBoolean(false)
                val forcedWatchdog = viewModelScope.launch {
                    delay(90_000L)
                    if (engine.isBusy) {
                        forcedTimedOut.set(true)
                        AppLog.log("[Gen] watchdog финального прохода: остановка через 90 с")
                        engine.stop()
                    }
                }
                var lastForcedEmit = 0L
                val stats = try {
                    withContext(Dispatchers.Default) {
                        engine.generate(prompt, maxNew, effectiveTemp, 20, effectiveTopP, repeatPenalty) { token ->
                            val delta = parser.feed(token)
                            if (delta.content.isNotEmpty()) {
                                content.append(delta.content)
                                textSinceTool = true
                            }
                            if (delta.thinking.isNotEmpty()) {
                                thinking.append(delta.thinking)
                                val nowThink = System.currentTimeMillis()
                                if (thinkStartedAt == 0L) thinkStartedAt = nowThink
                                thinkLastAt = nowThink
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastForcedEmit > 70L) {
                                lastForcedEmit = now
                                updateLive()
                            }
                        }
                    }
                } finally {
                    forcedWatchdog.cancel()
                }
                if (forcedTimedOut.get()) {
                    finalError = "Финальный ответ остановлен: превышено время ожидания"
                }
                val tail = parser.finish()
                content.append(tail.content)
                thinking.append(tail.thinking)
                if (tail.content.isNotBlank()) textSinceTool = true
                if (parser.endedInThinking) endedInThinking = true
                if (stats != null) {
                    generatedTotal += stats.generatedTokens
                    genMsTotal += if (stats.genMs > 0) stats.genMs else stats.elapsedMs
                    elapsedTotal += stats.elapsedMs
                    promptTokensTotal += stats.promptTokens
                    promptMsTotal += stats.promptMs
                    promptDecodedTotal += stats.promptDecodedTokens
                    reusedTotal += stats.reusedTokens
                }
                val forcedText = content.substring(forcedStart.coerceAtMost(content.length))
                val cleaned = ToolCallParser.stripToolBlocks(forcedText).trim()
                finalContent = cleaned
                updateLive()
            }

            // A prefill or a template edge can leave a bare thought tag at the
            // start of the visible answer; never show markup in the bubble.
            while (LEADING_THINK_TAG.containsMatchIn(finalContent)) {
                finalContent = LEADING_THINK_TAG.replace(finalContent, "").trim()
            }

            var finalThinking = thinking.toString().trim()
            var thinkMs = if (finalThinking.isNotBlank() && thinkStartedAt > 0L) {
                (thinkLastAt - thinkStartedAt).coerceAtLeast(1L)
            } else {
                0L
            }

            // A small model quite often starts a thought block and never emits
            // `</think>`: the whole reply then sits in `thinking` and the bubble
            // would look empty. Show that text as the answer instead of hiding it.
            if (finalContent.isBlank() && endedInThinking && finalThinking.isNotBlank() &&
                !stopRequested && !timedOut.get()
            ) {
                finalContent = ToolCallParser.stripToolBlocks(finalThinking).trim()
                finalThinking = ""
                thinkMs = 0L
            }

            if (finalContent.isBlank()) {
                finalContent = when {
                    timedOut.get() -> "Модель не ответила за отведённое время. Попробуйте ещё раз."
                    else -> fallbackFinalText(toolEvents, stopRequested)
                }
                finalError = when {
                    timedOut.get() -> "Превышено время ожидания"
                    toolEvents.isEmpty() && !stopRequested -> "Модель не вернула текст"
                    else -> null
                }
            }

            val tps = if (genMsTotal > 0) generatedTotal * 1000f / genMsTotal else 0f
            // Honest fallback: a reasoning model that answered without a thought
            // block gets a plain note, never a fake trace.
            if (finalThinking.isBlank() && spec.reasoning && thinkingEnabled &&
                finalContent.isNotBlank() && !stopRequested
            ) {
                finalThinking =
                    "Модель не выдала размышления — ответ сформирован сразу, без скрытых мыслей."
                thinkMs = 0L
            }
            // The one consolidated diagnostics line per reply. Prompt prefill and
            // decode are separate numbers; KV reuse, thermal state, battery saver
            // and the big-core clock make an unexpected tok/s drop explainable.
            AppLog.log(
                "[Gen] итог: prompt=$promptTokensTotal ток (${promptDecodedTotal} новых, " +
                    "$reusedTotal из кэша) за ${promptMsTotal} мс · " +
                    "decode=$generatedTotal ток за ${genMsTotal} мс · " +
                    "${formatTokensPerSec(tps)} ток/с · " +
                    "rounds=${round + 1} · tools=${toolEvents.size} · ${engine.diagnostics()}"
            )

            if (tps > 0f) container.recordActualSpeed(spec, tps)
            val assistant = ChatMessage(
                role = "assistant",
                text = finalContent,
                thinking = finalThinking,
                thinkingMs = thinkMs,
                tools = toolEvents,
                tokens = generatedTotal,
                tokPerSec = tps,
                error = finalError != null,
                model = spec.name
            )
            val current = _ui.value
            // The user may have switched chats or deleted this one while the
            // native call was unwinding; never write the old answer elsewhere.
            if (current.session.id != session.id || !current.generating) return
            val updated = current.session.copy(messages = current.session.messages + assistant)
            store.save(updated)
            val afterSave = _ui.value
            if (afterSave.session.id != session.id || !afterSave.generating) return
            prefs.lastChatId = updated.id
            _ui.update {
                it.copy(
                    session = updated,
                    generating = false,
                    liveContent = "",
                    liveThinking = "",
                    liveThinkingMs = 0L,
                    liveTools = emptyList(),
                    currentTool = null,
                    tokensPerSec = tps,
                    error = finalError
                )
            }
            if (prefs.memoryEnabled) launchCompaction(updated)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (stopRequested) {
                val cur = _ui.value
                if (cur.session.id == session.id) {
                    _ui.update {
                        it.copy(
                            generating = false,
                            liveContent = "",
                            liveThinking = "",
                            liveThinkingMs = 0L,
                            liveTools = emptyList(),
                            currentTool = null
                        )
                    }
                }
                return
            }
            if (_ui.value.session.id != session.id) return
            val message = t.message ?: "Ошибка генерации"
            AppLog.error("[Gen] ошибка генерации: $message", t)
            val latest = _ui.value.session
            val updated = latest.copy(
                messages = latest.messages + ChatMessage(
                    role = "assistant",
                    text = message,
                    error = true,
                    model = spec.name
                )
            )
            store.save(updated)
            val afterSave = _ui.value
            if (afterSave.session.id != session.id) return
            prefs.lastChatId = updated.id
            _ui.update {
                it.copy(
                    session = updated,
                    generating = false,
                    liveContent = "",
                    liveThinking = "",
                    liveThinkingMs = 0L,
                    liveTools = emptyList(),
                    currentTool = null,
                    error = message
                )
            }
        } finally {
            thinkingTicker.cancel()
        }
    }

    /**
     * Deterministic file-creation path. A 0.5B model rarely emits a valid
     * `file_write` call, so the request is turned into a name/description with a
     * tiny grammar, the content is generated normally, and the file is written
     * into the real `/workspace`. The confirmation text is fixed, so the user
     * always gets the same actionable sentence plus a file chip.
     */
    private suspend fun generateFile(
        session: ChatSession,
        spec: ModelSpec,
        request: String,
        thinkingEnabled: Boolean
    ) {
        try {
            val grammar = """
                root ::= "{\"name\":\"" name "\",\"description\":\"" desc "\"}"
                name ::= [a-zA-Z0-9._-]{1,40}
                desc ::= [^"\\\n]{0,160}
            """.trimIndent()
            val metaPrompt = formatChat(
                listOf(
                    "system" to "Ты извлекаешь имя и краткое описание файла. Ответ строго JSON без пояснений.",
                    "user" to "Просьба: ${request.take(1500)}"
                )
            )
            val rawMeta = runCatching {
                engine.generateGrammar(metaPrompt, grammar, maxChars = 280, maxTokens = 72)
            }.getOrNull()
            val meta = parseFileMeta(rawMeta)
            val detectedExt = FileIntent.detectLanguage(request)
            val ext = detectedExt ?: if (FileIntent.wantsCode(request)) "py" else "txt"
            var name = sanitizeFileName(meta?.first ?: FileIntent.fallbackName(request), ext)
            if (detectedExt != null && !name.lowercase().endsWith(".$detectedExt")) {
                name = name.substringBeforeLast('.', name) + ".$detectedExt"
            }
            val description = meta?.second?.takeIf { it.isNotBlank() } ?: request.take(600)
            val kind = FileIntent.describeKind(ext)
            val isCode = FileIntent.isCodeRequest(request, ext)

            val contentPrompt = formatChat(
                listOf(
                    "system" to (
                        "Ты пишешь содержимое файла ($kind). " +
                            if (isCode) {
                                "Верни полный рабочий код без пояснений, без markdown-обёртки и без текста вокруг."
                            } else {
                                "Верни только сам текст файла, без пояснений, без markdown-обёртки и без текста вокруг."
                            }
                    ),
                    "user" to "Файл: $name\nФормат: $kind\nЧто должно быть внутри: ${request.take(1500)}\n" +
                        "Описание: $description"
                )
            )
            val body = StringBuilder()
            val parser = ReasoningParser(false)
            var lastEmit = 0L
            val startedAt = System.currentTimeMillis()
            val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
            val watchdog = viewModelScope.launch {
                delay(75_000L)
                if (engine.isBusy) {
                    timedOut.set(true)
                    engine.stop()
                }
            }
            val fileSampling = Presets.effectiveSampling(Presets.byId(_ui.value.presetId), 0.5f)
            val stats = try {
                withContext(Dispatchers.IO) {
                    engine.generate(
                        prompt = contentPrompt,
                        maxTokens = 1500,
                        temperature = fileSampling.temperature,
                        topK = 20,
                        topP = fileSampling.topP,
                        repeatPenalty = fileSampling.repeatPenalty
                    ) { token ->
                        val delta = parser.feed(token)
                        if (delta.content.isNotEmpty()) body.append(delta.content)
                        val now = System.currentTimeMillis()
                        if (now - lastEmit > 90L) {
                            lastEmit = now
                            _ui.update { it.copy(liveContent = body.toString().trimStart()) }
                        }
                    }
                }
            } finally {
                watchdog.cancel()
            }
            val tail = parser.finish()
            body.append(tail.content)
            var fileText = cleanFileText(body.toString())
            if (fileText.isBlank() && !stopRequested) {
                fileText = description
            }
            if (stopRequested || _ui.value.session.id != session.id) {
                _ui.update {
                    if (it.session.id != session.id) it
                    else it.copy(
                        generating = false,
                        liveContent = "",
                        liveThinking = "",
                        liveThinkingMs = 0L,
                        currentTool = null
                    )
                }
                return
            }
            if (fileText.isBlank()) {
                throw IllegalStateException("Модель не вернула содержимое файла")
            }
            name = uniqueFileName(name)
            val path = "/workspace/$name"
            val outcome = toolDispatcher.execute(
                "file_write",
                buildJsonObject {
                    put("path", path)
                    put("content", fileText)
                }
            )
            if (!outcome.ok) throw IllegalStateException(outcome.output)

            val tool = ToolEvent(
                id = UUID.randomUUID().toString(),
                name = "file_saved",
                args = buildJsonObject {
                    put("path", path)
                    put("name", name)
                }.toString(),
                result = outcome.output,
                durationMs = outcome.durationMs,
                ok = true,
                running = false
            )
            val generated = stats?.generatedTokens ?: 0
            val genMs = stats?.let { if (it.genMs > 0) it.genMs else it.elapsedMs } ?: 0L
            val tps = if (genMs > 0) generated * 1000f / genMs else 0f
            val elapsed = if (startedAt > 0) System.currentTimeMillis() - startedAt else 0L
            AppLog.log(
                "[Gen] файл: $path · ${fileText.length} симв · $generated ток за $genMs мс · " +
                    "${formatTokensPerSec(tps)} ток/с · ${engine.diagnostics()}"
            )
            if (tps > 0f) container.recordActualSpeed(spec, tps)
            val answer = "Создал файл $name в рабочем пространстве. Откройте Инструменты, чтобы скачать его."
            val assistant = ChatMessage(
                role = "assistant",
                text = answer,
                thinking = "",
                thinkingMs = 0L,
                tools = listOf(tool),
                tokens = generated,
                tokPerSec = tps,
                error = false,
                model = spec.name
            )
            val current = _ui.value
            if (current.session.id != session.id) return
            val updated = current.session.copy(messages = current.session.messages + assistant)
            store.save(updated)
            if (_ui.value.session.id != session.id) return
            prefs.lastChatId = updated.id
            _ui.update {
                it.copy(
                    session = updated,
                    generating = false,
                    liveContent = "",
                    liveThinking = "",
                    liveThinkingMs = 0L,
                    liveTools = emptyList(),
                    currentTool = null,
                    tokensPerSec = tps,
                    error = if (timedOut.get()) "Файл создан, но генерация остановлена по времени" else null
                )
            }
            AppLog.log("[File] готово за ${elapsed} мс: $path")
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (stopRequested || _ui.value.session.id != session.id) {
                val cur = _ui.value
                if (cur.session.id == session.id) {
                    _ui.update {
                        it.copy(
                            generating = false,
                            liveContent = "",
                            liveThinking = "",
                            liveThinkingMs = 0L,
                            currentTool = null
                        )
                    }
                }
                return
            }
            val message = t.message ?: "Не удалось создать файл"
            AppLog.error("[File] ошибка создания файла", t)
            val answer = "Не удалось создать файл: $message"
            val latest = _ui.value.session
            val updated = latest.copy(
                messages = latest.messages + ChatMessage(
                    role = "assistant",
                    text = answer,
                    error = true,
                    model = spec.name
                )
            )
            store.save(updated)
            if (_ui.value.session.id != session.id) return
            prefs.lastChatId = updated.id
            _ui.update {
                it.copy(
                    session = updated,
                    generating = false,
                    liveContent = "",
                    liveThinking = "",
                    liveThinkingMs = 0L,
                    liveTools = emptyList(),
                    currentTool = null,
                    error = message
                )
            }
        }
    }

    private fun parseFileMeta(raw: String?): Pair<String, String>? {
        if (raw.isNullOrBlank()) return null
        val json = runCatching {
            Json.parseToJsonElement(raw.trim()).jsonObject
        }.getOrNull()
        if (json != null) {
            val name = json["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val desc = json["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (name.isNotBlank()) return name to desc
        }
        val name = Regex("\"name\"\\s*:\\s*\"([^\"]{1,60})\"").find(raw)?.groupValues?.get(1)
            ?: return null
        val desc = Regex("\"description\"\\s*:\\s*\"([^\"]{0,300})\"").find(raw)?.groupValues?.get(1).orEmpty()
        return name to desc
    }

    /** Strips a markdown fence the model may wrap the file contents in, even with chatter around it. */
    private fun cleanFileText(raw: String): String {
        var text = ToolCallParser.stripToolBlocks(raw).trim()
        val fenceStart = text.indexOf("```")
        if (fenceStart >= 0) {
            val firstNewline = text.indexOf('\n', fenceStart)
            if (firstNewline > 0) {
                val fenceEnd = text.lastIndexOf("```")
                text = if (fenceEnd > firstNewline) {
                    text.substring(firstNewline + 1, fenceEnd)
                } else {
                    text.substring(firstNewline + 1)
                }
            } else if (text.startsWith("```")) {
                text = text.removePrefix("```")
            }
        }
        return text.trim()
    }

    private fun sanitizeFileName(raw: String, defaultExt: String = "txt"): String {
        var name = raw.trim().substringAfterLast('/').substringAfterLast('\\')
        name = FileIntent.translit(name)
            .replace(Regex("[^A-Za-z0-9._ -]"), "")
            .replace(Regex("\\s+"), "-")
            .trim('.', '-', '_')
        if (name.isBlank()) name = "note.txt"
        if (name.length > 60) {
            val ext = name.substringAfterLast('.', "")
            val base = name.substringBeforeLast('.', name).take(48)
            name = if (ext.isBlank()) base else "$base.$ext"
        }
        if (!name.contains('.')) name += ".$defaultExt"
        return name
    }

    private fun uniqueFileName(name: String): String {
        val dir = Folders.workspace(getApplication())
        if (!File(dir, name).exists()) return name
        val ext = name.substringAfterLast('.', "")
        val base = name.substringBeforeLast('.', name)
        var index = 2
        while (index < 1000) {
            val candidate = if (ext.isBlank()) "$base-$index" else "$base-$index.$ext"
            if (!File(dir, candidate).exists()) return candidate
            index++
        }
        return "$base-${System.currentTimeMillis()}.$ext"
    }

    /**
     * Last-resort answer when the model produced nothing usable. With tools it
     * summarises what ran; without tools it is an honest retry hint.
     */
    private fun fallbackFinalText(tools: List<ToolEvent>, stopped: Boolean): String {
        if (stopped) return "Остановлено."
        if (tools.isEmpty()) return "Модель не вернула текст. Попробуйте ещё раз или выберите модель поменьше."
        val ok = tools.count { it.ok }
        val lines = tools.takeLast(5).joinToString("\n") { tool ->
            val label = toolLabel(tool.name)
            if (tool.ok) "• $label — готово" else "• $label — ошибка"
        }
        return buildString {
            append("Готово. Инструменты выполнили $ok из ${tools.size} действий.")
            if (lines.isNotBlank()) append("\n\n").append(lines)
            append("\n\nЕсли нужно, попросите подробнее — объясню результат.")
        }
    }

    fun stop() {
        stopRequested = true
        // LlamaEngine logs the exact token count when the native loop unwinds.
        engine.stop()
        compactionJob?.cancel()
    }

    fun newChat() {
        stop()
        genJob?.cancel()
        activeTemplate = null
        val session = ChatSession(systemPrompt = prefs.userSystemPrompt)
        prefs.lastChatId = null
        _ui.value = idleState(session)
    }

    fun openChat(id: String) {
        val session = store.load(id) ?: return
        stop()
        genJob?.cancel()
        activeTemplate = null
        prefs.lastChatId = id
        _ui.value = idleState(session)
    }

    fun deleteChat(id: String) {
        if (_ui.value.session.id == id) {
            stop()
            genJob?.cancel()
        }
        viewModelScope.launch { store.delete(id) }
        if (_ui.value.session.id == id) {
            activeTemplate = null
            val session = ChatSession(systemPrompt = prefs.userSystemPrompt)
            prefs.lastChatId = null
            _ui.value = idleState(session)
        }
    }

    fun clearError() {
        _ui.update { it.copy(error = null) }
    }

    /**
     * Short prompts skip the tool schema block unless the request can plausibly
     * need a tool. This keeps "Привет" a ~120-token prefill instead of a
     * ~700-token one, which is the difference between one second and ten.
     */
    private fun needsTools(text: String): Boolean {
        val t = text.lowercase()
        return TOOL_HINTS.any { t.contains(it) }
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

    private fun buildSystemBlock(
        session: ChatSession,
        toolsAllowed: Boolean,
        thinking: Boolean
    ): String {
        val hw = container.hardware
        val dateFormat = SimpleDateFormat("d MMMM yyyy", Locale("ru"))
        val legacy = session.systemPrompt
        // Sessions saved by 1.0 carry the old app-persona prompt; never replay it.
        val user = legacy.takeIf { it.isNotBlank() && !it.contains("Ты — Zephyr") }
            ?: prefs.userSystemPrompt
        val base = prefs.baseSystemPrompt
        return buildString {
            // Identity rules are non-negotiable: always present, even with an edited base.
            if (base.contains("нет родителей", ignoreCase = true)) {
                append(base)
            } else {
                append(Prefs.IDENTITY_RULES)
                append("\n\n")
                append(base)
            }
            if (prefs.uncensored) {
                append("\n\n").append(Prefs.UNCENSORED_RULES)
            }
            val preset = Presets.byId(_ui.value.presetId)
            if (preset.systemPromptAddon.isNotBlank()) {
                append("\n\n[Стиль ответа: ").append(preset.title).append("]\n")
                append(preset.systemPromptAddon.trim())
            }
            activeTemplate?.let { tpl ->
                if (tpl.prompt.isNotBlank()) {
                    append("\n\n[Шаблон: ").append(tpl.title).append("]\n")
                    append(tpl.prompt.trim())
                }
            }
            if (user.isNotBlank()) {
                append("\n\n[Дополнение пользователя]\n").append(user.trim())
            }
            if (thinking) {
                // Reached only for reasoning models: the thought block is opened
                // by the template or by the literal <think> prefill, so the model
                // must never print a second opening tag.
                append(
                    "\n\n[Мысли] Блок мыслей уже открыт. Сначала коротко подумай, затем закрой его " +
                        "</think> и дай ответ. Не пиши <think> повторно. " +
                        "Небольшие модели рассуждают слабо: для простой задачи мысль должна быть очень короткой."
                )
            }
            // Deliberately no vendor/model name in the prompt: tiny models otherwise
            // drift into "I am Qwen/Meta…" identity hallucinations instead of Lumen.
            append("\n\nУстройство: ").append(hw.summary)
            append(" · Дата: ").append(dateFormat.format(Date())).append(".")
            append("\n[Папки] Рабочая папка: /workspace.")
            append(" Создавай и читай файлы только там; пользователь скачивает их через иконку Инструменты в чате.")
            if (prefs.memoryEnabled) {
                val remembered = MemoryNotes.combined(session.memory, prefs.globalMemory)
                append("\n\n[Долговременная память]\n")
                append(
                    "Ты помнишь пользователя и историю этого диалога. Обязательно учитывай " +
                        "известные факты, имя, предпочтения и договорённости в каждом ответе и не противоречь им. " +
                        "Если пользователь просит запомнить что-то — подтверди, что запомнил."
                )
                if (remembered.isNotBlank()) {
                    append("\nИзвестно:\n").append(remembered)
                } else {
                    append("\nПока ничего не сохранено — подмечай имя, предпочтения и важные детали.")
                }
            }
            if (toolsAllowed) {
                append("\n\n[Инструменты] Формат строго такой:\n")
                append("<tool_call>{\"tool\":\"имя\",\"args\":{...}}</tool_call>\n")
                append("Придёт результат — затем продолжай ответ. Не выдумывай результат. ")
                append("Для вопросов о содержимом файлов пользователя используй rag_search. Схемы:\n")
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
            if (_ui.value.session.id != session.id) return@launch
            val snapshot = _ui.value.session
            val covered = snapshot.memoryCoveredCount.coerceIn(0, snapshot.messages.size)
            val fresh = snapshot.messages.drop(covered)
            val kept = snapshot.messages.drop(snapshot.summarizedCount)
            val approxTokens = kept.sumOf { it.text.length + it.thinking.length } / 3
            val needContextCompaction = approxTokens >= engine.contextSize * 0.45f && kept.size > 4
            if (fresh.isEmpty() && !needContextCompaction) return@launch

            val factAdditions = fresh
                .filter { it.role == "user" }
                .flatMap { MemoryNotes.extractUserFacts(it.text) }
                .distinct()
            if (factAdditions.isNotEmpty()) {
                prefs.globalMemory = MemoryNotes.merge(prefs.globalMemory, factAdditions)
            }
            val toSummarize = if (needContextCompaction) {
                kept.dropLast(4)
            } else {
                fresh.filter { it.text.isNotBlank() }.takeLast(8)
            }
            if (toSummarize.isEmpty()) {
                // Only deterministic facts to persist (e.g. user said "меня зовут…").
                if (factAdditions.isNotEmpty()) {
                    val latest = _ui.value.session
                    if (latest.id != snapshot.id || _ui.value.generating) return@launch
                    val merged = MemoryNotes.merge(latest.memory, factAdditions)
                    val updated = latest.copy(
                        memory = merged,
                        memoryCoveredCount = maxOf(latest.memoryCoveredCount, snapshot.messages.size)
                    )
                    store.save(updated)
                    if (_ui.value.session.id == snapshot.id && !_ui.value.generating) {
                        _ui.update { it.copy(session = updated) }
                    }
                }
                return@launch
            }
            if (engine.isBusy) return@launch

            _ui.update { it.copy(compacting = true) }
            var summaryText = ""
            try {
                val dialogue = toSummarize.joinToString("\n") { m ->
                    "${m.role}: ${m.text.take(1200)}"
                }
                val userBlock = buildString {
                    if (snapshot.memory.isNotBlank()) {
                        append("Уже известно:\n").append(snapshot.memory.take(1600)).append("\n\n")
                    }
                    if (factAdditions.isNotEmpty()) {
                        append("Новые факты:\n").append(factAdditions.joinToString("\n")).append("\n\n")
                    }
                    append("Новые сообщения:\n").append(dialogue.take(5000))
                }
                val prompt = formatChat(
                    listOf(
                        "system" to (
                            "Ты ведёшь долговременную память диалога. Сохрани только важные факты о " +
                                "пользователе, его имя, предпочтения, договорённости, числа и незакрытые задачи. " +
                                "Не пересказывай болтовню. Пиши короткими пунктами, без вступлений и markdown."
                        ),
                        "user" to userBlock
                    )
                )
                val summary = StringBuilder()
                val stats = engine.generate(prompt, 220, 0.2f, 40, 0.9f, 1.05f) { summary.append(it) }
                if (stats != null) summaryText = summary.toString().trim()
            } catch (c: CancellationException) {
                // A new user message cancelled memory maintenance; keep deterministic
                // facts only and release the UI flag.
                throw c
            } catch (t: Throwable) {
                AppLog.log("[Mem] фоновое обновление памяти не удалось: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                if (_ui.value.session.id == snapshot.id) {
                    _ui.update { it.copy(compacting = false) }
                }
            }
            if (!isActive || stopRequested) return@launch
            val latest = _ui.value.session
            if (latest.id != snapshot.id || _ui.value.generating) return@launch
            val additions = buildList {
                addAll(factAdditions)
                summaryText.lines().map { it.trim() }.filter { it.isNotBlank() }.forEach { add(it) }
            }
            val merged = MemoryNotes.merge(latest.memory, additions)
            val advancedSummarized = if (needContextCompaction) {
                snapshot.summarizedCount + toSummarize.size
            } else {
                latest.summarizedCount
            }
            val advancedCovered = maxOf(latest.memoryCoveredCount, snapshot.messages.size)
            if (merged == latest.memory && advancedSummarized == latest.summarizedCount &&
                advancedCovered == latest.memoryCoveredCount
            ) {
                return@launch
            }
            val updated = latest.copy(
                memory = merged,
                summarizedCount = advancedSummarized,
                memoryCoveredCount = advancedCovered
            )
            store.save(updated)
            val afterSave = _ui.value
            if (afterSave.session.id != snapshot.id || afterSave.generating || stopRequested) return@launch
            _ui.update { it.copy(session = updated) }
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
        "rag_search" -> "Ищу по файлам"
        "rag_index" -> "Индексирую файлы"
        else -> name
    }

    override fun onCleared() {
        super.onCleared()
        stopRequested = true
        compactionJob?.cancel()
        engine.stop()
        genJob?.cancel()
    }
}

/** Single-line, length-capped text for log lines. */
private fun truncate(text: String, max: Int): String =
    if (text.length <= max) text else text.take(max) + "…"

/** Bounded tool loop: the forced-answer pass runs after this many tool rounds. */
private const val MAX_TOOL_ROUNDS = 3

/**
 * Deterministic Russian file-creation intent detector. It only fires when the
 * user both asks to create/write/save *and* names a file-like object, so
 * "напиши функцию" stays a normal code answer while "создай файл plans.md"
 * takes the guaranteed file path.
 */
internal object FileIntent {

    private val createWords = listOf(
        "созда", "сдела", "здела", "напиш", "напис", "запиш", "запис",
        "перепис", "сохран", "сгенери", "сформи", "собер", "собра",
        "оформ", "реализу", "запрограммиру", "разработа"
    )

    private val fileWords = listOf(
        "файл", "фаил", "фйл", "фай", "документ", "заметк",
        "txt", ".md", "markdown", "csv", "json", "документик"
    )

    private val codeWords = listOf(
        "код", "функци", "класс", "скрипт", "программ", "бот", "парсер",
        "алгоритм", "сайт", "страниц", "верстк", "html", "css", "javascript",
        "python", "kotlin", "java", "c++", "c#", "sql", "регулярк", "игр",
        "калькулятор", "приложени", "компонент", "модул", "api", "сервер"
    )

    private val extList = "txt|md|markdown|csv|json|log|html|htm|kt|kts|py|js|jsx|ts|tsx|css|java|cpp|cc|h|cs|go|rs|php|sql|sh|xml|yml|yaml|swift|lua|dart|vue"

    fun detect(text: String): Boolean {
        if (text.isBlank() || text.length > 800) return false
        val t = text.lowercase().replace('ё', 'е')
        val beginsWithQuestion = t.trimStart().startsWith("как ") ||
            t.trimStart().startsWith("что такое") ||
            t.trimStart().startsWith("объясни") ||
            t.trimStart().startsWith("расскажи") ||
            t.trimStart().startsWith("почему") ||
            t.trimStart().startsWith("зачем")
        val hasImperative = Regex("\\b(создай|напиши|сделай|запиши|сохрани|сгенерируй)\\b").containsMatchIn(t)
        if (beginsWithQuestion && !hasImperative) return false
        val wantsCreate = createWords.any { t.contains(it) }
        if (!wantsCreate) return false
        val namesFile = fileWords.any { t.contains(it) }
        if (namesFile) return true
        // "напиши код / функцию / скрипт / сайт…" also creates a real file:
        // small models otherwise just dump text into the chat.
        return codeWords.any { t.contains(it) } &&
            (t.contains("напиш") || t.contains("созда") || t.contains("сдела") ||
                t.contains("сгенери") || t.contains("реализуй") || t.contains("разработай"))
    }

    fun wantsCode(text: String): Boolean {
        val t = text.lowercase().replace('ё', 'е')
        return codeWords.any { t.contains(it) } || detectLanguage(text) in setOf(
            "kt", "kts", "py", "js", "jsx", "ts", "tsx", "css", "java", "cpp", "cc", "h",
            "cs", "go", "rs", "php", "sql", "sh", "swift", "lua", "dart", "vue"
        )
    }

    fun isCodeRequest(text: String, ext: String): Boolean =
        ext in setOf("kt", "kts", "py", "js", "jsx", "ts", "tsx", "css", "java", "cpp", "cc", "h", "cs", "go", "rs", "php", "sql", "sh", "swift", "lua", "dart", "vue") ||
            wantsCode(text)

    fun describeKind(ext: String): String = when (ext.lowercase()) {
        "kt", "kts" -> "Kotlin (.$ext)"
        "py" -> "Python (.py)"
        "js", "jsx" -> "JavaScript (.$ext)"
        "ts", "tsx" -> "TypeScript (.$ext)"
        "html", "htm" -> "HTML (.html)"
        "css" -> "CSS (.css)"
        "java" -> "Java (.java)"
        "cpp", "cc", "h" -> "C++ (.$ext)"
        "cs" -> "C# (.cs)"
        "go" -> "Go (.go)"
        "rs" -> "Rust (.rs)"
        "php" -> "PHP (.php)"
        "sql" -> "SQL (.sql)"
        "sh" -> "Shell (.sh)"
        "json" -> "JSON (.json)"
        "xml" -> "XML (.xml)"
        "yml", "yaml" -> "YAML (.$ext)"
        "md", "markdown" -> "Markdown (.md)"
        "csv" -> "CSV (.csv)"
        "swift" -> "Swift (.swift)"
        "lua" -> "Lua (.lua)"
        "dart" -> "Dart (.dart)"
        else -> "текст (.$ext)"
    }

    /** Guesses the file extension from the programming language or task in the request. */
    fun detectLanguage(text: String): String? {
        val t = text.lowercase().replace('ё', 'е')
        fun has(vararg words: String): Boolean = words.any { w ->
            Regex("(?<![a-z0-9+#])${Regex.escape(w)}(?![a-z0-9+#])").containsMatchIn(t)
        }
        return when {
            has("kotlin", "котлин", "kt") -> "kt"
            has("python", "питон", "пайтон", "pandas", "django", "flask") -> "py"
            has("javascript", "джаваскрипт", "js", "node", "nodejs") -> "js"
            has("typescript", "ts") -> "ts"
            has("html", "htm") || t.contains("сайт") || t.contains("страниц") ||
                t.contains("лендинг") || t.contains("верстк") || t.contains("вёрстк") -> "html"
            has("css") || t.contains("стили") || t.contains("стилей") -> "css"
            has("c++", "cpp") || t.contains("си++") -> "cpp"
            has("c#", "csharp") || t.contains("си шарп") -> "cs"
            has("java") -> "java"
            has("kotlin") -> "kt"
            has("golang", "go") || t.contains("голанг") -> "go"
            has("rust") || t.contains("раст") -> "rs"
            has("php") -> "php"
            has("sql") || t.contains("запрос к бд") -> "sql"
            has("bash", "shell", "sh") || t.contains("шелл") || t.contains("bash") -> "sh"
            has("json") || t.contains("json") -> "json"
            has("xml") -> "xml"
            has("yaml", "yml") -> "yml"
            has("swift") -> "swift"
            has("lua") -> "lua"
            has("dart") -> "dart"
            has("vue") -> "vue"
            t.contains("телеграм-бот") || t.contains("телеграм бот") || t.contains("telegram") -> "py"
            t.contains("markdown") || t.contains(".md") -> "md"
            else -> null
        }
    }

    /** Extracts `plans.md` from the text, else a topic-based safe default. */
    fun fallbackName(text: String): String {
        val t = text.lowercase().replace('ё', 'е')
        val match = Regex(
            """([a-zA-Zа-яА-Я0-9_-]{2,40}\.(?:$extList))"""
        ).find(t)?.groupValues?.get(1)
        if (match != null) return translit(match.lowercase())
        val detectedExt = detectLanguage(text)
        val topics = listOf(
            "калькулятор" to "calculator",
            "телеграм-бот" to "bot",
            "телеграм бот" to "bot",
            "бот" to "bot",
            "парсер" to "parser",
            "сайт" to "index",
            "страниц" to "index",
            "лендинг" to "index",
            "игр" to "game",
            "тест" to "test",
            "функци" to "function",
            "класс" to "class",
            "скрипт" to "script",
            "программ" to "program",
            "код" to "main",
            "план" to "plan",
            "список" to "list",
            "письм" to "letter",
            "инструкц" to "instructions",
            "заметк" to "note",
            "иде" to "ideas",
            "рецепт" to "recipe",
            "таблиц" to "table"
        )
        val base = topics.firstOrNull { t.contains(it.first) }?.second ?: "note"
        var ext = detectedExt ?: when {
            base == "index" -> "html"
            base == "table" -> "csv"
            wantsCode(text) -> "py"
            else -> "txt"
        }
        if (base == "index" && detectedExt == null) ext = "html"
        return "$base.$ext"
    }

    /** Cyrillic -> Latin, enough for stable file names inside /workspace. */
    fun translit(value: String): String {
        val map = mapOf(
            'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e",
            'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l",
            'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s",
            'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch",
            'ш' to "sh", 'щ' to "sch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e",
            'ю' to "yu", 'я' to "ya"
        )
        return buildString {
            for (ch in value) {
                val lower = ch.lowercaseChar()
                if (lower in map) append(map.getValue(lower)) else append(ch)
            }
        }
    }
}

/** A leftover reasoning tag at the very start of the visible answer. */
private val LEADING_THINK_TAG =
    Regex("^\\s*</?(?:think|thinking|reasoning|thought)>\\s*", RegexOption.IGNORE_CASE)

/** Words that mean the request may need a tool even when it is short. */
private val TOOL_HINTS = listOf(
    "найд", "поиск", "погод", "курс", "новост", "файл", "созда", "запиш",
    "скачай", "открой", "посчита", "сколько", "команд", "терминал", "сайт",
    "ссылк", "переведи", "время", "дата", "погод", "котор", "индекс", "rag",
    "документ", "заметк", "содержим", "прочитай", "что в"
)
package io.zephyr.local.data

import android.content.Context
import io.zephyr.local.engine.HardwareAdvisor
import io.zephyr.local.engine.HuggingFaceSearch
import io.zephyr.local.engine.LlamaEngine
import io.zephyr.local.engine.TerminalBridge
import io.zephyr.local.engine.ToolDispatcher
import io.zephyr.local.engine.ToolInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext
    val prefs = Prefs(appContext)
    val downloader = ModelDownloader(appContext)
    val chatStore = ChatStore(appContext)
    val engine = LlamaEngine().also { it.attachContext(appContext) }
    val toolInstaller = ToolInstaller(appContext)
    val terminal = TerminalBridge(appContext, prefs, toolInstaller)
    val rag = RagIndex(appContext)
    val tools = ToolDispatcher(appContext, prefs, rag)
    val advisor = HardwareAdvisor(engine)
    val hfSearch = HuggingFaceSearch()
    val hfStore = HuggingFaceStore(appContext).also { it.registerCached() }
    val hardware: HardwareProfile = HardwareProfiler.read(appContext)

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        // Warm the file index off the main thread so the first rag_search is fast.
        scope.launch(Dispatchers.IO) { runCatching { rag.refresh() } }
    }

    private val _actualSpeeds = MutableStateFlow(prefs.actualSpeeds())
    /** Real decode speed measured on this device, keyed by "modelId|quant". */
    val actualSpeeds: StateFlow<Map<String, Float>> = _actualSpeeds.asStateFlow()

    fun recordActualSpeed(spec: ModelSpec, tokensPerSec: Float) {
        if (!tokensPerSec.isFinite() || tokensPerSec <= 0f) return
        prefs.recordActualSpeed(spec.id, spec.quant, tokensPerSec)
        _actualSpeeds.value = prefs.actualSpeeds()
    }

    /** The one-time migration progress, exposed so the loading screen can show it. */
    val migrationState: StateFlow<MigrationState> get() = Migration.state

    fun actualSpeed(spec: ModelSpec): Float? = _actualSpeeds.value["${spec.id}|${spec.quant}"]

    @Volatile
    var loadedModelId: String? = null
        private set

    /** Quant of the weights currently in memory; a new quant needs a reload. */
    @Volatile
    var loadedQuant: String? = null
        private set

    @Volatile
    private var loadedContext: Int = 0

    private val loadLock = Any()

    /**
     * The exact file the engine should use: an explicit user quant wins, then the
     * quant that is actually installed on disk, then the automatic pick for this
     * phone. Keeping the installed quant in the chain prevents the classic bug
     * where the UI says "скачано" but loading asks for a different quant file.
     *
     * A 1.x install has no sidecar; [ModelDownloader.installedQuantOrDefault]
     * treats such a file as the catalogued Q4_K_M, so upgrading from 1.x never
     * deletes and re-downloads a working starter model.
     */
    fun effectiveSpec(spec: ModelSpec): ModelSpec {
        val catalogBase = ModelCatalog.find(spec.id) ?: spec
        val installed = if (downloader.hasModelFile(spec.id)) {
            downloader.installedQuantOrDefault(spec.id)
        } else {
            null
        }
        val chosen = prefs.quantChoice(spec.id) ?: installed
        if (chosen == null) {
            // Nothing on disk and no explicit choice: trust a fitted card (it
            // carries the automatic quant), otherwise compute the automatic pick.
            if (spec.quant != catalogBase.quant && catalogBase.hasQuant(spec.quant)) return spec
            return PerformanceModel.effectiveSpec(catalogBase, hardware, null)
        }
        return PerformanceModel.effectiveSpec(catalogBase, hardware, chosen)
    }

    fun selectedSpec(): ModelSpec =
        effectiveSpec(ModelCatalog.find(prefs.selectedModelId) ?: ModelCatalog.starter)

    /** Base thread count: the tuned value, else the big-core recommendation. */
    private fun baseThreads(): Int = (
        if (prefs.threads > 0) prefs.threads
        else HardwareProfiler.recommendedThreads(hardware)
        ).coerceIn(1, hardware.cores)

    /**
     * Thread count adjusted for the current thermal state. MODERATE drops one
     * worker, SEVERE half, CRITICAL a third; the saved/tuned value is never
     * overwritten, so the full count returns when the phone cools down.
     */
    fun thermalAdjustedThreads(): Int {
        val base = baseThreads()
        val status = HardwareProfiler.thermalStatus(appContext)
        prefs.lastThermalStatus = status
        return when {
            status >= 4 -> (base / 3).coerceAtLeast(1)
            status >= 3 -> (base / 2).coerceAtLeast(1)
            status >= 2 -> (base - 1).coerceAtLeast(1)
            else -> base
        }
    }

    /** Applies the thermal-adjusted count to a loaded context; returns it. */
    fun applyThermalThreads(): Int {
        val threads = thermalAdjustedThreads()
        if (engine.isLoaded && threads != engine.threadCount) {
            engine.setThreads(threads, threads)
            AppLog.log("[Thermal] статус ${prefs.lastThermalStatus}: потоков $threads")
        }
        return threads
    }

    /**
     * Loads a model with the largest context the device can hold, unless an
     * override is given. Serialized so the UI and the chat VM cannot load twice.
     */
    fun loadModel(spec: ModelSpec, contextOverride: Int? = null): Boolean = synchronized(loadLock) {
        // Callers pass an effective spec (see effectiveSpec); trust its quant so a
        // manual override is not silently replaced by the automatic choice.
        val effective = spec
        val file = downloader.fileFor(effective.id)
        if (!file.isFile || file.length() <= 0L) {
            AppLog.log(
                "[Load] ${effective.name}: файл модели не найден или пуст " +
                    "(${file.absolutePath}) — загрузка отменена"
            )
            return false
        }

        val fit = PerformanceModel.fit(effective, hardware)
        // The KV cache must be sized from the memory that is free *now*, not from
        // 60 % of total RAM: a huge KV allocation is SIGKILLed by the LMK before
        // llama.cpp can return "context alloc failed" and halve it. See
        // PerformanceModel.safeContext().
        val available = HardwareProfiler.availableBytes(appContext)
        val ctx = (contextOverride ?: PerformanceModel.safeContext(effective, hardware, available))
            .coerceIn(2048, PerformanceModel.MAX_CHAT_CONTEXT)
        if (engine.isLoaded && loadedModelId == effective.id &&
            loadedQuant == effective.quant && loadedContext >= (contextOverride ?: 2048)
        ) return true
        // Only the big cores: extra threads on little cores slow decoding down.
        val threads = thermalAdjustedThreads()
        // 1024-token batches make prompt ingestion noticeably faster; the native loader
        // automatically falls back to 512 if the phone cannot allocate the context.
        val batch = if (prefs.tuningBatch in 513..1024) {
            prefs.tuningBatch
        } else {
            PerformanceModel.recommendedBatch(hardware)
        }.coerceIn(512, 1024).coerceAtMost(ctx)

        // Abort any in-flight generation so unloading cannot race the native loop.
        // stop() only raises the abort flag; wait until nativeGenerate has actually
        // returned and cleared `busy` before freeing the context under its feet.
        engine.stop()
        val deadline = System.currentTimeMillis() + 8_000L
        while (engine.isBusy && System.currentTimeMillis() < deadline) {
            Thread.sleep(25L)
        }
        if (engine.isBusy) {
            AppLog.log("[Load] движок всё ещё занят генерацией — смена модели отложена")
            return false
        }
        engine.unload()
        loadedModelId = null
        loadedQuant = null
        loadedContext = 0
        val started = System.currentTimeMillis()
        AppLog.log(
            "[Load] ${effective.name} · ${effective.quant} · ${file.length()} Б · " +
                "ctx=$ctx (fit=${fit.maxContext}) threads=$threads batch=$batch · " +
                "свободно ${formatGigabytes(available ?: hardware.availRamBytes)}"
        )
        val ok = engine.load(file, ctx, threads, batch, flashAttn = true)
        val took = System.currentTimeMillis() - started
        if (ok) {
            loadedModelId = effective.id
            loadedQuant = effective.quant
            // Record the context the native loader actually allocated, which
            // can be smaller than the requested size after a fallback.
            loadedContext = if (engine.contextSize > 0) engine.contextSize else ctx
            AppLog.log(
                "[Load] ${effective.name} · ${formatGigabytes(effective.sizeBytes)} ГБ · " +
                    "${effective.quant} · ${file.length()} Б · ${took} мс · ${engine.modelInfo()}"
            )
        } else {
            AppLog.log(
                "[Load] FAILED ${effective.name} · ${effective.quant} · ctx=$ctx threads=$threads batch=$batch · " +
                    "${took} мс · причина: ${engine.lastError ?: "неизвестна"}"
            )
        }
        return ok
    }

    fun unload() = synchronized(loadLock) {
        engine.unload()
        loadedModelId = null
        loadedQuant = null
        loadedContext = 0
    }
}

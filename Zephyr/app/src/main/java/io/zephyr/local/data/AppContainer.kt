package io.zephyr.local.data

import android.content.Context
import io.zephyr.local.engine.HardwareAdvisor
import io.zephyr.local.engine.LlamaEngine
import io.zephyr.local.engine.ToolDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext
    val prefs = Prefs(appContext)
    val downloader = ModelDownloader(appContext)
    val chatStore = ChatStore(appContext)
    val engine = LlamaEngine()
    val tools = ToolDispatcher(appContext, prefs)
    val advisor = HardwareAdvisor(engine)

    /** Профиль железа: чтение не должно ронять приложение (fallback-профиль при сбое). */
    val hardware: HardwareProfile = runCatching {
        HardwareProfiler.read(appContext)
    }.getOrElse { t ->
        io.zephyr.local.log.AppLog.log("AppContainer", "HardwareProfiler.read сорвался", t)
        HardwareProfiler.fallback(appContext, reason = "AppContainer")
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    var loadedModelId: String? = null
        private set

    @Volatile
    private var loadedContext: Int = 0

    private val loadLock = Any()

    fun selectedSpec(): ModelSpec =
        ModelCatalog.find(prefs.selectedModelId) ?: ModelCatalog.starter

    /**
     * Loads a model with the largest context the device can hold, unless an
     * override is given. Serialized so the UI and the chat VM cannot load twice.
     */
    fun loadModel(spec: ModelSpec, contextOverride: Int? = null): Boolean = synchronized(loadLock) {
        val file = downloader.fileFor(spec.id)
        if (!file.exists()) return false

        val fit = PerformanceModel.fit(spec, hardware)
        val ctx = (contextOverride ?: fit.maxContext).coerceIn(2048, 32768)
        if (engine.isLoaded && loadedModelId == spec.id && loadedContext >= ctx) return true
        val threads = when {
            prefs.threads > 0 -> prefs.threads
            prefs.tuningThreads > 0 -> prefs.tuningThreads
            else -> HardwareProfiler.recommendedThreads(hardware)
        }.coerceIn(1, hardware.cores)
        val batch = prefs.tuningBatch.coerceIn(64, 1024)

        // Abort any in-flight generation so unloading cannot race the native loop.
        engine.stop()
        engine.unload()
        loadedModelId = null
        val ok = engine.load(file, ctx, threads, batch)
        if (ok) {
            loadedModelId = spec.id
            loadedContext = ctx
        }
        return ok
    }

    fun unload() {
        engine.unload()
        loadedModelId = null
        loadedContext = 0
    }
}

package io.zephyr.local

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.AppLog
import io.zephyr.local.data.Folders
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.HardwareProfiler
import io.zephyr.local.data.Migration
import io.zephyr.local.data.MigrationState
import io.zephyr.local.data.ModelBenchmark
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.engine.AdvisorResult
import io.zephyr.local.engine.ToolInstallState
import io.zephyr.local.engine.WebModelScout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Launch order (2.1):
 * Splash → Permissions → starter model → analysis (web search) → three models
 * → chosen model + rootfs → registration (skipped when a profile exists) → chat.
 */
enum class MainScreen { PERMISSIONS, ONBOARD, ANALYZE, PICK, FINAL, REGISTER, CHAT }

data class AppUiState(
    val screen: MainScreen = MainScreen.PERMISSIONS,
    val nickname: String = "",
    val avatar: Int = 0,
    val avatarPath: String? = null,
    val hardware: HardwareProfile? = null,
    val advisor: AdvisorResult? = null,
    val analysisProgress: Float = 0f,
    val analysisStage: String = "",
    val analysisLog: List<String> = emptyList(),
    val analysisDone: Boolean = false,
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val installed: Set<String> = emptySet(),
    val selectedId: String? = null,
    val onlyMine: Boolean = true,
    val uncensored: Boolean = false,
    /** Explicit per-model quant choice from the dropdown. */
    val quantOverrides: Map<String, String> = emptyMap(),
    /** Quant recorded in the download sidecar for every installed model. */
    val installedQuants: Map<String, String> = emptyMap(),
    /** Real measured decode speed per "modelId|quant" on this device. */
    val actualSpeeds: Map<String, Float> = emptyMap(),
    val settingsOpen: Boolean = false,
    val storeOpen: Boolean = false,
    val engineLoading: Boolean = false,
    val foldersReady: Boolean = false,
    /** Permissions page was completed. */
    val permissionsDone: Boolean = false,
    val toast: String? = null,
    val bootstrapDone: Boolean = false,
    val toolInstall: ToolInstallState = ToolInstallState(),
    val migration: MigrationState = MigrationState(),
    /** Bundled + live Hugging Face catalogue for the store. */
    val catalog: List<ModelSpec> = ModelCatalog.all,
    val storeLoading: Boolean = false
) {
    val starterInstalled: Boolean get() = installed.contains(ModelCatalog.starter.id)
    val activeDownload: DownloadProgress? get() = downloads.values.firstOrNull { it.isActive }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val container = (app as LumenApp).container
    private val prefs = container.prefs
    private val downloader = container.downloader

    /**
     * advisor_json stores ids only, so re-register the full saved specs first.
     * Without this, a web-discovered chosen model cannot be resolved on the
     * next launch and the app silently falls back to the starter.
     */
    private val restoredAdvisor: AdvisorResult? = run {
        ModelCatalog.restorePersisted(prefs.advisorModelsJson)
        AdvisorResult.fromJson(prefs.advisorJson)
    }

    private val _ui = MutableStateFlow(
        AppUiState(
            hardware = container.hardware,
            nickname = prefs.nickname,
            avatar = prefs.avatarSeed,
            avatarPath = prefs.avatarPath,
            onlyMine = prefs.onlyMyPhone,
            uncensored = prefs.uncensored,
            installed = downloader.installedIds(),
            installedQuants = installedQuantMap(),
            quantOverrides = quantOverrideMap(),
            actualSpeeds = container.actualSpeeds.value,
            selectedId = prefs.selectedModelId,
            foldersReady = prefs.foldersConfigured,
            permissionsDone = prefs.permissionsDone,
            advisor = restoredAdvisor
        )
    )
    val ui: StateFlow<AppUiState> = _ui.asStateFlow()

    private var analysisJob: Job? = null
    private var queueJob: Job? = null
    private var benchmarkJob: Job? = null
    private var storeJob: Job? = null

    init {
        runCatching { Folders.workspace(getApplication()) }
        viewModelScope.launch {
            downloader.states.collect { map ->
                val wasStarterInstalled = _ui.value.starterInstalled
                val installed = downloader.installedIds()
                _ui.update {
                    it.copy(
                        downloads = map,
                        installed = installed,
                        installedQuants = installedQuantMap()
                    )
                }
                if (!wasStarterInstalled && installed.contains(ModelCatalog.starter.id)) {
                    onStarterReady()
                }
                if (_ui.value.screen == MainScreen.FINAL) maybeFinalize()
            }
        }
        viewModelScope.launch {
            container.toolInstaller.state.collect { st ->
                _ui.update { it.copy(toolInstall = st) }
                if (_ui.value.screen == MainScreen.FINAL) maybeFinalize()
            }
        }
        viewModelScope.launch { container.migrationState.collect { st -> _ui.update { it.copy(migration = st) } } }
        // One-time 1.x -> 2.0 move (rootfs rename, models copy with progress) must
        // finish before the installer checks the rootfs or bootstrap scans models.
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Migration.migrateBlocking(getApplication()) }
            val installed = downloader.installedIds()
            _ui.update {
                it.copy(
                    installed = installed,
                    installedQuants = installedQuantMap(),
                    migration = container.migrationState.value
                )
            }
            bootstrap()
        }
        viewModelScope.launch {
            container.actualSpeeds.collect { speeds ->
                _ui.update { it.copy(actualSpeeds = speeds) }
            }
        }
    }

    private fun quantOverrideMap(): Map<String, String> =
        ModelCatalog.all.mapNotNull { spec -> prefs.quantChoice(spec.id)?.let { spec.id to it } }.toMap()

    private fun installedQuantMap(): Map<String, String> =
        downloader.installedIds().mapNotNull { id ->
            downloader.installedQuantOrDefault(id).let { id to it }
        }.toMap()

    private fun starterDownload(): DownloadProgress? =
        _ui.value.downloads[ModelCatalog.starter.id]

    fun installTools() = container.toolInstaller.start(reinstall = false)
    fun retryToolInstall() = container.toolInstaller.start(reinstall = true)
    fun cancelToolInstall() = container.toolInstaller.cancel()

    /**
     * Permissions are a single page shown once, right after the splash. Continue
     * always works; the model download starts immediately afterwards.
     */
    fun acknowledgePermissions() {
        prefs.permissionsDone = true
        _ui.update { it.copy(permissionsDone = true) }
        if (!downloader.isInstalled(container.effectiveSpec(ModelCatalog.starter))) {
            _ui.update { it.copy(screen = MainScreen.ONBOARD) }
            maybeStartStarterDownload()
        } else {
            container.toolInstaller.start()
            chooseNextAfterStarter()
        }
    }

    /** Finish registration; by now the chosen model and Linux are already ready. */
    fun completeRegistration(nickname: String, password: String, avatar: Int, avatarPath: String? = null) {
        prefs.nickname = nickname
        prefs.setPassword(password)
        prefs.avatarSeed = avatar
        prefs.avatarPath = avatarPath
        _ui.update {
            it.copy(
                nickname = prefs.nickname,
                avatar = prefs.avatarSeed,
                avatarPath = prefs.avatarPath
            )
        }
        if (finalReady()) {
            prefs.onboardingDone = true
            _ui.update {
                it.copy(
                    screen = MainScreen.CHAT,
                    analysisDone = true,
                    engineLoading = false
                )
            }
        } else {
            _ui.update { it.copy(screen = MainScreen.FINAL) }
            maybeFinalize()
        }
    }

    /** Profile edits from Settings: nickname, moon seed or uploaded photo. */
    fun updateProfile(nickname: String, avatar: Int, avatarPath: String?) {
        prefs.nickname = nickname
        prefs.avatarSeed = avatar
        prefs.avatarPath = avatarPath
        _ui.update {
            it.copy(
                nickname = prefs.nickname,
                avatar = prefs.avatarSeed,
                avatarPath = prefs.avatarPath,
                toast = "Профиль сохранён"
            )
        }
    }

    private fun bootstrap() {
        val starter = ModelCatalog.starter
        ModelCatalog.restorePersisted(prefs.advisorModelsJson)
        val savedAdvisor = AdvisorResult.fromJson(prefs.advisorJson)
        val selected = prefs.selectedModelId?.let { ModelCatalog.find(it) }
        val selectedReady = selected?.let {
            downloader.isInstalled(container.effectiveSpec(it))
        } == true
        val linuxReady = container.toolInstaller.isInstalled() || _ui.value.toolInstall.done
        val starterReady = downloader.isInstalled(container.effectiveSpec(starter))

        _ui.update {
            it.copy(
                advisor = savedAdvisor ?: it.advisor,
                nickname = prefs.nickname,
                avatar = prefs.avatarSeed,
                avatarPath = prefs.avatarPath,
                selectedId = prefs.selectedModelId,
                analysisDone = prefs.advisorReady && savedAdvisor != null,
                installed = downloader.installedIds(),
                installedQuants = installedQuantMap(),
                quantOverrides = quantOverrideMap()
            )
        }
        loadStoreCatalog()

        when {
            prefs.onboardingDone && prefs.nickname.isNotBlank() && selectedReady && linuxReady -> {
                _ui.update {
                    it.copy(
                        screen = MainScreen.CHAT,
                        analysisDone = true,
                        selectedId = prefs.selectedModelId
                    )
                }
            }
            !prefs.permissionsDone -> _ui.update { it.copy(screen = MainScreen.PERMISSIONS) }
            !starterReady -> {
                _ui.update { it.copy(screen = MainScreen.ONBOARD) }
                maybeStartStarterDownload()
            }
            selected != null -> {
                // Resume an interrupted "chosen model" step without repeating the search.
                container.toolInstaller.start()
                _ui.update { it.copy(screen = MainScreen.FINAL, selectedId = selected.id) }
                if (!selectedReady) startModelDownload(selected)
                maybeFinalize()
                if (prefs.advisorReady && savedAdvisor == null) beginAnalysis()
            }
            prefs.advisorReady && savedAdvisor != null -> {
                container.toolInstaller.start()
                _ui.update {
                    it.copy(
                        screen = MainScreen.PICK,
                        analysisDone = true,
                        advisor = savedAdvisor
                    )
                }
            }
            else -> {
                container.toolInstaller.start()
                beginAnalysis()
            }
        }
        _ui.update { it.copy(bootstrapDone = true) }
    }

    /**
     * The starter model is downloaded right after the permissions page, before
     * any analysis. Linux starts as soon as the starter model exists and runs in
     * parallel with the model search.
     */
    fun maybeStartStarterDownload() {
        if (!_ui.value.bootstrapDone && _ui.value.screen == MainScreen.PERMISSIONS) return
        // The one-time 1.x migration may still be moving rootfs/models; starting
        // the rootfs installer now would race its rename. bootstrap() calls back
        // here as soon as the move finishes.
        if (!container.migrationState.value.done) return
        val starter = ModelCatalog.starter
        val effective = container.effectiveSpec(starter)
        // Linux and the starter model are independent jobs. Starting the rootfs
        // extraction now means the "chosen model + Linux" step at the end has
        // little or nothing left to do instead of waiting for both in sequence.
        if (!container.toolInstaller.isInstalled() && !_ui.value.toolInstall.running) {
            container.toolInstaller.start()
        }
        if (downloader.isInstalled(effective)) {
            _ui.update {
                it.copy(
                    installed = downloader.installedIds(),
                    installedQuants = installedQuantMap()
                )
            }
            onStarterReady()
            return
        }
        downloader.dismissError(effective.id)
        downloader.start(effective)
    }

    fun startStarterDownload() = maybeStartStarterDownload()

    /** Starter is on disk: Linux starts now, the web model search starts too. */
    private fun onStarterReady() {
        if (!_ui.value.bootstrapDone && _ui.value.screen != MainScreen.ONBOARD) return
        if (!container.toolInstaller.isInstalled() && !_ui.value.toolInstall.running) {
            container.toolInstaller.start()
        }
        if (_ui.value.screen == MainScreen.ONBOARD) chooseNextAfterStarter()
    }

    private fun chooseNextAfterStarter() {
        ModelCatalog.restorePersisted(prefs.advisorModelsJson)
        val saved = AdvisorResult.fromJson(prefs.advisorJson)
        when {
            _ui.value.screen == MainScreen.CHAT || prefs.onboardingDone &&
                prefs.nickname.isNotBlank() -> Unit
            saved != null && prefs.advisorReady -> _ui.update {
                it.copy(screen = MainScreen.PICK, analysisDone = true, advisor = saved)
            }
            analysisJob?.isActive == true -> Unit
            else -> beginAnalysis()
        }
    }

    /** Adds one line to the live model-search feed. Only four lines stay visible. */
    private fun analysisSay(line: String) {
        val clean = line.trim()
        if (clean.isEmpty()) return
        _ui.update { state ->
            if (state.analysisLog.lastOrNull() == clean) state
            else state.copy(analysisLog = (state.analysisLog + clean).takeLast(4))
        }
    }

    private fun analysisProgress(value: Float, stage: String? = null) {
        _ui.update {
            it.copy(
                analysisProgress = maxOf(it.analysisProgress, value.coerceIn(0f, 1f)),
                analysisStage = stage ?: it.analysisStage
            )
        }
    }

    fun beginAnalysis() {
        if (analysisJob?.isActive == true) return
        val starter = ModelCatalog.starter
        val starterEffective = container.effectiveSpec(starter)
        if (!downloader.isInstalled(starterEffective)) {
            _ui.update { it.copy(screen = MainScreen.ONBOARD) }
            maybeStartStarterDownload()
            return
        }
        val hw = container.hardware
        _ui.update {
            it.copy(
                screen = MainScreen.ANALYZE,
                analysisDone = false,
                analysisProgress = 0.03f,
                analysisStage = "Проверяю устройство",
                analysisLog = emptyList()
            )
        }
        analysisSay("Устройство: ${hw.socLabel} · ОЗУ ${hw.ramGb} ГБ · ${hw.cores} ядер")
        analysisJob = viewModelScope.launch {
            try {
                // ---------------------------------------------------------- starter
                analysisProgress(0.07f, "Загружаю стартовую модель")
                AppLog.log("[ModelSearch] step=starter_load progress=0.07")
                val loaded = withTimeoutOrNull(18_000L) {
                    withContext(Dispatchers.IO) {
                        if (container.loadedModelId == starter.id && container.engine.isLoaded) {
                            true
                        } else {
                            runCatching { container.loadModel(starterEffective) }.getOrDefault(false)
                        }
                    }
                } ?: false
                AppLog.log("[ModelSearch] step=starter_ready progress=0.12 loaded=$loaded")
                analysisSay(
                    if (loaded) {
                        "стартовая модель в памяти · контекст ${container.engine.contextSize}"
                    } else {
                        "модель загрузится при первом сообщении"
                    }
                )

                // ------------------------------------------------------------- web
                val online = hasNetwork()
                analysisProgress(0.16f, if (online) "Ищу модели в интернете" else "Сети нет — беру каталог")
                analysisSay(
                    if (online) "ищу реальные GGUF-модели в интернете…"
                    else "сети нет — подбираю из проверенного каталога"
                )
                AppLog.log("[ModelSearch] step=network progress=0.16 online=$online")

                val scout = WebModelScout(container.engine)
                // Hard ceiling for the whole search. The scout bounds every HTTP
                // call and every LLM call internally; this is the final safety net
                // so the screen can never remain frozen at an intermediate stage.
                val result = withTimeoutOrNull(75_000L) {
                    scout.search(
                        hw = hw,
                        onLine = { line ->
                            analysisSay(line)
                            AppLog.log("[ModelSearch] ui ${line.take(100)}")
                        },
                        onProgress = { value, stage ->
                            AppLog.log(
                                "[ModelSearch] step=progress progress=${"%.2f".format(value)} stage=$stage"
                            )
                            analysisProgress(value, stage)
                        },
                        online = online
                    )
                }

                analysisProgress(0.90f, "Выбираю три модели")
                analysisSay("собираю три разные модели под этот телефон…")
                AppLog.log("[ModelSearch] step=ensure_three progress=0.90 result=${result != null}")
                val safeResult = result ?: run {
                    AppLog.log("[ModelSearch] step=timeout progress=0.90 fallback=deterministic")
                    analysisSay("поиск занял слишком долго — беру проверенный каталог")
                    val (s, b, c) = fallbackTriple(hw)
                    WebModelScout.Result(
                        speed = s,
                        brain = b,
                        coding = c,
                        note = if (online) "Офлайн-каталог (таймаут поиска)" else "Офлайн-каталог (нет сети)",
                        verified = 0,
                        fromWeb = false
                    )
                }
                val (speed, brain, coding) = ensureThree(safeResult, hw)
                AppLog.log(
                    "[ModelSearch] step=final progress=1.00 " +
                        "speed=${speed.firstOrNull()?.id} brain=${brain.firstOrNull()?.id} " +
                        "coding=${coding.firstOrNull()?.id}"
                )
                ModelCatalog.registerDynamic((speed + brain + coding).distinctBy { it.id })
                val bandwidth = io.zephyr.local.data.SpeedRepository.bandwidth(prefs)
                val advisor = AdvisorResult(
                    speed = speed,
                    brain = brain,
                    coding = coding,
                    note = safeResult.note,
                    neural = false,
                    threads = if (prefs.tuningDone && prefs.threads > 0) {
                        prefs.threads
                    } else {
                        HardwareProfiler.recommendedThreads(hw)
                    },
                    batch = PerformanceModel.recommendedBatch(hw),
                    context = PerformanceModel.fit(starter, hw, null, bandwidth).maxContext,
                    source = if (safeResult.fromWeb) "web" else ""
                )

                prefs.advisorJson = advisor.toJson()
                prefs.advisorModelsJson = ModelCatalog.encodePersisted(advisor.everything)
                prefs.advisorReady = true
                prefs.tuningThreads = advisor.threads
                prefs.tuningBatch = advisor.batch
                prefs.tuningContext = advisor.context
                // Do not preselect the starter: the three cards are a real choice.
                if (prefs.selectedModelId == null) prefs.selectedModelId = null

                analysisSay("готово: 3 проверенные модели")
                analysisProgress(1f, "Готово")
                _ui.update {
                    it.copy(
                        screen = MainScreen.PICK,
                        analysisDone = true,
                        advisor = advisor,
                        analysisProgress = 1f,
                        analysisStage = "Готово",
                        selectedId = prefs.selectedModelId,
                        installed = downloader.installedIds(),
                        installedQuants = installedQuantMap()
                    )
                }
                maybeRunStarterBenchmark(starterEffective, hw)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                AppLog.error("[ModelSearch] step=error progress=0.90", t)
                analysisSay("подбор прервался: ${t.message ?: t.javaClass.simpleName}")
                val (speed, brain, coding) = fallbackTriple(hw)
                val advisor = AdvisorResult(
                    speed = speed,
                    brain = brain,
                    coding = coding,
                    note = "Проверенный офлайн-каталог",
                    neural = false,
                    threads = HardwareProfiler.recommendedThreads(hw),
                    batch = PerformanceModel.recommendedBatch(hw),
                    context = PerformanceModel.fit(starter, hw).maxContext
                )
                prefs.advisorJson = advisor.toJson()
                prefs.advisorModelsJson = ModelCatalog.encodePersisted(advisor.everything)
                prefs.advisorReady = true
                _ui.update {
                    it.copy(
                        screen = MainScreen.PICK,
                        analysisDone = true,
                        advisor = advisor,
                        analysisProgress = 1f,
                        analysisStage = "Готово",
                        installed = downloader.installedIds(),
                        installedQuants = installedQuantMap()
                    )
                }
                maybeRunStarterBenchmark(starterEffective, hw)
            }
        }
    }

    /** True when Android reports a usable network; offline means instant fallback. */
    private fun hasNetwork(): Boolean = runCatching {
        val cm = getApplication<Application>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
    }.getOrDefault(false)

    /**
     * The micro-benchmark/tuning is an analysis sub-step with a hard timeout and
     * silent fallback. It never blocks the three cards or their download.
     */
    private fun maybeRunStarterBenchmark(starter: ModelSpec, hw: HardwareProfile) {
        if (prefs.benchmarkDone || benchmarkJob?.isActive == true) return
        if (!container.engine.isLoaded) {
            AppLog.log("[Bench] стартовая модель не в памяти — бенчмарк пропущен")
            return
        }
        benchmarkJob = viewModelScope.launch(Dispatchers.IO) {
            // Never fight a still-unwinding analysis call over the native context.
            val freeAt = System.currentTimeMillis() + 5_000L
            while (container.engine.isBusy && System.currentTimeMillis() < freeAt) delay(50)
            if (container.engine.isBusy) {
                AppLog.log("[Bench] движок занят — бенчмарк пропущен")
                return@launch
            }
            val measured = runCatching {
                withTimeoutOrNull(25_000) {
                    ModelBenchmark.run(container.engine, prefs, starter, hw)
                }
            }.getOrNull()
            if (measured != null) {
                AppLog.log("[Bench] фон завершён: ${formatTokensPerSec(measured)} ток/с")
                _ui.update { it.copy(catalog = ModelCatalog.all) }
            } else {
                AppLog.log("[Bench] фон без результата — остаюсь на профиле SoC")
            }
        }
    }

    private fun ensureThree(
        result: WebModelScout.Result,
        hw: HardwareProfile
    ): Triple<List<ModelSpec>, List<ModelSpec>, List<ModelSpec>> {
        val starterId = ModelCatalog.starter.id
        val used = mutableSetOf<String>()
        val families = mutableSetOf<String>()
        val fitting = ModelCatalog.all.asSequence()
            .filter { it.id != starterId }
            .map { PerformanceModel.fit(it, hw) }
            .filter { it.fits && it.tokPerSec >= 4f }
            .sortedByDescending { it.score }
            .map { it.spec }
            .toList()
        val heuristic = PerformanceModel.heuristicSelection(hw)
            .let { it.first + it.second + it.third }
        val pool = (result.everything + result.speed + result.brain + result.coding + heuristic + fitting +
            ModelCatalog.all.filter { it.id != starterId })
            .filter { it.id != starterId }
            .distinctBy { it.id }

        fun pick(predicate: (ModelSpec) -> Boolean): ModelSpec? {
            val candidates = pool.filter { predicate(it) && it.id !in used }
            val freshFamily = candidates.firstOrNull { it.family !in families }
            val chosen = freshFamily ?: candidates.firstOrNull()
            if (chosen != null) {
                used += chosen.id
                families += chosen.family
            }
            return chosen
        }

        val speed = pick { it.paramsB <= 3.2 }
            ?: pick { it.isFast }
            ?: pick { true }
        val brain = pick { it.paramsB >= 4.0 && !it.reasoning }
            ?: pick { it.paramsB >= 4.0 }
            ?: pick { it.isSmart }
            ?: pick { true }
        val coding = pick { it.isCoder }
            ?: pick { it.supportsTools }
            ?: pick { true }
        // Absolute safety net: exactly three distinct entries, even on a tiny
        // catalogue or after a totally empty web result. Censorship mapping can
        // point several catalogue rows at the same abliterated weight, so the
        // final pass re-checks ids after the swap.
        val safePool = pool.ifEmpty { ModelCatalog.all }
        fun nonNull(spec: ModelSpec?): ModelSpec =
            spec ?: safePool.firstOrNull { it.id !in used } ?: safePool.first()
        val s = ModelCatalog.applyCensorship(nonNull(speed), prefs.uncensored)
        used += s.id
        val b = ModelCatalog.applyCensorship(nonNull(brain), prefs.uncensored)
        used += b.id
        val c = ModelCatalog.applyCensorship(nonNull(coding), prefs.uncensored)
        return distinctCards(s, b, c, hw)
    }

    /**
     * Guarantees three different cards after the optional uncensored swap.
     * Several catalogue entries intentionally map to one abliterated weight, so
     * without this pass two of the three cards could show the same model.
     */
    private fun distinctCards(
        speed: ModelSpec,
        brain: ModelSpec,
        coding: ModelSpec,
        hw: HardwareProfile
    ): Triple<List<ModelSpec>, List<ModelSpec>, List<ModelSpec>> {
        val starterId = ModelCatalog.starter.id
        val alternatives = (ModelCatalog.all.asSequence()
            .filter { it.id != starterId }
            .map { PerformanceModel.fit(it, hw) }
            .filter { it.fits }
            .sortedByDescending { it.score }
            .map { it.spec } + ModelCatalog.all.asSequence().filter { it.id != starterId })
            .map { ModelCatalog.applyCensorship(it, prefs.uncensored) }
            .distinctBy { it.id }
            .toList()
        val used = mutableSetOf<String>()
        fun settle(preferred: ModelSpec): ModelSpec {
            val applied = ModelCatalog.applyCensorship(preferred, prefs.uncensored)
            if (used.add(applied.id)) return applied
            return alternatives.firstOrNull { used.add(it.id) } ?: applied
        }
        val s = settle(speed)
        val b = settle(brain)
        val c = settle(coding)
        return Triple(listOf(s), listOf(b), listOf(c))
    }

    private fun fallbackTriple(hw: HardwareProfile): Triple<List<ModelSpec>, List<ModelSpec>, List<ModelSpec>> {
        val starterId = ModelCatalog.starter.id
        val fits = ModelCatalog.all.asSequence()
            .filter { it.id != starterId }
            .map { PerformanceModel.fit(it, hw) }
            .filter { it.fits }
            .sortedByDescending { it.score }
            .map { it.spec }
            .toList()
        val pool = fits.ifEmpty { ModelCatalog.all.filter { it.id != starterId } }
            .ifEmpty { ModelCatalog.all }
        val speed = pool.firstOrNull { it.paramsB <= 3.2 } ?: pool.first()
        val brain = pool.firstOrNull { it.paramsB >= 4.0 && it.id != speed.id }
            ?: pool.firstOrNull { it.id != speed.id } ?: speed
        val coding = pool.firstOrNull { (it.isCoder || it.supportsTools) && it.id != speed.id && it.id != brain.id }
            ?: pool.firstOrNull { it.id != speed.id && it.id != brain.id } ?: brain
        return distinctCards(speed, brain, coding, hw)
    }

    /** Picking a card begins the chosen-model + Linux final step. */
    fun selectModel(spec: ModelSpec, openChat: Boolean = true) {
        ModelCatalog.registerDynamic(listOf(spec))
        val effective = container.effectiveSpec(spec)
        prefs.selectedModelId = spec.id
        _ui.update {
            it.copy(
                selectedId = spec.id,
                screen = MainScreen.FINAL,
                settingsOpen = false,
                storeOpen = false
            )
        }
        if (!container.toolInstaller.isInstalled() && !_ui.value.toolInstall.running) {
            container.toolInstaller.start()
        }
        if (!downloader.isInstalled(effective)) {
            downloader.dismissError(effective.id)
            downloader.start(effective)
        }
        maybeFinalize()
        if (!openChat) return
    }

    private fun finalReady(): Boolean {
        val selected = ModelCatalog.find(prefs.selectedModelId) ?: return false
        val modelReady = downloader.isInstalled(container.effectiveSpec(selected))
        val linuxReady = container.toolInstaller.isInstalled() || _ui.value.toolInstall.done
        return modelReady && linuxReady
    }

    private fun maybeFinalize() {
        if (_ui.value.screen != MainScreen.FINAL) return
        if (!finalReady()) return
        if (prefs.nickname.isBlank()) {
            _ui.update {
                it.copy(
                    screen = MainScreen.REGISTER,
                    selectedId = prefs.selectedModelId,
                    installed = downloader.installedIds(),
                    installedQuants = installedQuantMap()
                )
            }
            return
        }
        prefs.onboardingDone = true
        _ui.update {
            it.copy(
                screen = MainScreen.CHAT,
                selectedId = prefs.selectedModelId,
                analysisDone = true,
                engineLoading = true,
                installed = downloader.installedIds(),
                installedQuants = installedQuantMap()
            )
        }
        // Warm the chosen model in the background so the first message is fast.
        // A full-size context can fail on a freshly booted phone; retry smaller
        // instead of leaving the chat with an unloaded engine.
        viewModelScope.launch(Dispatchers.IO) {
            val selected = ModelCatalog.find(prefs.selectedModelId) ?: return@launch
            val effective = container.effectiveSpec(selected)
            val ok = container.loadModel(effective) ||
                container.loadModel(effective, contextOverride = 4096) ||
                container.loadModel(effective, contextOverride = 2048)
            if (!ok) {
                AppLog.log(
                    "[Load] выбранная модель не загрузилась при входе в чат: ${selected.name} · " +
                        (container.engine.lastError ?: "причина неизвестна")
                )
            }
            _ui.update { it.copy(engineLoading = false) }
        }
    }

    /**
     * Hot model swap from inside the chat: unloads the current weights, loads the
     * new ones and keeps the conversation. The next message goes to the new model.
     */
    fun switchChatModel(spec: ModelSpec) {
        if (container.engine.isBusy) {
            _ui.update { it.copy(toast = "Дождитесь окончания генерации, затем смените модель") }
            return
        }
        val effective = container.effectiveSpec(spec)
        if (spec.id == prefs.selectedModelId && container.loadedModelId == spec.id &&
            container.loadedQuant == effective.quant
        ) return
        if (!downloader.isInstalled(effective)) {
            _ui.update {
                it.copy(toast = "Сначала скачайте ${spec.name} · ${effective.quant}")
            }
            return
        }
        val previousId = prefs.selectedModelId
        val previousSpec = previousId?.let { ModelCatalog.find(it) }
        _ui.update {
            it.copy(
                engineLoading = true,
                toast = "Переключаю на ${spec.name} · ${effective.quant}…"
            )
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                // loadModel already stops and waits for any native call to unwind.
                container.loadModel(effective)
            }
            if (ok) {
                prefs.selectedModelId = spec.id
                _ui.update {
                    it.copy(
                        selectedId = spec.id,
                        engineLoading = false,
                        installed = downloader.installedIds(),
                        installedQuants = installedQuantMap(),
                        toast = "${spec.name} готова"
                    )
                }
            } else {
                AppLog.log(
                    "[Load] смена модели на ${spec.name} не удалась: " +
                        (container.engine.lastError ?: "причина неизвестна")
                )
                // Roll back to the previously selected model and try to bring it
                // back into memory so the chat stays usable.
                val restored = withContext(Dispatchers.IO) {
                    if (previousSpec != null && container.loadedModelId != previousSpec.id) {
                        val prevEffective = container.effectiveSpec(previousSpec)
                        if (downloader.isInstalled(prevEffective)) {
                            container.loadModel(prevEffective)
                        } else {
                            false
                        }
                    } else {
                        container.loadedModelId == previousSpec?.id
                    }
                }
                _ui.update {
                    it.copy(
                        selectedId = previousId,
                        engineLoading = false,
                        installed = downloader.installedIds(),
                        installedQuants = installedQuantMap(),
                        toast = if (restored && previousSpec != null) {
                            "Не удалось загрузить ${spec.name}, осталась ${previousSpec.name}"
                        } else {
                            "Не удалось загрузить ${spec.name}"
                        }
                    )
                }
            }
        }
    }

    fun markFoldersReady() {
        prefs.foldersConfigured = true
        _ui.update { it.copy(foldersReady = true) }
    }

    /** Download the exact effective (auto or manually chosen) quant. */
    fun download(spec: ModelSpec) {
        startModelDownload(spec)
    }

    private fun startModelDownload(spec: ModelSpec) {
        val effective = container.effectiveSpec(spec)
        downloader.dismissError(effective.id)
        downloader.start(effective)
    }

    /** Manual quant override. `null` returns the model to the automatic pick. */
    fun setQuant(spec: ModelSpec, quant: String?) {
        val label = quant?.takeIf { spec.hasQuant(it) }?.let { io.zephyr.local.data.Quants.labelOf(it) }
        prefs.setQuantChoice(spec.id, label)
        _ui.update {
            it.copy(
                quantOverrides = quantOverrideMap(),
                toast = if (label == null) "${spec.name}: квант подбирается автоматически"
                else "${spec.name}: ${label}"
            )
        }
    }

    /**
     * Global censorship preference. When a same-class variant exists we switch to
     * it if it is already downloaded, otherwise the prompt changes and the user is
     * offered the matching model.
     */
    fun setUncensored(value: Boolean) {
        prefs.uncensored = value
        _ui.update { it.copy(uncensored = value) }
        val current = ModelCatalog.find(prefs.selectedModelId) ?: ModelCatalog.starter
        val target = ModelCatalog.applyCensorship(current, value)
        if (target.id == current.id) return
        val effective = container.effectiveSpec(target)
        if (downloader.isInstalled(effective)) {
            prefs.selectedModelId = target.id
            _ui.update {
                it.copy(
                    selectedId = target.id,
                    toast = "Модель: ${target.name} · ${if (value) "без цензуры" else "с цензурой"}"
                )
            }
        } else {
            _ui.update {
                it.copy(
                    toast = if (value)
                        "Для режима без цензуры скачайте ${target.name} в магазине"
                    else
                        "Для режима с цензурой скачайте ${target.name} в магазине"
                )
            }
        }
    }

    fun cancelDownload(spec: ModelSpec) {
        downloader.cancel(spec.id)
        if (queueJob?.isActive == true) {
            queueJob?.cancel()
            _ui.update { it.copy(toast = "Загрузка раздела остановлена") }
        }
    }

    fun deleteModel(spec: ModelSpec) {
        if (spec.id == ModelCatalog.starter.id) {
            _ui.update { it.copy(toast = "Системная модель — её нельзя удалить") }
            return
        }
        downloader.delete(spec)
        if (prefs.selectedModelId == spec.id) {
            val fallback = ModelCatalog.starter
            val next = if (downloader.hasModelFile(fallback.id)) fallback.id else null
            prefs.selectedModelId = next
            _ui.update { it.copy(selectedId = next) }
        }
        if (container.loadedModelId == spec.id) {
            viewModelScope.launch(Dispatchers.IO) { container.unload() }
        }
        _ui.update {
            it.copy(
                installed = downloader.installedIds(),
                installedQuants = installedQuantMap(),
                toast = "Удалено: ${spec.name}"
            )
        }
    }

    fun downloadSection(models: List<ModelSpec>) {
        val pending = models
            .map { container.effectiveSpec(it) }
            .filterNot { downloader.isInstalled(it) }
        if (pending.isEmpty()) {
            _ui.update { it.copy(toast = "Все модели раздела уже скачаны") }
            return
        }
        queueJob?.cancel()
        queueJob = viewModelScope.launch {
            var done = 0
            var failed = 0
            var cancelled = 0
            for (spec in pending) {
                downloader.start(spec)
                val status = withTimeoutOrNull(45 * 60 * 1000L) {
                    downloader.states.first { map ->
                        when (map[spec.id]?.status) {
                            DownloadStatus.COMPLETED, DownloadStatus.FAILED, DownloadStatus.CANCELLED -> true
                            else -> false
                        }
                    }[spec.id]?.status
                }
                when (status) {
                    DownloadStatus.COMPLETED -> done++
                    DownloadStatus.CANCELLED -> {
                        cancelled++
                        break
                    }
                    DownloadStatus.FAILED -> failed++
                    null -> {
                        downloader.cancel(spec.id)
                        failed++
                        break
                    }
                    else -> Unit
                }
            }
            val parts = buildList {
                if (done > 0) add("готово $done")
                if (failed > 0) add("с ошибкой $failed")
                if (cancelled > 0) add("отменено $cancelled")
            }
            val summary = if (parts.isEmpty()) "Загрузки раздела завершены"
            else "Загрузки раздела: " + parts.joinToString(" · ")
            _ui.update { it.copy(toast = summary) }
        }
    }

    fun setOnlyMine(value: Boolean) {
        prefs.onlyMyPhone = value
        _ui.update { it.copy(onlyMine = value) }
    }

    fun openSettings() {
        _ui.update { it.copy(settingsOpen = true) }
    }

    fun closeSettings() {
        _ui.update { it.copy(settingsOpen = false) }
    }

    fun openStore() {
        // Direct navigation: settings is closed so the store is the topmost
        // screen immediately (no intermediate settings page or hidden overlay).
        _ui.update { it.copy(settingsOpen = false, storeOpen = true) }
        loadStoreCatalog()
    }

    fun closeStore() {
        _ui.update { it.copy(storeOpen = false) }
    }

    /** Pulls the live Hugging Face store catalogue (24 h cache in the repository). */
    fun loadStoreCatalog() {
        if (storeJob?.isActive == true) return
        storeJob = viewModelScope.launch {
            _ui.update { it.copy(storeLoading = true, catalog = ModelCatalog.all) }
            val models = container.hfStore.load(force = false) { line ->
                AppLog.log("[Store] $line")
            }
            _ui.update {
                it.copy(
                    catalog = ModelCatalog.all,
                    storeLoading = false,
                    installed = downloader.installedIds(),
                    installedQuants = installedQuantMap()
                )
            }
            if (models.isEmpty()) AppLog.log("[Store] офлайн-каталог без изменений")
        }
    }

    fun toast(message: String) {
        _ui.update { it.copy(toast = message) }
    }

    fun clearToast() {
        _ui.update { it.copy(toast = null) }
    }

    fun reanalyze() {
        val starter = ModelCatalog.starter
        if (!downloader.hasModelFile(starter.id)) {
            _ui.update { it.copy(settingsOpen = false, screen = MainScreen.ONBOARD, toast = "Нужна стартовая модель") }
            return
        }
        prefs.advisorReady = false
        _ui.update {
            it.copy(
                settingsOpen = false,
                storeOpen = false,
                advisor = null,
                analysisDone = false,
                analysisProgress = 0f
            )
        }
        beginAnalysis()
    }

    fun modelsForStore(): List<ModelSpec> = _ui.value.catalog

    override fun onCleared() {
        super.onCleared()
        analysisJob?.cancel()
        queueJob?.cancel()
        benchmarkJob?.cancel()
        storeJob?.cancel()
    }
}

package io.zephyr.local

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.HardwareProfiler
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.engine.AdvisorResult
import io.zephyr.local.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class MainScreen { ONBOARD, ANALYZE, PICK, CHAT }

data class AppUiState(
    val screen: MainScreen = MainScreen.ONBOARD,
    val hardware: HardwareProfile? = null,
    val advisor: AdvisorResult? = null,
    val analysisProgress: Float = 0f,
    val analysisStage: String = "",
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val installed: Set<String> = emptySet(),
    val selectedId: String? = null,
    val onlyMine: Boolean = true,
    val settingsOpen: Boolean = false,
    val storeOpen: Boolean = false,
    val engineLoading: Boolean = false,
    val toast: String? = null,
    val bootstrapDone: Boolean = false
) {
    val starterInstalled: Boolean get() = installed.contains(ModelCatalog.starter.id)
    val activeDownload: DownloadProgress? get() = downloads.values.firstOrNull { it.isActive }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val container = (app as ZephyrApp).container
    private val prefs = container.prefs
    private val downloader = container.downloader

    private val _ui = MutableStateFlow(
        AppUiState(
            hardware = container.hardware,
            onlyMine = prefs.onlyMyPhone,
            installed = downloader.installedIds(),
            selectedId = prefs.selectedModelId,
            advisor = AdvisorResult.fromJson(prefs.advisorJson)
        )
    )
    val ui: StateFlow<AppUiState> = _ui.asStateFlow()

    private var analysisJob: Job? = null
    private var queueJob: Job? = null

    init {
        AppLog.lifecycle("AppViewModel", "init")
        viewModelScope.launch {
            runCatching {
                downloader.states.collect { map ->
                    val wasStarterInstalled = _ui.value.starterInstalled
                    val installed = downloader.installedIds()
                    _ui.update { it.copy(downloads = map, installed = installed) }
                    persistActiveDownloads(map)
                    if (!wasStarterInstalled && installed.contains(ModelCatalog.starter.id) &&
                        _ui.value.screen == MainScreen.ONBOARD
                    ) {
                        beginAnalysis()
                    }
                }
            }.onFailure { AppLog.log("AppViewModel", "collector downloads сорвался", it) }
        }
        // Сохранение экрана для восстановления состояния при выходе/входе (4.1–4.2).
        viewModelScope.launch {
            runCatching {
                _ui.map { it.screen }.distinctUntilChanged().collect { screen ->
                    prefs.lastScreen = screen.name
                    AppLog.log("State", "screen -> ${screen.name}")
                }
            }.onFailure { AppLog.log("AppViewModel", "collector screen сорвался", it) }
        }
        // Докачка загрузок, которые шли в момент выхода из приложения (4.3).
        viewModelScope.launch {
            delay(400)
            runCatching { resumeInterruptedDownloads() }
                .onFailure { AppLog.log("AppViewModel", "resume загрузок сорвался", it) }
        }
        viewModelScope.launch {
            delay(280)
            runCatching { bootstrap() }
                .onFailure { AppLog.log("AppViewModel", "bootstrap сорвался", it) }
        }
    }

    /** Продолжает загрузки, активные в момент прошлого выхода (Range-resume с .part). */
    private fun resumeInterruptedDownloads() {
        val pending = prefs.activeDownloadIds()
        if (pending.isEmpty()) return
        val resumed = pending.filter { id ->
            val spec = ModelCatalog.find(id) ?: return@filter false
            !downloader.isInstalled(spec)
        }
        if (resumed.isEmpty()) {
            prefs.setActiveDownloadIds(emptySet())
            return
        }
        AppLog.log("State", "продолжаю прерванные загрузки: $resumed")
        resumed.forEach { id -> ModelCatalog.find(id)?.let { downloader.start(it) } }
    }

    private fun persistActiveDownloads(map: Map<String, DownloadProgress>) {
        val active = map.filterValues { it.isActive }.keys
        if (active.isNotEmpty() || map.isNotEmpty()) {
            val terminal = map.filterValues {
                it.status == DownloadStatus.COMPLETED ||
                    it.status == DownloadStatus.FAILED ||
                    it.status == DownloadStatus.CANCELLED
            }.keys
            val stillPending = (prefs.activeDownloadIds() + active) - terminal
            prefs.setActiveDownloadIds(stillPending)
        }
    }

    private fun bootstrap() {
        val starter = ModelCatalog.starter
        val savedAdvisor = AdvisorResult.fromJson(prefs.advisorJson)
        val selectedSpec = ModelCatalog.find(prefs.selectedModelId)
        val restored = prefs.lastScreen
        AppLog.log(
            "Bootstrap",
            "onboarding=${prefs.onboardingDone} advisorReady=${prefs.advisorReady} " +
                "starterInstalled=${downloader.isInstalled(starter)} lastScreen=$restored"
        )

        _ui.update {
            it.copy(
                advisor = savedAdvisor ?: it.advisor,
                selectedId = prefs.selectedModelId,
                installed = downloader.installedIds()
            )
        }

        when {
            !prefs.onboardingDone || !downloader.isInstalled(starter) || _ui.value.installed.isEmpty() -> {
                AppLog.log("Bootstrap", " -> ONBOARD (первый запуск/нет стартовой модели)")
                _ui.update { it.copy(screen = MainScreen.ONBOARD) }
                startStarterDownload()
            }
            savedAdvisor == null || !prefs.advisorReady -> {
                AppLog.log("Bootstrap", " -> ANALYZE (подбор ещё не выполнялся)")
                beginAnalysis()
            }
            else -> {
                // Восстановление последнего экрана (4.1–4.2): CHAT только если модель на месте.
                val selectedOk = selectedSpec != null && downloader.isInstalled(selectedSpec)
                val target = when {
                    restored == MainScreen.CHAT.name && selectedOk -> MainScreen.CHAT
                    restored == MainScreen.CHAT.name -> MainScreen.PICK
                    restored == MainScreen.PICK.name -> MainScreen.PICK
                    selectedOk -> MainScreen.CHAT
                    else -> MainScreen.PICK
                }
                AppLog.log("Bootstrap", " -> $target (восстановлено из '$restored')")
                _ui.update {
                    it.copy(
                        screen = target,
                        selectedId = selectedSpec?.id ?: prefs.selectedModelId
                    )
                }
            }
        }
        _ui.update { it.copy(bootstrapDone = true) }
    }

    fun startStarterDownload() {
        val starter = ModelCatalog.starter
        if (downloader.isInstalled(starter)) {
            _ui.update { it.copy(installed = downloader.installedIds()) }
            beginAnalysis()
            return
        }
        downloader.dismissError(starter.id)
        downloader.start(starter)
    }

    fun beginAnalysis() {
        if (analysisJob?.isActive == true) return
        val starter = ModelCatalog.starter
        if (!downloader.isInstalled(starter)) {
            _ui.update { it.copy(screen = MainScreen.ONBOARD) }
            startStarterDownload()
            return
        }
        _ui.update {
            it.copy(
                screen = MainScreen.ANALYZE,
                analysisProgress = 0.03f,
                analysisStage = "Готовлю локальную модель"
            )
        }
        AppLog.step("A", "поиск моделей начат")
        analysisJob = viewModelScope.launch {
            // Весь этап «поиска моделей под телефон» защищён: исключение на любом
            // шаге не роняет приложение, а уводит в fallback и на экран выбора.
            var hw: HardwareProfile = container.hardware
            try {
                // ── Шаги A–C: чтение SoC, ОЗУ и ядер — в фоне (Dispatchers.IO) ──
                hw = withContext(Dispatchers.IO) {
                    HardwareProfiler.read(container.appContext)
                }

                // ── Шаг D: построение списка моделей (ModelCatalog) ──
                val fits = withContext(Dispatchers.Default) {
                    PerformanceModel.fitsAll(hw, onlyMine = false)
                }
                AppLog.step("D", "Подобрано моделей: ${fits.size}")
            } catch (t: Throwable) {
                AppLog.step("D", "сбой подготовки списка — продолжаю с эвристикой", t)
                hw = runCatching { container.hardware }
                    .getOrDefault(HardwareProfiler.fallback(container.appContext, reason = "analysis"))
            }

            try {
                val loaded = withContext(Dispatchers.IO) {
                    runCatching { container.loadModel(starter, contextOverride = 8192) }
                        .getOrDefault(false)
                }
                if (!loaded) {
                    AppLog.step("A", "движок недоступен — считаю по профилю устройства")
                    _ui.update { it.copy(analysisStage = "Движок недоступен — считаю по профилю устройства") }
                    delay(900)
                }
                val result = runCatching {
                    container.advisor.analyze(hw) { progress, stage ->
                        _ui.update {
                            it.copy(
                                analysisProgress = progress.coerceIn(0.03f, 0.985f),
                                analysisStage = stage
                            )
                        }
                    }
                }.getOrElse { t ->
                    AppLog.step("D", "анализ недоступен — эвристика по профилю ${hw.socLabel}", t)
                    val (speed, brain, coding) = PerformanceModel.heuristicSelection(hw)
                    AdvisorResult(
                        speed = speed,
                        brain = brain,
                        coding = coding,
                        note = "Подобрано по профилю ${hw.socLabel}",
                        neural = false,
                        threads = HardwareProfiler.recommendedThreads(hw),
                        batch = 256,
                        context = 8192
                    )
                }
                prefs.advisorJson = result.toJson()
                prefs.advisorReady = true
                prefs.tuningThreads = result.threads
                prefs.tuningBatch = result.batch
                prefs.tuningContext = result.context
                prefs.onboardingDone = true
                if (prefs.selectedModelId == null) prefs.selectedModelId = starter.id

                AppLog.step(
                    "D",
                    "подбор готов: speed=${result.speed.size} brain=${result.brain.size} " +
                        "coding=${result.coding.size} neural=${result.neural}"
                )
                AppLog.step("E", "Переход на ModelSelectionScreen")
                _ui.update {
                    it.copy(
                        screen = MainScreen.PICK,
                        advisor = result,
                        analysisProgress = 1f,
                        analysisStage = "Готово",
                        selectedId = prefs.selectedModelId,
                        installed = downloader.installedIds()
                    )
                }
            } catch (t: Throwable) {
                // Абсолютный fallback: никогда не зависаем на ANALYZE и не падаем.
                AppLog.step("E", "краш на этапе поиска моделей — уводим в эвристику", t)
                val result = runCatching {
                    val (speed, brain, coding) = PerformanceModel.heuristicSelection(hw)
                    AdvisorResult(
                        speed = speed,
                        brain = brain,
                        coding = coding,
                        note = "Подобрано по профилю ${hw.socLabel}",
                        neural = false,
                        threads = HardwareProfiler.recommendedThreads(hw),
                        batch = 256,
                        context = 8192
                    )
                }.getOrNull()
                runCatching {
                    prefs.advisorReady = true
                    prefs.onboardingDone = true
                    result?.let { prefs.advisorJson = it.toJson() }
                }
                AppLog.step("E", "Переход на ModelSelectionScreen (после сбоя)")
                _ui.update {
                    it.copy(
                        screen = MainScreen.PICK,
                        advisor = result,
                        analysisProgress = 1f,
                        analysisStage = "Готово",
                        selectedId = prefs.selectedModelId,
                        installed = runCatching { downloader.installedIds() }.getOrDefault(emptySet())
                    )
                }
            }
        }
    }

    fun selectModel(spec: ModelSpec, openChat: Boolean = true) {
        prefs.selectedModelId = spec.id
        _ui.update { it.copy(selectedId = spec.id) }
        if (!openChat) return
        if (!downloader.isInstalled(spec)) {
            _ui.update { it.copy(toast = "Сначала скачайте ${spec.name}") }
            return
        }
        _ui.update {
            it.copy(
                screen = MainScreen.CHAT,
                settingsOpen = false,
                storeOpen = false,
                engineLoading = true,
                toast = "Загружаю ${spec.name} в память…"
            )
        }
        viewModelScope.launch {
            val ok = runCatching { withContext(Dispatchers.IO) { container.loadModel(spec) } }
                .onFailure { AppLog.log("AppViewModel", "loadModel(${spec.id}) сорвался", it) }
                .getOrDefault(false)
            _ui.update {
                it.copy(
                    engineLoading = false,
                    toast = if (ok) null else "Не удалось загрузить ${spec.name}"
                )
            }
        }
    }

    fun download(spec: ModelSpec) {
        downloader.dismissError(spec.id)
        downloader.start(spec)
    }

    fun cancelDownload(spec: ModelSpec) {
        downloader.cancel(spec.id)
    }

    fun deleteModel(spec: ModelSpec) {
        downloader.delete(spec)
        if (prefs.selectedModelId == spec.id) {
            val fallback = ModelCatalog.starter
            val next = if (downloader.isInstalled(fallback)) fallback.id else null
            prefs.selectedModelId = next
            _ui.update { it.copy(selectedId = next) }
            if (container.loadedModelId == spec.id) {
                viewModelScope.launch(Dispatchers.IO) { container.unload() }
            }
        }
        _ui.update { it.copy(installed = downloader.installedIds(), toast = "Удалено: ${spec.name}") }
    }

    fun downloadSection(models: List<ModelSpec>) {
        val pending = models.filterNot { downloader.isInstalled(it) }
        if (pending.isEmpty()) {
            _ui.update { it.copy(toast = "Все модели раздела уже скачаны") }
            return
        }
        queueJob?.cancel()
        queueJob = viewModelScope.launch {
            for (spec in pending) {
                downloader.start(spec)
                withTimeoutOrNull(45 * 60 * 1000L) {
                    downloader.states.first { map ->
                        when (map[spec.id]?.status) {
                            DownloadStatus.COMPLETED, DownloadStatus.FAILED, DownloadStatus.CANCELLED -> true
                            else -> false
                        }
                    }
                }
            }
            _ui.update { it.copy(toast = "Загрузки раздела завершены") }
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
        _ui.update { it.copy(storeOpen = true) }
    }

    fun closeStore() {
        _ui.update { it.copy(storeOpen = false) }
    }

    fun toast(message: String) {
        _ui.update { it.copy(toast = message) }
    }

    fun clearToast() {
        _ui.update { it.copy(toast = null) }
    }

    fun reanalyze() {
        val starter = ModelCatalog.starter
        if (!downloader.isInstalled(starter)) {
            _ui.update { it.copy(settingsOpen = false, screen = MainScreen.ONBOARD, toast = "Нужна стартовая модель") }
            return
        }
        prefs.advisorReady = false
        _ui.update { it.copy(settingsOpen = false, storeOpen = false) }
        beginAnalysis()
    }

    fun modelsForStore(): List<ModelSpec> = ModelCatalog.all

    override fun onCleared() {
        super.onCleared()
        AppLog.lifecycle("AppViewModel", "onCleared")
        analysisJob?.cancel()
        queueJob?.cancel()
    }
}

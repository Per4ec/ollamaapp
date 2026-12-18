package io.zephyr.local

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.zephyr.local.data.AppThemes
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.ui.ChatScreen
import io.zephyr.local.ui.FinalizeScreen
import io.zephyr.local.ui.ModelPickerScreen
import io.zephyr.local.ui.ModelStoreScreen
import io.zephyr.local.ui.OnboardingScreen
import io.zephyr.local.ui.PermissionsScreen
import io.zephyr.local.ui.RegistrationScreen
import io.zephyr.local.ui.SettingsScreen
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.components.LumenSky
import io.zephyr.local.ui.components.LumenSplash
import io.zephyr.local.ui.components.StardustState
import io.zephyr.local.ui.components.stardustTouch
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.themeIsDark
import io.zephyr.local.ui.theme.wash
import io.zephyr.local.ui.theme.LumenTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // No frame-rate cap: ask the compositor for the fastest panel mode right away.
        applyHighestRefreshRate()
        setContent {
            val prefs = (applicationContext as LumenApp).container.prefs
            var themeId by remember { mutableStateOf(prefs.themeId) }
            val dark = themeIsDark(themeId)
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            LumenTheme(themeId) {
                LumenRoot(
                    themeId = themeId,
                    onSelectTheme = { id ->
                        prefs.themeId = id
                        themeId = id
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyHighestRefreshRate()
    }

    /**
     * Picks the display mode with the highest refresh rate (120 Hz on capable
     * panels) and pins the window to it. Nothing here throttles Compose: the
     * frame clock simply follows the panel, so animations run at the native Hz.
     */
    private fun applyHighestRefreshRate() {
        runCatching {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val modes = display.supportedModes ?: return
            val best = modes.maxByOrNull { it.refreshRate } ?: return
            val attrs = window.attributes
            if (attrs.preferredDisplayModeId != best.modeId) {
                attrs.preferredDisplayModeId = best.modeId
            }
            // Belt and braces for OEMs that ignore the mode id but honour the rate hint.
            if (attrs.preferredRefreshRate != best.refreshRate) {
                attrs.preferredRefreshRate = best.refreshRate
            }
            window.attributes = attrs
        }
    }
}

@Composable
fun LumenRoot(
    themeId: String = AppThemes.DEFAULT_ID,
    onSelectTheme: (String) -> Unit = {}
) {
    val appVm: AppViewModel = viewModel()
    val chatVm: ChatViewModel = viewModel()
    val state by appVm.ui.collectAsStateWithLifecycle()
    val chat by chatVm.ui.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current

    val overlayOpen = state.settingsOpen || state.storeOpen
    val chatVisible = state.screen == MainScreen.CHAT && !overlayOpen

    LaunchedEffect(state.selectedId, chat.engineLoading) {
        chatVm.refreshSelectedModel()
    }

    BackHandler(enabled = chat.generating && chatVisible) { chatVm.stop() }
    BackHandler(enabled = state.storeOpen) { appVm.closeStore() }
    BackHandler(enabled = state.settingsOpen) { appVm.closeSettings() }

    val sky = remember { StardustState() }
    var splashDone by rememberSaveable { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .stardustTouch(sky)
    ) {
        // One shared star field sits behind every screen. Screens themselves are
        // transparent; only sheets paint their own translucent surface.
        LumenSky(touch = sky, calm = chat.generating)

        AnimatedContent(
            // ANALYZE and PICK are the same screen: the analysis hero shrinks in
            // place and the model list appears below it, so they share a route.
            targetState = if (state.screen == MainScreen.ANALYZE) MainScreen.PICK else state.screen,
            transitionSpec = {
                val forward = targetState.ordinal > initialState.ordinal
                (
                    slideInHorizontally(spring(dampingRatio = 0.9f, stiffness = 300f)) {
                        if (forward) it / 7 else -it / 7
                    } + fadeIn(tween(360))
                    ).togetherWith(
                    slideOutHorizontally(tween(240)) {
                        if (forward) -it / 10 else it / 10
                    } + fadeOut(tween(220))
                )
            },
            label = "mainScreens",
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (overlayOpen) 0f else 1f)
        ) { route ->
            when (route) {
                MainScreen.PERMISSIONS -> PermissionsScreen(
                    onDone = { appVm.acknowledgePermissions() }
                )

                MainScreen.ONBOARD -> OnboardingScreen(
                    download = state.downloads[ModelCatalog.starter.id],
                    starterQuant = state.installedQuants[ModelCatalog.starter.id]
                        ?: state.quantOverrides[ModelCatalog.starter.id]
                        ?: state.hardware?.let {
                            io.zephyr.local.data.PerformanceModel.autoQuant(ModelCatalog.starter, it)
                        }
                        ?: "Q4_K_M",
                    starterReady = state.starterInstalled,
                    onRetry = { appVm.startStarterDownload() }
                )

                MainScreen.PICK -> {
                    val hardware = state.hardware
                    if (hardware == null) {
                        Box(Modifier.fillMaxSize())
                    } else {
                        ModelPickerScreen(
                            hardware = hardware,
                            bandwidth = io.zephyr.local.data.SpeedRepository.bandwidth(
                                (context.applicationContext as LumenApp).container.prefs
                            ),
                            advisor = state.advisor,
                            analyzing = !state.analysisDone,
                            progress = state.analysisProgress,
                            stage = state.analysisStage,
                            analysisLog = state.analysisLog,
                            downloads = state.downloads,
                            installed = state.installed,
                            installedQuants = state.installedQuants,
                            quantOverrides = state.quantOverrides,
                            uncensored = state.uncensored,
                            onlyMine = state.onlyMine,
                            onToggleOnlyMine = { appVm.setOnlyMine(it) },
                            onToggleUncensored = { appVm.setUncensored(it) },
                            onSetQuant = { spec, quant -> appVm.setQuant(spec, quant) },
                            onDownload = { appVm.download(it) },
                            onCancel = { appVm.cancelDownload(it) },
                            onSelect = { appVm.selectModel(it) },
                            onDownloadSection = { appVm.downloadSection(it) },
                            onOpenStore = { appVm.openStore() },
                            onSkip = { appVm.selectModel(ModelCatalog.starter) }
                        )
                    }
                }

                MainScreen.FINAL -> {
                    val selected = ModelCatalog.find(state.selectedId) ?: ModelCatalog.starter
                    FinalizeScreen(
                        modelName = selected.name,
                        download = state.downloads[selected.id],
                        toolInstall = state.toolInstall,
                        onRetryModel = { appVm.download(selected) },
                        onRetryTools = { appVm.retryToolInstall() }
                    )
                }

                MainScreen.REGISTER -> RegistrationScreen(
                    onDone = { nick, password, avatar, avatarPath ->
                        appVm.completeRegistration(nick, password, avatar, avatarPath)
                    }
                )

                MainScreen.CHAT -> ChatScreen(
                    ui = chat,
                    appState = state,
                    chatVm = chatVm,
                    appVm = appVm
                )

                MainScreen.ANALYZE -> Unit
            }
        }

        AnimatedVisibility(
            visible = state.storeOpen,
            enter = slideInVertically(spring(dampingRatio = 0.9f, stiffness = 320f)) { it } + fadeIn(tween(220)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(180))
        ) {
            val hw = state.hardware
            if (hw != null) ModelStoreScreen(
                hardware = hw,
                models = state.catalog,
                loading = state.storeLoading,
                advisorIds = state.advisor?.everything?.map { it.id }?.toSet() ?: emptySet(),
                downloads = state.downloads,
                installed = state.installed,
                installedQuants = state.installedQuants,
                quantOverrides = state.quantOverrides,
                actualSpeeds = state.actualSpeeds,
                bandwidth = io.zephyr.local.data.SpeedRepository.bandwidth(
                    (context.applicationContext as LumenApp).container.prefs
                ),
                uncensored = state.uncensored,
                onToggleUncensored = { appVm.setUncensored(it) },
                onSetQuant = { spec, quant -> appVm.setQuant(spec, quant) },
                onDownload = { appVm.download(it) },
                onCancel = { appVm.cancelDownload(it) },
                onSelect = {
                    if (!chat.generating && !chat.engineLoading) {
                        appVm.switchChatModel(it)
                        appVm.closeStore()
                    }
                },
                onLoadMore = { appVm.loadStoreCatalog() },
                onClose = { appVm.closeStore() }
            )
        }

        AnimatedVisibility(
            visible = state.settingsOpen,
            enter = slideInVertically(spring(dampingRatio = 0.9f, stiffness = 320f)) { it } + fadeIn(tween(220)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(180))
        ) {
            SettingsScreen(
                state = state,
                onClose = { appVm.closeSettings() },
                onOpenStore = { appVm.openStore() },
                onDownload = { appVm.download(it) },
                onDelete = { appVm.deleteModel(it) },
                onSelectModel = {
                    if (!chat.generating && !chat.engineLoading) {
                        appVm.closeSettings()
                        appVm.switchChatModel(it)
                    }
                },
                onSetUncensored = { appVm.setUncensored(it) },
                onUpdateProfile = { nick, avatar, path -> appVm.updateProfile(nick, avatar, path) },
                onReanalyze = { appVm.reanalyze() },
                onFoldersChanged = { appVm.markFoldersReady() },
                thinkingEnabled = chat.thinkingEnabled,
                onToggleThinking = { chatVm.setThinking(it) },
                themeId = themeId,
                onSelectTheme = onSelectTheme,
                presetId = chat.presetId,
                onSelectPreset = { chatVm.setPreset(it) }
            )
        }

        state.toast?.let { message ->
            LaunchedEffect(message) {
                delay(2800)
                appVm.clearToast()
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding(),
                contentAlignment = Alignment.BottomCenter
            ) {
                GlassPanel(
                    modifier = Modifier
                        .padding(bottom = 92.dp)
                        .padding(horizontal = 28.dp),
                    corner = 16.dp,
                    borderColor = wash(0.10f)
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                    )
                }
            }
        }

        if (!splashDone) {
            LumenSplash(onFinished = { splashDone = true })
        }
    }
}

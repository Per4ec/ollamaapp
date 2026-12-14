package io.zephyr.local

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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.ui.AnalysisScreen
import io.zephyr.local.ui.ChatScreen
import io.zephyr.local.ui.ModelSelectionScreen
import io.zephyr.local.ui.ModelStoreScreen
import io.zephyr.local.ui.OnboardingScreen
import io.zephyr.local.ui.SettingsScreen
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.ZephyrTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            ZephyrTheme {
                ZephyrRoot()
            }
        }
    }
}

@Composable
fun ZephyrRoot() {
    val appVm: AppViewModel = viewModel()
    val chatVm: ChatViewModel = viewModel()
    val state by appVm.ui.collectAsStateWithLifecycle()
    val chat by chatVm.ui.collectAsStateWithLifecycle()

    val chatVisible = state.screen == MainScreen.CHAT && !state.settingsOpen && !state.storeOpen

    BackHandler(enabled = chat.generating && chatVisible) { chatVm.stop() }
    BackHandler(enabled = state.storeOpen) { appVm.closeStore() }
    BackHandler(enabled = state.settingsOpen) { appVm.closeSettings() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ink)
    ) {
        AnimatedContent(
            targetState = state.screen,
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
            label = "mainScreens"
        ) { screen ->
            when (screen) {
                MainScreen.ONBOARD -> OnboardingScreen(
                    download = state.downloads[ModelCatalog.starter.id],
                    onRetry = { appVm.startStarterDownload() }
                )

                MainScreen.ANALYZE -> AnalysisScreen(
                    progress = state.analysisProgress,
                    stage = state.analysisStage,
                    hardware = state.hardware
                )

                MainScreen.PICK -> {
                    val hardware = state.hardware
                    if (hardware == null) {
                        Box(Modifier.fillMaxSize().background(Ink))
                    } else {
                        ModelSelectionScreen(
                            hardware = hardware,
                            advisor = state.advisor,
                            downloads = state.downloads,
                            installed = state.installed,
                            onlyMine = state.onlyMine,
                            onToggleOnlyMine = { appVm.setOnlyMine(it) },
                            onDownload = { appVm.download(it) },
                            onCancel = { appVm.cancelDownload(it) },
                            onSelect = { appVm.selectModel(it) },
                            onDownloadSection = { appVm.downloadSection(it) },
                            onOpenStore = { appVm.openStore() },
                            onSkip = { appVm.selectModel(ModelCatalog.starter) }
                        )
                    }
                }

                MainScreen.CHAT -> ChatScreen(
                    ui = chat,
                    appState = state,
                    chatVm = chatVm,
                    appVm = appVm
                )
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
                advisorIds = state.advisor?.everything?.map { it.id }?.toSet() ?: emptySet(),
                downloads = state.downloads,
                installed = state.installed,
                onDownload = { appVm.download(it) },
                onCancel = { appVm.cancelDownload(it) },
                onSelect = {
                    appVm.selectModel(it)
                    appVm.closeStore()
                },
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
                    appVm.closeSettings()
                    appVm.selectModel(it)
                },
                onReanalyze = { appVm.reanalyze() }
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
                    borderColor = Color.White.copy(alpha = 0.10f)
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
    }
}

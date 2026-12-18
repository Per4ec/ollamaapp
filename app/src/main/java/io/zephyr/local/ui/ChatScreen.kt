package io.zephyr.local.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.zephyr.local.AppUiState
import io.zephyr.local.ChatUiState
import io.zephyr.local.ChatViewModel
import io.zephyr.local.AppViewModel
import io.zephyr.local.LumenApp
import io.zephyr.local.data.ChatMessage
import io.zephyr.local.data.ChatSession
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.Workspace
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.Prefs
import io.zephyr.local.data.Presets
import io.zephyr.local.data.PromptTemplate
import io.zephyr.local.data.SpeedRepository
import io.zephyr.local.data.ToolEvent
import io.zephyr.local.data.formatContext
import io.zephyr.local.data.formatDuration
import io.zephyr.local.data.formatEta
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatSpeed
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.ui.components.lumenBackground
import io.zephyr.local.ui.components.Artifact
import io.zephyr.local.ui.components.ArtifactDialog
import io.zephyr.local.ui.components.BrandMark
import io.zephyr.local.ui.components.CircleIconButton
import io.zephyr.local.ui.components.CircleProgress
import io.zephyr.local.ui.components.appleClickable
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.components.LabelCaps
import io.zephyr.local.ui.components.liquidGlass
import io.zephyr.local.ui.components.LiquidProgress
import io.zephyr.local.ui.components.MarkdownText
import io.zephyr.local.ui.components.StatPill
import io.zephyr.local.ui.components.TypingDots
import io.zephyr.local.ui.components.LumenGlyph
import io.zephyr.local.ui.components.LumenMark
import io.zephyr.local.ui.components.familyColor
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Azure
import io.zephyr.local.ui.theme.DrawerSurface
import io.zephyr.local.ui.theme.ErrorBg
import io.zephyr.local.ui.theme.ErrorBorder
import io.zephyr.local.ui.theme.ErrorText
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.PickerBorder
import io.zephyr.local.ui.theme.PickerEnd
import io.zephyr.local.ui.theme.PickerStart
import io.zephyr.local.ui.theme.Rose
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import io.zephyr.local.ui.theme.ThinkingBar
import io.zephyr.local.ui.theme.ThinkingSurface
import io.zephyr.local.ui.theme.UserBubble
import io.zephyr.local.ui.theme.UserBubbleBorder
import io.zephyr.local.ui.theme.WarningColor
import io.zephyr.local.ui.theme.wash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ChatScreen(
    ui: ChatUiState,
    appState: AppUiState,
    chatVm: ChatViewModel,
    appVm: AppViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as LumenApp).container }
    val prefs = remember { container.prefs }
    val sessions by container.chatStore.sessions.collectAsStateWithLifecycle()
    val hardware = appState.hardware
    val model = ModelCatalog.find(appState.selectedId) ?: ModelCatalog.starter

    var drawerOpen by remember { mutableStateOf(false) }
    var modelPickerOpen by remember { mutableStateOf(false) }
    var templatesOpen by remember { mutableStateOf(false) }
    var artifact by remember { mutableStateOf<Artifact?>(null) }
    var modelAnchor by remember { mutableStateOf<IntRect?>(null) }
    var toolsOpen by rememberSaveable { mutableStateOf(false) }
    var toolsSeen by remember { mutableStateOf(prefs.toolsLastSeenStamp) }
    var workspaceStamp by remember { mutableStateOf(0L) }
    var input by rememberSaveable { mutableStateOf("") }
    val attachments = remember { mutableStateListOf<Uri>() }
    val listState = rememberLazyListState()
    var jumpToLatest by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val atBottom by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()
            layout.totalItemsCount == 0 ||
                (last != null && last.index >= layout.totalItemsCount - 1 &&
                    last.offset + last.size >= layout.viewportEndOffset - 48)
        }
    }
    val activeDownload = appState.downloads.values.firstOrNull { it.isActive }
    // Aggregate throughput of every running download, for the header indicator.
    val netSpeed by container.downloader.aggregateSpeedBps.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val slots = (4 - attachments.size).coerceAtLeast(0)
        if (slots > 0) attachments.addAll(uris.take(slots))
    }

    LaunchedEffect(appState.selectedId) { chatVm.refreshEngine() }

    // The Tools icon gets a dot when the model has written a new file into
    // /workspace. Only the top-level workspace is scanned, so this stays cheap.
    LaunchedEffect(Unit) {
        while (true) {
            workspaceStamp = withContext(Dispatchers.IO) { Workspace.newestStamp(context) }
            delay(1500)
        }
    }

    fun closeTools() {
        toolsOpen = false
        toolsSeen = workspaceStamp
        prefs.toolsLastSeenStamp = workspaceStamp
    }

    BackHandler(enabled = toolsOpen) { closeTools() }
    BackHandler(enabled = drawerOpen && !toolsOpen) { drawerOpen = false }

    // Keep the newest token in view while the answer streams in, but never yank
    // the list away if the user has scrolled up to read earlier messages. A
    // freshly sent message always wins and jumps to the bottom immediately.
    LaunchedEffect(ui.session.messages.size, ui.generating, ui.liveContent.length, ui.liveThinking.length) {
        if (ui.session.messages.isEmpty()) return@LaunchedEffect
        if (jumpToLatest) {
            // Wait one layout pass so the new bubble is part of the list.
            delay(48)
            val count = listState.layoutInfo.totalItemsCount
            if (count > 0) listState.animateScrollToItem(count - 1)
            jumpToLatest = false
            return@LaunchedEffect
        }
        val layout = listState.layoutInfo
        val count = layout.totalItemsCount
        if (count <= 0) return@LaunchedEffect
        val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
        val nearBottom = layout.visibleItemsInfo.lastOrNull()
            ?.let { (it.offset + it.size) >= (layout.viewportEndOffset - 260) } ?: true
        if (nearBottom || lastVisible >= count - 2) {
            listState.animateScrollToItem(count - 1)
        }
    }

    // Opening the chat list must not leave the keyboard hanging over it.
    fun openDrawer() {
        keyboard?.hide()
        focus.clearFocus()
        drawerOpen = true
    }

    fun sendNow() {
        if (ui.generating || ui.ingesting) return
        val text = input
        val uris = attachments.toList()
        if (text.isBlank() && uris.isEmpty()) return
        // Clear the draft only after the ViewModel actually accepted it.
        if (chatVm.send(text, uris)) {
            input = ""
            attachments.clear()
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            // Put the keyboard away and make sure the list lands on the new bubble.
            jumpToLatest = true
            focus.clearFocus()
            keyboard?.hide()
        }
    }

    if (!appState.foldersReady) {
        FoldersGate(
            modifier = modifier.fillMaxSize(),
            onReady = { appVm.markFoldersReady() }
        )
        return
    }

    Box(modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
        ) {
            ChatTopBar(
                title = ui.session.title,
                modelName = model.name,
                installed = appState.installed.contains(model.id),
                engineReady = ui.engineReady,
                engineLoading = ui.engineLoading,
                download = activeDownload,
                netSpeed = netSpeed,
                toolsBadge = workspaceStamp > toolsSeen,
                onOpenDrawer = { openDrawer() },
                onOpenTools = {
                    keyboard?.hide()
                    focus.clearFocus()
                    toolsOpen = true
                }
            )
            StyleBar(
                presetId = ui.presetId,
                templateTitle = ui.templateTitle,
                onSelectPreset = { chatVm.setPreset(it) },
                onOpenTemplates = { templatesOpen = true }
            )

            val compactMessages = prefs.compactMessages
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = if (compactMessages) 6.dp else 10.dp,
                    bottom = if (compactMessages) 10.dp else 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(if (compactMessages) 10.dp else 20.dp)
            ) {
                if (ui.session.messages.isEmpty() && !ui.generating) {
                    item(key = "empty") {
                        EmptyChat(
                            modelName = model.name,
                            soc = hardware?.socLabel ?: "твой телефон",
                            onSuggestion = { chatVm.send(it) },
                            onAttach = { picker.launch(arrayOf("*/*")) }
                        )
                    }
                }
                items(ui.session.messages, key = { it.id }) { message ->
                    MessageEntrance(message.id) {
                        if (message.role == "user") {
                            UserMessage(message)
                        } else {
                            AssistantMessage(
                                message = message,
                                model = model,
                                showMeta = prefs.showMessageMeta,
                                onOpenTools = {
                                    keyboard?.hide()
                                    focus.clearFocus()
                                    toolsOpen = true
                                },
                                onOpenArtifact = { artifact = it }
                            )
                        }
                    }
                }
                if (ui.generating) {
                    item(key = "live") { LiveMessage(ui, model, onOpenArtifact = { artifact = it }) }
                }
            }

            AnimatedVisibility(
                visible = ui.error != null,
                enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 340f)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ErrorBg)
                        .border(1.dp, ErrorBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        ui.error ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorText,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "✕",
                        style = MaterialTheme.typography.titleMedium,
                        color = ErrorText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .semantics { contentDescription = "Скрыть ошибку" }
                            .appleClickable { chatVm.clearError() }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Composer(
                value = input,
                onValueChange = { input = it },
                attachments = attachments.map { it.lastPathSegment ?: "файл" },
                onRemoveAttachment = { index -> attachments.removeAt(index) },
                onPick = { picker.launch(arrayOf("*/*")) },
                model = model,
                engineLoading = ui.engineLoading,
                onPickModel = { if (!ui.generating && !ui.engineLoading) modelPickerOpen = true },
                onModelAnchor = { modelAnchor = it },
                generating = ui.generating,
                ingesting = ui.ingesting,
                onSend = { sendNow() },
                onStop = { chatVm.stop() }
            )

            ChatBottomBar(
                contextUsed = ui.contextUsed,
                contextMax = ui.contextMax,
                tokensPerSec = ui.tokensPerSec,
                compacting = ui.compacting
            )
        }

        // Loading the chosen weights into memory gets the same liquid circle as
        // every other wait; percentage is genuinely unknown here, so the circle
        // breathes and shows «—» instead of inventing a number.
        AnimatedVisibility(
            visible = ui.engineLoading && !ui.generating,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(220))
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Ink.copy(alpha = 0.72f))
                    .pointerInput(Unit) { detectTapGestures { } },
                contentAlignment = Alignment.Center
            ) {
                LiquidProgress(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    progress = if (ui.engineReady) 1f else 0f,
                    stage = "Загружаю модель в память",
                    detail = "подготовка движка",
                    active = true,
                    fraction = 0.72f,
                    indeterminateWhenZero = true
                )
            }
        }

        // Scroll-to-bottom button pops in only when the user has scrolled away
        // from the newest message; it is a spring, not a hard show/hide.
        AnimatedVisibility(
            visible = !atBottom && ui.session.messages.isNotEmpty(),
            enter = scaleIn(spring(dampingRatio = 0.62f, stiffness = 480f)) + fadeIn(tween(140)),
            exit = scaleOut(tween(130)) + fadeOut(tween(100)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 148.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(PanelHigh)
                    .border(1.dp, wash(0.10f), CircleShape)
                    .appleClickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch {
                            val count = listState.layoutInfo.totalItemsCount
                            if (count > 0) listState.animateScrollToItem(count - 1)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = "К последнему сообщению",
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        val scrim by animateFloatAsState(
            targetValue = if (drawerOpen) 1f else 0f,
            animationSpec = tween(240),
            label = "scrim"
        )
        if (scrim > 0.01f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f * scrim))
                    .pointerInput(Unit) { detectTapGestures { drawerOpen = false } }
            )
        }
        AnimatedVisibility(
            visible = drawerOpen,
            enter = slideInHorizontally(spring(dampingRatio = 0.9f, stiffness = 380f)) { -it } + fadeIn(tween(180)),
            exit = slideOutHorizontally(spring(dampingRatio = 0.95f, stiffness = 500f)) { -it } + fadeOut(tween(160))
        ) {
            ChatDrawer(
                sessions = sessions,
                currentId = ui.session.id,
                modelName = model.name,
                soc = hardware?.socLabel ?: "",
                thinking = ui.thinkingEnabled,
                onToggleThinking = { chatVm.setThinking(!ui.thinkingEnabled) },
                onClose = { drawerOpen = false },
                onNew = { chatVm.newChat(); drawerOpen = false },
                onOpen = { id -> chatVm.openChat(id); drawerOpen = false },
                onDelete = { id -> chatVm.deleteChat(id) },
                onSettings = { drawerOpen = false; appVm.openSettings() }
            )
        }

        ModelQuickPicker(
            visible = modelPickerOpen,
            anchor = modelAnchor,
            hardware = hardware,
            current = model,
            installed = appState.installed,
            installedQuants = appState.installedQuants,
            quantOverrides = appState.quantOverrides,
            actualSpeeds = appState.actualSpeeds,
            bandwidth = SpeedRepository.bandwidth(prefs),
            downloads = appState.downloads,
            switching = appState.engineLoading,
            onPick = { spec ->
                modelPickerOpen = false
                if (!ui.generating && !ui.engineLoading) appVm.switchChatModel(spec)
            },
            onOpenStore = {
                modelPickerOpen = false
                appVm.openStore()
            },
            onDismiss = { modelPickerOpen = false }
        )

        // Tools: container transform from the icon in the top-right corner.
        AnimatedVisibility(
            visible = toolsOpen,
            enter = scaleIn(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 340f),
                initialScale = 0.18f,
                transformOrigin = TransformOrigin(1f, 0f)
            ) + fadeIn(tween(160)),
            exit = scaleOut(
                animationSpec = tween(210),
                targetScale = 0.18f,
                transformOrigin = TransformOrigin(1f, 0f)
            ) + fadeOut(tween(150))
        ) {
            ToolsScreen(onClose = { closeTools() })
        }

        if (templatesOpen) {
            TemplatePickerDialog(
                templates = chatVm.availableTemplates(),
                activeId = ui.templateId,
                onPick = {
                    chatVm.applyTemplate(it)
                    templatesOpen = false
                },
                onDismiss = { templatesOpen = false }
            )
        }

        ArtifactDialog(artifact = artifact, onDismiss = { artifact = null })
    }
}

@Composable
private fun StyleBar(
    presetId: String,
    templateTitle: String?,
    onSelectPreset: (String) -> Unit,
    onOpenTemplates: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Presets.all.forEach { preset ->
            val active = preset.id == presetId
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (active) Accent else wash(0.055f))
                    .border(1.dp, if (active) Color.Transparent else wash(0.06f), CircleShape)
                    .appleClickable { onSelectPreset(preset.id) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    preset.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) AccentInk else TextSecondary
                )
            }
        }
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(wash(0.04f))
                .border(1.dp, wash(0.08f), CircleShape)
                .appleClickable(onClick = onOpenTemplates)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (templateTitle != null) "Шаблон: $templateTitle" else "Шаблоны",
                style = MaterialTheme.typography.labelSmall,
                color = if (templateTitle != null) Accent else TextSecondary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TemplatePickerDialog(
    templates: List<PromptTemplate>,
    activeId: String?,
    onPick: (PromptTemplate?) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.Center
        ) {
            GlassPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .heightIn(max = 540.dp)
                    .pointerInput(Unit) { detectTapGestures { } },
                corner = 22.dp
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Шаблоны промптов",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "Готово",
                            style = MaterialTheme.typography.labelMedium,
                            color = Accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .appleClickable(onClick = onDismiss)
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 4.dp)
                    ) {
                        TemplateRow(
                            title = "Без шаблона",
                            description = "Обычный диалог без дополнительной инструкции",
                            active = activeId == null,
                            onClick = { onPick(null) }
                        )
                        templates.forEach { template ->
                            TemplateRow(
                                title = template.title,
                                description = template.description,
                                active = activeId == template.id,
                                onClick = { onPick(template) }
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Свои шаблоны создаются в Настройках → Оформление.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextTertiary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplateRow(
    title: String,
    description: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(if (active) Accent.copy(alpha = 0.12f) else wash(0.035f))
            .border(1.dp, if (active) Accent.copy(alpha = 0.45f) else wash(0.05f), RoundedCornerShape(13.dp))
            .appleClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary
        )
        if (description.isNotBlank()) {
            Text(
                description,
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary
            )
        }
    }
}

@Composable
private fun ChatTopBar(
    title: String,
    modelName: String,
    installed: Boolean,
    engineReady: Boolean,
    engineLoading: Boolean,
    download: DownloadProgress?,
    netSpeed: Long,
    toolsBadge: Boolean,
    onOpenDrawer: () -> Unit,
    onOpenTools: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(wash(0.055f))
                .appleClickable(onClick = onOpenDrawer)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Menu, contentDescription = "Чаты", tint = TextSecondary, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("Чаты", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title.ifBlank { "Новый чат" },
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                engineLoading -> WarningColor
                                engineReady -> Accent
                                installed -> TextTertiary
                                else -> Rose
                            }
                        )
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "$modelName · " + when {
                        engineLoading -> "загружаю в память…"
                        engineReady -> "локально · офлайн"
                        installed -> "не загружена"
                        else -> "не скачана"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (download != null) {
            DownloadChip(download)
            Spacer(Modifier.width(6.dp))
        } else if (netSpeed > 0L) {
            // Small live throughput indicator while something is downloading.
            Text(
                "↓ ${formatSpeed(netSpeed)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = Accent.copy(alpha = 0.85f),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Accent.copy(alpha = 0.10f))
                    .padding(horizontal = 7.dp, vertical = 4.dp)
            )
            Spacer(Modifier.width(6.dp))
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(wash(0.055f))
                .semantics { contentDescription = "Инструменты" }
                .appleClickable(onClick = onOpenTools),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(18.dp)) {
                val w = size.width
                val h = size.height
                val stroke = 1.5.dp.toPx()
                val color = TextSecondary
                // Terminal-window outline.
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.06f, h * 0.12f),
                    size = Size(w * 0.88f, h * 0.76f),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                    style = Stroke(stroke)
                )
                // ">" prompt and the caret line: line-art, matching the other icons.
                val chevron = Path().apply {
                    moveTo(w * 0.26f, h * 0.34f)
                    lineTo(w * 0.44f, h * 0.50f)
                    lineTo(w * 0.26f, h * 0.66f)
                }
                drawPath(chevron, color, style = Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                drawLine(
                    color = color,
                    start = Offset(w * 0.52f, h * 0.66f),
                    end = Offset(w * 0.74f, h * 0.66f),
                    strokeWidth = stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
            if (toolsBadge) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 5.dp, end = 5.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Accent)
                )
            }
        }
    }
}

@Composable
private fun DownloadChip(download: DownloadProgress) {
    val pct by animateIntAsState(
        targetValue = (download.fraction * 100).roundToInt(),
        animationSpec = tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "downloadPct"
    )
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Panel)
            .border(1.dp, Accent.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(22.dp)) {
            val stroke = 2.4.dp.toPx()
            drawCircle(wash(0.08f), size.minDimension / 2f - stroke / 2f, style = Stroke(stroke))
            drawArc(
                color = Accent,
                startAngle = -90f,
                sweepAngle = 360f * download.fraction,
                useCenter = false,
                topLeft = Offset(stroke / 2f, stroke / 2f),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )
        }
        Spacer(Modifier.width(7.dp))
        Column {
            Text(
                "$pct% · ${formatGigabytes(download.remainingBytes)} ГБ",
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary
            )
            Text(
                when {
                    download.stalled -> "соединение потеряно"
                    download.speedBps > 0L -> "${formatSpeed(download.speedBps)} · ещё ${formatEta(download.etaSeconds)}"
                    else -> "подключаюсь…"
                },
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = if (download.stalled) WarningColor else TextTertiary
            )
        }
    }
}

@Composable
private fun UserMessage(message: ChatMessage) {
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var copied by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1300)
            copied = false
        }
    }
    val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp)
    val copyText = {
        if (message.text.isNotBlank()) {
            clipboard.setText(AnnotatedString(message.text))
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            copied = true
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Column(
            modifier = Modifier.widthIn(min = 42.dp, max = 330.dp),
            horizontalAlignment = Alignment.End
        ) {
            Column(
                modifier = Modifier
                    .clip(shape)
                    .background(
                        Brush.verticalGradient(
                            listOf(UserBubble, UserBubble.copy(alpha = 0.90f))
                        )
                    )
                    .border(
                        1.dp,
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.16f),
                                UserBubbleBorder,
                                Accent.copy(alpha = 0.10f)
                            )
                        ),
                        shape
                    )
                    .pointerInput(message.id) {
                        detectTapGestures(
                            onTap = { copyText() },
                            onLongPress = { copyText() }
                        )
                    }
                    .padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                Text(
                    message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = TextPrimary
                )
                message.attachments.forEach { a ->
                    Spacer(Modifier.height(7.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(wash(0.05f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            when (a.kind) {
                                "image" -> "IMG"
                                "pdf" -> "PDF"
                                else -> "TXT"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                            color = Azure.copy(alpha = 0.85f)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            a.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = copied,
                enter = fadeIn(tween(120)) + slideInVertically { -it / 2 },
                exit = fadeOut(tween(220))
            ) {
                Text(
                    "Скопировано",
                    style = MaterialTheme.typography.labelSmall,
                    color = Accent,
                    modifier = Modifier.padding(top = 3.dp, end = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    message: ChatMessage,
    model: ModelSpec,
    showMeta: Boolean,
    onOpenTools: () -> Unit,
    onOpenArtifact: ((Artifact) -> Unit)? = null
) {
    val name = message.model.ifBlank { model.name }
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var copied by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1300)
            copied = false
        }
    }
    val copyText = {
        if (message.text.isNotBlank()) {
            clipboard.setText(AnnotatedString(message.text))
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            copied = true
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .pointerInput(message.id) {
                detectTapGestures(
                    onTap = { copyText() },
                    onLongPress = { copyText() }
                )
            }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(model.family, 17.dp)
            Spacer(Modifier.width(7.dp))
            Text(
                name,
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (showMeta) {
                Text(timeLabel(message.ts), style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                Spacer(Modifier.width(6.dp))
            }
            AnimatedVisibility(
                visible = copied,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(220))
            ) {
                Text(
                    "Скопировано",
                    style = MaterialTheme.typography.labelSmall,
                    color = Accent
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        if (message.thinking.isNotBlank()) {
            ThinkingPanel(
                text = message.thinking,
                live = false,
                durationMs = message.thinkingMs
            )
            Spacer(Modifier.height(10.dp))
        }
        message.tools.forEach { tool ->
            if (tool.name == "file_saved") {
                FileChip(tool, onOpenTools)
            } else {
                ToolCard(tool)
            }
            Spacer(Modifier.height(8.dp))
        }
        if (message.text.isNotBlank()) {
            if (message.error) {
                Text(message.text, style = MaterialTheme.typography.bodyLarge, color = ErrorText)
            } else {
                MarkdownText(message.text, onOpenArtifact = onOpenArtifact)
            }
        }
        if (message.tokens > 0 && showMeta) {
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${message.tokens} ${pluralRu(message.tokens, "токен", "токена", "токенов")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
                if (message.tokPerSec > 0) {
                    Text(
                        " · ${formatTokensPerSec(message.tokPerSec)} ток/с",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveMessage(
    ui: ChatUiState,
    model: ModelSpec,
    onOpenArtifact: ((Artifact) -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(model.family, 17.dp)
            Spacer(Modifier.width(7.dp))
            Text(
                model.name,
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (ui.tokensPerSec > 0) {
                Text(
                    "${formatTokensPerSec(ui.tokensPerSec)} ток/с",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
                Spacer(Modifier.width(8.dp))
            }
            if (ui.liveContent.isBlank()) TypingDots()
        }
        Spacer(Modifier.height(9.dp))

        if (ui.currentTool != null && ui.liveTools.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(PanelHigh)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TypingDots(color = Azure)
                Spacer(Modifier.width(9.dp))
                Text(ui.currentTool, style = MaterialTheme.typography.bodySmall, color = Azure)
            }
            Spacer(Modifier.height(9.dp))
        }

        if (ui.liveThinking.isNotBlank()) {
            ThinkingPanel(
                text = ui.liveThinking,
                live = true,
                durationMs = ui.liveThinkingMs,
                answerStarted = ui.liveContent.isNotBlank()
            )
            Spacer(Modifier.height(10.dp))
        }
        ui.liveTools.forEach { tool ->
            ToolCard(tool)
            Spacer(Modifier.height(8.dp))
        }
        if (ui.liveContent.isNotBlank()) {
            MarkdownText(ui.liveContent, onOpenArtifact = onOpenArtifact)
        } else if (ui.liveThinking.isEmpty()) {
            // Never leave a stuck "Думает": only a quiet indicator until the first
            // token actually arrives, worded for the mode the user chose.
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypingDots(color = TextSecondary)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (ui.thinkingEnabled) "Думаю…" else "Печатает…",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
            }
        }
    }
}

@Composable
private fun ThinkingPanel(
    text: String,
    live: Boolean,
    durationMs: Long,
    answerStarted: Boolean = false
) {
    if (text.isBlank()) return
    // Live thoughts stay open and auto-scroll while the model is still thinking.
    // The moment the answer starts, the block collapses to «Мысли · N с»; tapping
    // it expands the full text again.
    var expanded by remember { mutableStateOf(true) }
    val haptic = LocalHapticFeedback.current
    val scroll = rememberScrollState()
    LaunchedEffect(live, answerStarted) {
        expanded = live && !answerStarted
    }
    LaunchedEffect(text, expanded) {
        if (live && !answerStarted && expanded) scroll.scrollTo(scroll.maxValue)
    }
    val seconds = (durationMs / 1000L).coerceAtLeast(if (text.isNotBlank()) 1L else 0L)
    val thinkingNow = live && !answerStarted
    val pulseTransition = rememberInfiniteTransition(label = "thoughtPulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(820, easing = FastOutSlowInEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "thoughtPulseValue"
    )
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .appleClickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    expanded = !expanded
                }
                .padding(vertical = 2.dp, horizontal = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (thinkingNow) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Accent.copy(alpha = 0.35f + 0.65f * pulse))
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                when {
                    thinkingNow && seconds > 0 -> "Думаю… $seconds с"
                    thinkingNow -> "Думаю…"
                    else -> "Мысли · $seconds с"
                },
                style = MaterialTheme.typography.labelMedium,
                color = TextTertiary.copy(alpha = 0.85f)
            )
            Spacer(Modifier.width(3.dp))
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = TextTertiary.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(14.dp)
                    .rotate(if (expanded) 180f else 0f)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 300f)) + fadeIn(tween(180)),
            exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 400f)) + fadeOut(tween(140))
        ) {
            Column(
                Modifier
                    .padding(top = 5.dp)
                    .heightIn(max = 300.dp)
                    .verticalScroll(scroll)
                    .drawBehind {
                        drawRect(
                            color = ThinkingBar,
                            size = Size(2.dp.toPx(), size.height)
                        )
                        if (thinkingNow) {
                            // A moving light pulse "plays" the thought as it streams.
                            val y = ((System.nanoTime() / 1_000_000L) % 1400L) / 1400f * size.height
                            drawRoundRect(
                                brush = Brush.verticalGradient(
                                    listOf(
                                        Color.Transparent,
                                        Accent.copy(alpha = 0.85f * pulse),
                                        Color.Transparent
                                    ),
                                    startY = (y - 26f).coerceAtLeast(0f),
                                    endY = (y + 26f).coerceAtLeast(1f)
                                ),
                                topLeft = Offset(0f, (y - 26f).coerceAtLeast(0f)),
                                size = Size(2.dp.toPx(), 52f),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f)
                            )
                        }
                    }
                    .padding(start = 11.dp)
            ) {
                Text(
                    text.trim() + if (thinkingNow) " ▍" else "",
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                    color = TextTertiary.copy(alpha = if (thinkingNow) 0.98f else 0.90f)
                )
            }
        }
    }
}

/** Compact chip for a file the model just wrote; tapping opens Инструменты. */
@Composable
private fun FileChip(tool: ToolEvent, onOpenTools: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    var checked by remember(tool.id) { mutableStateOf(false) }
    LaunchedEffect(tool.id) {
        delay(90)
        checked = true
    }
    val name = remember(tool.args) {
        Regex("\"name\"\\s*:\\s*\"([^\"]+)\"").find(tool.args)?.groupValues?.get(1)
            ?: Regex("\"path\"\\s*:\\s*\"([^\"]+)\"").find(tool.args)?.groupValues?.get(1)
                ?.substringAfterLast('/')
            ?: "файл"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Panel.copy(alpha = 0.9f))
            .border(1.dp, Accent.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
            .appleClickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onOpenTools()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Accent.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(15.dp)) {
                val stroke = 1.4.dp.toPx()
                drawRoundRect(
                    color = TextSecondary,
                    topLeft = Offset(size.width * 0.16f, size.height * 0.08f),
                    size = Size(size.width * 0.68f, size.height * 0.84f),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                    style = Stroke(stroke)
                )
                drawLine(
                    color = TextSecondary,
                    start = Offset(size.width * 0.32f, size.height * 0.42f),
                    end = Offset(size.width * 0.68f, size.height * 0.42f),
                    strokeWidth = stroke
                )
                drawLine(
                    color = TextSecondary,
                    start = Offset(size.width * 0.32f, size.height * 0.60f),
                    end = Offset(size.width * 0.62f, size.height * 0.60f),
                    strokeWidth = stroke
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "в рабочем пространстве · скачать в Инструментах",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        AnimatedVisibility(
            visible = checked,
            enter = scaleIn(spring(dampingRatio = 0.45f, stiffness = 560f)) + fadeIn(tween(110))
        ) {
            Text(
                "✓",
                color = Accent,
                fontSize = 14.sp,
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Accent.copy(alpha = 0.12f))
                    .padding(start = 3.dp, top = 1.dp)
            )
        }
    }
}

/** Spring entrance for a freshly added message: the "send flight" lands here. */
@Composable
private fun MessageEntrance(id: String, content: @Composable () -> Unit) {
    var shown by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) { shown = true }
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(160)) +
            slideInVertically(spring(dampingRatio = 0.78f, stiffness = 420f)) { it / 3 }
    ) {
        content()
    }
}

@Composable
private fun ToolCard(tool: ToolEvent) {
    var open by remember { mutableStateOf(false) }
    val accent = when {
        tool.running -> WarningColor
        tool.ok -> Accent
        else -> ErrorText
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Panel.copy(alpha = 0.85f))
            .border(1.dp, accent.copy(alpha = if (tool.running) 0.35f else 0.18f), shape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .appleClickable { open = !open }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (tool.running) "◌" else if (tool.ok) "✓" else "✗",
                color = accent,
                fontSize = 11.sp,
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.12f))
                    .padding(top = if (tool.running || tool.ok) 1.dp else 0.dp)
            )
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    toolCallLabel(tool),
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                if (tool.running) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TypingDots(color = accent)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "выполняется",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent.copy(alpha = 0.9f)
                        )
                    }
                } else {
                    Text(
                        resultSummary(tool),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (tool.ok) TextTertiary else ErrorText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!tool.running) {
                Spacer(Modifier.width(8.dp))
                Text(
                    durationLabel(tool),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
            }
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = TextTertiary,
                modifier = Modifier
                    .size(17.dp)
                    .rotate(if (open) 180f else 0f)
            )
        }
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 320f)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
        ) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                LabelCaps("ВЫЗОВ")
                Spacer(Modifier.height(4.dp))
                Text(
                    prettyArgs(tool.args),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(wash(0.04f))
                        .padding(8.dp)
                )
                Spacer(Modifier.height(8.dp))
                LabelCaps(if (tool.running) "ВЫПОЛНЯЕТСЯ" else "ОТВЕТ")
                Spacer(Modifier.height(4.dp))
                Text(
                    if (tool.running) "…" else tool.result.take(2500),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (tool.ok) TextSecondary else ErrorText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.28f))
                        .padding(8.dp)
                )
            }
        }
    }
}

/** `web_fetch(url=…)` — opencode-style compact call label. */
private fun toolCallLabel(tool: ToolEvent): String {
    val name = when (tool.name) {
        "web_search" -> "browser.search"
        "web_fetch" -> "browser.open"
        "web_js" -> "browser.eval"
        "file_read" -> "file.read"
        "file_write" -> "file.write"
        "file_list" -> "file.list"
        "file_delete" -> "file.delete"
        "file_find" -> "file.find"
        "shell" -> "shell.run"
        "calc" -> "calc.eval"
        "now" -> "time.now"
        else -> tool.name
    }
    val args = inlineArgs(tool.args)
    return if (args.isBlank()) name else "$name($args)"
}

private fun inlineArgs(args: String): String {
    if (args.isBlank()) return ""
    val pairs = Regex("\"([A-Za-z_][A-Za-z0-9_]*)\"\\s*:\\s*(\"[^\"]*\"|-?[0-9.]+|true|false)")
        .findAll(args)
        .take(2)
        .map { m ->
            val key = m.groupValues[1]
            val value = m.groupValues[2].trim('"').let { if (it.length > 56) it.take(56) + "…" else it }
            "$key=$value"
        }
        .toList()
    return pairs.joinToString(", ")
}

private fun prettyArgs(args: String): String =
    if (args.isBlank()) "(без аргументов)" else args

private fun resultSummary(tool: ToolEvent): String {
    if (!tool.ok) {
        val first = tool.result.lineSequence().firstOrNull()?.trim().orEmpty()
        return "✗ " + (if (first.isBlank()) "ошибка" else first.take(90))
    }
    val first = tool.result.lineSequence().firstOrNull()?.trim().orEmpty()
    val size = if (tool.result.length >= 1024) {
        "${tool.result.length / 1024} КБ"
    } else {
        "${tool.result.length} Б"
    }
    return "✓ " + (if (first.isBlank()) "готово" else first.take(78)) + ", $size"
}

private fun durationLabel(tool: ToolEvent): String =
    String.format(Locale.US, "%.2f с · %d мс", tool.durationMs / 1000.0, tool.durationMs)

@Composable
private fun RevealTitle(text: String) {
    var count by remember { mutableIntStateOf(0) }
    LaunchedEffect(text) {
        count = 0
        while (count < text.length) {
            delay(42L)
            count += 1
        }
    }
    Box(contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.displayMedium,
            color = Color.Transparent
        )
        Text(
            text.take(count),
            style = MaterialTheme.typography.displayMedium,
            color = TextPrimary
        )
    }
}

@Composable
private fun EmptyChat(
    modelName: String,
    soc: String,
    onSuggestion: (String) -> Unit,
    onAttach: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LumenMark(78.dp)
        Spacer(Modifier.height(18.dp))
        RevealTitle("Новый чат")
        Spacer(Modifier.height(8.dp))
        Text(
            "$modelName живёт прямо на $soc.\nЗапросы не покидают телефон.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextTertiary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(26.dp))
        val suggestions = listOf(
            "Что ты умеешь?",
            "Найди свежие новости про локальные LLM",
            "Напиши функцию на Kotlin для парсинга JSON",
            "Создай файл plans.md с планом на неделю"
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            suggestions.forEachIndexed { index, s ->
                var shown by remember(s) { mutableStateOf(false) }
                LaunchedEffect(s) {
                    delay(120L + index * 75L)
                    shown = true
                }
                AnimatedVisibility(
                    visible = shown,
                    enter = fadeIn(tween(200)) +
                        slideInVertically(spring(dampingRatio = 0.8f, stiffness = 340f)) { it / 2 }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(
                                shape = RoundedCornerShape(14.dp),
                                corner = 14.dp,
                                glow = Accent,
                                elevation = 4.dp,
                                sheen = false
                            )
                            .appleClickable(glowColor = Accent, grow = 3.dp) { onSuggestion(s) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("↗", color = Accent, fontSize = 13.sp)
                        Spacer(Modifier.width(9.dp))
                        Text(
                            s,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Можно прикрепить файл или фото — модель прочитает его",
            style = MaterialTheme.typography.labelSmall,
            color = TextTertiary,
            modifier = Modifier.appleClickable(onClick = onAttach)
        )
    }
}

@Composable
private fun Composer(
    value: String,
    onValueChange: (String) -> Unit,
    attachments: List<String>,
    onRemoveAttachment: (Int) -> Unit,
    onPick: () -> Unit,
    model: ModelSpec,
    engineLoading: Boolean,
    onPickModel: () -> Unit,
    onModelAnchor: (IntRect) -> Unit,
    generating: Boolean,
    ingesting: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val sendColor by animateColorAsState(
        targetValue = if (generating) ErrorText.copy(alpha = 0.22f) else Accent,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
        label = "sendColor"
    )
    val sendScale by animateFloatAsState(
        targetValue = if (generating) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 620f),
        label = "sendScale"
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        if (attachments.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                attachments.forEachIndexed { index, name ->
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(PanelHigh)
                            .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            name,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 150.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "×",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextTertiary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .semantics { contentDescription = "Убрать вложение" }
                                .appleClickable { onRemoveAttachment(index) }
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        GlassPanel(modifier = Modifier.fillMaxWidth(), corner = 26.dp, animated = true) {
            Row(
                modifier = Modifier.padding(6.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                CircleIconButton(
                    icon = Icons.Filled.Add,
                    contentDescription = "Прикрепить файл",
                    onClick = onPick,
                    size = 38.dp
                )
                Spacer(Modifier.width(4.dp))
                // Live model switch: the next message goes to the newly picked model.
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(wash(0.05f))
                        .border(1.dp, wash(0.08f), CircleShape)
                        .onGloballyPositioned { coords ->
                            val bounds = coords.boundsInWindow()
                            onModelAnchor(
                                IntRect(
                                    left = bounds.left.toInt(),
                                    top = bounds.top.toInt(),
                                    right = bounds.right.toInt(),
                                    bottom = bounds.bottom.toInt()
                                )
                            )
                        }
                        .appleClickable(enabled = !engineLoading && !generating, onClick = onPickModel),
                    contentAlignment = Alignment.Center
                ) {
                    if (engineLoading) {
                        CircularSpinner(16.dp)
                    } else {
                        BrandMark(model.family, 22.dp)
                    }
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 9.dp, horizontal = 4.dp)
                ) {
                    if (value.isEmpty()) {
                        Text(
                            if (ingesting) "Читаю файл…" else "Спроси что угодно…",
                            style = MaterialTheme.typography.bodyLarge,
                            color = TextTertiary
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = TextPrimary),
                        cursorBrush = SolidColor(Accent),
                        maxLines = 6,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { onSend() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .scale(sendScale)
                        .clip(CircleShape)
                        .background(sendColor)
                        .appleClickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (generating) onStop() else onSend()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = generating,
                        transitionSpec = {
                            (scaleIn(spring(dampingRatio = 0.45f, stiffness = 640f)) + fadeIn(tween(100)))
                                .togetherWith(scaleOut(tween(100)) + fadeOut(tween(80)))
                        },
                        label = "sendStop"
                    ) { isGenerating ->
                        if (isGenerating) {
                            Canvas(Modifier.size(12.dp)) {
                                drawRoundRect(
                                    color = ErrorText,
                                    cornerRadius = CornerRadius(2.dp.toPx())
                                )
                            }
                        } else {
                            val enabled = value.isNotBlank() || attachments.isNotEmpty()
                            Canvas(Modifier.size(17.dp)) {
                                val arrow = Path().apply {
                                    moveTo(size.width * 0.08f, size.height * 0.12f)
                                    lineTo(size.width * 0.92f, size.height * 0.5f)
                                    lineTo(size.width * 0.08f, size.height * 0.88f)
                                    lineTo(size.width * 0.24f, size.height * 0.5f)
                                    close()
                                }
                                drawPath(arrow, if (enabled) AccentInk else AccentInk.copy(alpha = 0.4f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBottomBar(
    contextUsed: Int,
    contextMax: Int,
    tokensPerSec: Float,
    compacting: Boolean
) {
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (compacting) {
                Text(
                    "обновляю память…",
                    style = MaterialTheme.typography.labelSmall,
                    color = Azure.copy(alpha = 0.8f)
                )
                Spacer(Modifier.width(8.dp))
            }
            Spacer(Modifier.weight(1f))
            if (tokensPerSec > 0f) {
                StatPill("${formatTokensPerSec(tokensPerSec)} ток/с", color = Accent)
                Spacer(Modifier.width(6.dp))
            }
            if (contextMax > 0) {
                CircleProgress(
                    progress = (contextUsed.toFloat() / contextMax.toFloat()).coerceIn(0f, 1f),
                    size = 13.dp,
                    stroke = 2.dp,
                    color = if (contextUsed > contextMax * 0.8f) WarningColor else Accent
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "${formatContext(contextUsed)} / ${formatContext(contextMax)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = TextTertiary
                )
            }
        }
    }
}

@Composable
private fun ChatDrawer(
    sessions: List<ChatSession>,
    currentId: String,
    modelName: String,
    soc: String,
    thinking: Boolean,
    onToggleThinking: () -> Unit,
    onClose: () -> Unit,
    onNew: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSettings: () -> Unit
) {
    val width = minOf(LocalConfiguration.current.screenWidthDp.dp, 330.dp)
    val haptic = LocalHapticFeedback.current
    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(DrawerSurface)
            .border(1.dp, wash(0.06f), RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LumenMark(28.dp)
            Spacer(Modifier.width(8.dp))
            Text("Чаты", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Text(
                "✕",
                style = MaterialTheme.typography.titleMedium,
                color = TextTertiary,
                modifier = Modifier
                    .clip(CircleShape)
                    .semantics { contentDescription = "Закрыть список чатов" }
                    .appleClickable(onClick = onClose)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
            Spacer(Modifier.width(4.dp))
            CircleIconButton(
                icon = Icons.Filled.Add,
                contentDescription = "Новый чат",
                onClick = onNew,
                tint = AccentInk,
                background = Accent,
                size = 34.dp
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "${sessions.size} ${pluralRu(sessions.size, "диалог", "диалога", "диалогов")} · $modelName",
            style = MaterialTheme.typography.labelSmall,
            color = TextTertiary
        )
        Spacer(Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (sessions.isEmpty()) {
                item {
                    Text(
                        "Пока пусто. Начни первый разговор.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextTertiary,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                }
            }
            itemsIndexed(sessions, key = { _, session -> session.id }) { index, session ->
                DrawerSessionRow(
                    session = session,
                    selected = session.id == currentId,
                    index = index,
                    onOpen = { onOpen(session.id) },
                    onDelete = { onDelete(session.id) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .appleClickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleThinking()
                }
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Мысли",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary
                )
                Text(
                    if (thinking) "Рассуждения перед ответом" else "Отвечать без рассуждений",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
            }
            Switch(
                checked = thinking,
                onCheckedChange = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleThinking()
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = AccentInk,
                    checkedTrackColor = Accent.copy(alpha = 0.55f),
                    uncheckedThumbColor = TextTertiary,
                    uncheckedTrackColor = wash(0.10f),
                    uncheckedBorderColor = wash(0.10f)
                )
            )
        }

        Column(Modifier.padding(bottom = 10.dp)) {
            val prefs = LocalContext.current.let { (it.applicationContext as LumenApp).container.prefs }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var avatarPopped by remember { mutableStateOf(false) }
                val avatarScale by animateFloatAsState(
                    targetValue = if (avatarPopped) 1f else 0.72f,
                    animationSpec = spring(dampingRatio = 0.42f, stiffness = 520f),
                    label = "avatarPop"
                )
                LaunchedEffect(Unit) { avatarPopped = true }
                Box(
                    Modifier.graphicsLayer {
                        scaleX = avatarScale
                        scaleY = avatarScale
                    }
                ) {
                    UserAvatar(
                        seed = prefs.avatarSeed,
                        name = prefs.nickname,
                        size = 36.dp,
                        imagePath = prefs.avatarPath
                    )
                }
                Spacer(Modifier.width(9.dp))
                Text(
                    prefs.nickname.ifBlank { "Lumen" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                CircleIconButton(
                    icon = Icons.Filled.Settings,
                    contentDescription = "Настройки",
                    onClick = onSettings,
                    size = 38.dp
                )
            }
        }
    }
}

/**
 * One drawer row. It rises in with a small stagger when the drawer opens and
 * collapses vertically before deletion, so the list never jumps.
 */
@Composable
private fun DrawerSessionRow(
    session: ChatSession,
    selected: Boolean,
    index: Int,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var entered by remember(session.id) { mutableStateOf(false) }
    var deleting by remember(session.id) { mutableStateOf(false) }
    LaunchedEffect(session.id) {
        delay((index.coerceAtMost(10) * 26).toLong())
        entered = true
    }
    AnimatedVisibility(
        visible = entered && !deleting,
        enter = fadeIn(tween(180)) +
            slideInVertically(spring(dampingRatio = 0.84f, stiffness = 420f)) { it / 3 },
        exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 460f)) + fadeOut(tween(120))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (selected) Accent.copy(alpha = 0.08f) else Color.Transparent)
                .appleClickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onOpen()
                }
                .padding(start = 10.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    session.title.ifBlank { "Новый чат" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) TextPrimary else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    session.messages.lastOrNull()?.text?.take(46).orEmpty().ifBlank { "пустой диалог" },
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                timeLabel(session.updatedAt),
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .appleClickable {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        deleting = true
                        // Let the collapse animation finish before removing the item.
                        scope.launch {
                            delay(170L)
                            onDelete()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Удалить",
                    tint = TextTertiary.copy(alpha = 0.7f),
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

private fun timeLabel(ts: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - ts
    return when {
        diff < 86_400_000L -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
        diff < 7 * 86_400_000L -> SimpleDateFormat("EEE", Locale("ru")).format(Date(ts))
        else -> SimpleDateFormat("d MMM", Locale("ru")).format(Date(ts))
    }
}



@Composable
private fun CircularSpinner(size: androidx.compose.ui.unit.Dp) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "angle"
    )
    Canvas(Modifier.size(size)) {
        val stroke = 2.dp.toPx()
        drawArc(
            color = Accent,
            startAngle = angle,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(this.size.width - stroke, this.size.height - stroke),
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        )
    }
}

private class AnchoredPickerPosition(
    private val icon: IntRect,
    private val margin: Int
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val maxLeft = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
        val left = icon.left.coerceIn(margin, maxLeft)
        val preferredTop = icon.top - popupContentSize.height - margin
        val maxTop = (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin)
        val top = if (preferredTop >= margin) preferredTop else (icon.bottom + margin).coerceIn(margin, maxTop)
        return IntOffset(left, top)
    }
}

@Composable
private fun ModelQuickPicker(
    visible: Boolean,
    anchor: IntRect?,
    hardware: HardwareProfile?,
    current: ModelSpec,
    installed: Set<String>,
    installedQuants: Map<String, String>,
    quantOverrides: Map<String, String>,
    actualSpeeds: Map<String, Float>,
    bandwidth: Double,
    downloads: Map<String, DownloadProgress>,
    switching: Boolean,
    onPick: (ModelSpec) -> Unit,
    onOpenStore: () -> Unit,
    onDismiss: () -> Unit
) {
    var render by remember { mutableStateOf(visible) }
    LaunchedEffect(visible) {
        if (visible) {
            render = true
        } else {
            delay(150)
            render = false
        }
    }
    if (!render) return
    val density = LocalDensity.current
    val marginPx = with(density) { 6.dp.roundToPx() }
    val fallbackY = with(density) { 156.dp.roundToPx() }
    val provider = remember(anchor, marginPx) {
        anchor?.let { AnchoredPickerPosition(it, marginPx) }
    }

    val screenHeightPx = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val iconCenterY = anchor?.let { (it.top + it.bottom) / 2f } ?: (screenHeightPx * 0.9f)
    val iconCenterX = anchor?.let { (it.left + it.right) / 2f } ?: (screenWidthPx * 0.3f)
    val arrowAtTop = iconCenterY < screenHeightPx * 0.55f
    val panelWidth = 272.dp
    val panelWidthPx = with(density) { panelWidth.toPx() }
    val maxLeftPx = (screenWidthPx - panelWidthPx - marginPx).coerceAtLeast(marginPx.toFloat())
    val panelLeftPx = ((anchor?.left?.toFloat() ?: marginPx.toFloat()))
        .coerceIn(marginPx.toFloat(), maxLeftPx)
    val arrowInsetPx = (iconCenterX - panelLeftPx)
        .coerceIn(with(density) { 24.dp.toPx() }, panelWidthPx - with(density) { 24.dp.toPx() })
    val arrowX = with(density) { (arrowInsetPx - 7.dp.toPx()).toDp() }
    val appear by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 360f),
        label = "pickerAppear"
    )

    val panel: @Composable () -> Unit = {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(130)) + scaleIn(
                // Liquid-glass unfold: the panel grows out of the model icon itself.
                animationSpec = spring(dampingRatio = 0.68f, stiffness = 360f),
                initialScale = 0.58f,
                transformOrigin = TransformOrigin(0f, if (arrowAtTop) 0f else 1f)
            ) + slideInVertically(
                animationSpec = spring(dampingRatio = 0.74f, stiffness = 380f)
            ) { if (arrowAtTop) -it / 5 else it / 5 },
            exit = fadeOut(tween(110)) + scaleOut(
                animationSpec = tween(120),
                targetScale = 0.9f,
                transformOrigin = TransformOrigin(0f, if (arrowAtTop) 0f else 1f)
            )
        ) {
            Box(
                Modifier
                    .width(panelWidth)
                    .graphicsLayer {
                        // Subtle 3D card tilt as the glass panel springs open.
                        rotationX = (1f - appear.coerceIn(0f, 1f)) * if (arrowAtTop) -14f else 14f
                        cameraDistance = 14f * density.density
                    }
            ) {
                val shape = RoundedCornerShape(24.dp)
                // Little glass pointer aimed back at the model icon.
                Canvas(
                    Modifier
                        .align(if (arrowAtTop) Alignment.TopStart else Alignment.BottomStart)
                        .offset(x = arrowX, y = if (arrowAtTop) (-7).dp else 7.dp)
                        .size(width = 16.dp, height = 9.dp)
                ) {
                    val arrow = Path().apply {
                        if (arrowAtTop) {
                            moveTo(0f, size.height)
                            lineTo(size.width / 2f, 0f)
                            lineTo(size.width, size.height)
                        } else {
                            moveTo(0f, 0f)
                            lineTo(size.width / 2f, size.height)
                            lineTo(size.width, 0f)
                        }
                        close()
                    }
                    drawPath(arrow, PickerStart.copy(alpha = 0.94f))
                    drawPath(
                        arrow,
                        color = Color.White.copy(alpha = 0.32f),
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .liquidGlass(
                            shape = shape,
                            corner = 24.dp,
                            glow = Accent,
                            tintTop = PickerStart,
                            tintBottom = PickerEnd,
                            borderColor = PickerBorder,
                            elevation = 24.dp,
                            sheen = true
                        )
                        .padding(horizontal = 7.dp, vertical = 7.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Модель",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextTertiary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            current.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val local = installed.mapNotNull { ModelCatalog.find(it) }
                        .sortedByDescending { it.paramsB }
                    if (local.isEmpty()) {
                        Text(
                            "Нет скачанных моделей",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary,
                            modifier = Modifier.padding(8.dp)
                        )
                    } else {
                        Column(
                            Modifier
                                .heightIn(max = 292.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            local.forEach { spec ->
                                val active = spec.id == current.id
                                val quant = quantOverrides[spec.id] ?: installedQuants[spec.id]
                                    ?: hardware?.let { PerformanceModel.autoQuant(spec, it) } ?: spec.quant
                                val estimate = hardware?.let {
                                    SpeedRepository.estimate(
                                        spec = spec,
                                        hardware = it,
                                        quantOverride = quant,
                                        measured = actualSpeeds["${spec.id}|$quant"],
                                        bandwidth = bandwidth
                                    )
                                }
                                val downloading = downloads[spec.id]?.isActive == true
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (active) wash(0.09f) else Color.Transparent)
                                        .appleClickable(
                                            enabled = !switching && !active && !downloading,
                                            glowColor = Accent,
                                            grow = 2.dp,
                                            onClick = { onPick(spec) }
                                        )
                                        .padding(horizontal = 8.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    BrandMark(spec.family, 24.dp)
                                    Spacer(Modifier.width(9.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            spec.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            buildString {
                                                append(formatGigabytes(spec.sizeAt(quant))).append(" ГБ")
                                                if (estimate != null) append(" · ")
                                                    .append(estimate.label())
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextTertiary,
                                            maxLines = 1
                                        )
                                    }
                                    when {
                                        downloading -> CircularSpinner(13.dp)
                                        active -> Text(
                                            "сейчас",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (switching) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularSpinner(12.dp)
                            Spacer(Modifier.width(7.dp))
                            Text(
                                "Загружаю в память…",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextTertiary
                            )
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(wash(0.08f))
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .appleClickable(glowColor = Accent, grow = 2.dp, onClick = onOpenStore)
                            .padding(horizontal = 9.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Магазин моделей",
                            style = MaterialTheme.typography.labelLarge,
                            color = Accent,
                            modifier = Modifier.weight(1f)
                        )
                        Text("›", style = MaterialTheme.typography.titleMedium, color = TextTertiary)
                    }
                }
            }
        }
    }

    if (provider != null) {
        Popup(
            popupPositionProvider = provider,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = true)
        ) {
            panel()
        }
    } else {
        Popup(
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = true),
            alignment = Alignment.BottomStart,
            offset = IntOffset(0, -fallbackY)
        ) {
            panel()
        }
    }
}

/**
 * First chat: pick the two folders before the conversation starts. Both default
 * to real app directories so proot can bind-mount them later.
 */
@Composable
private fun FoldersGate(modifier: Modifier = Modifier, onReady: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { (context.applicationContext as LumenApp).container.prefs }
    var workName by remember { mutableStateOf(workFolderLabel(context, prefs)) }
    var outName by remember { mutableStateOf(outFolderLabel(context, prefs)) }

    val workPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            prefs.workDirUri = uri.toString()
            workName = workFolderLabel(context, prefs)
        }
    }
    val outPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            prefs.outDirUri = uri.toString()
            outName = outFolderLabel(context, prefs)
        }
    }

    Column(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(0.6f))
        LumenMark(74.dp)
        Spacer(Modifier.height(18.dp))
        Text("Сначала папки", style = MaterialTheme.typography.displayMedium, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        Text(
            "Модель работает только внутри этих двух папок. Потом их можно сменить в настройках.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextTertiary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(22.dp))
        GlassPanel(modifier = Modifier.fillMaxWidth(), corner = 22.dp) {
            Column(Modifier.padding(16.dp)) {
                FolderGateRow(
                    title = "Рабочая папка",
                    subtitle = "где модель создаёт и меняет файлы",
                    value = workName,
                    accent = Accent,
                    onClick = { workPicker.launch(null) }
                )
                Spacer(Modifier.height(10.dp))
                FolderGateRow(
                    title = "Папка готовых файлов",
                    subtitle = "куда складывает результат для телефона",
                    value = outName,
                    accent = Azure,
                    onClick = { outPicker.launch(null) }
                )
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(Accent)
                        .appleClickable(onClick = onReady)
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Выбрать папки и начать",
                        style = MaterialTheme.typography.labelLarge,
                        color = AccentInk
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "По умолчанию это папки приложения на карте памяти — они доступны терминалу.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun FolderGateRow(
    title: String,
    subtitle: String,
    value: String,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(wash(0.04f))
            .appleClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Text("▣", color = accent, fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextTertiary)
            Text(
                value,
                style = MaterialTheme.typography.labelSmall,
                color = accent.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text("Изменить", style = MaterialTheme.typography.labelSmall, color = TextTertiary)
    }
}

/** Russian plural pick: pluralRu(2, "токен", "токена", "токенов") -> "токена". */
private fun pluralRu(n: Int, one: String, few: String, many: String): String {
    val mod10 = n % 10
    val mod100 = n % 100
    return when {
        mod10 == 1 && mod100 != 11 -> one
        mod10 in 2..4 && mod100 !in 12..14 -> few
        else -> many
    }
}



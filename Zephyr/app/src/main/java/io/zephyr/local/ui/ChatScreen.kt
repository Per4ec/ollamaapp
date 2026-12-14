package io.zephyr.local.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.zephyr.local.AppUiState
import io.zephyr.local.ChatUiState
import io.zephyr.local.ChatViewModel
import io.zephyr.local.AppViewModel
import io.zephyr.local.ZephyrApp
import io.zephyr.local.data.ChatMessage
import io.zephyr.local.data.ChatSession
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ToolEvent
import io.zephyr.local.data.formatContext
import io.zephyr.local.data.formatDuration
import io.zephyr.local.data.formatEta
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.ui.components.BrandMark
import io.zephyr.local.ui.components.CircleIconButton
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.components.LabelCaps
import io.zephyr.local.ui.components.MarkdownText
import io.zephyr.local.ui.components.StatPill
import io.zephyr.local.ui.components.ThinProgress
import io.zephyr.local.ui.components.TypingDots
import io.zephyr.local.ui.components.ZephyrGlyph
import io.zephyr.local.ui.components.ZephyrMark
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Azure
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import io.zephyr.local.log.AppLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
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
    val container = remember { (context.applicationContext as ZephyrApp).container }
    val sessions by container.chatStore.sessions.collectAsStateWithLifecycle()
    val hardware = appState.hardware
    val model = ModelCatalog.find(appState.selectedId) ?: ModelCatalog.starter

    var drawerOpen by remember { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    val attachments = remember { mutableStateListOf<Uri>() }
    val listState = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val activeDownload = appState.downloads.values.firstOrNull { it.isActive }

    // ── 4.1–4.2: позиция скролла чата сохраняется при выходе и восстанавливается ──
    val chatPrefs = container.prefs
    var scrollRestored by remember(ui.session.id) { mutableStateOf(false) }

    LaunchedEffect(listState, ui.session.id) {
        val saved = chatPrefs.chatScrollPos
        if (chatPrefs.chatScrollId == ui.session.id && saved > 0) {
            runCatching { listState.scrollToItem(saved) }
                .onSuccess { AppLog.log("ChatScreen", "скролл чата восстановлен: #$saved") }
                .onFailure { AppLog.log("ChatScreen", "восстановление скролла не удалось", it) }
        }
        scrollRestored = true
    }

    LaunchedEffect(listState, ui.session.id) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { index ->
                if (scrollRestored) {
                    delay(400) // не пишем на каждое дрожание скролла
                    chatPrefs.chatScrollId = ui.session.id
                    chatPrefs.chatScrollPos = index
                }
            }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> attachments.addAll(uris.take(4)) }

    LaunchedEffect(Unit) { chatVm.refreshEngine() }
    LaunchedEffect(appState.selectedId) { chatVm.refreshEngine() }

    fun sendNow() {
        if (ui.generating || ui.ingesting) return
        val text = input
        val uris = attachments.toList()
        if (text.isBlank() && uris.isEmpty()) return
        input = ""
        attachments.clear()
        chatVm.send(text, uris)
        keyboard?.hide()
    }

    Box(modifier.fillMaxSize().background(Ink)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
        ) {
            ChatTopBar(
                modelName = model.name,
                installed = appState.installed.contains(model.id),
                engineReady = ui.engineReady,
                engineLoading = ui.engineLoading,
                download = activeDownload,
                onOpenDrawer = { drawerOpen = true }
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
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
                    if (message.role == "user") UserMessage(message) else AssistantMessage(message)
                }
                if (ui.generating) {
                    item(key = "live") { LiveMessage(ui, modelName = model.name) }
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
                        .background(Color(0x22FF7A7A))
                        .border(1.dp, Color(0x55FF7A7A), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        ui.error ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFB4B4),
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "✕",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color(0xFFFFB4B4),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { chatVm.clearError() }
                            .padding(horizontal = 8.dp)
                    )
                }
            }

            Composer(
                value = input,
                onValueChange = { input = it },
                attachments = attachments.map { it.lastPathSegment ?: "файл" },
                onRemoveAttachment = { index -> attachments.removeAt(index) },
                onPick = { picker.launch(arrayOf("*/*")) },
                generating = ui.generating,
                ingesting = ui.ingesting,
                onSend = { sendNow() },
                onStop = { chatVm.stop() }
            )

            ChatBottomBar(
                contextUsed = ui.contextUsed,
                contextMax = ui.contextMax,
                tokensPerSec = ui.tokensPerSec,
                compacting = ui.compacting,
                onSettings = { appVm.openSettings() }
            )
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
                onClose = { drawerOpen = false },
                onNew = { chatVm.newChat(); drawerOpen = false },
                onOpen = { id -> chatVm.openChat(id); drawerOpen = false },
                onDelete = { id -> chatVm.deleteChat(id) },
                onSettings = { drawerOpen = false; appVm.openSettings() },
                onStore = { drawerOpen = false; appVm.openStore() }
            )
        }
    }
}

@Composable
private fun ChatTopBar(
    modelName: String,
    installed: Boolean,
    engineReady: Boolean,
    engineLoading: Boolean,
    download: DownloadProgress?,
    onOpenDrawer: () -> Unit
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
                .background(Color.White.copy(alpha = 0.055f))
                .clickable(onClick = onOpenDrawer)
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
                modelName,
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
                                engineLoading -> Color(0xFFF5B84E)
                                engineReady -> Accent
                                installed -> TextTertiary
                                else -> Color(0xFFFF7A7A)
                            }
                        )
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    when {
                        engineLoading -> "загружаю в память…"
                        engineReady -> "локально · офлайн"
                        installed -> "модель не загружена"
                        else -> "модель не скачана"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
            }
        }
        if (download != null) DownloadChip(download)
    }
}

@Composable
private fun DownloadChip(download: DownloadProgress) {
    val pct = (download.fraction * 100).roundToInt()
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
            drawCircle(Color.White.copy(alpha = 0.08f), size.minDimension / 2f - stroke / 2f, style = Stroke(stroke))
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
                "осталось ${formatEta(download.etaSeconds)}",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = TextTertiary
            )
        }
    }
}

@Composable
private fun UserMessage(message: ChatMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 330.dp)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 7.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Accent.copy(alpha = 0.18f), Color(0xFF102420))
                    )
                )
                .border(
                    1.dp,
                    Brush.linearGradient(listOf(Accent.copy(alpha = 0.30f), Color.Transparent)),
                    RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 7.dp)
                )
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
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.Black.copy(alpha = 0.25f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        when (a.kind) {
                            "image" -> "🖼"
                            "pdf" -> "📕"
                            else -> "📄"
                        },
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        a.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = Accent.copy(alpha = 0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantMessage(message: ChatMessage) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZephyrGlyph(18.dp)
            Spacer(Modifier.width(6.dp))
            Text("Zephyr", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            Spacer(Modifier.weight(1f))
            Text(timeLabel(message.ts), style = MaterialTheme.typography.labelSmall, color = TextTertiary)
        }
        Spacer(Modifier.height(9.dp))
        if (message.thinking.isNotBlank()) {
            ThinkingPanel(message.thinking, autoExpand = false, live = false)
            Spacer(Modifier.height(10.dp))
        }
        message.tools.forEach { tool ->
            ToolCard(tool)
            Spacer(Modifier.height(8.dp))
        }
        if (message.text.isNotBlank()) {
            if (message.error) {
                Text(message.text, style = MaterialTheme.typography.bodyLarge, color = Color(0xFFFF9A9A))
            } else {
                MarkdownText(message.text)
            }
        }
        if (message.tokens > 0) {
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${message.tokens} токенов",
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
private fun LiveMessage(ui: ChatUiState, modelName: String) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZephyrGlyph(18.dp)
            Spacer(Modifier.width(6.dp))
            Text("Zephyr", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            Spacer(Modifier.width(8.dp))
            if (ui.tokensPerSec > 0) {
                Text(
                    "${formatTokensPerSec(ui.tokensPerSec)} ток/с",
                    style = MaterialTheme.typography.labelSmall,
                    color = Accent.copy(alpha = 0.8f)
                )
            }
            Spacer(Modifier.weight(1f))
            TypingDots()
        }
        Spacer(Modifier.height(9.dp))

        if (ui.currentTool != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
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
            ThinkingPanel(ui.liveThinking, autoExpand = ui.liveContent.isEmpty(), live = true)
            Spacer(Modifier.height(10.dp))
        }
        ui.liveTools.forEach { tool ->
            ToolCard(tool)
            Spacer(Modifier.height(8.dp))
        }
        if (ui.liveContent.isNotBlank()) {
            Text(
                ui.liveContent,
                style = MaterialTheme.typography.bodyLarge,
                color = TextPrimary
            )
        } else if (ui.liveThinking.isEmpty() && ui.currentTool == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TypingDots(color = Accent)
                Spacer(Modifier.width(8.dp))
                Text("Думаю…", style = MaterialTheme.typography.bodyMedium, color = TextTertiary)
            }
        }
    }
}

@Composable
private fun ThinkingPanel(text: String, autoExpand: Boolean, live: Boolean) {
    var expanded by remember { mutableStateOf(autoExpand) }
    LaunchedEffect(autoExpand) { if (autoExpand) expanded = true }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.028f))
            .border(
                1.dp,
                Brush.horizontalGradient(
                    listOf(Azure.copy(alpha = 0.28f), Color.White.copy(alpha = 0.05f))
                ),
                RoundedCornerShape(14.dp)
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("◇", color = Azure, fontSize = 12.sp)
            Spacer(Modifier.width(7.dp))
            Text(
                if (live) "Размышляю" else "Размышления",
                style = MaterialTheme.typography.labelLarge,
                color = Azure.copy(alpha = 0.92f)
            )
            Spacer(Modifier.weight(1f))
            if (live) TypingDots(color = Azure)
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = TextTertiary,
                modifier = Modifier
                    .size(17.dp)
                    .rotate(if (expanded) 180f else 0f)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 300f)) + fadeIn(tween(200)),
            exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 400f)) + fadeOut(tween(140))
        ) {
            Column(
                Modifier
                    .heightIn(max = 250.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 11.dp)
            ) {
                Text(
                    text.trim(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontStyle = FontStyle.Italic,
                        lineHeight = 18.sp
                    ),
                    color = TextTertiary
                )
            }
        }
    }
}

@Composable
private fun ToolCard(tool: ToolEvent) {
    var open by remember { mutableStateOf(false) }
    val accent = if (tool.ok) Accent else Color(0xFFFF8E8E)
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Panel.copy(alpha = 0.85f))
            .border(1.dp, accent.copy(alpha = 0.18f), shape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (tool.ok) "✓" else "!",
                color = accent,
                fontSize = 11.sp,
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.12f))
                    .padding(top = if (tool.ok) 1.dp else 0.dp)
            )
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    toolTitle(tool.name),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary
                )
                Text(
                    tool.args,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                String.format(Locale.US, "%.2f с · %d мс", tool.durationMs / 1000.0, tool.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary
            )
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
                    tool.args,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = TextSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.28f))
                        .padding(8.dp)
                )
                Spacer(Modifier.height(8.dp))
                LabelCaps("ОТВЕТ")
                Spacer(Modifier.height(4.dp))
                Text(
                    tool.result.take(2500),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (tool.ok) Color(0xFFC8D4DC) else Color(0xFFFFAFAF),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.28f))
                        .padding(8.dp)
                )
            }
        }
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
        ZephyrMark(78.dp)
        Spacer(Modifier.height(18.dp))
        Text(
            "Привет. Я Zephyr.",
            style = MaterialTheme.typography.displayMedium,
            color = TextPrimary
        )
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
            suggestions.forEach { s ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Panel)
                        .border(1.dp, Color.White.copy(alpha = 0.04f), RoundedCornerShape(14.dp))
                        .clickable { onSuggestion(s) }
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
        Spacer(Modifier.height(12.dp))
        Text(
            "Можно прикрепить файл или фото — модель прочитает его",
            style = MaterialTheme.typography.labelSmall,
            color = TextTertiary,
            modifier = Modifier.clickable(onClick = onAttach)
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
    generating: Boolean,
    ingesting: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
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
                            modifier = Modifier.widthIn(max = 150.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "×",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextTertiary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { onRemoveAttachment(index) }
                                .padding(horizontal = 5.dp)
                        )
                    }
                }
            }
        }

        GlassPanel(modifier = Modifier.fillMaxWidth(), corner = 26.dp) {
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
                        .clip(CircleShape)
                        .background(if (generating) Color(0xFF3A1F22) else Accent)
                        .clickable { if (generating) onStop() else onSend() },
                    contentAlignment = Alignment.Center
                ) {
                    if (generating) {
                        Canvas(Modifier.size(12.dp)) {
                            drawRoundRect(
                                color = Color(0xFFFF9A9A),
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

@Composable
private fun ChatBottomBar(
    contextUsed: Int,
    contextMax: Int,
    tokensPerSec: Float,
    compacting: Boolean,
    onSettings: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        if (contextMax > 0) {
            ThinProgress(
                progress = (contextUsed.toFloat() / contextMax.toFloat()).coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
                height = 2.dp,
                color = if (contextUsed > contextMax * 0.8f) Color(0xFFF5B84E) else Accent
            )
            Spacer(Modifier.height(7.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onSettings)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = "Настройки",
                    tint = TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Настройки", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            }
            Spacer(Modifier.weight(1f))
            if (compacting) {
                Text(
                    "обновляю память…",
                    style = MaterialTheme.typography.labelSmall,
                    color = Azure.copy(alpha = 0.8f)
                )
                Spacer(Modifier.width(8.dp))
            }
            if (tokensPerSec > 0f) {
                StatPill("${formatTokensPerSec(tokensPerSec)} tok/s", color = Accent)
                Spacer(Modifier.width(6.dp))
            }
            if (contextMax > 0) {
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
    onClose: () -> Unit,
    onNew: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSettings: () -> Unit,
    onStore: () -> Unit
) {
    val width = minOf(LocalConfiguration.current.screenWidthDp.dp, 330.dp)
    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(Color(0xFF080B0E))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZephyrMark(28.dp)
            Spacer(Modifier.width(8.dp))
            Text("Чаты", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Text(
                "✕",
                style = MaterialTheme.typography.titleMedium,
                color = TextTertiary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onClose)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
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
            "${sessions.size} диалогов · $modelName",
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
            items(sessions, key = { it.id }) { session ->
                val selected = session.id == currentId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) Accent.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { onOpen(session.id) }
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
                            .clickable { onDelete(session.id) },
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

        Column(Modifier.padding(bottom = 10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .clickable(onClick = onStore)
                    .padding(horizontal = 8.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("◈", color = Accent, fontSize = 14.sp)
                Spacer(Modifier.width(9.dp))
                Text("Магазин моделей", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .clickable(onClick = onSettings)
                    .padding(horizontal = 8.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Settings, null, tint = TextSecondary, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(9.dp))
                Text("Настройки", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                soc.ifBlank { "Zephyr" },
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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

private fun toolTitle(name: String): String = when (name) {
    "web_search" -> "Поиск в интернете"
    "web_fetch" -> "Загрузка страницы"
    "file_read" -> "Чтение файла"
    "file_write" -> "Запись файла"
    "file_list" -> "Список файлов"
    "file_delete" -> "Удаление файла"
    "file_find" -> "Поиск файла"
    "shell" -> "Терминал"
    "calc" -> "Калькулятор"
    "now" -> "Время"
    else -> name
}

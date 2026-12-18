package io.zephyr.local.ui

import io.zephyr.local.ui.components.liquidGlass
import io.zephyr.local.ui.components.appleClickable
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.zephyr.local.AppUiState
import io.zephyr.local.BuildConfig
import io.zephyr.local.LumenApp
import io.zephyr.local.data.AppLog
import io.zephyr.local.data.AppThemes
import io.zephyr.local.data.Presets
import io.zephyr.local.data.PromptTemplates
import io.zephyr.local.data.Folders
import io.zephyr.local.data.normalizeWorkspacePath
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.Prefs
import io.zephyr.local.data.SpeedRepository
import io.zephyr.local.data.formatBytes
import io.zephyr.local.data.formatContext
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.engine.LlamaEngine
import io.zephyr.local.ui.components.lumenBackground
import io.zephyr.local.ui.components.BrandMark
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.components.LabelCaps
import io.zephyr.local.ui.components.StatPill
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.AccentDim
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Azure
import io.zephyr.local.ui.theme.ErrorText
import io.zephyr.local.ui.theme.GreenSoft
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import io.zephyr.local.ui.theme.paletteFor
import io.zephyr.local.ui.theme.wash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private data class SettingsEntry(
    val key: String,
    val title: String,
    val subtitle: String,
    val marker: String,
    val accent: Color
)

private val entries: List<SettingsEntry>
    get() = listOf(
    SettingsEntry("store", "Магазин моделей", "Категории, размеры, назначение", "✦", Azure),
    SettingsEntry("model", "Настройки модели", "Температура, контекст, промпт", "◈", Accent),
    SettingsEntry("permissions", "Разрешения", "Уведомления, работа в фоне, файлы", "◌", Accent),
    SettingsEntry("profile", "Профиль", "Ник и аватар на этом телефоне", "◉", TextSecondary),
    SettingsEntry("folders", "Рабочее пространство", "Текущая папка в Linux и папка готовых файлов", "▣", GreenSoft),
    SettingsEntry("logs", "Логи", "Журнал установки и работы", "≡", TextSecondary),
    SettingsEntry("appearance", "Оформление", "Темы, стиль ответов, шаблоны и статистика", "◐", Azure),
    SettingsEntry("about", "О приложении", "Версия, железо, движок", "i", TextSecondary)
)

@Composable
fun SettingsScreen(
    state: AppUiState,
    onClose: () -> Unit,
    onOpenStore: () -> Unit,
    onDownload: (ModelSpec) -> Unit,
    onDelete: (ModelSpec) -> Unit,
    onSelectModel: (ModelSpec) -> Unit,
    onSetUncensored: (Boolean) -> Unit,
    onUpdateProfile: (String, Int, String?) -> Unit,
    onReanalyze: () -> Unit,
    onFoldersChanged: () -> Unit,
    thinkingEnabled: Boolean = false,
    onToggleThinking: (Boolean) -> Unit = {},
    themeId: String = AppThemes.DEFAULT_ID,
    onSelectTheme: (String) -> Unit = {},
    presetId: String = Presets.DEFAULT_ID,
    onSelectPreset: (String) -> Unit = {}
) {
    var section by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = section != null) { section = null }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // Opaque Ink: the shared star field must not bleed through the
            // settings panels, which used to look washed out over it.
            .background(Ink)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 14.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(wash(0.06f))
                    .appleClickable { if (section == null) onClose() else section = null },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.ArrowBack,
                    contentDescription = "Назад",
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entries.firstOrNull { it.key == section }?.title ?: "Настройки",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary
                )
                Text(
                    entries.firstOrNull { it.key == section }?.subtitle ?: "${state.installed.size} моделей на телефоне",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = section,
                transitionSpec = {
                    val back = when {
                        initialState == null -> false
                        targetState == null -> true
                        else -> (entries.indexOfFirst { it.key == targetState }) <
                            (entries.indexOfFirst { it.key == initialState })
                    }
                    (
                        slideInHorizontally(spring(dampingRatio = 0.92f, stiffness = 380f)) {
                            if (back) -it / 5 else it / 5
                        } + fadeIn(tween(220))
                        ).togetherWith(
                        slideOutHorizontally(tween(180)) {
                            if (back) it / 7 else -it / 7
                        } + fadeOut(tween(160))
                    )
                },
                label = "settingsSection"
            ) { current ->
                when (current) {
                    null -> SettingsMenu(
                        state = state,
                        onOpen = { key -> if (key == "store") onOpenStore() else section = key }
                    )
                    "model" -> ModelSettings(
                        state = state,
                        onDownload = onDownload,
                        onDelete = onDelete,
                        onSelectModel = onSelectModel,
                        onOpenStore = onOpenStore,
                        onSetUncensored = onSetUncensored,
                        thinkingEnabled = thinkingEnabled,
                        onToggleThinking = onToggleThinking
                    )
                    "profile" -> ProfileSettings(state = state, onSave = onUpdateProfile)
                    "permissions" -> PermissionSettings()
                    "appearance" -> AppearanceSettings(
                        themeId = themeId,
                        onSelectTheme = onSelectTheme,
                        presetId = presetId,
                        onSelectPreset = onSelectPreset
                    )
                    "folders" -> FoldersSettings(onFoldersChanged = onFoldersChanged)
                    "logs" -> LogsSettings()
                    "about" -> AboutSettings(state = state, onReanalyze = onReanalyze)
                }
            }
        }
    }
}

@Composable
private fun SettingsMenu(
    state: AppUiState,
    onOpen: (String) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Account block lives only on the settings root, never inside a subsection.
        item(key = "account") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(
                        shape = RoundedCornerShape(18.dp),
                        corner = 18.dp,
                        tintTop = PanelHigh,
                        tintBottom = Panel,
                        elevation = 6.dp,
                        sheen = false
                    )
                    .appleClickable { onOpen("profile") }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                UserAvatar(
                    seed = state.avatar,
                    name = state.nickname.ifBlank { "Lumen" },
                    size = 40.dp,
                    imagePath = state.avatarPath
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Аккаунт",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                    Text(
                        state.nickname.ifBlank { "Без имени" },
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("›", style = MaterialTheme.typography.titleMedium, color = TextTertiary)
            }
        }
        items(entries.size, key = { entries[it].key }) { index ->
            val entry = entries[index]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(
                        shape = RoundedCornerShape(18.dp),
                        corner = 18.dp,
                        tintTop = PanelHigh,
                        tintBottom = Panel,
                        elevation = 5.dp,
                        sheen = false
                    )
                    .appleClickable { onOpen(entry.key) }
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Text(
                        entry.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("›", style = MaterialTheme.typography.titleMedium, color = TextTertiary)
            }
        }
        item {
            Spacer(Modifier.height(6.dp))
            Text(
                "Lumen · всё считается на телефоне",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary
            )
        }
    }
}

@Composable
private fun SectionList(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content
    )
}

@Composable
private fun PermissionSettings() {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var pending by remember { mutableIntStateOf(0) }
    val notifOk = remember(tick) { notificationGranted(context) }
    val mediaOk = remember(tick) { mediaGranted(context) }
    val batteryOk = remember(tick) { batteryGranted(context) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        tick++
        if (pending == 1) {
            pending = when {
                !mediaGranted(context) -> 2
                !batteryGranted(context) -> 3
                else -> 0
            }
        }
    }
    val mediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        tick++
        if (pending == 2) {
            pending = if (!batteryGranted(context)) 3 else 0
        }
    }

    LaunchedEffect(pending) {
        when (pending) {
            1 -> notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            2 -> mediaLauncher.launch(preferredMediaPermission())
            3 -> {
                openBatteryPage(context)
                pending = 0
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SectionList {
        item {
            SettingsGroup("РАЗРЕШЕНИЯ") {
                Text(
                    "Доступы можно выдать заново или открыть системные настройки.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(12.dp))
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    PermissionSettingsRow(
                        title = "Уведомления",
                        subtitle = "Прогресс загрузки модели",
                        granted = notifOk,
                        onClick = {
                            if (notifOk) {
                                runCatching {
                                    context.startActivity(
                                        Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(
                                                android.provider.Settings.EXTRA_APP_PACKAGE,
                                                context.packageName
                                            )
                                    )
                                }
                            } else {
                                notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                }
                PermissionSettingsRow(
                    title = "Работа в фоне",
                    subtitle = "Android не выгрузит модель во время ответа",
                    granted = batteryOk,
                    onClick = {
                        if (batteryOk) {
                            runCatching {
                                context.startActivity(
                                    Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                )
                            }
                        } else {
                            openBatteryPage(context)
                        }
                    }
                )
                Spacer(Modifier.height(8.dp))
                PermissionSettingsRow(
                    title = "Файлы и медиа",
                    subtitle = "Импорт фото и документов в чат",
                    granted = mediaOk,
                    onClick = {
                        if (!mediaOk) {
                            mediaLauncher.launch(preferredMediaPermission())
                        } else {
                            runCatching {
                                context.startActivity(
                                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                        .setData(Uri.parse("package:${context.packageName}"))
                                )
                            }
                        }
                    }
                )
                Spacer(Modifier.height(12.dp))
                SmallAction("Разрешить всё", filled = true) {
                    pending = when {
                        android.os.Build.VERSION.SDK_INT >= 33 && !notificationGranted(context) -> 1
                        !mediaGranted(context) -> 2
                        !batteryGranted(context) -> 3
                        else -> 0
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionSettingsRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(wash(0.04f))
            .border(1.dp, wash(0.05f), RoundedCornerShape(14.dp))
            .appleClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            if (granted) "Разрешено" else "Не разрешено",
            style = MaterialTheme.typography.labelSmall,
            color = if (granted) Accent else TextTertiary,
            modifier = Modifier
                .clip(CircleShape)
                .background(if (granted) Accent.copy(alpha = 0.10f) else wash(0.04f))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

// ---------------------------------------------------------------- profile

@Composable
private fun ProfileSettings(state: AppUiState, onSave: (String, Int, String?) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { (context.applicationContext as LumenApp).container.prefs }
    var nick by rememberSaveable { mutableStateOf(state.nickname.ifBlank { prefs.nickname }) }
    var seed by rememberSaveable { mutableStateOf(prefs.avatarSeed) }
    var customAvatar by rememberSaveable { mutableStateOf(prefs.avatarPath) }

    val scope = rememberCoroutineScope()
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val path = withContext(Dispatchers.IO) {
                    runCatching {
                        val target = java.io.File(context.filesDir, "avatar_custom.img")
                        val temp = java.io.File(context.filesDir, "avatar_custom.tmp")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            temp.outputStream().use { output -> input.copyTo(output) }
                        } ?: error("Нет доступа к изображению")
                        if (target.exists()) target.delete()
                        if (!temp.renameTo(target)) {
                            temp.copyTo(target, overwrite = true)
                            temp.delete()
                        }
                        target.absolutePath
                    }.getOrNull()
                }
                if (path != null) {
                    customAvatar = path
                    seed = 0
                }
            }
        }
    }

    SectionList {
        item {
            SettingsGroup("ПРОФИЛЬ") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(
                        seed = seed,
                        name = nick,
                        size = 64.dp,
                        imagePath = customAvatar
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            nick.ifBlank { "Lumen" },
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "профиль хранится только на этом телефоне",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextTertiary
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = nick,
                    onValueChange = { nick = it.take(24) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Ник", color = TextTertiary) },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = fieldColors(),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 1).forEach { index ->
                        Box(
                            Modifier
                                .size(58.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(PanelHigh)
                                .border(
                                    1.5.dp,
                                    if (customAvatar == null && seed == index) Accent else wash(0.07f),
                                    RoundedCornerShape(16.dp)
                                )
                                .appleClickable {
                                    seed = index
                                    customAvatar = null
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            UserAvatar(seed = index, name = "", size = 40.dp)
                        }
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(58.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(wash(0.045f))
                            .appleClickable {
                                gallery.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (customAvatar != null) "Другое фото" else "Загрузить фото",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (customAvatar != null) Accent else TextSecondary
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                SmallAction("Сохранить профиль", filled = true) {
                    onSave(nick.trim(), seed, customAvatar)
                }
            }
        }
        item {
            SettingsGroup("ПАРОЛЬ") {
                Text(
                    "Пароль хранится только как локальный хеш и нужен для входа в профиль на этом устройстве.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (prefs.hasPassword) "Пароль установлен" else "Пароль не задан",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (prefs.hasPassword) Accent else TextTertiary
                )
            }
        }
    }
}

// ---------------------------------------------------------------- model

@Composable
private fun ModelSettings(
    state: AppUiState,
    onDownload: (ModelSpec) -> Unit,
    onDelete: (ModelSpec) -> Unit,
    onSelectModel: (ModelSpec) -> Unit,
    onOpenStore: () -> Unit,
    onSetUncensored: (Boolean) -> Unit,
    thinkingEnabled: Boolean,
    onToggleThinking: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as LumenApp).container }
    val prefs = container.prefs
    val hardware = state.hardware
    val selected = ModelCatalog.find(state.selectedId) ?: ModelCatalog.starter
    val effectiveQuant = remember(selected.id, state.installedQuants, state.quantOverrides, hardware) {
        state.quantOverrides[selected.id]
            ?: state.installedQuants[selected.id]
            ?: hardware?.let { io.zephyr.local.data.PerformanceModel.autoQuant(selected, it) }
            ?: "Q4_K_M"
    }
    val effectiveInstalled = state.installed.contains(selected.id) &&
        (state.quantOverrides[selected.id] == null ||
            state.installedQuants[selected.id].equals(effectiveQuant, ignoreCase = true))
    var prompt by rememberSaveable { mutableStateOf(prefs.userSystemPrompt) }
    var basePrompt by rememberSaveable { mutableStateOf(prefs.baseSystemPrompt) }
    var saved by remember { mutableStateOf(false) }
    var baseSaved by remember { mutableStateOf(false) }
    var uncensored by remember { mutableStateOf(state.uncensored) }
    var temperature by remember { mutableStateOf(prefs.temperature) }
    var maxTokensText by remember {
        mutableStateOf(if (prefs.maxTokens > 0) prefs.maxTokens.toString() else "")
    }
    var threads by remember { mutableStateOf(if (prefs.threads > 0) prefs.threads else 0) }
    var memoryEnabled by remember { mutableStateOf(prefs.memoryEnabled) }
    var toolsEnabled by remember { mutableStateOf(prefs.toolsEnabled) }

    SectionList {
        item {
            SettingsGroup("АКТИВНАЯ МОДЕЛЬ") {
                Column(Modifier.fillMaxWidth()) {
                    Text(selected.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Text(
                        "${formatGigabytes(selected.sizeAt(effectiveQuant))} ГБ · $effectiveQuant · ${selected.vendor}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextTertiary
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallAction("Сменить модель", filled = false, onClick = onOpenStore)
                    if (!effectiveInstalled) {
                        SmallAction("Скачать", filled = true, onClick = { onDownload(selected) })
                    } else {
                        SmallAction("В чат", filled = true, onClick = { onSelectModel(selected) })
                    }
                }
                if (hardware != null) {
                    Spacer(Modifier.height(8.dp))
                    val quant = state.quantOverrides[selected.id] ?: state.installedQuants[selected.id]
                    val fit = PerformanceModel.fit(
                        selected,
                        hardware,
                        quant,
                        SpeedRepository.bandwidth(prefs)
                    )
                    val estimate = SpeedRepository.estimate(
                        spec = selected,
                        hardware = hardware,
                        prefs = prefs,
                        measuredMap = state.actualSpeeds,
                        quantOverride = quant
                    )
                    Text(
                        buildString {
                            append("$effectiveQuant · контекст до ${formatContext(fit.maxContext)} токенов")
                            append(" · ").append(estimate.label())
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                }
            }
        }

        item {
            SettingsGroup("МОДЕЛИ НА ТЕЛЕФОНЕ") {
                val installedSpecs = state.installed.mapNotNull { ModelCatalog.find(it) }
                if (installedSpecs.isEmpty()) {
                    Text(
                        "Пока ничего не скачано.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextTertiary
                    )
                }
                installedSpecs.forEach { spec ->
                    val isStarter = spec.id == ModelCatalog.starter.id
                    val quant = state.installedQuants[spec.id]
                        ?: state.quantOverrides[spec.id]
                        ?: hardware?.let { PerformanceModel.autoQuant(spec, it) }
                        ?: spec.quant
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(spec.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val estimate = hardware?.let {
                                SpeedRepository.estimate(
                                    spec = spec,
                                    hardware = it,
                                    prefs = prefs,
                                    measuredMap = state.actualSpeeds,
                                    quantOverride = quant
                                )
                            }
                            Text(
                                buildString {
                                    if (isStarter) append("Системная модель · ")
                                    append(quant).append(" · ").append(formatGigabytes(spec.sizeAt(quant))).append(" ГБ")
                                    if (estimate != null) append(" · ").append(estimate.label())
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isStarter) Accent else TextTertiary
                            )
                        }
                        if (!isStarter) {
                            Text(
                                "Удалить",
                                style = MaterialTheme.typography.labelSmall,
                                color = ErrorText,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .appleClickable { onDelete(spec) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        item {
            SettingsGroup("ПОЛЬЗОВАТЕЛЬСКИЙ ПРОМПТ") {
                Text(
                    "Дополняет базовый системный промпт: стиль, язык, формат ответа. " +
                        "Правила идентичности ИИ действуют всегда.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = {
                        prompt = it
                        saved = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    placeholder = {
                        Text(
                            "Например: отвечай по-русски, без вступлений",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary
                        )
                    },
                    colors = fieldColors(),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (saved) {
                        Text("Сохранено", style = MaterialTheme.typography.labelMedium, color = Accent)
                    }
                    Spacer(Modifier.weight(1f))
                    SmallAction("Очистить", filled = false) {
                        prompt = ""
                        prefs.userSystemPrompt = ""
                        saved = true
                    }
                    Spacer(Modifier.width(8.dp))
                    SmallAction("Сохранить", filled = true) {
                        prefs.userSystemPrompt = prompt.take(4000)
                        saved = true
                    }
                }
            }
        }

        item {
            SettingsGroup("БАЗОВЫЙ СИСТЕМНЫЙ ПРОМПТ") {
                Text(
                    "Основа личности и правил инструментов. Можно править под себя, " +
                        "но идентичность «локальная ИИ-модель без семьи и биографии» добавляется всегда.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = basePrompt,
                    onValueChange = {
                        basePrompt = it
                        baseSaved = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    colors = fieldColors(),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (baseSaved) {
                        Text("Сохранено", style = MaterialTheme.typography.labelMedium, color = Accent)
                    }
                    Spacer(Modifier.weight(1f))
                    SmallAction("Сбросить", filled = false) {
                        prefs.basePromptOverride = null
                        basePrompt = Prefs.BASE_SYSTEM_PROMPT
                        baseSaved = true
                    }
                    Spacer(Modifier.width(8.dp))
                    SmallAction("Сохранить", filled = true) {
                        prefs.basePromptOverride = basePrompt.take(6000)
                        baseSaved = true
                    }
                }
            }
        }

        item {
            SettingsGroup("ЦЕНЗУРА") {
                ToggleRow(
                    title = "Без цензуры",
                    subtitle = "Подбирать abliterated-варианты моделей. Правила идентичности и инструментов сохраняются.",
                    checked = uncensored
                ) { checked ->
                    uncensored = checked
                    onSetUncensored(checked)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (uncensored)
                        "Включено: предпочтение отдаётся моделям «Без цензуры». Если такой вариант не скачан, приложение предложит его в магазине."
                    else
                        "Выключено: используются стандартные модели с цензурой.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
            }
        }

        item {
            SettingsGroup("ГЕНЕРАЦИЯ") {
                ToggleRow(
                    title = "Мысли",
                    subtitle = "Показывать рассуждения модели прямо во время ответа",
                    checked = thinkingEnabled
                ) { checked ->
                    prefs.setThinkingChoice(selected.id, checked)
                    onToggleThinking(checked)
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Температура", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Spacer(Modifier.weight(1f))
                    Text(
                        String.format(Locale.US, "%.1f", temperature),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        color = Accent
                    )
                }
                Slider(
                    value = temperature,
                    onValueChange = {
                        temperature = it
                        prefs.temperature = it
                    },
                    valueRange = 0f..1.5f,
                    steps = 14,
                    colors = SliderDefaults.colors(
                        thumbColor = Accent,
                        activeTrackColor = Accent,
                        inactiveTrackColor = wash(0.10f)
                    )
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Лимит ответа", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text(
                            "Пусто — максимум для выбранной модели",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextTertiary
                        )
                    }
                    OutlinedTextField(
                        value = maxTokensText,
                        onValueChange = { raw ->
                            maxTokensText = raw.filter { it.isDigit() }.take(6)
                            prefs.maxTokens = maxTokensText.toIntOrNull() ?: -1
                        },
                        modifier = Modifier.width(92.dp),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        placeholder = { Text("макс", style = MaterialTheme.typography.bodySmall, color = TextTertiary) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = fieldColors(),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Потоки", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text(
                            if (threads == 0) "Авто · ${hardware?.cores ?: 8} ядер" else "$threads из ${hardware?.cores ?: 8}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextTertiary
                        )
                    }
                    Stepper(
                        value = if (threads == 0) (hardware?.let {
                            io.zephyr.local.data.HardwareProfiler.recommendedThreads(it)
                        } ?: 4) else threads,
                        onChange = {
                            threads = it
                            prefs.threads = it
                        },
                        min = 1,
                        max = hardware?.cores ?: 8
                    )
                }
            }
        }

        item {
            SettingsGroup("ПАМЯТЬ И ИНСТРУМЕНТЫ") {
                ToggleRow(
                    title = "Помнить контекст",
                    subtitle = "Сжимать старые сообщения в краткие факты",
                    checked = memoryEnabled
                ) { checked ->
                    memoryEnabled = checked
                    prefs.memoryEnabled = checked
                }
                Spacer(Modifier.height(12.dp))
                ToggleRow(
                    title = "Инструменты",
                    subtitle = "Браузер, файлы, терминал, калькулятор",
                    checked = toolsEnabled
                ) { checked ->
                    toolsEnabled = checked
                    prefs.toolsEnabled = checked
                }
            }
        }
    }
}

// ------------------------------------------------------------ appearance

@Composable
private fun AppearanceSettings(
    themeId: String,
    onSelectTheme: (String) -> Unit,
    presetId: String,
    onSelectPreset: (String) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { (context.applicationContext as LumenApp).container.prefs }
    var showMeta by remember { mutableStateOf(prefs.showMessageMeta) }
    var compact by remember { mutableStateOf(prefs.compactMessages) }
    var templatesVersion by remember { mutableIntStateOf(0) }
    val templates = remember(templatesVersion) { prefs.allPromptTemplates() }
    var newTitle by remember { mutableStateOf("") }
    var newDescription by remember { mutableStateOf("") }
    var newPrompt by remember { mutableStateOf("") }
    var templateError by remember { mutableStateOf<String?>(null) }
    val activeTheme = AppThemes.byId(themeId)
    val activePreset = Presets.byId(presetId)

    SectionList {
        item {
            SettingsGroup("ТЕМА ОФОРМЛЕНИЯ") {
                Text(
                    "Палитра применяется сразу ко всем экранам: чату, настройкам, магазину и системным панелям.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                AppThemes.all.forEach { option ->
                    val selected = option.id == activeTheme.id
                    val preview = paletteFor(option.id)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) Accent.copy(alpha = 0.10f) else wash(0.03f))
                            .border(
                                1.dp,
                                if (selected) Accent.copy(alpha = 0.42f) else wash(0.05f),
                                RoundedCornerShape(14.dp)
                            )
                            .appleClickable { onSelectTheme(option.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .border(1.dp, wash(0.14f), CircleShape)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            listOf(preview.ink, preview.panel, preview.accent, preview.textPrimary).forEach { c ->
                                Box(
                                    Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(c)
                                )
                            }
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(option.title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            Text(option.subtitle, style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                        }
                        if (selected) {
                            Text("✓", style = MaterialTheme.typography.titleMedium, color = Accent)
                        }
                    }
                }
            }
        }
        item {
            SettingsGroup("СТИЛЬ ОТВЕТОВ") {
                Text(
                    "Пресет задаёт тон ответа и параметры генерации. Выбранный стиль виден в чате над полем ввода.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                Presets.all.forEach { preset ->
                    val selected = preset.id == activePreset.id
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) Accent.copy(alpha = 0.10f) else wash(0.03f))
                            .border(
                                1.dp,
                                if (selected) Accent.copy(alpha = 0.42f) else wash(0.05f),
                                RoundedCornerShape(14.dp)
                            )
                            .appleClickable { onSelectPreset(preset.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                preset.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Text("активен", style = MaterialTheme.typography.labelSmall, color = Accent)
                            }
                        }
                        Text(preset.subtitle, style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                        val sampling = Presets.effectiveSampling(preset, prefs.temperature)
                        Text(
                            String.format(
                                Locale.US,
                                "температура %.2f · top-p %.2f · повтор %.2f",
                                sampling.temperature, sampling.topP, sampling.repeatPenalty
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = TextTertiary
                        )
                    }
                }
            }
        }
        item {
            SettingsGroup("ОТВЕТЫ") {
                ToggleRow(
                    title = "Время и статистика",
                    subtitle = "Показывать время сообщения и токены в секунду",
                    checked = showMeta
                ) { checked ->
                    showMeta = checked
                    prefs.showMessageMeta = checked
                }
                Spacer(Modifier.height(12.dp))
                ToggleRow(
                    title = "Компактные сообщения",
                    subtitle = "Меньше отступов между блоками ответа",
                    checked = compact
                ) { checked ->
                    compact = checked
                    prefs.compactMessages = checked
                }
            }
        }
        item {
            SettingsGroup("АНИМАЦИИ") {
                Text(
                    "Плавные анимации без ручных ограничений: интерфейс следует максимальной частоте экрана устройства.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
            }
        }
        item {
            SettingsGroup("ШАБЛОНЫ ПРОМПТОВ") {
                Text(
                    "Готовые роли для чата: переводчик, ревью кода, редактор и другие. Применяются из чипа «Шаблоны» в чате.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                templates.forEach { tpl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                tpl.title + if (tpl.builtin) " · встроен" else " · свой",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary
                            )
                            Text(
                                tpl.description.ifBlank { tpl.prompt.take(120) },
                                style = MaterialTheme.typography.labelSmall,
                                color = TextTertiary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!tpl.builtin) {
                            Text(
                                "Удалить",
                                style = MaterialTheme.typography.labelSmall,
                                color = ErrorText,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .appleClickable {
                                        prefs.deletePromptTemplate(tpl.id)
                                        templatesVersion++
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "НОВЫЙ ШАБЛОН",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it.take(PromptTemplates.MAX_TITLE_CHARS) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Название", style = MaterialTheme.typography.bodySmall, color = TextTertiary) },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = fieldColors(),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newDescription,
                    onValueChange = { newDescription = it.take(PromptTemplates.MAX_DESCRIPTION_CHARS) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Короткое описание", style = MaterialTheme.typography.bodySmall, color = TextTertiary) },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = fieldColors(),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = newPrompt,
                    onValueChange = { newPrompt = it.take(PromptTemplates.MAX_PROMPT_CHARS) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6,
                    placeholder = { Text("Инструкция для модели", style = MaterialTheme.typography.bodySmall, color = TextTertiary) },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = fieldColors(),
                    shape = RoundedCornerShape(12.dp)
                )
                if (templateError != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(templateError ?: "", style = MaterialTheme.typography.labelSmall, color = ErrorText)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallAction("Добавить шаблон", filled = true) {
                        when {
                            newTitle.isBlank() -> templateError = "Укажите название шаблона"
                            newPrompt.isBlank() -> templateError = "Опишите инструкцию для модели"
                            else -> {
                                prefs.addPromptTemplate(newTitle, newDescription, newPrompt)
                                newTitle = ""
                                newDescription = ""
                                newPrompt = ""
                                templateError = null
                                templatesVersion++
                            }
                        }
                    }
                }
            }
        }
    }
}

// --------------------------------------------------------------- folders

@Composable
private fun FoldersSettings(onFoldersChanged: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { (context.applicationContext as LumenApp).container.prefs }
    var draft by remember { mutableStateOf(prefs.linuxWorkspace) }
    var refresh by remember { mutableStateOf(0) }
    fun normalize(raw: String): String = normalizeWorkspacePath(raw)

    val root = remember { Folders.workspace(context) }
    var available by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(refresh) {
        available = withContext(Dispatchers.IO) {
            runCatching {
                val rootPath = root.toPath()
                val canonicalRoot = runCatching { root.canonicalFile }.getOrElse { root }
                root.walkTopDown()
                    .maxDepth(3)
                    .filter { it.isDirectory && runCatching { it.canonicalFile }.getOrElse { it } != canonicalRoot }
                    .map { "/workspace/" + rootPath.relativize(it.toPath()).toString().replace('\\', '/') }
                    .take(18)
                    .toList()
            }.getOrDefault(emptyList())
        }
    }
    val current = prefs.linuxWorkspace

    SectionList {
        item {
            SettingsGroup("ТЕКУЩЕЕ РАБОЧЕЕ ПРОСТРАНСТВО") {
                Text(
                    current,
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                    color = Accent
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "на телефоне: " + Folders.workspaceDir(context, current).absolutePath,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Модель работает именно в этой папке внутри Linux. Весь /workspace примонтирован " +
                        "к диску приложения, поэтому можно выбрать любой вложенный каталог.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
            }
        }
        item {
            SettingsGroup("ВЫБРАТЬ ПАПКУ") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("/workspace", "/workspace/projects", "/workspace/files").forEach { preset ->
                        val active = normalize(draft) == preset
                        Text(
                            preset,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) Accent else TextSecondary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (active) Accent.copy(alpha = 0.12f)
                                    else wash(0.04f)
                                )
                                .appleClickable { draft = preset }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(80) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Путь внутри Linux", color = TextTertiary) },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = Accent,
                        focusedBorderColor = Accent.copy(alpha = 0.45f),
                        unfocusedBorderColor = wash(0.10f),
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent
                    )
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "существующие папки",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(5.dp))
                if (available.isEmpty()) {
                    Text(
                        "Пока только /workspace. Папки появятся здесь после создания файлов моделью.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        available.forEach { path ->
                            val active = normalize(draft) == path
                            Text(
                                path,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = if (active) Accent else TextSecondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(
                                        if (active) Accent.copy(alpha = 0.09f)
                                        else wash(0.03f)
                                    )
                                    .appleClickable { draft = path }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "на телефоне: " + Folders.workspaceDir(context, normalize(draft)).absolutePath,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
                SmallAction("Сохранить рабочее пространство", filled = true) {
                    val chosen = normalize(draft)
                    prefs.linuxWorkspace = chosen
                    Folders.workspaceDir(context, chosen).mkdirs()
                    draft = chosen
                    refresh += 1
                    onFoldersChanged()
                }
            }
        }
        item {
            SettingsGroup("ПАПКА ГОТОВЫХ ФАЙЛОВ") {
                Text(
                    "Модель сохраняет результат в текущую рабочую папку. Кнопка «Скачать» на экране " +
                        "«Инструменты» кладёт копию в системные Загрузки/Lumen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                InfoRow("В Linux", current)
                InfoRow("На телефоне", Folders.workspaceDir(context, current).absolutePath)
                InfoRow("Рабочая папка", workFolderLabel(context, prefs))
                InfoRow("Папка вывода", outFolderLabel(context, prefs))
                Spacer(Modifier.height(8.dp))
                Text(
                    "Скажи модели: «создай test.txt в $current» — файл появится на вкладке «Инструменты», " +
                        "откуда его можно скачать одной кнопкой.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
            }
        }
    }
}

internal fun workFolderLabel(context: android.content.Context, prefs: Prefs): String =
    Folders.displayName(context, prefs.workDirUri) ?: "Папка приложения (workspace)"

internal fun outFolderLabel(context: android.content.Context, prefs: Prefs): String =
    Folders.displayName(context, prefs.outDirUri) ?: "Папка приложения (output)"

// ------------------------------------------------------------------ logs

@Composable
private fun LogsSettings() {
    val context = LocalContext.current
    val lines by AppLog.lines.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf(AppLog.snapshot(context)) }

    SectionList {
        item {
            SettingsGroup("ЖУРНАЛ") {
                Text(
                    "${lines.size} строк в памяти · файлы: " +
                        AppLog.logFiles(context).joinToString(", ") { it.name },
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallAction("Обновить", filled = false) { text = AppLog.snapshot(context) }
                    SmallAction("Поделиться", filled = false) {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Lumen: логи")
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        runCatching {
                            context.startActivity(
                                Intent.createChooser(send, "Отправить логи")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                    SmallAction("Очистить", filled = false) {
                        AppLog.clear()
                        text = "Логи очищены"
                    }
                }
                Spacer(Modifier.height(10.dp))
                GlassPanel(modifier = Modifier.fillMaxWidth(), corner = 12.dp) {
                    Text(
                        text.takeLast(20_000),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = TextSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp)
                    )
                }
            }
        }
    }
}

// ----------------------------------------------------------------- about

@Composable
private fun AboutSettings(state: AppUiState, onReanalyze: () -> Unit) {
    val context = LocalContext.current
    val hardware = state.hardware
    SectionList {
        item {
            SettingsGroup("УСТРОЙСТВО") {
                InfoRow("SoC", hardware?.socLabel ?: "неизвестно")
                InfoRow("ОЗУ", "${hardware?.ramGb ?: 0} ГБ")
                InfoRow("Ядра", "${hardware?.cores ?: 0}")
                InfoRow("ABI", hardware?.abi ?: "arm64-v8a")
                InfoRow("GPU", hardware?.gpu ?: "—")
                InfoRow("Движок", if (LlamaEngine.nativeAvailable) "llama.cpp · arm64" else "недоступен")
                InfoRow("Моделей скачано", "${state.installed.size}")
                InfoRow("Кадры", "без ограничений · максимум панели")
            }
        }
        item {
            SettingsGroup("ПРИЛОЖЕНИЕ") {
                InfoRow("Версия", "${BuildConfig.VERSION_NAME} (локальная сборка)")
                InfoRow("Пакет", context.packageName)
                InfoRow("Сборка", "arm64-v8a · release")
                Spacer(Modifier.height(10.dp))
                SmallAction("Пересобрать подбор моделей", filled = false, onClick = onReanalyze)
            }
        }
        item {
            SettingsGroup("ДАННЫЕ") {
                Text(
                    "Запросы не покидают телефон. Модели: Qwen, Llama, Phi, DeepSeek, Gemma, Mistral, " +
                        "Hermes, Granite, SmolLM, Yi. Иконки брендов — Simple Icons (CC0).",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                InfoRow("Журнал", "Настройки → Логи")
                InfoRow("Файлы логов", Folders.logs(context).absolutePath)
            }
        }
    }
}

// ------------------------------------------------------------- primitives

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column {
        LabelCaps(title, TextTertiary)
        Spacer(Modifier.height(8.dp))
        GlassPanel(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
            Column(Modifier.padding(15.dp)) { content() }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextTertiary)
        }
        Spacer(Modifier.width(10.dp))
        LiquidToggle(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * A springy toggle whose lit track flows in from the left while the thumb
 * glides over it. The system animator scale is respected automatically by
 * Compose's animation clock.
 */
@Composable
private fun LiquidToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 460f),
        label = "liquidToggle"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) AccentInk else TextSecondary,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
        label = "liquidThumb"
    )
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier
            .size(width = 46.dp, height = 27.dp)
            .clip(CircleShape)
            .background(wash(0.10f))
            .appleClickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress * 0.92f }
                .background(Brush.horizontalGradient(listOf(AccentDim, Accent)))
        )
        Box(
            Modifier
                .padding(3.dp)
                .size(21.dp)
                .graphicsLayer { translationX = progress * 19.dp.toPx() }
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextTertiary)
        Spacer(Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SmallAction(text: String, filled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (filled) Accent else wash(0.06f))
            .appleClickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (filled) AccentInk else TextSecondary
        )
    }
}

@Composable
private fun Stepper(value: Int, onChange: (Int) -> Unit, min: Int, max: Int) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(wash(0.05f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StepButton("−") { onChange((value - 1).coerceAtLeast(min)) }
        Text(
            value.toString(),
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = TextPrimary,
            modifier = Modifier.padding(horizontal = 10.dp)
        )
        StepButton("+") { onChange((value + 1).coerceAtMost(max)) }
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .appleClickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = Accent)
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    cursorColor = Accent,
    focusedBorderColor = Accent.copy(alpha = 0.55f),
    unfocusedBorderColor = wash(0.09f),
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedPlaceholderColor = TextTertiary,
    unfocusedPlaceholderColor = TextTertiary
)



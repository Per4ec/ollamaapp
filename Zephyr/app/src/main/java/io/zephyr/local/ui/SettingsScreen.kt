package io.zephyr.local.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import io.zephyr.local.AppUiState
import io.zephyr.local.ZephyrApp
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.Prefs
import io.zephyr.local.data.formatBytes
import io.zephyr.local.data.formatContext
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.engine.LlamaEngine
import io.zephyr.local.ui.components.BrandMark
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.components.LabelCaps
import io.zephyr.local.ui.components.StatPill
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Azure
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import java.util.Locale

@Composable
fun SettingsScreen(
    state: AppUiState,
    onClose: () -> Unit,
    onOpenStore: () -> Unit,
    onDownload: (ModelSpec) -> Unit,
    onDelete: (ModelSpec) -> Unit,
    onSelectModel: (ModelSpec) -> Unit,
    onReanalyze: () -> Unit
) {
    val context = LocalContext.current
    val container = remember { (context.applicationContext as ZephyrApp).container }
    val prefs = container.prefs
    val hardware = state.hardware

    var systemPrompt by rememberSaveable { mutableStateOf(prefs.systemPrompt) }
    var saved by remember { mutableStateOf(false) }
    var temperature by remember { mutableStateOf(prefs.temperature) }
    var maxTokensText by remember {
        mutableStateOf(if (prefs.maxTokens > 0) prefs.maxTokens.toString() else "")
    }
    var threads by remember { mutableStateOf(if (prefs.threads > 0) prefs.threads else 0) }
    var memoryEnabled by remember { mutableStateOf(prefs.memoryEnabled) }
    var toolsEnabled by remember { mutableStateOf(prefs.toolsEnabled) }
    var folderName by remember { mutableStateOf(folderLabel(context, prefs.folderUri)) }
    var terminalName by remember { mutableStateOf(folderLabel(context, prefs.terminalUri)) }
    var pendingDelete by remember { mutableStateOf<ModelSpec?>(null) }
    var termuxGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, "com.termux.permission.RUN_COMMAND") ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val termuxPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> termuxGranted = granted }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            prefs.folderUri = uri.toString()
            folderName = folderLabel(context, uri.toString())
        }
    }

    val terminalPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            prefs.terminalUri = uri.toString()
            terminalName = folderLabel(context, uri.toString())
        }
    }

    val installed = state.installed.mapNotNull { ModelCatalog.find(it) }
    val selected = ModelCatalog.find(state.selectedId) ?: ModelCatalog.starter

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Color(0xFF080B0E), Ink, Ink))
            )
            .statusBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 18.dp, end = 18.dp, top = 8.dp, bottom = 40.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "Назад", tint = TextSecondary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text("Настройки", style = MaterialTheme.typography.headlineLarge, color = TextPrimary)
                Spacer(Modifier.weight(1f))
                Text(
                    "Готово",
                    style = MaterialTheme.typography.labelLarge,
                    color = Accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onClose)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        item {
            SettingsGroup("МОДЕЛЬ") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandMark(selected.family, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(selected.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            "${formatGigabytes(selected.sizeBytes)} ГБ · Q4_K_M · ${selected.vendor}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary
                        )
                    }
                    StatPill(
                        if (state.installed.contains(selected.id)) "на телефоне" else "не скачана",
                        color = if (state.installed.contains(selected.id)) Accent else Color(0xFFF5C879),
                        background = if (state.installed.contains(selected.id)) Accent.copy(alpha = 0.10f)
                        else Color(0xFFF5B84E).copy(alpha = 0.10f)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallAction("Сменить модель", filled = false, onClick = onOpenStore)
                    val fit = hardware?.let { PerformanceModel.fit(selected, it) }
                    if (!state.installed.contains(selected.id)) {
                        SmallAction("Скачать", filled = true, onClick = { onDownload(selected) })
                    } else {
                        SmallAction("Открыть чат", filled = true, onClick = { onSelectModel(selected) })
                    }
                }
                if (hardware != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Контекст до ${formatContext(PerformanceModel.fit(selected, hardware).maxContext)} токенов · " +
                            "${PerformanceModel.fit(selected, hardware).tokPerSec.toInt()} ток/с",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                }
            }
        }

        item {
            SettingsGroup("ЛОКАЛЬНЫЕ МОДЕЛИ") {
                if (installed.isEmpty()) {
                    Text(
                        "Модели ещё не скачаны. Начни со стартовой Qwen 1.5B.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextTertiary
                    )
                }
                installed.forEach { spec ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BrandMark(spec.family, 30.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(spec.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                            Text(
                                "${formatBytes(spec.sizeBytes)} · ${formatContext(spec.contextTrain)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextTertiary
                            )
                        }
                        if (spec.id == selected.id) {
                            StatPill("активна", color = Accent, background = Accent.copy(alpha = 0.10f))
                            Spacer(Modifier.width(6.dp))
                        }
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable { pendingDelete = spec },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Удалить",
                                tint = TextTertiary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Accent.copy(alpha = 0.07f))
                        .clickable(onClick = onOpenStore)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Магазин моделей", style = MaterialTheme.typography.bodyMedium, color = Accent)
                    Spacer(Modifier.weight(1f))
                    Text("${ModelCatalog.all.size} моделей →", style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                }
                Spacer(Modifier.height(8.dp))
                val starter = ModelCatalog.starter
                if (!state.installed.contains(starter.id)) {
                    Text(
                        "Стартовая модель удалена — скачай её снова, чтобы работал подбор.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFF5C879)
                    )
                }
                Spacer(Modifier.height(14.dp))
                LabelCaps("ВСЕ ДОСТУПНЫЕ МОДЕЛИ", TextTertiary)
                Spacer(Modifier.height(6.dp))
                ModelCatalog.all
                    .filterNot { state.installed.contains(it.id) }
                    .forEach { spec ->
                        val dl = state.downloads[spec.id]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BrandMark(spec.family, 24.dp)
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    spec.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${formatGigabytes(spec.sizeBytes)} ГБ · ${spec.vendor}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextTertiary
                                )
                            }
                            when {
                                dl?.isActive == true -> Text(
                                    "${(dl.fraction * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Accent
                                )
                                dl?.status == io.zephyr.local.data.DownloadStatus.FAILED -> Text(
                                    "Повторить",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFF9A9A),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { onDownload(spec) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                                else -> Text(
                                    "Скачать",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Accent,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Accent.copy(alpha = 0.10f))
                                        .clickable { onDownload(spec) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
            }
        }

        item {
            SettingsGroup("СИСТЕМНЫЙ ПРОМПТ") {
                Text(
                    "Вшивается в каждый новый чат. Здесь задаётся характер, язык и правила.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = {
                        systemPrompt = it
                        saved = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = fieldColors(),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (saved) {
                        Text("Сохранено", style = MaterialTheme.typography.labelMedium, color = Accent)
                    }
                    Spacer(Modifier.weight(1f))
                    SmallAction("Сбросить", filled = false) {
                        systemPrompt = Prefs.DEFAULT_SYSTEM_PROMPT
                        saved = false
                    }
                    Spacer(Modifier.width(8.dp))
                    SmallAction("Сохранить", filled = true) {
                        prefs.systemPrompt = systemPrompt.ifBlank { Prefs.DEFAULT_SYSTEM_PROMPT }
                        saved = true
                    }
                }
            }
        }

        item {
            SettingsGroup("ПАМЯТЬ") {
                ToggleRow(
                    title = "Помнить контекст",
                    subtitle = "Сжимать старые сообщения в краткие факты, чтобы модель не забывала важное",
                    checked = memoryEnabled
                ) { checked ->
                    memoryEnabled = checked
                    prefs.memoryEnabled = checked
                }
                Spacer(Modifier.height(12.dp))
                ToggleRow(
                    title = "Инструменты и function calling",
                    subtitle = "Веб-поиск, файлы, терминал и калькулятор",
                    checked = toolsEnabled
                ) { checked ->
                    toolsEnabled = checked
                    prefs.toolsEnabled = checked
                }
            }
        }

        item {
            SettingsGroup("ФАЙЛЫ И ТЕРМИНАЛ") {
                Text(
                    "Папка, в которой модель создаёт и меняет файлы. Доступ выдаётся через системный выбор папки.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary
                )
                Spacer(Modifier.height(10.dp))
                FolderRow("Рабочая папка модели", folderName) { folderPicker.launch(null) }
                Spacer(Modifier.height(8.dp))
                FolderRow("Папка для терминала", terminalName) { terminalPicker.launch(null) }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.035f))
                        .clickable { termuxPermission.launch("com.termux.permission.RUN_COMMAND") }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Управление Termux", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text(
                            if (termuxGranted) "разрешено · команды уходят в фон"
                            else "нужно разрешение, иначе Android блокирует команды",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (termuxGranted) Accent else TextTertiary
                        )
                    }
                    Text(
                        if (termuxGranted) "OK" else "Разрешить",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (termuxGranted) Accent else Azure
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Терминал: команды с таймаутом 30 с выполняются в песочнице приложения; " +
                        "если установлен Termux, команду можно отправить в него в фоне.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
            }
        }

        item {
            SettingsGroup("ГЕНЕРАЦИЯ") {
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
                        inactiveTrackColor = Color.White.copy(alpha = 0.10f)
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
                        value = if (threads == 0) (hardware?.let { io.zephyr.local.data.HardwareProfiler.recommendedThreads(it) } ?: 4) else threads,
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
            SettingsGroup("УСТРОЙСТВО") {
                InfoRow("SoC", hardware?.socLabel ?: "неизвестно")
                InfoRow("ОЗУ", "${hardware?.ramGb ?: 0} ГБ")
                InfoRow("Ядра", "${hardware?.cores ?: 0}")
                InfoRow("ABI", hardware?.abi ?: "arm64-v8a")
                InfoRow("GPU", hardware?.gpu ?: "—")
                InfoRow("Движок", if (LlamaEngine.nativeAvailable) "llama.cpp · arm64" else "недоступен")
                InfoRow("Моделей скачано", "${state.installed.size}")
                InfoRow("Логи", io.zephyr.local.log.AppLog.dir(context).absolutePath)
                Spacer(Modifier.height(10.dp))
                // 1.5 — кнопка открытия папки с логами в файловом менеджере.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.035f))
                        .clickable {
                            val message = io.zephyr.local.log.AppLog.openLogsFolder(context)
                            if (message != null) {
                                android.widget.Toast
                                    .makeText(context, message, android.widget.Toast.LENGTH_LONG)
                                    .show()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Открыть папку с логами",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Text(
                            io.zephyr.local.log.AppLog.dir(context).absolutePath,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text("Открыть", style = MaterialTheme.typography.labelMedium, color = Accent)
                }
                Spacer(Modifier.height(10.dp))
                SmallAction("Пересобрать подбор моделей", filled = false, onClick = onReanalyze)
            }
        }

        item {
            Text(
                "Zephyr 1.0 · локальный интеллект\nМодели: Qwen, Llama, Phi, DeepSeek, Gemma, Mistral, Hermes, Granite, SmolLM.\nДанные остаются на устройстве.",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier.padding(vertical = 10.dp)
            )
        }
    }

    pendingDelete?.let { spec ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить ${spec.name}?") },
            text = {
                Text(
                    "Освободится ${formatGigabytes(spec.sizeBytes)} ГБ. Скачать можно снова в любой момент.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(spec)
                    pendingDelete = null
                }) { Text("Удалить", color = Color(0xFFFF8E8E)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Отмена") }
            },
            containerColor = Panel,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary
        )
    }
}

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
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AccentInk,
                checkedTrackColor = Accent,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = Color.White.copy(alpha = 0.10f),
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
private fun FolderRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.035f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(
                value,
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text("Выбрать", style = MaterialTheme.typography.labelMedium, color = Accent)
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
            .background(if (filled) Accent else Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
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
            .background(Color.White.copy(alpha = 0.05f)),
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
            .clickable(onClick = onClick),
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
    unfocusedBorderColor = Color.White.copy(alpha = 0.09f),
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedPlaceholderColor = TextTertiary,
    unfocusedPlaceholderColor = TextTertiary
)

private fun folderLabel(context: android.content.Context, uriString: String?): String {
    if (uriString == null) return "не выбрана"
    return runCatching {
        val doc = DocumentFile.fromTreeUri(context, Uri.parse(uriString))
        doc?.name ?: "выбрана"
    }.getOrDefault("выбрана")
}

package io.zephyr.local.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.zephyr.local.engine.AdvisorResult
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.HardwareProfiler
import io.zephyr.local.data.ModelFit
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.formatContext
import io.zephyr.local.data.formatEta
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.ui.components.BrandMark
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.components.LabelCaps
import io.zephyr.local.ui.components.ModelGlyphBadge
import io.zephyr.local.ui.components.SectionHeading
import io.zephyr.local.ui.components.StatPill
import io.zephyr.local.ui.components.ThinProgress
import io.zephyr.local.ui.components.familyColor
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Azure
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.StrokeSoft
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import io.zephyr.local.ui.theme.Violet
import java.util.Locale

private data class ModelSection(
    val key: String,
    val title: String,
    val subtitle: String,
    val accent: Color,
    val models: List<ModelSpec>
)

@Composable
fun ModelSelectionScreen(
    hardware: HardwareProfile,
    advisor: AdvisorResult?,
    downloads: Map<String, DownloadProgress>,
    installed: Set<String>,
    onlyMine: Boolean,
    onToggleOnlyMine: (Boolean) -> Unit,
    onDownload: (ModelSpec) -> Unit,
    onCancel: (ModelSpec) -> Unit,
    onSelect: (ModelSpec) -> Unit,
    onDownloadSection: (List<ModelSpec>) -> Unit,
    onOpenStore: () -> Unit,
    onSkip: () -> Unit
) {
    val result = remember(advisor, hardware) {
        // Защита от битых/пустых данных подбора: экран не должен падать.
        runCatching {
            advisor ?: run {
                val (speed, brain, coding) = PerformanceModel.heuristicSelection(hardware)
                AdvisorResult(
                    speed = speed,
                    brain = brain,
                    coding = coding,
                    note = "Подобрано по профилю ${hardware.socLabel}",
                    neural = false,
                    threads = HardwareProfiler.recommendedThreads(hardware),
                    batch = 256,
                    context = 8192
                )
            }
        }.getOrElse { t ->
            io.zephyr.local.log.AppLog.log("ModelSelection", "сборка секций сорвалась", t)
            AdvisorResult(
                speed = emptyList(),
                brain = emptyList(),
                coding = emptyList(),
                note = "Подбор недоступен — открой магазин моделей",
                neural = false,
                threads = 4,
                batch = 256,
                context = 8192
            )
        }
    }

    val fits = remember(hardware) {
        runCatching { ModelCatalogFits(hardware) }.getOrDefault(emptyList())
    }

    // distinctBy защищает LazyColumn от дублей ключей в секциях.
    val sections = listOf(
        ModelSection("speed", "Скорость", "Лёгкие · мгновенный отклик · инструменты", Accent, result.speed.distinctBy { it.id }),
        ModelSection("brain", "Мозг", "Умные 7–8B · длинный контекст", Azure, result.brain.distinctBy { it.id }),
        ModelSection("coding", "Кодинг", "Сильны в коде · 7–8B", Violet, result.coding.distinctBy { it.id })
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Ink, Color(0xFF070A0C), Ink))
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 10.dp,
            bottom = 40.dp
        )
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    LabelCaps(if (result.neural) "ПОДОБРАЛА ЛОКАЛЬНАЯ МОДЕЛЬ" else "ПОДБОР ПО ПРОФИЛЮ УСТРОЙСТВА", Accent)
                    Spacer(Modifier.height(8.dp))
                    Text("Твои модели", style = MaterialTheme.typography.displayMedium, color = TextPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${hardware.socLabel} · ${hardware.ramGb} ГБ ОЗУ · ${hardware.cores} ядер",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextTertiary
                    )
                }
                Text(
                    "Пропустить",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onSkip)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Только для моего телефона",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Отсекает модели, которым не хватит ${hardware.ramGb} ГБ памяти",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary
                        )
                    }
                    Switch(
                        checked = onlyMine,
                        onCheckedChange = onToggleOnlyMine,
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
            Spacer(Modifier.height(22.dp))
        }

        sections.forEach { section ->
            item(key = "h_${section.key}") {
                SectionHeading(
                    title = section.title,
                    subtitle = section.subtitle,
                    trailing = {
                        val allInstalled = section.models.all { installed.contains(it.id) }
                        Text(
                            if (allInstalled) "Скачано" else "Скачать все",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (allInstalled) TextTertiary else section.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(section.accent.copy(alpha = 0.10f))
                                .clickable(enabled = !allInstalled) { onDownloadSection(section.models) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    },
                    modifier = Modifier.padding(top = if (section.key == "speed") 0.dp else 14.dp, bottom = 12.dp)
                )
            }
            items(section.models, key = { "${section.key}_${it.id}" }) { spec ->
                ModelCard(
                    spec = spec,
                    fit = fits.firstOrNull { it.spec.id == spec.id } ?: PerformanceModel.fit(spec, hardware),
                    download = downloads[spec.id],
                    installed = installed.contains(spec.id),
                    accent = section.accent,
                    onDownload = { onDownload(spec) },
                    onCancel = { onCancel(spec) },
                    onSelect = { onSelect(spec) }
                )
                Spacer(Modifier.height(10.dp))
            }
        }

        item {
            Spacer(Modifier.height(14.dp))
            if (!onlyMine) {
                GlassPanel(
                    modifier = Modifier.fillMaxWidth(),
                    corner = 18.dp,
                    glow = Color(0xFFF5B84E)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "Показаны все модели",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color(0xFFF5C879)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Часть из них запустится медленно (≥2 ток/с) или не поместится в память. Телефон может нагреться.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
                LabelCaps("ПОЛНЫЙ КАТАЛОГ", TextTertiary)
                Spacer(Modifier.height(10.dp))
            }
        }

        if (!onlyMine) {
            items(fits, key = { "all_${it.spec.id}" }) { fit ->
                CompactModelRow(
                    fit = fit,
                    download = downloads[fit.spec.id],
                    installed = installed.contains(fit.spec.id),
                    onDownload = { onDownload(fit.spec) },
                    onCancel = { onCancel(fit.spec) },
                    onSelect = { onSelect(fit.spec) }
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        item {
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Panel)
                    .clickable(onClick = onOpenStore)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Магазин моделей", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Text(
                        "${fits.size} моделей · фильтры и категории",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextTertiary
                    )
                }
                Text("Открыть →", style = MaterialTheme.typography.labelLarge, color = Accent)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                result.note,
                style = MaterialTheme.typography.bodySmall,
                color = TextTertiary
            )
        }
    }
}

private fun ModelCatalogFits(hardware: HardwareProfile): List<ModelFit> =
    PerformanceModel.fitsAll(hardware, onlyMine = false)

@Composable
private fun ModelCard(
    spec: ModelSpec,
    fit: ModelFit,
    download: DownloadProgress?,
    installed: Boolean,
    accent: Color,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit
) {
    var expanded by rememberSaveable(spec.id) { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        if (expanded) accent.copy(alpha = 0.55f) else StrokeSoft,
        tween(320),
        label = "border"
    )
    val active = download?.isActive == true

    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 420f))
            .clickable { expanded = !expanded },
        corner = 20.dp,
        borderColor = borderColor
    ) {
        Column(Modifier.padding(15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModelGlyphBadge(spec.family, 42.dp)
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            spec.name,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (installed) {
                            Spacer(Modifier.width(6.dp))
                            StatPill("на телефоне", color = Accent, background = Accent.copy(alpha = 0.10f))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "${spec.vendor} · ${String.format(Locale.US, "%.1f", spec.paramsB)}B",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextTertiary
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        formatTokensPerSec(fit.tokPerSec),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = accent
                    )
                    Text("ток/с", style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                }
            }

            Spacer(Modifier.height(11.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatPill("${formatGigabytes(spec.sizeBytes)} ГБ")
                StatPill("${formatContext(fit.maxContext)} контекст")
                if (spec.supportsTools) StatPill("tools", color = Accent)
                if (spec.reasoning) StatPill("reasoning", color = Azure)
            }

            if (!fit.fits) {
                Spacer(Modifier.height(9.dp))
                Text(
                    "Запустится медленно (≥2 ток/с)",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFF5C879)
                )
            }

            if (expanded) {
                Spacer(Modifier.height(13.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.07f))
                )
                Spacer(Modifier.height(12.dp))
                Text(spec.blurb, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    DetailItem("Размер", "${formatGigabytes(spec.sizeBytes)} ГБ")
                    DetailItem("Контекст", "${formatContext(fit.maxContext)} токенов")
                    DetailItem("Квант", "Q4_K_M")
                }
                Spacer(Modifier.height(9.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    DetailItem("Инструменты", if (spec.supportsTools) "да" else "нет")
                    DetailItem("Reasoning", if (spec.reasoning) "да" else "нет")
                    DetailItem("Файл", "GGUF")
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (fit.fits) "Оптимизировано под твой процессор · ${fit.note}" else fit.note,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (fit.fits) Accent.copy(alpha = 0.9f) else Color(0xFFF5C879)
                )
                Spacer(Modifier.height(14.dp))
            }

            Spacer(Modifier.height(if (expanded) 0.dp else 12.dp))

            when {
                active -> Column {
                    val p = download
                    if (p == null) return@Column
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (p.status == DownloadStatus.VERIFYING) "Проверяю SHA-256…"
                            else "${formatGigabytes(p.downloaded)} / ${formatGigabytes(p.total)} ГБ",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (p.status == DownloadStatus.VERIFYING) "" else "осталось ${formatEta(p.etaSeconds)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Отмена",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color(0xFFFF9A9A),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onCancel)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.height(7.dp))
                    ThinProgress(progress = p.fraction, modifier = Modifier.fillMaxWidth(), color = accent)
                }
                download?.status == DownloadStatus.FAILED -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            download.error ?: "Ошибка загрузки",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF9A9A),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    ActionButton("Повторить", accent = accent, filled = false, onClick = onDownload)
                }
                installed -> ActionButton("Выбрать и открыть чат", accent = accent, filled = true, onClick = onSelect)
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    ActionButton("Скачать · ${formatGigabytes(spec.sizeBytes)} ГБ", accent = accent, filled = false, onClick = onDownload)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (spec.supportsTools) "браузер · файлы · терминал" else "чат · файлы",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailItem(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextTertiary)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
    }
}

@Composable
private fun ActionButton(text: String, accent: Color, filled: Boolean, onClick: () -> Unit) {
    val bg = if (filled) accent else accent.copy(alpha = 0.12f)
    val fg = if (filled) AccentInk else accent
    Box(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = fg)
    }
}

@Composable
private fun CompactModelRow(
    fit: ModelFit,
    download: DownloadProgress?,
    installed: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit
) {
    val spec = fit.spec
    val active = download?.isActive == true
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .clickable { if (installed) onSelect() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BrandMark(spec.family, 30.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(spec.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary, maxLines = 1)
            Text(
                "${formatGigabytes(spec.sizeBytes)} ГБ · ${formatContext(fit.maxContext)} · " +
                    if (fit.fits) "${formatTokensPerSec(fit.tokPerSec)} ток/с" else "медленно",
                style = MaterialTheme.typography.bodySmall,
                color = if (fit.fits) TextTertiary else Color(0xFFF5C879)
            )
            if (active) {
                Spacer(Modifier.height(5.dp))
                ThinProgress(progress = download?.fraction ?: 0f, color = familyColor(spec.family))
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            active -> Text(
                "×",
                style = MaterialTheme.typography.titleLarge,
                color = TextSecondary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 10.dp, vertical = 2.dp)
            )
            installed -> Text(
                "Открыть",
                style = MaterialTheme.typography.labelLarge,
                color = Accent,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Accent.copy(alpha = 0.10f))
                    .clickable(onClick = onSelect)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
            else -> Text(
                "Скачать",
                style = MaterialTheme.typography.labelLarge,
                color = familyColor(spec.family),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(familyColor(spec.family).copy(alpha = 0.10f))
                    .clickable(onClick = onDownload)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

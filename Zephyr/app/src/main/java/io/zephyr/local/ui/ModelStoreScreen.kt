package io.zephyr.local.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.ModelFit
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.formatContext
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.ui.components.BrandMark
import io.zephyr.local.ui.components.StatPill
import io.zephyr.local.ui.components.ThinProgress
import io.zephyr.local.ui.components.familyColor
import io.zephyr.local.ui.components.familyGradient
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.Azure
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.Rose
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import io.zephyr.local.ui.theme.Violet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.min

private data class StoreTab(val key: String, val title: String, val accent: Color)

private val storeTabs = listOf(
    StoreTab("mine", "Для тебя", Accent),
    StoreTab("picked", "Выбрано ИИ", Color(0xFF7EE7A8)),
    StoreTab("all", "Все", Azure),
    StoreTab("fast", "Быстрые", Accent),
    StoreTab("smart", "Умные", Violet),
    StoreTab("code", "Кодинг", Rose),
    StoreTab("reason", "Reasoning", Azure),
    StoreTab("tools", "Инструменты", Color(0xFFF5B84E))
)

@Composable
fun ModelStoreScreen(
    hardware: HardwareProfile,
    advisorIds: Set<String>,
    downloads: Map<String, DownloadProgress>,
    installed: Set<String>,
    onDownload: (ModelSpec) -> Unit,
    onCancel: (ModelSpec) -> Unit,
    onSelect: (ModelSpec) -> Unit,
    onClose: () -> Unit
) {
    var tabKey by remember { mutableStateOf("mine") }
    val allFits = remember(hardware) { PerformanceModel.fitsAll(hardware, onlyMine = false) }
    val filtered = remember(tabKey, hardware, advisorIds) {
        val source = when (tabKey) {
            "mine" -> allFits.filter { it.fits }
            "picked" -> allFits.filter { it.spec.id in advisorIds }
            "fast" -> allFits.filter { it.spec.isFast }
            "smart" -> allFits.filter { it.spec.isSmart }
            "code" -> allFits.filter { it.spec.isCoder }
            "reason" -> allFits.filter { it.spec.reasoning }
            "tools" -> allFits.filter { it.spec.supportsTools }
            else -> allFits
        }
        source.sortedWith(
            compareByDescending<ModelFit> { it.fits }
                .thenByDescending { if (it.spec.id in advisorIds) 1 else 0 }
                .thenByDescending { it.score }
        )
    }

    var visible by remember(tabKey) { mutableIntStateOf(6) }
    var loadingMore by remember(tabKey) { mutableStateOf(false) }
    val gridState = rememberLazyGridState()

    LaunchedEffect(gridState, filtered, visible) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= visible - 2 && visible < filtered.size && !loadingMore) {
                    loadingMore = true
                    delay(320)
                    visible = min(filtered.size, visible + 6)
                    loadingMore = false
                }
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A0F12), Ink, Color(0xFF05070A))
                )
            )
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Магазин",
                    style = MaterialTheme.typography.displayMedium,
                    color = TextPrimary
                )
                Text(
                    "${allFits.size} моделей · сначала лучшие для ${hardware.socLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.06f))
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Закрыть", tint = TextSecondary, modifier = Modifier.size(19.dp))
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            storeTabs.forEach { tab ->
                val selected = tab.key == tabKey
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (selected) tab.accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.04f))
                        .border(
                            1.dp,
                            if (selected) tab.accent.copy(alpha = 0.5f) else Color.Transparent,
                            CircleShape
                        )
                        .clickable { tabKey = tab.key }
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                ) {
                    Text(
                        tab.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) tab.accent else TextSecondary
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                if (filtered.isEmpty()) {
                    Text(
                        "Для этого фильтра пока нет моделей под твой телефон",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextTertiary,
                        modifier = Modifier.padding(vertical = 24.dp)
                    )
                }
            }

            items(filtered.take(visible), key = { it.spec.id }) { fit ->
                StoreCard(
                    fit = fit,
                    download = downloads[fit.spec.id],
                    installed = installed.contains(fit.spec.id),
                    onDownload = { onDownload(fit.spec) },
                    onCancel = { onCancel(fit.spec) },
                    onSelect = { onSelect(fit.spec) }
                )
            }

            if (visible < filtered.size) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            repeat(3) { i ->
                                Box(
                                    Modifier
                                        .padding(horizontal = 2.dp)
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(Accent.copy(alpha = 0.25f + i * 0.25f))
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("Подгружаю ещё…", style = MaterialTheme.typography.bodySmall, color = TextTertiary)
                        }
                    }
                }
            } else if (filtered.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "Показаны все ${filtered.size} моделей",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextTertiary,
                        modifier = Modifier.padding(vertical = 14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StoreCard(
    fit: ModelFit,
    download: DownloadProgress?,
    installed: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit
) {
    val spec = fit.spec
    val accent = familyColor(spec.family)
    val gradient = familyGradient(spec.family)
    val active = download?.isActive == true
    val shape = RoundedCornerShape(18.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF0E1216))
            .background(
                Brush.linearGradient(
                    listOf(gradient.first().copy(alpha = 0.20f), Color.Transparent, gradient.last().copy(alpha = 0.10f)),
                    start = androidx.compose.ui.geometry.Offset.Zero,
                    end = androidx.compose.ui.geometry.Offset(600f, 600f)
                )
            )
            .border(1.dp, accent.copy(alpha = 0.18f), shape)
            .clickable { if (installed) onSelect() else if (!active) onDownload() }
            .padding(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(spec.family, 26.dp)
            Spacer(Modifier.weight(1f))
            Text(
                categoryLabel(spec),
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(accent.copy(alpha = 0.12f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            spec.name,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            "${spec.vendor} · ${formatGigabytes(spec.sizeBytes)} ГБ",
            style = MaterialTheme.typography.labelSmall,
            color = TextTertiary,
            maxLines = 1
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                formatTokensPerSec(fit.tokPerSec),
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 19.sp),
                color = accent
            )
            Text(
                " tok/s",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier.padding(bottom = 3.dp, start = 1.dp)
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${formatContext(fit.maxContext)} ctx",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (spec.supportsTools) Dot("tools", Accent)
            if (spec.reasoning) Dot("reason", Azure)
            if (!fit.fits) Dot("медленно", Color(0xFFF5C879))
        }
        Spacer(Modifier.height(9.dp))

        when {
            active -> Column {
                ThinProgress(progress = download?.fraction ?: 0f, color = accent)
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (download?.status == DownloadStatus.VERIFYING) "Проверка…"
                        else "${formatGigabytes(download?.downloaded ?: 0L)} / ${formatGigabytes(download?.total ?: 0L)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "×",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextTertiary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 8.dp)
                    )
                }
            }
            download?.status == DownloadStatus.FAILED -> Column {
                Text(
                    "Ошибка · повторить",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFFF9A9A),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFF7A7A).copy(alpha = 0.12f))
                        .clickable(onClick = onDownload)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            installed -> Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .clickable(onClick = onSelect)
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("В чат", style = MaterialTheme.typography.labelLarge, color = accent)
            }
            else -> Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color.White.copy(alpha = 0.055f))
                    .clickable(onClick = onDownload)
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Скачать", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            }
        }
    }
}

@Composable
private fun Dot(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color.copy(alpha = 0.9f),
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.10f))
            .padding(horizontal = 4.dp, vertical = 1.5.dp)
    )
}

private fun categoryLabel(spec: ModelSpec): String = when {
    spec.isCoder -> "код"
    spec.reasoning -> "reason"
    spec.isFast -> "быстро"
    spec.isSmart -> "умно"
    else -> "чат"
}

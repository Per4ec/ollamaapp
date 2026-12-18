package io.zephyr.local.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelFit
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.Quants
import io.zephyr.local.data.SpeedRepository
import io.zephyr.local.data.formatContext
import io.zephyr.local.data.formatEta
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatSpeed
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.ui.components.lumenBackground
import io.zephyr.local.ui.components.BrandMark
import io.zephyr.local.ui.components.CircleProgress
import io.zephyr.local.ui.components.appleClickable
import io.zephyr.local.ui.components.familyColor
import io.zephyr.local.ui.components.animatorScale
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.ErrorText
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.UserBubble
import io.zephyr.local.ui.theme.WarningColor
import io.zephyr.local.ui.theme.wash
import io.zephyr.local.ui.theme.Azure
import io.zephyr.local.ui.theme.GreenSoft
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

/**
 * A named slice of the catalogue. The predicates are plain data so the same
 * categories can be listed in Settings and used as store tabs.
 */
class StoreCategory(
    val key: String,
    val title: String,
    val accent: Color,
    private val predicate: (ModelSpec) -> Boolean
) {
    fun models(source: List<ModelSpec> = ModelCatalog.all): List<ModelSpec> = source.filter(predicate)
}

object ModelStoreCategory {
    /**
     * Exactly the four store categories, in product order. "Все" is prepended by
     * the screen. The old size/math/tools slices were noise on a phone store.
     */
    val all: List<StoreCategory> = listOf(
        StoreCategory("speed", "Скорость", Accent) { it.isFast || it.paramsB <= 1.5 },
        StoreCategory("brain", "Мозг", Azure) { it.isSmart || it.reasoning || it.paramsB >= 7.0 },
        StoreCategory("code", "Кодинг", Rose) { it.isCoder },
        StoreCategory("uncensored", "Без цензуры", WarningColor) { it.uncensored }
    )
}

private data class StoreTab(val key: String, val title: String, val accent: Color)

@Composable
fun ModelStoreScreen(
    hardware: HardwareProfile,
    models: List<ModelSpec> = ModelCatalog.all,
    loading: Boolean = false,
    advisorIds: Set<String>,
    downloads: Map<String, DownloadProgress>,
    installed: Set<String>,
    installedQuants: Map<String, String>,
    quantOverrides: Map<String, String>,
    actualSpeeds: Map<String, Float>,
    bandwidth: Double,
    uncensored: Boolean,
    onToggleUncensored: (Boolean) -> Unit,
    onSetQuant: (ModelSpec, String?) -> Unit,
    onDownload: (ModelSpec) -> Unit,
    onCancel: (ModelSpec) -> Unit,
    onSelect: (ModelSpec) -> Unit,
    onLoadMore: () -> Unit = {},
    onClose: () -> Unit
) {
    var tabKey by remember { mutableStateOf("all") }
    var searchOpen by remember { mutableStateOf(false) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }
    val allFits = remember(hardware, quantOverrides, installedQuants, bandwidth, models) {
        models.map { spec ->
            PerformanceModel.fit(
                spec,
                hardware,
                quantOverrides[spec.id] ?: installedQuants[spec.id],
                bandwidth
            )
        }
    }

    val tabs = remember {
        listOf(StoreTab("all", "Все", Accent)) + ModelStoreCategory.all.map { StoreTab(it.key, it.title, it.accent) }
    }

    val filtered = remember(tabKey, allFits, models, showAll, installed) {
        val source0 = if (tabKey == "all") {
            allFits
        } else {
            val category = ModelStoreCategory.all.firstOrNull { it.key == tabKey }
            val ids = category?.models(models)?.map { it.id }?.toSet() ?: emptySet()
            allFits.filter { it.spec.id in ids }
        }
        // Hide models that cannot fit this phone unless the user explicitly asks
        // for the full list. Installed ones stay visible so they can be removed.
        val source = if (showAll) source0 else source0.filter { it.fits || it.spec.id in installed }
        source.sortedWith(
            compareByDescending<ModelFit> { it.fits }
                .thenByDescending { if (it.spec.id in advisorIds) 1 else 0 }
                .thenByDescending { it.score }
        )
    }

    var visible by remember(tabKey) { mutableIntStateOf(8) }
    var loadingMore by remember(tabKey) { mutableStateOf(false) }
    val gridState = rememberLazyGridState()

    LaunchedEffect(gridState, filtered, visible) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= visible - 2 && visible < filtered.size && !loadingMore) {
                    loadingMore = true
                    delay(320)
                    visible = min(filtered.size, visible + 8)
                    loadingMore = false
                }
            }
    }

    Box(Modifier.fillMaxSize().background(Ink)) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Магазин", style = MaterialTheme.typography.displayMedium, color = TextPrimary)
                Text(
                    "${models.size} моделей · 4 категории · лучшие для ${hardware.socLabel}",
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
                    .background(wash(0.06f))
                    .appleClickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Закрыть",
                    tint = TextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }


        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(wash(0.05f))
                .border(1.dp, wash(0.07f), RoundedCornerShape(14.dp))
                .appleClickable { searchOpen = true }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.Search,
                contentDescription = null,
                tint = TextTertiary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "ИИ-подбор: опишите задачу",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (uncensored) "Показываю варианты без цензуры" else "Стандартные модели",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "Без цензуры",
                style = MaterialTheme.typography.labelSmall,
                color = if (uncensored) WarningColor else TextSecondary
            )
            Spacer(Modifier.width(6.dp))
            Switch(
                checked = uncensored,
                onCheckedChange = onToggleUncensored,
                modifier = Modifier
                    .scale(0.68f)
                    .height(22.dp),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = WarningColor,
                    checkedTrackColor = WarningColor.copy(alpha = 0.24f),
                    uncheckedThumbColor = TextTertiary,
                    uncheckedTrackColor = wash(0.08f),
                    uncheckedBorderColor = Color.Transparent
                )
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (showAll) "Показываю все модели, включая тяжёлые" else "Только те, что помещаются в память",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "Показать все",
                style = MaterialTheme.typography.labelSmall,
                color = if (showAll) Accent else TextSecondary
            )
            Spacer(Modifier.width(6.dp))
            Switch(
                checked = showAll,
                onCheckedChange = {
                    showAll = it
                    visible = 8
                },
                modifier = Modifier
                    .scale(0.68f)
                    .height(22.dp),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Accent,
                    checkedTrackColor = Accent.copy(alpha = 0.24f),
                    uncheckedThumbColor = TextTertiary,
                    uncheckedTrackColor = wash(0.08f),
                    uncheckedBorderColor = Color.Transparent
                )
            )
        }
        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tabs.forEach { tab ->
                val selected = tab.key == tabKey
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (selected) tab.accent.copy(alpha = 0.18f) else wash(0.04f))
                        .border(
                            1.dp,
                            if (selected) tab.accent.copy(alpha = 0.5f) else Color.Transparent,
                            CircleShape
                        )
                        .appleClickable { tabKey = tab.key }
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

            itemsIndexed(filtered.take(visible), key = { _, fit -> fit.spec.id }) { index, fit ->
                StaggerIn(index) {
                StoreCard(
                    fit = fit,
                    autoQuant = PerformanceModel.autoQuant(fit.spec, hardware),
                    installedQuant = installedQuants[fit.spec.id],
                    quantOverride = quantOverrides[fit.spec.id],
                    download = downloads[fit.spec.id],
                    installed = installed.contains(fit.spec.id),
                    actualSpeed = actualSpeeds["${fit.spec.id}|${fit.spec.quant}"],
                    onOpenVariant = { variant -> detailId = variant.id },
                    onSetQuant = { quant -> onSetQuant(fit.spec, quant) },
                    onDownload = { onDownload(fit.spec) },
                    onCancel = { onCancel(fit.spec) },
                    onSelect = { onSelect(fit.spec) }
                )
                }
            }

            if (visible < filtered.size) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .appleClickable {
                                loadingMore = true
                                visible = min(filtered.size, visible + 12)
                                loadingMore = false
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Показать ещё",
                            style = MaterialTheme.typography.labelLarge,
                            color = TextSecondary
                        )
                    }
                }
            } else if (filtered.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(vertical = 14.dp)) {
                        Text(
                            "Показаны все ${filtered.size} моделей категории",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary
                        )
                        if (loading) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "обновляю каталог с huggingface.co…",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextTertiary
                            )
                        } else if (loadingMore.not()) {
                            Text(
                                "Показать ещё с Hugging Face",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .appleClickable(onClick = onLoadMore)
                            )
                        }
                    }
                }
            }
        }
    }

        AnimatedVisibility(
            visible = searchOpen,
            enter = fadeIn() + slideInVertically(spring(dampingRatio = 0.9f, stiffness = 340f)) { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }
        ) {
            StoreAiPanel(
                fits = allFits,
                onOpenModel = { id ->
                    searchOpen = false
                    detailId = id
                },
                onClose = { searchOpen = false }
            )
        }

        val detailFit = detailId?.let { id -> allFits.firstOrNull { it.spec.id == id } }
        AnimatedVisibility(
            visible = detailFit != null,
            enter = fadeIn() + slideInVertically(spring(dampingRatio = 0.9f, stiffness = 340f)) { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 }
        ) {
            if (detailFit != null) {
                StoreDetailOverlay(
                    fit = detailFit,
                    autoQuant = PerformanceModel.autoQuant(detailFit.spec, hardware),
                    installedQuant = installedQuants[detailFit.spec.id],
                    quantOverride = quantOverrides[detailFit.spec.id],
                    download = downloads[detailFit.spec.id],
                    installed = installed.contains(detailFit.spec.id),
                    actualSpeed = actualSpeeds["${detailFit.spec.id}|${detailFit.spec.quant}"],
                    onOpenVariant = { variant -> detailId = variant.id },
                    onSetQuant = { quant -> onSetQuant(detailFit.spec, quant) },
                    onDownload = { onDownload(detailFit.spec) },
                    onCancel = { onCancel(detailFit.spec) },
                    onSelect = {
                        onSelect(detailFit.spec)
                        detailId = null
                    },
                    onDismiss = { detailId = null }
                )
            }
        }
    }
}

@Composable
private fun StoreDetailOverlay(
    fit: ModelFit,
    autoQuant: String,
    installedQuant: String?,
    quantOverride: String?,
    download: DownloadProgress?,
    installed: Boolean,
    actualSpeed: Float?,
    onOpenVariant: (ModelSpec) -> Unit,
    onSetQuant: (String?) -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .padding(18.dp)
                .fillMaxWidth()
                .widthIn(max = 380.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Panel)
                .border(1.dp, wash(0.08f), RoundedCornerShape(24.dp))
                .appleClickable {}
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Карточка модели",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(wash(0.06f))
                        .appleClickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "Закрыть",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            StoreCard(
                fit = fit,
                autoQuant = autoQuant,
                installedQuant = installedQuant,
                quantOverride = quantOverride,
                download = download,
                installed = installed,
                actualSpeed = actualSpeed,
                onOpenVariant = onOpenVariant,
                onSetQuant = onSetQuant,
                onDownload = onDownload,
                onCancel = onCancel,
                onSelect = onSelect
            )
            val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
            val shownQuant = quantOverride ?: autoQuant
            Text(
                "Открыть ${fit.spec.fileAt(shownQuant)} на Hugging Face",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 10.dp, start = 2.dp, end = 2.dp)
                    .appleClickable { runCatching { uriHandler.openUri(fit.spec.linkAt(shownQuant)) } }
            )
        }
    }
}

private data class StoreChatMessage(
    val fromUser: Boolean,
    val text: String,
    val results: List<ModelSpec> = emptyList()
)

/**
 * Compact store-only assistant. It never chats about anything else: the query is
 * matched against the catalogue and the answer lists up to four models. Tapping
 * one opens its full card.
 */
@Composable
private fun StoreAiPanel(
    fits: List<ModelFit>,
    onOpenModel: (String) -> Unit,
    onClose: () -> Unit
) {
    var input by remember { mutableStateOf("") }
    val msgScroll = rememberScrollState()
    var messages by remember {
        mutableStateOf(
            listOf(
                StoreChatMessage(
                    fromUser = false,
                    text = "Опиши задачу — подберу модель из магазина. Например: «быстрая для кода», " +
                        "«умная для текста», «до 1 ГБ», «без цензуры»."
                )
            )
        )
    }

    LaunchedEffect(messages.size) {
        msgScroll.animateScrollTo(msgScroll.maxValue)
    }

    fun send() {
        val query = input.trim()
        if (query.isEmpty()) return
        val results = searchStore(fits, query)
        val answer = when {
            results.isEmpty() -> "Ничего не нашёл по запросу «$query». Попробуй короче: код, быстро, умно, без цензуры."
            else -> "Нашёл ${results.size} ${pluralModels(results.size)}. Открой карточку, чтобы скачать или выбрать."
        }
        messages = messages + StoreChatMessage(true, query) +
            StoreChatMessage(false, answer, results)
        input = ""
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .heightIn(max = 380.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Panel)
                .border(1.dp, wash(0.08f), RoundedCornerShape(22.dp))
                .appleClickable {}
                .imePadding()
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Поиск по магазину", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Text(
                        "ИИ только подбирает модели, без общих разговоров",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                }
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(wash(0.06f))
                        .appleClickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "Закрыть",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .heightIn(max = 190.dp)
                    .verticalScroll(msgScroll),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                messages.forEach { message ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (message.fromUser) UserBubble else wash(0.05f)
                                )
                                .padding(horizontal = 11.dp, vertical = 8.dp)
                        ) {
                            Text(
                                message.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (message.fromUser) TextPrimary else TextSecondary
                            )
                            if (message.results.isNotEmpty()) {
                                Spacer(Modifier.height(7.dp))
                                message.results.forEach { spec ->
                                    val fit = fits.firstOrNull { it.spec.id == spec.id }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(wash(0.055f))
                                            .appleClickable { onOpenModel(spec.id) }
                                            .padding(horizontal = 9.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                spec.name,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "${formatGigabytes(spec.sizeBytes)} ГБ · ${spec.quantLabel}" +
                                                    (fit?.let { " · ${SpeedRepository.fromFit(it).label()}" } ?: ""),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextTertiary,
                                                maxLines = 1
                                            )
                                        }
                                        Text("›", style = MaterialTheme.typography.titleMedium, color = TextSecondary)
                                    }
                                    Spacer(Modifier.height(5.dp))
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text("Что нужно от модели?", style = MaterialTheme.typography.bodySmall, color = TextTertiary)
                },
                trailingIcon = {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Accent.copy(alpha = 0.12f))
                            .appleClickable { send() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Send,
                            contentDescription = "Найти",
                            tint = Accent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent.copy(alpha = 0.35f),
                    unfocusedBorderColor = wash(0.10f),
                    focusedContainerColor = wash(0.03f),
                    unfocusedContainerColor = wash(0.03f),
                    cursorColor = Accent
                )
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Поиск идёт по названию, размеру, тегам и назначению модели.",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary
            )
        }
    }
}

private fun pluralModels(count: Int): String = when {
    count % 10 == 1 && count % 100 != 11 -> "модель"
    count % 10 in 2..4 && count % 100 !in 12..14 -> "модели"
    else -> "моделей"
}

private fun searchStore(fits: List<ModelFit>, rawQuery: String): List<ModelSpec> {
    val q = rawQuery.lowercase()
    val tokens = q.split(Regex("[^\\p{L}\\p{N}.]+")).filter { it.length >= 2 }
    val wantsCode = listOf("код", "coding", "программ", "разработ", "python", "kotlin", "верст", "sql", "api").any { q.contains(it) }
    val wantsFast = listOf("быстр", "скор", "мгновен", "лёгк", "легк", "слаб", "бюджет", "телефон").any { q.contains(it) }
    val wantsSmart = listOf("умн", "качеств", "сложн", "мозг", "больш", "мощн").any { q.contains(it) }
    val wantsReason = listOf("рассужд", "reason", "дума", "логик").any { q.contains(it) }
    val wantsTools = listOf("инструмент", "tool", "файл", "shell", "команд", "агент").any { q.contains(it) }
    val wantsMath = listOf("матем", "math", "счёт", "счет", "цифр").any { q.contains(it) }
    val wantsMulti = listOf("язык", "перевод", "мульти", "multilingual", "русск").any { q.contains(it) }
    val wantsUncensored = listOf("без цензур", "uncensored", "цензур").any { q.contains(it) }
    val wantsLong = listOf("контекст", "документ", "книг", "длинн").any { q.contains(it) }
    val explicitGb = Regex("(\\d+([.,]\\d+)?)\\s*(гб|gb)").find(q)
        ?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()

    fun score(fit: ModelFit): Int {
        val spec = fit.spec
        var value = 0
        if (wantsCode && spec.isCoder) value += 6
        if (wantsFast && spec.isFast) value += 5
        if (wantsFast && spec.paramsB <= 2.1) value += 3
        if (wantsSmart && spec.isSmart) value += 5
        if (wantsSmart && spec.paramsB >= 7.0) value += 3
        if (wantsReason && spec.reasoning) value += 6
        if (wantsTools && spec.supportsTools) value += 6
        if (wantsMath && spec.traits.contains("math")) value += 6
        if (wantsMulti && spec.traits.contains("multilingual")) value += 6
        if (wantsUncensored && spec.uncensored) value += 6
        if (wantsLong && spec.contextTrain >= 131072) value += 6
        if (explicitGb != null && spec.sizeBytes <= (explicitGb * 1_000_000_000f)) value += 4
        if (!fit.fits) value -= 2
        val haystack = buildString {
            append(spec.name).append(' ').append(spec.vendor).append(' ')
            append(spec.family).append(' ').append(spec.traits.joinToString(" ")).append(' ')
            append(if (spec.supportsTools) "инструменты tools " else "")
            append(if (spec.reasoning) "рассуждения reasoning " else "")
            append(if (spec.isCoder) "код coding " else "")
            append(if (spec.uncensored) "без цензуры uncensored " else "")
            append(if (spec.isFast) "быстрая " else "")
            append(if (spec.isSmart) "умная " else "")
        }.lowercase()
        tokens.forEach { token ->
            if (haystack.contains(token)) value += 2
            if (spec.name.lowercase().contains(token)) value += 3
        }
        return value
    }

    return fits
        .map { it to score(it) }
        .filter { it.second > 0 }
        .sortedWith(
            compareByDescending<Pair<ModelFit, Int>> { it.first.fits }
                .thenByDescending { it.second }
                .thenByDescending { it.first.tokPerSec }
        )
        .map { it.first.spec }
        .distinctBy { it.id }
        .take(4)
}

@Composable
private fun StoreBadge(
    spec: ModelSpec,
    accent: Color,
    download: DownloadProgress?,
    installed: Boolean
) {
    val active = download?.isActive == true
    val mode = when {
        active -> "download"
        installed -> "done"
        else -> "label"
    }
    AnimatedContent(
        targetState = mode,
        transitionSpec = {
            (scaleIn(spring(dampingRatio = 0.42f, stiffness = 560f)) + fadeIn(tween(120)))
                .togetherWith(scaleOut(tween(90)) + fadeOut(tween(90)))
        },
        label = "storeBadge"
    ) { state ->
        when (state) {
            "download" -> {
                val fraction = (download?.fraction ?: 0f).coerceIn(0f, 1f)
                Canvas(Modifier.size(26.dp)) {
                    val stroke = 1.6.dp.toPx()
                    drawCircle(
                        color = wash(0.10f),
                        radius = (size.minDimension - stroke) / 2f,
                        style = Stroke(stroke)
                    )
                    drawArc(
                        color = accent,
                        startAngle = -90f,
                        sweepAngle = 360f * fraction,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(stroke / 2f, stroke / 2f),
                        size = androidx.compose.ui.geometry.Size(
                            size.width - stroke,
                            size.height - stroke
                        ),
                        style = Stroke(stroke, cap = StrokeCap.Round)
                    )
                }
            }
            "done" -> Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Скачано",
                    tint = accent,
                    modifier = Modifier.size(15.dp)
                )
            }
            else -> Text(
                categoryLabel(spec),
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(accent.copy(alpha = 0.12f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }
    }
}

/**
 * Cards rise in with a small spring, staggered by their position in the grid.
 * The animation is skipped entirely when the system animator scale is zero.
 */
@Composable
private fun StaggerIn(index: Int, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val animate = remember { animatorScale(context) > 0f }
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        delay((index % 10) * 26L)
        progress.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 460f))
    }
    val p = progress.value
    Box(
        Modifier.graphicsLayer {
            alpha = min(1f, p * 1.7f)
            val scale = 0.95f + 0.05f * p
            scaleX = scale
            scaleY = scale
            translationY = (1f - p) * 26.dp.toPx()
        }
    ) {
        content()
    }
}

@Composable
private fun StoreCard(
    fit: ModelFit,
    autoQuant: String,
    installedQuant: String?,
    quantOverride: String?,
    download: DownloadProgress?,
    installed: Boolean,
    actualSpeed: Float?,
    onOpenVariant: (ModelSpec) -> Unit,
    onSetQuant: (String?) -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit
) {
    val spec = fit.spec
    val accent = Accent
    val active = download?.isActive == true
    val effectiveInstalled = installed && (installedQuant == null || installedQuant.equals(spec.quant, true))
    var quantMenu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    val haptic = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Panel)
            .border(1.dp, wash(0.05f), shape)
            .appleClickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (effectiveInstalled) onSelect() else if (!active) onDownload()
            }
            .padding(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(spec.family, 26.dp)
            Spacer(Modifier.weight(1f))
            StoreBadge(spec, accent, download, effectiveInstalled)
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
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                spec.quantLabel,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(accent.copy(alpha = 0.10f))
                    .padding(horizontal = 4.dp, vertical = 1.5.dp)
            )
            if (spec.uncensored) {
                Text(
                    "Без цензуры",
                    style = MaterialTheme.typography.labelSmall,
                    color = WarningColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(WarningColor.copy(alpha = 0.10f))
                        .padding(horizontal = 4.dp, vertical = 1.5.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val estimate = SpeedRepository.fromFit(fit, actualSpeed)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (estimate.measured != null) {
                    formatTokensPerSec(estimate.measured)
                } else {
                    "${formatTokensPerSec(estimate.low)}–${formatTokensPerSec(estimate.high)}"
                },
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 19.sp),
                color = accent
            )
            Text(
                " ток/с",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier.padding(bottom = 3.dp, start = 1.dp)
            )
            Spacer(Modifier.weight(1f))
            Text(
                "контекст ${formatContext(fit.maxContext)}",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
        Text(
            if (estimate.isMeasured) {
                "замер на этом телефоне · медиана 5 запусков"
            } else if (fit.fits) {
                "оценка по полосе памяти"
            } else {
                "не поместится в память"
            },
            style = MaterialTheme.typography.labelSmall,
            color = TextTertiary,
            maxLines = 1
        )
        Spacer(Modifier.height(5.dp))
        Box {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(wash(0.05f))
                    .appleClickable { quantMenu = true }
                    .padding(horizontal = 5.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "квант: ${spec.quant}" + if (spec.quant == autoQuant) " · оптимум" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = "Квант",
                    tint = TextTertiary,
                    modifier = Modifier.size(12.dp)
                )
            }
            DropdownMenu(expanded = quantMenu, onDismissRequest = { quantMenu = false }) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                "Авто · $autoQuant · ${formatGigabytes(spec.sizeAt(autoQuant))} ГБ",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary
                            )
                            Text(
                                spec.fileAt(autoQuant),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    onClick = {
                        quantMenu = false
                        onSetQuant(null)
                    }
                )
                spec.quantOptions.forEach { q ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    "${q.label} · ${formatGigabytes(q.sizeBytes)} ГБ" +
                                        if (q.label == autoQuant) " · оптимум" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary
                                )
                                Text(
                                    q.file,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        onClick = {
                            quantMenu = false
                            onSetQuant(q.label)
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        val counterpart = if (spec.uncensored) ModelCatalog.censoredAlternative(spec)
        else ModelCatalog.uncensoredAlternative(spec)
        val nearest = if (!spec.uncensored && counterpart == null)
            ModelCatalog.nearestUncensoredAlternative(spec) else null
        if (counterpart != null && counterpart.id != spec.id) {
            var censorMenu by remember { mutableStateOf(false) }
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(wash(0.05f))
                        .appleClickable { censorMenu = true }
                        .padding(horizontal = 5.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (spec.uncensored) "Без цензуры" else "С цензурой",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (spec.uncensored) WarningColor else TextSecondary
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = "Цензура",
                        tint = TextTertiary,
                        modifier = Modifier.size(12.dp)
                    )
                }
                DropdownMenu(expanded = censorMenu, onDismissRequest = { censorMenu = false }) {
                    listOf(spec, counterpart).distinctBy { it.id }.forEach { variant ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        if (variant.uncensored) "Без цензуры · реальная версия" else "С цензурой · стандартная",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimary
                                    )
                                    Text(
                                        variant.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            onClick = {
                                censorMenu = false
                                if (variant.id != spec.id) onOpenVariant(variant)
                            }
                        )
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (spec.uncensored) "Без цензуры · реальная версия" else "Без цензуры нет",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (spec.uncensored) WarningColor else TextTertiary
                )
                if (nearest != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "ближайшая: ${nearest.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = WarningColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .appleClickable { onOpenVariant(nearest) }
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (spec.supportsTools) Dot("инструменты", Accent)
            if (spec.reasoning) Dot("рассуждения", Azure)
            if (spec.isCoder) Dot("код", Rose)
            if (!fit.fits) Dot("медленно", WarningColor)
        }
        Spacer(Modifier.height(9.dp))

        when {
            active -> Column {
                val p = download
                val stalled = p?.stalled == true
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircleProgress(
                        progress = p?.fraction ?: 0f,
                        size = 17.dp,
                        stroke = 2.1.dp,
                        color = if (stalled) WarningColor else accent
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        if (p?.status == DownloadStatus.VERIFYING) "Проверка…"
                        else "${formatGigabytes(p?.downloaded ?: 0L)} / ${formatGigabytes(p?.total ?: 0L)} ГБ",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "×",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextTertiary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .appleClickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCancel()
                            }
                            .padding(horizontal = 8.dp)
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    when {
                        p?.status == DownloadStatus.VERIFYING -> "сверяю контрольную сумму"
                        stalled -> "соединение потеряно, переподключаюсь"
                        else -> "${formatSpeed(p?.speedBps ?: 0L)} · ${formatEta(p?.etaSeconds ?: 0L)}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (stalled) WarningColor else TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            download?.status == DownloadStatus.FAILED -> Column {
                Text(
                    "Ошибка · повторить",
                    style = MaterialTheme.typography.labelMedium,
                    color = ErrorText,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(ErrorText.copy(alpha = 0.12f))
                        .appleClickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDownload()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            effectiveInstalled -> Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .appleClickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect()
                    }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("В чат", style = MaterialTheme.typography.labelLarge, color = accent)
            }
            else -> Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(wash(0.055f))
                    .appleClickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDownload()
                    }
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
    spec.traits.contains("math") -> "матем"
    spec.isCoder -> "код"
    spec.reasoning -> "reason"
    spec.isFast -> "быстро"
    spec.isSmart -> "умно"
    else -> "чат"
}



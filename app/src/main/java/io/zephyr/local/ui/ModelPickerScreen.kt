package io.zephyr.local.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.ui.components.BrandMark
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.PerformanceModel
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatSpeed
import io.zephyr.local.data.formatTokensPerSec
import io.zephyr.local.engine.AdvisorResult
import io.zephyr.local.ui.components.AnimatedPercent
import io.zephyr.local.ui.components.CircleProgress
import io.zephyr.local.ui.components.appleClickable
import io.zephyr.local.ui.components.FlowCaption
import io.zephyr.local.ui.components.LiquidProgress
import io.zephyr.local.ui.components.LiquidSphere
import io.zephyr.local.ui.components.lumenBackground
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.wash
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import kotlinx.coroutines.delay


/**
 * First-run model choice.
 *
 * While the device analysis runs this screen shows only a grey canvas, a single
 * progress circle with a smoothly counted percentage and a live feed of what
 * the search is doing. Models appear only after the search completes; then the
 * same route fades into three full-width dark cards.
 */
@Composable
fun ModelPickerScreen(
    hardware: HardwareProfile,
    bandwidth: Double,
    advisor: AdvisorResult?,
    analyzing: Boolean,
    progress: Float,
    stage: String,
    analysisLog: List<String>,
    downloads: Map<String, DownloadProgress>,
    installed: Set<String>,
    installedQuants: Map<String, String>,
    quantOverrides: Map<String, String>,
    uncensored: Boolean,
    onlyMine: Boolean,
    onToggleOnlyMine: (Boolean) -> Unit,
    onToggleUncensored: (Boolean) -> Unit,
    onSetQuant: (ModelSpec, String?) -> Unit,
    onDownload: (ModelSpec) -> Unit,
    onCancel: (ModelSpec) -> Unit,
    onSelect: (ModelSpec) -> Unit,
    onDownloadSection: (List<ModelSpec>) -> Unit,
    onOpenStore: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier
) {
    val result = remember(advisor, hardware) { advisor ?: fallbackAdvisor(hardware) }
    val fits = remember(hardware, quantOverrides, installedQuants, result, uncensored, bandwidth) {
        ModelCatalog.all.associate { spec ->
            spec.id to PerformanceModel.fit(
                spec,
                hardware,
                quantOverrides[spec.id] ?: installedQuants[spec.id],
                bandwidth
            )
        }
    }

    val picks = remember(result, uncensored, fits) {
        val chosen = mutableListOf<ModelSpec>()
        val starterId = ModelCatalog.starter.id
        listOf("speed", "brain", "coding").forEach { key ->
            result.section(key)
                .map { ModelCatalog.applyCensorship(it, uncensored) }
                .firstOrNull { candidate ->
                    candidate.id != starterId && chosen.none { it.id == candidate.id }
                }
                ?.let { chosen += it }
        }
        if (chosen.size < 3) {
            // The already-downloaded starter model is never offered as one of the
            // three first-choice cards; only genuinely new models fill the gaps.
            ModelCatalog.all
                .map { ModelCatalog.applyCensorship(it, uncensored) }
                .filter { spec ->
                    spec.id != starterId && chosen.none { it.id == spec.id } && fits[spec.id]?.fits == true
                }
                .sortedByDescending { fits[it.id]?.score ?: 0f }
                .forEach { if (chosen.size < 3) chosen += it }
        }
        chosen.take(3)
    }

    // Category captions are intentionally not shown: the first-model screen and
    // the three pick cards carry only the vendor mark and the model name. The
    // Speed / Brain / Coding split stays in the advisor logic and the store.
    AnimatedContent(
        targetState = analyzing,
        transitionSpec = {
            (fadeIn(tween(420)) + slideInVertically(tween(420)) { it / 10 })
                .togetherWith(fadeOut(tween(240)))
        },
        label = "modelSearchToPicks",
        modifier = modifier.fillMaxSize()
    ) { searching ->
        if (searching) {
            AnalysisScene(
                progress = progress,
                stage = stage,
                log = analysisLog
            )
        } else {
            PicksScene(
                hardware = hardware,
                picks = picks,
                fits = fits,
                downloads = downloads,
                installed = installed,
                installedQuants = installedQuants,
                onDownload = onDownload,
                onSelect = onSelect,
                onSkip = onSkip
            )
        }
    }
}

@Composable
private fun AnalysisScene(
    progress: Float,
    stage: String,
    log: List<String>,
    modifier: Modifier = Modifier
) {
    val p = progress.coerceIn(0f, 1f)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LiquidProgress(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 18.dp),
            progress = p,
            stage = "Подбираю модели",
            detail = stage.ifBlank { "изучаю huggingface.co…" },
            active = true,
            fraction = 0.74f,
            indeterminateWhenZero = true
        )

        // Live action feed, anchored to the bottom edge.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(start = 20.dp, end = 20.dp, bottom = 26.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 104.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(wash(0.035f))
                    .border(1.dp, wash(0.07f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                if (log.isEmpty()) {
                    Text(
                        "изучаю huggingface.co…",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = TextTertiary
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        log.takeLast(5).forEach { line ->
                            key(line) { AnimatedLogLine(line) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedLogLine(text: String) {
    var shown by remember(text) { mutableStateOf(false) }
    LaunchedEffect(text) { shown = true }
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 3 }
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                "›",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = TextTertiary
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 16.sp
                ),
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PicksScene(
    hardware: HardwareProfile,
    picks: List<ModelSpec>,
    fits: Map<String, io.zephyr.local.data.ModelFit>,
    downloads: Map<String, DownloadProgress>,
    installed: Set<String>,
    installedQuants: Map<String, String>,
    onDownload: (ModelSpec) -> Unit,
    onSelect: (ModelSpec) -> Unit,
    onSkip: () -> Unit
) {
    var appeared by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { appeared = true }

    val selectedSpec = picks.firstOrNull { it.id == selectedId }
    val selectedFit = selectedSpec?.let { fits[it.id] }
    val selectedDownload = selectedSpec?.let { downloads[it.id] }
    val selectedInstalled = selectedSpec != null && installed.contains(selectedSpec.id) &&
        (installedQuants[selectedSpec.id] == null ||
            installedQuants[selectedSpec.id].equals(selectedFit?.spec?.quant ?: selectedSpec.quant, true))
    val selectedActive = selectedDownload?.isActive == true
    val canProceed = selectedSpec != null && !selectedActive
    // Once a card is chosen the whole list glides up a little, making room for
    // the download button that fades in below it.
    val lift by animateFloatAsState(
        targetValue = if (selectedSpec != null) -18f else 0f,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 260f),
        label = "picksLift"
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Выберите свою первую модель",
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                color = TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
            )
            Text(
                "Нажмите на карточку — она выделится белой рамкой. Затем скачайте или откройте чат.",
                style = MaterialTheme.typography.bodySmall,
                color = TextTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp)
            )
            if (picks.isEmpty()) {
                Text(
                    "Нет моделей под этот телефон",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextTertiary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    textAlign = TextAlign.Center
                )
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = lift.dp)
                ) {
                    picks.forEachIndexed { index, spec ->
                        val fit = fits[spec.id] ?: PerformanceModel.fit(spec, hardware)
                        val installedNow = installed.contains(spec.id) &&
                            (installedQuants[spec.id] == null ||
                                installedQuants[spec.id].equals(fit.spec.quant, ignoreCase = true))
                        var cardShown by remember(spec.id) { mutableStateOf(false) }
                        LaunchedEffect(spec.id) {
                            delay(index * 85L)
                            cardShown = true
                        }
                        AnimatedVisibility(
                            visible = appeared && cardShown,
                            enter = fadeIn(tween(360)) +
                                slideInVertically(spring(dampingRatio = 0.88f, stiffness = 260f)) { it / 3 }
                        ) {
                            PickCard(
                                spec = fit.spec,
                                category = listOf("Скорость", "Мозг", "Кодинг").getOrElse(index) { "" },
                                download = downloads[spec.id],
                                installed = installedNow,
                                selected = selectedId == spec.id,
                                onClick = { selectedId = spec.id }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            // The action button appears only after a card is selected (white outline).
            AnimatedVisibility(
                visible = appeared && selectedSpec != null,
                enter = fadeIn(tween(280)) +
                    slideInVertically(spring(dampingRatio = 0.9f, stiffness = 380f)) { it / 4 },
                exit = fadeOut(tween(140))
            ) {
                val buttonInteraction = remember { MutableInteractionSource() }
                val buttonPressed by buttonInteraction.collectIsPressedAsState()
                val buttonScale by animateFloatAsState(
                    targetValue = if (buttonPressed && canProceed) 0.97f else 1f,
                    animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
                    label = "downloadPress"
                )
                val buttonColor by animateColorAsState(
                    targetValue = if (canProceed) Accent else wash(0.055f),
                    animationSpec = tween(220),
                    label = "downloadColor"
                )
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .scale(buttonScale)
                            .clip(RoundedCornerShape(16.dp))
                            .background(buttonColor)
                            .appleClickable(
                                enabled = canProceed,
                                glowColor = if (canProceed) Color.White else Accent,
                                onClick = {
                                    if (selectedSpec == null) return@appleClickable
                                    if (selectedInstalled) onSelect(selectedFit?.spec ?: selectedSpec)
                                    else onDownload(selectedFit?.spec ?: selectedSpec)
                                }
                            )
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            when {
                                selectedActive -> "Скачиваю…"
                                selectedInstalled -> "Далее"
                                selectedDownload?.status == DownloadStatus.FAILED -> "Повторить загрузку"
                                else -> "Скачать"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (canProceed) AccentInk else TextTertiary
                        )
                    }
                    if (selectedActive && selectedDownload != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircleProgress(progress = selectedDownload.fraction, size = 18.dp, stroke = 2.2.dp)
                            Spacer(Modifier.width(7.dp))
                            AnimatedPercent(
                                progress = selectedDownload.fraction,
                                color = TextSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "${formatSpeed(selectedDownload.speedBps)} · ${formatGigabytes(selectedDownload.downloaded)} ГБ",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextTertiary
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Пропустить",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .appleClickable(onClick = onSkip)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun PickCard(
    spec: ModelSpec,
    category: String,
    download: DownloadProgress?,
    installed: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 650f),
        label = "pickPress"
    )
    val active = download?.isActive == true
    val shape = RoundedCornerShape(22.dp)
    // Selection is a soft fade, not a hard swap: border, fill and card width
    // all animate so the chosen card visibly settles.
    val borderColor by animateColorAsState(
        targetValue = if (selected) Accent else Accent.copy(alpha = 0.35f),
        animationSpec = tween(200),
        label = "pickBorder"
    )
    val fillColor by animateColorAsState(
        targetValue = if (selected) PanelHigh else Panel,
        animationSpec = tween(200),
        label = "pickFill"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (selected) 1.5.dp else 1.dp,
        animationSpec = tween(200),
        label = "pickBorderWidth"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .scale(scale)
            .animateContentSize(spring(dampingRatio = 0.9f, stiffness = 320f))
            .clip(shape)
            .background(fillColor)
            .border(borderWidth, borderColor, shape)
            .appleClickable(enabled = !active, glowColor = Accent, grow = 3.dp, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 15.dp)
    ) {
        if (category.isNotBlank()) {
            Text(
                category.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    letterSpacing = 1.4.sp,
                    fontSize = 9.sp
                ),
                color = Accent.copy(alpha = 0.85f)
            )
            Spacer(Modifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Coloured vendor mark (Qwen / Llama / Gemma / DeepSeek …) and the
            // model name, with the role of this card above.
            BrandMark(spec.family, 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                spec.name,
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (active && download != null) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleProgress(progress = download.fraction, size = 18.dp, stroke = 2.2.dp)
                Spacer(Modifier.width(8.dp))
                AnimatedPercent(
                    progress = download.fraction,
                    color = TextSecondary,
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${formatSpeed(download.speedBps)} · ${formatGigabytes(download.downloaded)} ГБ",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    maxLines = 1
                )
            }
        }
    }
}

private fun fallbackAdvisor(hardware: HardwareProfile): AdvisorResult {
    val (speed, brain, coding) = PerformanceModel.heuristicSelection(hardware)
    return AdvisorResult(
        speed = speed,
        brain = brain,
        coding = coding,
        note = "Подобрано по профилю ${hardware.socLabel}",
        neural = false,
        threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8),
        batch = 512,
        context = 32768
    )
}





package io.zephyr.local.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.formatEta
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatSpeed
import io.zephyr.local.engine.ToolInstallState
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.components.LiquidProgress
import io.zephyr.local.ui.components.LiquidSphere
import io.zephyr.local.ui.components.MoonGlyph
import io.zephyr.local.ui.components.CircleProgress
import io.zephyr.local.ui.components.appleClickable
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.ErrorText
import io.zephyr.local.ui.theme.wash
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import kotlinx.coroutines.delay

/**
 * Starter download. This is the only thing on screen after permissions: the
 * light Qwen model must finish downloading before the model search may start.
 * Linux starts in the background afterwards and never blocks this step.
 */
@Composable
fun OnboardingScreen(
    download: DownloadProgress?,
    modifier: Modifier = Modifier,
    starterQuant: String = "Q4_K_M",
    starterReady: Boolean = false,
    onRetry: () -> Unit
) {
    val model = if (starterReady) 1f else (download?.fraction ?: 0f).coerceIn(0f, 1f)
    val shown by animateFloatAsState(
        targetValue = model,
        animationSpec = spring(dampingRatio = 1f, stiffness = 80f),
        label = "starterTotal"
    )
    val failed = download?.status == DownloadStatus.FAILED

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        val showTicker = maxHeight > 610.dp
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 22.dp, end = 22.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MoonGlyph(30.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    "Готовлю Lumen",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp
                    ),
                    color = TextPrimary
                )
                Text(
                    "стартовая модель · ${ModelCatalog.starter.name} · $starterQuant",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
            }
        }

        val stageCaption = when {
            starterReady -> "Готово"
            failed -> "Загрузка прервалась"
            download?.status == DownloadStatus.VERIFYING -> "Проверяю файл"
            download?.stalled == true -> "Переподключаюсь"
            download != null -> "Скачиваю стартовую модель"
            else -> "Подготовка Lumen"
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LiquidProgress(
                progress = if (starterReady) 1f else model,
                stage = stageCaption,
                detail = when {
                    starterReady -> "можно искать модели"
                    download?.status == DownloadStatus.VERIFYING -> "проверка SHA-256"
                    download?.stalled == true -> "переподключение"
                    download != null -> "загрузка · ${formatGigabytes(download.downloaded)} ГБ"
                    else -> "подготовка"
                },
                active = !starterReady,
                speedBps = download?.speedBps ?: 0L,
                fraction = 0.74f,
                indeterminateWhenZero = !starterReady
            )
            if (showTicker) {
                Spacer(Modifier.height(22.dp))
                FeatureTicker(Modifier.width(320.dp))
            }
        }

        val totalBytes = download?.total ?: ModelCatalog.starter.sizeBytes
        val doneBytes = if (starterReady) totalBytes else (download?.downloaded ?: 0L)
        GlassPanel(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                .fillMaxWidth(),
            corner = 20.dp
        ) {
            Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${formatGigabytes(doneBytes)} / ${formatGigabytes(totalBytes)} ГБ",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        when {
                            starterReady -> "готово"
                            failed -> download?.error ?: "Проверьте интернет"
                            download?.status == DownloadStatus.VERIFYING -> "проверяю SHA-256"
                            download?.stalled == true -> "соединение потеряно"
                            download == null -> "подготовка"
                            else -> {
                                val eta = download.etaSeconds
                                val speed = formatSpeed(download.speedBps)
                                if (eta > 0L) "$speed · ${formatEta(eta)}" else speed
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (failed) ErrorText else TextTertiary,
                        maxLines = 1
                    )
                }
                if (failed) {
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "Повторить загрузку",
                        style = MaterialTheme.typography.labelLarge,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, Accent.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
                            .appleClickable(glowColor = Accent, grow = 2.dp, onClick = onRetry)
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                } else if (starterReady) {
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "Дальше — выбор модели в магазине и Linux-инструменты. Всё локально, без облака.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                } else {
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "После загрузки откроется выбор моделей · модели и Linux можно докачать в любой момент",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary
                    )
                }
            }
        }
    }
}

/**
 * Chosen-model download + Linux environment. The circle reflects the combined
 * progress, but the speed is always the real model download rate. Completion is
 * driven by AppViewModel once both jobs are actually ready.
 */
@Composable
fun FinalizeScreen(
    modelName: String,
    download: DownloadProgress?,
    toolInstall: ToolInstallState,
    modifier: Modifier = Modifier,
    onRetryModel: () -> Unit,
    onRetryTools: () -> Unit
) {
    val modelFraction = (download?.fraction ?: 0f).coerceIn(0f, 1f)
    val linuxFraction = if (toolInstall.done) 1f else toolInstall.progress.coerceIn(0f, 1f)
    val combined = when {
        modelFraction >= 1f -> linuxFraction
        linuxFraction >= 1f -> modelFraction
        else -> modelFraction * 0.68f + linuxFraction * 0.32f
    }
    val shown by animateFloatAsState(
        targetValue = combined,
        animationSpec = spring(dampingRatio = 1f, stiffness = 80f),
        label = "finalTotal"
    )
    val modelFailed = download?.status == DownloadStatus.FAILED
    val linuxFailed = toolInstall.error != null && !toolInstall.running

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 22.dp, end = 22.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MoonGlyph(30.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    "Последний шаг",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp
                    ),
                    color = TextPrimary
                )
                Text(
                    "$modelName и окружение Linux",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    maxLines = 1
                )
            }
        }

        val stageCaption = when {
            modelFraction < 1f && download != null -> "Скачиваю $modelName"
            linuxFraction < 1f && toolInstall.running -> "Готовлю Linux"
            modelFraction >= 1f && linuxFraction >= 1f -> "Готово"
            modelFailed -> "Модель не скачалась"
            linuxFailed -> "Linux не установился"
            else -> "Завершаю подготовку"
        }

        LiquidProgress(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 18.dp),
            progress = if (modelFraction >= 1f && linuxFraction >= 1f) 1f else combined,
            stage = stageCaption,
            detail = when {
                modelFraction >= 1f && linuxFraction >= 1f -> "открываю чат"
                modelFraction < 1f && download != null ->
                    "модель · ${formatGigabytes(download.downloaded)} ГБ"
                linuxFraction < 1f && toolInstall.running ->
                    toolInstall.stage.ifBlank { "распаковка Linux" }
                modelFailed -> "ошибка загрузки"
                linuxFailed -> "ошибка установки"
                else -> "подготовка"
            },
            active = modelFraction < 1f || linuxFraction < 1f,
            speedBps = if (modelFraction < 1f) (download?.speedBps ?: 0L) else 0L,
            fraction = 0.74f,
            indeterminateWhenZero = true
        )

        GlassPanel(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                .fillMaxWidth(),
            corner = 20.dp
        ) {
            Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                JobRow(
                    title = modelName,
                    detail = when {
                        modelFraction >= 1f -> "готово"
                        download?.status == DownloadStatus.VERIFYING -> "проверяю файл"
                        download?.stalled == true -> "переподключаюсь"
                        download != null -> "${formatSpeed(download.speedBps)} · ${(download.fraction * 100).toInt()}%"
                        else -> "ожидание"
                    },
                    fraction = modelFraction,
                    failed = modelFailed,
                    onRetry = onRetryModel
                )
                Spacer(Modifier.height(9.dp))
                JobRow(
                    title = "Linux-окружение",
                    detail = when {
                        toolInstall.done -> "готово"
                        toolInstall.running -> toolInstall.stage.ifBlank { "установка" }
                        linuxFailed -> toolInstall.error ?: "ошибка"
                        else -> "ожидание"
                    },
                    fraction = linuxFraction,
                    failed = linuxFailed,
                    onRetry = onRetryTools
                )
            }
        }
    }
}

@Composable
private fun JobRow(
    title: String,
    detail: String,
    fraction: Float,
    failed: Boolean,
    onRetry: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircleProgress(
            progress = if (fraction >= 1f && !failed) 1f else fraction,
            size = 22.dp,
            stroke = 2.4.dp,
            color = if (failed) ErrorText else Accent
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (fraction >= 1f && !failed) "готово" else "${(fraction * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (fraction >= 1f && !failed) Accent else TextTertiary
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (failed) ErrorText else TextTertiary,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (failed) {
                    Text(
                        "Повторить",
                        style = MaterialTheme.typography.labelSmall,
                        color = Accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .appleClickable(glowColor = Accent, grow = 2.dp, onClick = onRetry)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

/** Rotating showcase of what Lumen can do, shown while the starter model downloads. */
@Composable
private fun FeatureTicker(modifier: Modifier = Modifier) {
    val features = listOf(
        "Локальный ИИ" to "Модели — в Магазине моделей (Настройки → Магазин). Скачиваются один раз и работают офлайн.",
        "Код и файлы" to "Напиши «напиши код калькулятора на Python» — Lumen создаст файл в /workspace. Забрать его можно в Инструментах.",
        "Linux-терминал" to "Alpine + proot ставятся автоматически. В Инструментах — терминал, bash, curl, Python и файлы.",
        "Память и мысли" to "Расскажи о себе или скажи «запомни…» — Lumen сохранит факты и покажет ход мыслей.",
        "Liquid Glass и 3D" to "Кнопки растут под пальцем и светятся в точке касания, панели преломляют свет, поповеры вылетают с пружиной.",
        "RAG, пресеты и шаблоны" to "Прикрепляй документы для поиска по ним, меняй стиль ответа и промпты в Настройках."
    )
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3600)
            index = (index + 1) % features.size
        }
    }
    val sweep = rememberInfiniteTransition(label = "featureGlow")
    val glow by sweep.animateFloat(
        initialValue = 0.18f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "featureGlowValue"
    )
    GlassPanel(
        modifier = modifier.appleClickable(glowColor = Accent, grow = 3.dp) {
            index = (index + 1) % features.size
        },
        corner = 20.dp,
        glow = Accent.copy(alpha = glow),
        animated = true
    ) {
        AnimatedContent(
            targetState = index,
            transitionSpec = {
                (fadeIn(tween(260)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = 320f)) { it / 3 })
                    .togetherWith(fadeOut(tween(180)) + slideOutVertically(tween(180)) { -it / 3 })
            },
            label = "featureTicker",
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 12.dp)
        ) { i ->
            val feature = features[i]
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MoonGlyph(16.dp)
                    Spacer(Modifier.width(7.dp))
                    Text(
                        feature.first,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Accent
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    feature.second,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }
    }
}

/** Places the caption a fixed distance above the exactly-centred circle. */
private fun Modifier.offsetAboveCircle(distance: androidx.compose.ui.unit.Dp): Modifier =
    this.offset(y = -distance)

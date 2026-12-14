package io.zephyr.local.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.HardwareProfile
import io.zephyr.local.data.formatEta
import io.zephyr.local.data.formatGigabytes
import io.zephyr.local.data.formatSpeed
import io.zephyr.local.ui.components.GlassPanel
import io.zephyr.local.ui.components.LabelCaps
import io.zephyr.local.ui.components.OrbitalRings
import io.zephyr.local.ui.components.StatPill
import io.zephyr.local.ui.components.ThinProgress
import io.zephyr.local.ui.components.TypingDots
import io.zephyr.local.ui.components.ZephyrMark
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.Azure
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import kotlinx.coroutines.delay

private data class OnboardPage(
    val eyebrow: String,
    val title: String,
    val body: String,
    val accent: Color
)

private val pages = listOf(
    OnboardPage(
        "ОФЛАЙН",
        "Работает офлайн",
        "Модель живёт внутри телефона. Ни один запрос не уходит в облако — даже в самолёте.",
        Accent
    ),
    OnboardPage(
        "ИНСТРУМЕНТЫ",
        "Умеет искать в интернете и работать с файлами",
        "Веб-поиск, чтение страниц, файлы, терминал и калькулятор — модель сама вызывает нужное.",
        Azure
    ),
    OnboardPage(
        "АДАПТАЦИЯ",
        "Подобрано под твой телефон",
        "Zephyr читает SoC и память, а затем сам выбирает модели, контекст и потоки.",
        Color(0xFFA78BFA)
    )
)

@Composable
fun OnboardingScreen(
    download: DownloadProgress?,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit
) {
    var pageIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(4200)
            pageIndex = (pageIndex + 1) % pages.size
        }
    }

    val progress = download?.fraction ?: 0f
    val percent by animateFloatAsState(progress * 100f, tween(500), label = "pct")

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Ink, Color(0xFF070B0D), Color(0xFF040506))
                )
            )
            .systemBarsPadding()
            .padding(horizontal = 24.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ZephyrMark(size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    "Zephyr",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp
                    ),
                    color = TextPrimary
                )
                Text(
                    "локальный интеллект",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            OrbitalRings(
                progress = progress,
                modifier = Modifier.size(260.dp)
            )
            Box(
                modifier = Modifier
                    .size(170.dp)
                    .background(
                        Brush.radialGradient(
                            listOf(pages[pageIndex].accent.copy(alpha = 0.22f), Color.Transparent)
                        )
                    )
            )
            ZephyrMark(size = 96.dp, spin = true)

            AnimatedContent(
                targetState = pageIndex,
                transitionSpec = {
                    (fadeIn(tween(520)) + slideInVertically(tween(520)) { it / 5 })
                        .togetherWith(fadeOut(tween(320)) + slideOutVertically(tween(320)) { -it / 6 })
                },
                label = "onboardPage",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) { index ->
                val page = pages[index]
                Column(modifier = Modifier.fillMaxWidth()) {
                    LabelCaps(page.eyebrow, page.accent)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        page.title,
                        style = MaterialTheme.typography.headlineLarge,
                        color = TextPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        page.body,
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            pages.indices.forEach { i ->
                Box(
                    Modifier
                        .padding(horizontal = 3.dp)
                        .height(3.dp)
                        .width(if (i == pageIndex) 22.dp else 6.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (i == pageIndex) Accent else Color.White.copy(alpha = 0.12f))
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        GlassPanel(
            modifier = Modifier.fillMaxWidth(),
            corner = 24.dp,
            glow = if (download?.status == DownloadStatus.FAILED) Color(0xFFFF7A7A) else Accent
        ) {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (download?.status == DownloadStatus.FAILED) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = null,
                            tint = Color(0xFFFF9A9A),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (download?.status == DownloadStatus.FAILED)
                            "Не удалось скачать модель"
                        else "Загружаю модель для комфортного использования приложения",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (download?.status == DownloadStatus.FAILED) Color(0xFFFFB4B4) else TextSecondary
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "${percent.toInt()}",
                        style = MaterialTheme.typography.displayLarge.copy(fontSize = 42.sp),
                        color = TextPrimary
                    )
                    Text(
                        "%",
                        style = MaterialTheme.typography.titleLarge,
                        color = Accent,
                        modifier = Modifier.padding(bottom = 6.dp, start = 2.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        val total = download?.total ?: 1L
                        val downloaded = download?.downloaded ?: 0L
                        Text(
                            "${formatGigabytes(downloaded)} / ${formatGigabytes(total)} ГБ",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            when (download?.status) {
                                DownloadStatus.FAILED -> download?.error ?: "Проверьте интернет"
                                DownloadStatus.VERIFYING -> "Проверяю SHA-256…"
                                null -> "Соединяюсь с Hugging Face…"
                                else -> buildString {
                                    append("осталось ")
                                    append(formatGigabytes(download.remainingBytes))
                                    append(" ГБ · ")
                                    append(formatEta(download.etaSeconds))
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextTertiary,
                            textAlign = TextAlign.End
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                ThinProgress(progress = progress, height = 4.dp, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatPill("Qwen2.5 1.5B · Q4_K_M", color = Accent, background = Accent.copy(alpha = 0.10f))
                    if (download?.status == DownloadStatus.FAILED) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Accent)
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                                .clickableNoIndication(onRetry)
                        ) {
                            Text("Повторить", style = MaterialTheme.typography.labelLarge, color = Color(0xFF002A22))
                        }
                    } else {
                        StatPill("999 МБ · можно ставить на паузу", color = TextTertiary)
                    }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
    }
}

@Composable
fun AnalysisScreen(
    progress: Float,
    stage: String,
    hardware: HardwareProfile?,
    modifier: Modifier = Modifier
) {
    val animated by animateFloatAsState(progress.coerceIn(0f, 1f), tween(600), label = "analysis")
    var hintIndex by remember { mutableIntStateOf(0) }
    val hints = remember {
        listOf(
            "Считаю пропускную способность памяти",
            "Сопоставляю SoC с реальными замерами",
            "Подбираю размер контекста под ОЗУ",
            "Проверяю поддержку инструментов",
            "Настраиваю потоки и батч"
        )
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2600)
            hintIndex = (hintIndex + 1) % hints.size
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    listOf(Color(0xFF0D2A26), Ink, Ink),
                    center = androidx.compose.ui.geometry.Offset(500f, 500f),
                    radius = 1400f
                )
            )
            .systemBarsPadding()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(0.5f))
        Box(contentAlignment = Alignment.Center) {
            OrbitalRings(progress = animated, modifier = Modifier.size(230.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "${(animated * 100).toInt()}%",
                    style = MaterialTheme.typography.displayMedium,
                    color = TextPrimary
                )
                TypingDots(color = Accent, modifier = Modifier.padding(top = 6.dp))
            }
        }
        Spacer(Modifier.height(34.dp))
        Text(
            "Подбираю модели\nпод твой телефон…",
            style = MaterialTheme.typography.displayMedium,
            color = TextPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(12.dp))
        AnimatedContent(
            targetState = stage.ifBlank { hints[hintIndex] },
            transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(300)) },
            label = "stage"
        ) { text ->
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = Accent.copy(alpha = 0.9f),
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.height(30.dp))
        ThinProgress(progress = animated, modifier = Modifier.fillMaxWidth(), height = 3.dp)
        Spacer(Modifier.height(30.dp))

        GlassPanel(modifier = Modifier.fillMaxWidth(), corner = 20.dp) {
            Column(Modifier.padding(16.dp)) {
                LabelCaps("ТВОЁ ЖЕЛЕЗО")
                Spacer(Modifier.height(10.dp))
                Text(
                    hardware?.socLabel ?: "Читаю SoC…",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatPill("${hardware?.ramGb ?: 0} ГБ ОЗУ", color = Azure)
                    StatPill("${hardware?.cores ?: 0} ядер", color = Azure)
                    StatPill(hardware?.abi ?: "arm64-v8a", color = TextTertiary, mono = true)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Анализ выполняет уже загруженная локальная модель.\nЭто может занять пару минут — всё происходит на телефоне.",
            style = MaterialTheme.typography.bodySmall,
            color = TextTertiary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.weight(0.7f))
    }
}

private fun Modifier.clickableNoIndication(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)

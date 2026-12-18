package io.zephyr.local.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.data.formatSpeed
import io.zephyr.local.ui.theme.LiquidFillColor
import io.zephyr.local.ui.theme.LiquidInkColor
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.wash
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Unified liquid progress circle used for every waiting/loading stage.
 * Thin outer ring, white liquid fills from bottom up, no orbit dot and no level line.
 * Center: percent. Below: speed or current action. Numbers are stable (no jitter).
 */
@Composable
fun LiquidSphere(
    progress: Float,
    speedBps: Long,
    active: Boolean,
    modifier: Modifier = Modifier,
    diameter: Dp = 176.dp,
    subtitle: String? = null,
    indeterminateWhenZero: Boolean = false
) {
    val target = progress.coerceIn(0f, 1f)
    val shown by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 520, easing = LinearEasing),
        label = "liquidLevel"
    )
    val latestSpeed by rememberUpdatedState(speedBps)
    var shownSpeed by remember { mutableFloatStateOf(0f) }

    // ~3 s moving average, recomputed twice a second. No animated counter jitter.
    LaunchedEffect(active) {
        val samples = ArrayDeque<Float>(8)
        while (true) {
            if (active) {
                samples.addLast(latestSpeed.toFloat().coerceAtLeast(0f))
                while (samples.size > 6) samples.removeFirst()
                shownSpeed = samples.average().toFloat()
            } else {
                samples.clear()
                shownSpeed = 0f
            }
            delay(500)
        }
    }

    // When exact percent is unknown, keep motion alive (no fake numbers).
    val infinite = rememberInfiniteTransition(label = "liquidIdle")
    val idle by infinite.animateFloat(
        initialValue = 0.03f,
        targetValue = 0.08f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Reverse),
        label = "idle"
    )
    // A very slow surface wave: even a real, unchanged percentage still visibly
    // breathes instead of looking like a frozen screenshot.
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 6.2832f,
        animationSpec = infiniteRepeatable(tween(3400, easing = LinearEasing), RepeatMode.Restart),
        label = "liquidWave"
    )
    val baseLevel = when {
        shown > 0.001f -> shown
        active && indeterminateWhenZero -> idle
        else -> shown
    }
    val level = (baseLevel + if (active) sin(wavePhase) * 0.007f else 0f).coerceIn(0f, 1f)
    val unknownPercent = active && indeterminateWhenZero && target <= 0.001f
    val displayPercent = if (unknownPercent) "—" else "${(shown * 100f).roundToInt()}%"
    val inkOnFill = level >= 0.5f
    val labelColor = if (inkOnFill) LiquidInkColor else TextPrimary
    val subColor = if (inkOnFill) LiquidInkColor.copy(alpha = 0.78f) else TextSecondary

    Box(
        modifier.size(diameter),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension * 0.48f
            val circle = androidx.compose.ui.graphics.Path().apply {
                addOval(androidx.compose.ui.geometry.Rect(center, radius))
            }
            clipPath(circle) {
                val fillTop = center.y + radius - 2f * radius * level.coerceIn(0f, 1f)
                drawRect(
                    color = LiquidFillColor,
                    topLeft = Offset(center.x - radius, fillTop),
                    size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f)
                )
            }
            drawCircle(
                color = wash(0.22f),
                radius = radius,
                center = center,
                style = Stroke(1.dp.toPx())
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = displayPercent,
                color = labelColor,
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 31.sp,
                    fontWeight = FontWeight.Light,
                    fontFeatureSettings = "tnum"
                ),
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.width((diameter.value * 0.64f).dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = when {
                    shownSpeed > 0f -> formatSpeed(shownSpeed.toLong())
                    !subtitle.isNullOrBlank() -> subtitle
                    else -> "—"
                },
                color = subColor,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = if (shownSpeed > 0f) FontFamily.Monospace else FontFamily.Default,
                    fontSize = 11.sp,
                    fontFeatureSettings = "tnum"
                ),
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.width((diameter.value * 0.7f).dp)
            )
        }
    }
}

/**
 * One waiting surface used by every stage: the stage caption sits directly
 * above the same liquid circle, the circle shows the real percentage (or «—»
 * when it is genuinely unknown) and the current action/speed underneath.
 */
@Composable
fun LiquidProgress(
    progress: Float,
    stage: String,
    detail: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    speedBps: Long = 0L,
    fraction: Float = 0.72f,
    minDiameter: Dp = 210.dp,
    maxDiameter: Dp = 340.dp,
    indeterminateWhenZero: Boolean = true
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val diameter = (maxWidth.value * fraction).dp.coerceIn(minDiameter, maxDiameter)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FlowCaption(
                text = stage,
                color = TextSecondary,
                modifier = Modifier.padding(horizontal = 18.dp)
            )
            Spacer(Modifier.height(8.dp))
            LiquidSphere(
                progress = progress,
                speedBps = speedBps,
                active = active,
                diameter = diameter,
                subtitle = detail,
                indeterminateWhenZero = indeterminateWhenZero
            )
        }
    }
}

/**
 * Caption above the circle. Rendered as one wrapping text that cross-fades on
 * stage changes — no per-character composables or clipped long captions.
 */
@Composable
fun FlowCaption(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TextSecondary
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            androidx.compose.animation.ContentTransform(
                targetContentEnter = fadeIn(tween(140)),
                initialContentExit = fadeOut(tween(100))
            )
        },
        label = "flowCaption",
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) { value ->
        Text(
            text = value,
            color = color,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

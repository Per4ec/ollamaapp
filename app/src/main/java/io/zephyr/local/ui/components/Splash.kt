package io.zephyr.local.ui.components

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.zephyr.local.ui.theme.MoteColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.MoonBlue
import io.zephyr.local.ui.theme.TextPrimary
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay

private class LaunchStar(
    val x: Float,
    val y: Float,
    val depth: Float,
    val radius: Float,
    val alpha: Float,
    val phase: Float
)

/**
 * Cold-start signature: a field of stars streams upward from the bottom of the
 * screen (the "launch"), a white point of light grows into the blue moon, a thin
 * ring sweeps outward, and "Lumen" arrives letter by letter. The sky underneath
 * is already the shared stardust field, so the launch continues seamlessly when
 * the veil fades. ~1.6 s; skipped when the system animation scale is zero.
 */
@Composable
fun LumenSplash(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val animated = remember(context) { animatorScale(context) > 0f }
    val progress = remember { Animatable(0f) }
    val veil = remember { Animatable(1f) }
    val stars = remember {
        val random = Random(0x51A7)
        List(84) {
            LaunchStar(
                x = random.nextFloat(),
                y = random.nextFloat(),
                depth = 0.25f + random.nextFloat() * 0.75f,
                radius = 0.7f + random.nextFloat() * 1.5f,
                alpha = 0.18f + random.nextFloat() * 0.7f,
                phase = random.nextFloat() * 6.2832f
            )
        }
    }

    LaunchedEffect(Unit) {
        if (animated) {
            progress.animateTo(1f, tween(durationMillis = 1550, easing = LinearOutSlowInEasing))
            delay(140)
        } else {
            progress.snapTo(1f)
        }
        veil.animateTo(0f, tween(durationMillis = 300))
        onFinished()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Ink)
            // Swallow touches so nothing underneath reacts while the intro plays.
            .pointerInput(Unit) { detectTapGestures { } }
            .graphicsLayer { alpha = veil.value },
        contentAlignment = Alignment.Center
    ) {
        val p = progress.value

        // Rocket-launch star field: everything rushes up from below, faster as the
        // launch progresses. Short trails sell the motion without a busy screen.
        Canvas(Modifier.fillMaxSize()) {
            if (!animated) return@Canvas
            for (star in stars) {
                val depth = star.depth
                val travel = (p * (0.55f + depth * 1.25f) + star.y)
                val fy = 1.05f - (travel % 1.25f)
                if (fy < -0.05f || fy > 1.05f) continue
                val fx = star.x + sin(p * 4f + star.phase) * 0.006f * depth
                val x = fx * size.width
                val y = fy * size.height
                val tail = (6f + 26f * depth) * (0.35f + p) * density
                val fade = (star.alpha * (0.35f + p * 0.65f)).coerceIn(0f, 1f)
                drawLine(
                    color = MoteColor.copy(alpha = fade * 0.35f),
                    start = Offset(x, y + tail),
                    end = Offset(x, y),
                    strokeWidth = (0.8f + depth) * density,
                    cap = StrokeCap.Round
                )
                drawCircle(
                    color = MoteColor.copy(alpha = fade),
                    radius = star.radius * density * (0.7f + depth * 0.7f),
                    center = Offset(x, y)
                )
            }
        }

        // The mark: point of light -> blue moon. No orbiting dot.
        Canvas(Modifier.size(168.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val moonRadius = size.minDimension * 0.30f
            val birth = (p / 0.22f).coerceIn(0f, 1f)
            val moon = ((p - 0.16f) / 0.42f).coerceIn(0f, 1f)

            if (birth > 0f && moon < 1f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MoteColor.copy(alpha = 0.5f * (1f - moon)),
                            MoteColor.copy(alpha = 0.14f * (1f - moon)),
                            Color.Transparent
                        ),
                        center = center,
                        radius = (6f + 46f * birth) * density
                    ),
                    radius = (6f + 46f * birth) * density,
                    center = center
                )
            }

            if (moon > 0f) {
                val r = moonRadius * (0.25f + 0.75f * easeOut(moon))
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MoonBlue.copy(alpha = 0.22f * moon),
                            MoonBlue.copy(alpha = 0.05f * moon),
                            Color.Transparent
                        ),
                        center = center,
                        radius = r * 2.4f
                    ),
                    radius = r * 2.4f,
                    center = center
                )
                // One true crescent path (difference of two ovals), never a blue
                // disc with an Ink disc punched out of it — the old cut left a
                // dark halo over the glow behind the moon.
                val outer = Path().apply { addOval(Rect(center = center, radius = r)) }
                val cut = Path().apply {
                    addOval(
                        Rect(
                            center = Offset(center.x + r * 0.368f, center.y - r * 0.309f),
                            radius = r * 0.882f
                        )
                    )
                }
                val crescent = Path().apply { op(outer, cut, PathOperation.Difference) }
                drawPath(
                    crescent,
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFFF2F3F5), Color(0xFFBFD4FF), MoonBlue),
                        start = Offset(center.x - r, center.y - r),
                        end = Offset(center.x + r, center.y + r)
                    )
                )
            }

            val ring = ((p - 0.22f) / 0.62f).coerceIn(0f, 1f)
            if (ring > 0f && ring < 1f) {
                val rr = moonRadius * (1.05f + 1.75f * easeOut(ring))
                drawCircle(
                    color = MoteColor.copy(alpha = 0.22f * (1f - ring)),
                    radius = rr,
                    center = center,
                    style = Stroke(width = 1.1.dp.toPx())
                )
            }
        }

        Box(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer { translationY = 104.dp.toPx() },
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center
            ) {
                val letters = "Lumen"
                letters.forEachIndexed { index, letter ->
                    val start = 0.52f + index * 0.055f
                    val local = ((p - start) / 0.20f).coerceIn(0f, 1f)
                    Text(
                        text = letter.toString(),
                        color = TextPrimary.copy(alpha = local),
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.SansSerif,
                        fontSize = 30.sp,
                        modifier = Modifier.graphicsLayer {
                            translationY = (1f - local) * 18.dp.toPx() + (1f - local) * 10.dp.toPx()
                        }
                    )
                }
            }
        }
    }
}

private fun easeOut(x: Float): Float = 1f - (1f - x) * (1f - x)

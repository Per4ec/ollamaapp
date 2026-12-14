package io.zephyr.local.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.StrokeSoft
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary

fun familyColor(family: String): Color = when (family) {
    "Qwen" -> Color(0xFF8B7CFF)
    "Llama" -> Color(0xFF4D8DFF)
    "Phi" -> Color(0xFF37B7F3)
    "DeepSeek" -> Color(0xFF4D6BFE)
    "Gemma" -> Color(0xFF63C7FF)
    "Mistral" -> Color(0xFFFF8A3D)
    "SmolLM" -> Color(0xFFFFD34D)
    "Granite" -> Color(0xFF4D7CFF)
    "Hermes" -> Color(0xFFC084FC)
    "Zephyr" -> Accent
    "Yi" -> Color(0xFFFF8A5B)
    else -> Accent
}

fun familyGradient(family: String): List<Color> = when (family) {
    "Qwen" -> listOf(Color(0xFF6C5CE7), Color(0xFF4E9BFF))
    "Llama" -> listOf(Color(0xFF0866FF), Color(0xFF49A0FF))
    "Phi" -> listOf(Color(0xFFF25022), Color(0xFF00A4EF))
    "DeepSeek" -> listOf(Color(0xFF3450E8), Color(0xFF6FA8FF))
    "Gemma" -> listOf(Color(0xFF4285F4), Color(0xFF34A853))
    "Mistral" -> listOf(Color(0xFFFF7000), Color(0xFFFFC400))
    "SmolLM" -> listOf(Color(0xFFFFC93C), Color(0xFFFF8A3D))
    "Granite" -> listOf(Color(0xFF0F62FE), Color(0xFF7AB8FF))
    "Hermes" -> listOf(Color(0xFFA855F7), Color(0xFF6D28D9))
    "Zephyr" -> listOf(Accent, Color(0xFF6FA8FF))
    "Yi" -> listOf(Color(0xFFFF6B6B), Color(0xFFFFB86B))
    else -> listOf(Accent, Color(0xFF2E9C86))
}

@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    corner: Dp = 22.dp,
    borderColor: Color = StrokeSoft,
    glow: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.065f),
                        Color.White.copy(alpha = 0.028f)
                    )
                )
            )
            .background(Panel.copy(alpha = 0.55f))
            .then(
                if (glow != null) Modifier
                    .border(1.dp, Brush.linearGradient(listOf(glow.copy(alpha = 0.55f), glow.copy(alpha = 0.05f))), shape)
                else Modifier.border(1.dp, Brush.verticalGradient(listOf(borderColor, Color.White.copy(alpha = 0.03f))), shape)
            ),
        content = content
    )
}

@Composable
fun SpringSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    corner: Dp = 20.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.972f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "press"
    )
    Box(
        modifier = modifier
            .scale(scale)
            .clip(RoundedCornerShape(corner))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        content = content
    )
}

@Composable
fun ThinProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    track: Color = Color.White.copy(alpha = 0.07f),
    color: Color = Accent,
    height: Dp = 3.dp
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(420, easing = LinearEasing),
        label = "thinProgress"
    )
    Box(
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .background(track)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated)
                .height(height)
                .clip(CircleShape)
                .background(
                    Brush.horizontalGradient(
                        listOf(color.copy(alpha = 0.65f), color, Color.White.copy(alpha = 0.9f))
                    )
                )
        )
    }
}

@Composable
fun StatPill(
    text: String,
    color: Color = TextSecondary,
    background: Color = Color.White.copy(alpha = 0.05f),
    mono: Boolean = false
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif
        ),
        color = color,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .padding(horizontal = 7.dp, vertical = 3.5.dp)
    )
}

@Composable
fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = TextSecondary,
    background: Color = Color.White.copy(alpha = 0.055f),
    size: Dp = 38.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .border(1.dp, Color.White.copy(alpha = 0.05f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(size * 0.48f))
    }
}

/** Brand marks drawn with vectors — recognisable vendor identities, no bitmaps. */
@Composable
fun BrandMark(family: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val bg = familyGradient(family)
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val center = Offset(s / 2f, s / 2f)
        drawCircle(
            brush = Brush.linearGradient(bg, start = Offset.Zero, end = Offset(s, s)),
            radius = s / 2f,
            center = center,
            alpha = 0.16f
        )
        when (family) {
            "Qwen" -> {
                drawCircle(
                    brush = Brush.linearGradient(bg, start = Offset(0f, 0f), end = Offset(s, s)),
                    radius = s * 0.29f,
                    center = center,
                    style = Stroke(width = s * 0.11f)
                )
                drawCircle(
                    color = bg.last(),
                    radius = s * 0.075f,
                    center = Offset(s * 0.72f, s * 0.71f)
                )
            }
            "Llama" -> {
                val stroke = s * 0.09f
                drawCircle(bg.first(), s * 0.17f, Offset(s * 0.33f, s * 0.5f), style = Stroke(stroke))
                drawCircle(bg.last(), s * 0.17f, Offset(s * 0.67f, s * 0.5f), style = Stroke(stroke))
                drawLine(
                    brush = Brush.horizontalGradient(bg),
                    start = Offset(s * 0.42f, s * 0.5f),
                    end = Offset(s * 0.58f, s * 0.5f),
                    strokeWidth = s * 0.07f
                )
            }
            "Phi" -> {
                val box = s * 0.22f
                val gap = s * 0.045f
                val start = s * 0.5f - box - gap / 2f
                drawRoundRect(Color(0xFFF25022), Offset(start, start), Size(box, box), CornerRadius(s * 0.02f))
                drawRoundRect(Color(0xFF7FBA00), Offset(start + box + gap, start), Size(box, box), CornerRadius(s * 0.02f))
                drawRoundRect(Color(0xFF00A4EF), Offset(start, start + box + gap), Size(box, box), CornerRadius(s * 0.02f))
                drawRoundRect(Color(0xFFFFB900), Offset(start + box + gap, start + box + gap), Size(box, box), CornerRadius(s * 0.02f))
            }
            "DeepSeek" -> {
                val body = Path().apply {
                    moveTo(s * 0.17f, s * 0.55f)
                    cubicTo(s * 0.22f, s * 0.30f, s * 0.55f, s * 0.22f, s * 0.72f, s * 0.34f)
                    cubicTo(s * 0.88f, s * 0.45f, s * 0.82f, s * 0.68f, s * 0.60f, s * 0.72f)
                    cubicTo(s * 0.44f, s * 0.75f, s * 0.28f, s * 0.70f, s * 0.17f, s * 0.55f)
                    close()
                }
                drawPath(body, Brush.linearGradient(bg, start = Offset(s * 0.2f, s * 0.2f), end = Offset(s * 0.8f, s * 0.8f)))
                val tail = Path().apply {
                    moveTo(s * 0.74f, s * 0.38f)
                    lineTo(s * 0.90f, s * 0.24f)
                    lineTo(s * 0.85f, s * 0.46f)
                    close()
                }
                drawPath(tail, bg.last())
                drawCircle(Color.White.copy(alpha = 0.92f), s * 0.032f, Offset(s * 0.38f, s * 0.48f))
            }
            "Gemma" -> {
                val colors = listOf(Color(0xFF4285F4), Color(0xFFEA4335), Color(0xFFFBBC05), Color(0xFF34A853))
                rotate(45f) {
                    colors.forEachIndexed { i, c ->
                        val angle = i * 90f
                        rotate(angle) {
                            drawRoundRect(
                                color = c,
                                topLeft = Offset(s * 0.30f, s * 0.47f),
                                size = Size(s * 0.40f, s * 0.06f),
                                cornerRadius = CornerRadius(s * 0.03f)
                            )
                        }
                    }
                }
            }
            "Mistral" -> {
                val colors = listOf(Color(0xFFFF7000), Color(0xFFFF9D00), Color(0xFFFFC400), Color(0xFFFFE24D))
                colors.forEachIndexed { i, c ->
                    val y = s * (0.26f + i * 0.13f)
                    drawRoundRect(
                        color = c,
                        topLeft = Offset(s * (0.22f + i * 0.045f), y),
                        size = Size(s * (0.56f - i * 0.09f), s * 0.08f),
                        cornerRadius = CornerRadius(s * 0.04f)
                    )
                }
            }
            "SmolLM" -> {
                drawCircle(Color(0xFFFFD43B), s * 0.30f, center)
                drawCircle(Color(0xFF2B2118), s * 0.035f, Offset(s * 0.41f, s * 0.44f))
                drawCircle(Color(0xFF2B2118), s * 0.035f, Offset(s * 0.59f, s * 0.44f))
                drawArc(
                    color = Color(0xFF2B2118),
                    startAngle = 20f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(s * 0.40f, s * 0.46f),
                    size = Size(s * 0.20f, s * 0.20f),
                    style = Stroke(width = s * 0.035f, cap = StrokeCap.Round)
                )
            }
            "Granite" -> {
                drawRoundRect(
                    color = bg.first(),
                    topLeft = Offset(s * 0.26f, s * 0.26f),
                    size = Size(s * 0.48f, s * 0.48f),
                    cornerRadius = CornerRadius(s * 0.10f)
                )
                repeat(3) { i ->
                    drawLine(
                        color = Color.White.copy(alpha = 0.85f),
                        start = Offset(s * 0.36f, s * (0.40f + i * 0.10f)),
                        end = Offset(s * 0.64f, s * (0.40f + i * 0.10f)),
                        strokeWidth = s * 0.035f,
                        cap = StrokeCap.Round
                    )
                }
            }
            "Zephyr" -> {
                val tri = Path().apply {
                    moveTo(s * 0.5f, s * 0.20f)
                    lineTo(s * 0.80f, s * 0.74f)
                    lineTo(s * 0.20f, s * 0.74f)
                    close()
                }
                drawPath(tri, Brush.linearGradient(bg), alpha = 0.9f)
                val z = Path().apply {
                    moveTo(s * 0.40f, s * 0.42f)
                    lineTo(s * 0.62f, s * 0.42f)
                    lineTo(s * 0.42f, s * 0.60f)
                    lineTo(s * 0.62f, s * 0.60f)
                    lineTo(s * 0.62f, s * 0.66f)
                    lineTo(s * 0.36f, s * 0.66f)
                    lineTo(s * 0.56f, s * 0.48f)
                    lineTo(s * 0.40f, s * 0.48f)
                    close()
                }
                drawPath(z, Color(0xFF040506))
            }
            "Yi" -> {
                drawLine(bg.first(), Offset(s * 0.30f, s * 0.30f), Offset(s * 0.50f, s * 0.52f), s * 0.09f, StrokeCap.Round)
                drawLine(bg.last(), Offset(s * 0.70f, s * 0.30f), Offset(s * 0.50f, s * 0.52f), s * 0.09f, StrokeCap.Round)
                drawLine(bg.first(), Offset(s * 0.50f, s * 0.52f), Offset(s * 0.50f, s * 0.74f), s * 0.09f, StrokeCap.Round)
            }
            "Hermes" -> {
                drawCircle(bg.first(), s * 0.30f, center, style = Stroke(s * 0.075f))
                repeat(3) { i ->
                    drawLine(
                        color = bg.last(),
                        start = Offset(s * 0.34f, s * (0.40f + i * 0.10f)),
                        end = Offset(s * 0.66f, s * (0.40f + i * 0.10f)),
                        strokeWidth = s * 0.045f,
                        cap = StrokeCap.Round
                    )
                }
            }
            else -> {
                drawCircle(bg.first(), s * 0.30f, center, style = Stroke(s * 0.08f))
            }
        }
    }
}

@Composable
fun ZephyrGlyph(size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        drawZephyrGlyph(0f)
    }
}

@Composable
fun ZephyrMark(size: Dp = 72.dp, modifier: Modifier = Modifier, spin: Boolean = false) {
    val transition = rememberInfiniteTransition(label = "mark")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "angle"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
        label = "pulse"
    )
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size).scale(pulse)) {
            val s = this.size.minDimension
            val c = Offset(s / 2f, s / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Accent.copy(alpha = 0.22f), Color.Transparent),
                    center = c,
                    radius = s * 0.55f
                ),
                radius = s * 0.5f,
                center = c
            )
            drawZephyrGlyph(if (spin) angle else 0f)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawZephyrGlyph(rotation: Float) {
    val s = size.minDimension
    val c = Offset(s / 2f, s / 2f)
    rotate(rotation, pivot = c) {
        val triangle = Path().apply {
            moveTo(s * 0.5f, s * 0.16f)
            lineTo(s * 0.82f, s * 0.78f)
            lineTo(s * 0.18f, s * 0.78f)
            close()
        }
        drawPath(triangle, Brush.linearGradient(listOf(Accent, Color(0xFF6FA8FF))))
        val inner = Path().apply {
            moveTo(s * 0.38f, s * 0.38f)
            lineTo(s * 0.64f, s * 0.38f)
            lineTo(s * 0.42f, s * 0.56f)
            lineTo(s * 0.64f, s * 0.56f)
            lineTo(s * 0.64f, s * 0.64f)
            lineTo(s * 0.34f, s * 0.64f)
            lineTo(s * 0.56f, s * 0.46f)
            lineTo(s * 0.38f, s * 0.46f)
            close()
        }
        drawPath(inner, Color(0xFF040506))
    }
}

/** Slow orbital rings used on the onboarding and analysis screens. */
@Composable
fun OrbitalRings(progress: Float, modifier: Modifier = Modifier, color: Color = Accent) {
    val transition = rememberInfiniteTransition(label = "orbit")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Restart),
        label = "spin"
    )
    Canvas(modifier = modifier) {
        val s = size.minDimension
        val c = Offset(s / 2f, s / 2f)
        drawCircle(color.copy(alpha = 0.05f), s * 0.48f, c, style = Stroke(s * 0.012f))
        drawCircle(color.copy(alpha = 0.09f), s * 0.38f, c, style = Stroke(s * 0.008f))
        drawCircle(color.copy(alpha = 0.14f), s * 0.28f, c, style = Stroke(s * 0.006f))
        rotate(spin, pivot = c) {
            drawArc(
                brush = Brush.sweepGradient(listOf(Color.Transparent, color.copy(alpha = 0.9f), Color.Transparent)),
                startAngle = 0f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(s * 0.02f, s * 0.02f),
                size = Size(s * 0.96f, s * 0.96f),
                style = Stroke(width = s * 0.012f, cap = StrokeCap.Round)
            )
        }
        rotate(-spin * 1.7f, pivot = c) {
            drawArc(
                color = Color(0xFF6FA8FF).copy(alpha = 0.55f),
                startAngle = 200f,
                sweepAngle = 60f,
                useCenter = false,
                topLeft = Offset(s * 0.12f, s * 0.12f),
                size = Size(s * 0.76f, s * 0.76f),
                style = Stroke(width = s * 0.006f, cap = StrokeCap.Round)
            )
        }
        drawArc(
            color = color.copy(alpha = 0.85f),
            startAngle = -90f,
            sweepAngle = 360f * progress.coerceIn(0f, 1f),
            useCenter = false,
            topLeft = Offset(s * 0.30f, s * 0.30f),
            size = Size(s * 0.40f, s * 0.40f),
            style = Stroke(width = s * 0.012f, cap = StrokeCap.Round)
        )
    }
}

@Composable
fun SectionHeading(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
fun DividerSoft(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.08f), Color.Transparent)
                )
            )
    )
}

@Composable
fun TypingDots(color: Color = Accent, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "dots")
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    tween(620, delayMillis = i * 150),
                    RepeatMode.Reverse
                ),
                label = "dot$i"
            )
            Box(
                Modifier
                    .padding(horizontal = 1.5.dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = alpha))
            )
        }
    }
}

@Composable
fun ModelGlyphBadge(family: String, size: Dp = 36.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.34f))
            .background(PanelHigh)
            .border(1.dp, familyColor(family).copy(alpha = 0.20f), RoundedCornerShape(size * 0.34f)),
        contentAlignment = Alignment.Center
    ) {
        BrandMark(family, size * 0.78f)
    }
}

@Composable
fun LabelCaps(text: String, color: Color = TextTertiary) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.4.sp),
        color = color
    )
}

@Composable
fun EmptyPanelHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = TextTertiary,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Panel.copy(alpha = 0.6f))
            .padding(14.dp)
    )
}

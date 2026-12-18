package io.zephyr.local.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.zephyr.local.R
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.BackdropColors
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.IsDarkTheme
import io.zephyr.local.ui.theme.MoonBlue
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.theme.PickerEnd
import io.zephyr.local.ui.theme.PickerStart
import io.zephyr.local.ui.theme.StrokeSoft
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary
import io.zephyr.local.ui.theme.wash
import kotlin.math.roundToInt

/** Single shared screen backdrop: identical on onboarding, picker, chat, settings and store. */
val LumenBackdropBrush: Brush
    get() = Brush.verticalGradient(BackdropColors)

fun Modifier.lumenBackground(): Modifier = background(LumenBackdropBrush)

fun familyColor(family: String): Color = when (family) {
    "Qwen" -> Color(0xFF6B5CE7)        // Alibaba / Qwen violet
    "Llama" -> Color(0xFF0866FF)       // Meta blue
    "Phi" -> Color(0xFF0078D4)         // Microsoft blue
    "DeepSeek" -> Color(0xFF4D6BFE)    // DeepSeek blue
    "Gemma" -> Color(0xFF4285F4)       // Google blue
    "Mistral" -> Color(0xFFFF7000)     // Mistral orange
    "SmolLM" -> Color(0xFFFFC53D)      // Hugging Face yellow
    "Granite" -> Color(0xFF0F62FE)     // IBM blue
    "Hermes" -> Color(0xFFD4A017)      // Nous Research gold
    "Lumen" -> MoonBlue               // Lumen
    "Yi" -> Color(0xFF00A4EF)          // 01.AI cyan
    else -> Color(0xFF9CA3AF)
}

/** Brand-coloured gradient pair used only for the model mark background wash. */
fun familyGradient(family: String): List<Color> {
    val base = familyColor(family)
    return listOf(base.copy(alpha = 0.85f), base.copy(alpha = 0.55f))
}

/**
 * Liquid Glass surface: translucent layered tint, refraction caustics, bright
 * specular rim and a soft 3D shadow. The optional [animated] sheen sweeps a
 * highlight across the pane for hero surfaces (composer, popovers, onboarding).
 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    corner: Dp = 22.dp,
    borderColor: Color? = StrokeSoft,
    glow: Color? = null,
    overlay: Color? = null,
    animated: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(corner)
    val dark = IsDarkTheme
    val sheen: Float = if (animated) {
        val transition = rememberInfiniteTransition(label = "glassSheen")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(5600, easing = LinearEasing), RepeatMode.Restart),
            label = "glassSheenPos"
        )
        value
    } else {
        0.35f
    }
    val rim = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.34f else 0.85f),
            Color.White.copy(alpha = if (dark) 0.08f else 0.35f),
            (glow ?: borderColor ?: StrokeSoft).copy(alpha = if (dark) 0.22f else 0.30f),
            Color.White.copy(alpha = if (dark) 0.18f else 0.55f)
        )
    )
    Box(
        modifier = modifier
            .shadow(
                elevation = 18.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.32f),
                spotColor = Color.Black.copy(alpha = 0.42f)
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        PickerStart.copy(alpha = if (dark) 0.74f else 0.80f),
                        PickerEnd.copy(alpha = if (dark) 0.58f else 0.70f)
                    )
                )
            )
            .then(if (overlay != null) Modifier.background(overlay) else Modifier)
            .drawBehind {
                val w = size.width
                val h = size.height
                val span = maxOf(w, h).coerceAtLeast(1f)
                // Two soft caustic pools mimic light bending inside the glass.
                val topPool = Offset(w * 0.10f, -h * 0.08f)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = if (dark) 0.14f else 0.40f), Color.Transparent),
                        center = topPool,
                        radius = span * 0.62f
                    ),
                    radius = span * 0.62f,
                    center = topPool
                )
                val bottomPool = Offset(w * 0.92f, h * 1.05f)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf((glow ?: Accent).copy(alpha = if (dark) 0.16f else 0.12f), Color.Transparent),
                        center = bottomPool,
                        radius = span * 0.58f
                    ),
                    radius = span * 0.58f,
                    center = bottomPool
                )
                // Bright refraction band along the upper edge.
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = if (dark) 0.12f else 0.32f), Color.Transparent),
                        startY = 0f,
                        endY = h * 0.36f
                    ),
                    topLeft = Offset(0f, 0f),
                    size = Size(w, h * 0.36f),
                    cornerRadius = CornerRadius(corner.toPx())
                )
            }
            .border(1.dp, rim, shape)
            .then(
                if (glow != null) Modifier.border(1.2.dp, glow.copy(alpha = 0.24f), shape)
                else if (borderColor != null && borderColor != StrokeSoft) {
                    Modifier.border(1.dp, borderColor, shape)
                } else Modifier
            )
            .drawWithContent {
                drawContent()
                if (animated) {
                    val x = -size.width * 0.4f + size.width * 1.8f * sheen
                    drawLine(
                        brush = Brush.linearGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.14f), Color.Transparent),
                            start = Offset(x - 90f, 0f),
                            end = Offset(x + 90f, size.height)
                        ),
                        start = Offset(x - 90f, 0f),
                        end = Offset(x + 90f, size.height),
                        strokeWidth = 70.dp.toPx()
                    )
                }
            },
        content = content
    )
}

@Composable
fun SpringSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    corner: Dp = 20.dp,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .appleClickable(enabled = enabled, onClick = onClick),
        content = content
    )
}

/** Legacy gradient-bar helper removed: every progress indicator is circular now. */

/** Percentage label that counts smoothly instead of snapping between values. */
@Composable
fun AnimatedPercent(
    progress: Float,
    color: Color = TextPrimary,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleLarge,
    suffix: String = "%",
    modifier: Modifier = Modifier
) {
    val target = (progress.coerceIn(0f, 1f) * 100f).roundToInt()
    val value by animateIntAsState(
        targetValue = target,
        animationSpec = tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "percent"
    )
    val suffixSize = (style.fontSize.value * 0.44f).sp
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        Text("$value", style = style, color = color)
        if (suffix.isNotEmpty()) {
            Text(
                suffix,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = suffixSize,
                    lineHeight = suffixSize
                ),
                color = color.copy(alpha = 0.7f),
                modifier = Modifier.padding(bottom = 4.dp, start = 2.dp)
            )
        }
    }
}

@Composable
fun StatPill(
    text: String,
    color: Color = TextSecondary,
    background: Color = wash(0.05f),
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
    background: Color = wash(0.055f),
    size: Dp = 38.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .border(1.dp, wash(0.08f), CircleShape)
            .appleClickable(enabled = true, glowColor = tint, grow = 4.dp, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(size * 0.48f))
    }
}

/**
 * Brand mark for a model family: a soft gradient puck with the vendor's locally bundled
 * vector glyph on top. Nothing is fetched at runtime — the drawables ship in res/drawable.
 *
 * Families without a bundled mark (Yi / 01.AI, Hermes / Nous Research) fall back to a
 * deliberate monogram, and Lumen keeps the app's own glyph.
 */
@Composable
fun BrandMark(family: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val brand = familyColor(family)
    val glyph = brandRes(family)
    val monogram = brandMonogram(family)
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        if (family == "Lumen") {
            LumenGlyph(size * 0.66f)
        } else {
            Canvas(modifier = Modifier.size(size)) {
                val s = this.size.minDimension
                val center = Offset(s / 2f, s / 2f)
                // Soft brand-tinted disc: colour comes from the vendor, not from the UI accent.
                drawCircle(
                    brush = Brush.linearGradient(
                        listOf(brand.copy(alpha = 0.24f), brand.copy(alpha = 0.12f)),
                        start = Offset(0f, 0f),
                        end = Offset(s, s)
                    ),
                    radius = s / 2f,
                    center = center
                )
                drawCircle(
                    color = brand.copy(alpha = 0.42f),
                    radius = s * 0.482f,
                    center = center,
                    style = Stroke(width = s * 0.025f)
                )
            }
            when {
                glyph != null -> Image(
                    painter = painterResource(glyph),
                    contentDescription = null,
                    // Real vendor colours from the bundled vector, never tinted.
                    modifier = Modifier.size(size * 0.60f)
                )
                else -> Text(
                    text = monogram,
                    color = brand,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size.value * (if (monogram.length > 1) 0.34f else 0.42f)).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

@Composable
fun LumenGlyph(size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        drawLumenGlyph(0f)
    }
}

/** Just the blue Lumen moon, without the soft glow. */
@Composable
fun MoonGlyph(size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        drawLumenGlyph(0f)
    }
}

@Composable
fun LumenMark(size: Dp = 72.dp, modifier: Modifier = Modifier, spin: Boolean = false) {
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
            drawLumenGlyph(if (spin) angle else 0f)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLumenGlyph(rotation: Float) {
    val s = size.minDimension
    val c = Offset(s / 2f, s / 2f)
    rotate(rotation, pivot = c) {
        // Lumen: exactly one blue crescent moon. No glow disc, no inner disc,
        // no second ring and no dot — identical to the launcher icon.
        val outer = Path().apply { addOval(Rect(center = c, radius = s * 0.34f)) }
        val cut = Path().apply {
            addOval(Rect(center = Offset(s * 0.625f, s * 0.395f), radius = s * 0.30f))
        }
        val crescent = Path().apply { op(outer, cut, PathOperation.Difference) }
        drawPath(crescent, MoonBlue)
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
                color = Accent.copy(alpha = 0.55f),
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
                    listOf(Color.Transparent, wash(0.08f), Color.Transparent)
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
            .background(PanelHigh),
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

/**
 * Locally bundled vendor mark for a model family, as a 24x24 vector drawable.
 *
 * Every entry is a Simple Icons (CC0) path converted into res/drawable, so the UI never
 * fetches artwork at runtime. Keeping the mapping in one place makes it obvious which
 * families have a real mark; `null` means "draw a monogram instead".
 */
private fun brandRes(family: String): Int? = when (family) {
    "Qwen" -> R.drawable.ic_brand_qwen          // Alibaba Cloud
    "Llama" -> R.drawable.ic_brand_llama        // Meta
    "Phi" -> R.drawable.ic_brand_phi            // Microsoft
    "DeepSeek" -> R.drawable.ic_brand_deepseek  // DeepSeek
    "Gemma" -> R.drawable.ic_brand_gemma        // Google
    "Mistral" -> R.drawable.ic_brand_mistral    // Mistral AI
    "SmolLM" -> R.drawable.ic_brand_smollm      // Hugging Face
    "Granite" -> R.drawable.ic_brand_granite    // IBM
    else -> null                                // Yi, Hermes, anything new -> monogram
}

/**
 * Deliberate 1–2 character monogram for families without a bundled mark:
 * "Yi" -> "Yi", "Hermes" -> "He", "Nous Research" -> "NR".
 */
private fun brandMonogram(family: String): String {
    val words = family.trim().split(' ', '-', '_', '.').filter { it.isNotEmpty() }
    if (words.isEmpty()) return "?"
    if (words.size >= 2) {
        return words.take(2).joinToString("") { it.first().uppercase() }
    }
    val word = words.first()
    return word.take(1).uppercase() + word.drop(1).take(1)
}

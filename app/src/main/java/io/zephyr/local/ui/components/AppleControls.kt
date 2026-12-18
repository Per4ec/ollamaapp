package io.zephyr.local.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.IsDarkTheme
import io.zephyr.local.ui.theme.PickerEnd
import io.zephyr.local.ui.theme.PickerStart
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.wash

/**
 * Apple-style press physics for every interactive control:
 *  - the control grows slightly under the finger;
 *  - a soft radial highlight appears exactly at the touch point;
 *  - while the finger moves the control leans/pulls toward it with a subtle 3D tilt;
 *  - releasing returns with a light spring instead of a hard snap.
 *
 * Apply after the shape clip so the highlight stays inside rounded corners.
 * Works alongside regular `clickable` semantics (ripple is suppressed).
 */
@Composable
fun Modifier.appleClickable(
    enabled: Boolean = true,
    glowColor: Color = Accent,
    grow: Dp = 5.dp,
    lean: Boolean = true,
    hapticOnPress: Boolean = false,
    onClick: () -> Unit
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var pressed by remember { mutableStateOf(false) }
    var touch by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val press by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 540f),
        label = "applePress"
    )
    val maxGrow = with(density) { grow.toPx() }
    val maxLean = with(density) { 7.dp.toPx() }

    return this
        .onSizeChanged { size = it }
        .graphicsLayer {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val dx = if (size.width > 0) ((touch.x - cx) / cx).coerceIn(-1f, 1f) else 0f
            val dy = if (size.height > 0) ((touch.y - cy) / cy).coerceIn(-1f, 1f) else 0f
            val minDim = minOf(size.width, size.height).toFloat().coerceAtLeast(1f)
            val growScale = 1f + (maxGrow / minDim) * press
            scaleX = growScale
            scaleY = growScale
            translationX = dx * maxLean * press
            translationY = dy * maxLean * press
            rotationZ = if (lean) dx * 2.2f * press else 0f
            rotationX = if (lean) -dy * 6.5f * press else 0f
            rotationY = if (lean) dx * 6.5f * press else 0f
            cameraDistance = 14f * density.density
        }
        .drawWithContent {
            drawContent()
            if (press > 0.01f) {
                val center = if (touch == Offset.Zero) this.center else touch
                val radius = maxOf(size.width, size.height).toFloat() * 0.78f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glowColor.copy(alpha = 0.30f * press),
                            glowColor.copy(alpha = 0.10f * press),
                            Color.Transparent
                        ),
                        center = center,
                        radius = radius.coerceAtLeast(1f)
                    ),
                    radius = radius,
                    center = center
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.16f * press),
                    radius = minOf(size.width, size.height).toFloat() * 0.26f * press,
                    center = center
                )
            }
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.lastOrNull() ?: continue
                    if (change.pressed) {
                        if (!change.previousPressed) {
                            touch = change.position
                            pressed = true
                            if (hapticOnPress) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        } else if (pressed) {
                            touch = change.position
                        }
                    } else if (pressed) {
                        pressed = false
                    }
                }
            }
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

/** Filled or tinted capsule button with the shared Apple press behaviour. */
@Composable
fun AppleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true,
    accent: Color = Accent,
    ink: Color = AccentInk,
    corner: Dp = 18.dp,
    leading: (@Composable () -> Unit)? = null
) {
    val shape = RoundedCornerShape(corner)
    val bg = if (primary) accent else wash(0.07f)
    val fg = when {
        !enabled -> TextPrimary.copy(alpha = 0.38f)
        primary -> ink
        else -> TextPrimary
    }
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (enabled) bg else wash(0.05f))
            .border(
                1.dp,
                if (primary) Color.White.copy(alpha = 0.18f) else wash(0.10f),
                shape
            )
            .appleClickable(
                enabled = enabled,
                glowColor = if (primary) Color.White else accent,
                onClick = onClick
            )
            .padding(horizontal = 18.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = fg
        )
    }
}

/**
 * Liquid Glass material: layered translucent tint, caustic pools, bright
 * specular rim, optional sweeping sheen and a soft 3D drop shadow. Inflates with
 * a refraction-like highlight along the top edge so panels, popovers, cards and
 * the composer read as curved glass rather than flat boxes.
 */
@Composable
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(24.dp),
    corner: Dp = 24.dp,
    glow: Color = Accent,
    tintTop: Color = PickerStart,
    tintBottom: Color = PickerEnd,
    borderColor: Color = Color.Transparent,
    elevation: Dp = 16.dp,
    sheen: Boolean = true
): Modifier {
    val dark = IsDarkTheme
    val transition = rememberInfiniteTransition(label = "glassSheen")
    val sheenPos by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "glassSheenPos"
    )
    val rim = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.36f else 0.90f),
            Color.White.copy(alpha = if (dark) 0.08f else 0.32f),
            glow.copy(alpha = if (dark) 0.20f else 0.26f),
            Color.White.copy(alpha = if (dark) 0.18f else 0.55f)
        )
    )
    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.34f),
            spotColor = glow.copy(alpha = 0.22f)
        )
        .clip(shape)
        .background(
            Brush.verticalGradient(
                listOf(
                    tintTop.copy(alpha = if (dark) 0.84f else 0.88f),
                    tintBottom.copy(alpha = if (dark) 0.70f else 0.78f)
                )
            )
        )
        .drawBehind {
            val w = size.width
            val h = size.height
            val span = maxOf(w, h).coerceAtLeast(1f)
            val topPool = Offset(w * 0.12f, -h * 0.10f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color.White.copy(alpha = if (dark) 0.15f else 0.42f), Color.Transparent),
                    center = topPool,
                    radius = span * 0.62f
                ),
                radius = span * 0.62f,
                center = topPool
            )
            val bottomPool = Offset(w * 0.92f, h * 1.06f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(glow.copy(alpha = if (dark) 0.18f else 0.13f), Color.Transparent),
                    center = bottomPool,
                    radius = span * 0.58f
                ),
                radius = span * 0.58f,
                center = bottomPool
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = if (dark) 0.13f else 0.34f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.36f
                ),
                topLeft = Offset.Zero,
                size = Size(w, h * 0.36f),
                cornerRadius = CornerRadius(corner.toPx())
            )
            if (sheen) {
                val x = -w * 0.45f + w * 1.9f * sheenPos
                drawLine(
                    brush = Brush.linearGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = if (dark) 0.12f else 0.30f), Color.Transparent),
                        start = Offset(x - 80f, 0f),
                        end = Offset(x + 80f, h)
                    ),
                    start = Offset(x - 80f, 0f),
                    end = Offset(x + 80f, h),
                    strokeWidth = 58.dp.toPx()
                )
            }
        }
        .border(1.dp, rim, shape)
        .then(
            if (borderColor != Color.Transparent) Modifier.border(1.dp, borderColor, shape)
            else Modifier
        )
}

/** Compact circular progress ring for statues, cards and toolbars — no linear bars anywhere. */
@Composable
fun CircleProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    stroke: Dp = 2.4.dp,
    color: Color = Accent,
    track: Color = wash(0.12f)
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 1f, stiffness = 150f),
        label = "circleProgress"
    )
    Canvas(modifier.size(size)) {
        val strokePx = stroke.toPx()
        val radius = (this.size.minDimension - strokePx) / 2f
        drawCircle(
            color = track,
            radius = radius,
            style = Stroke(strokePx)
        )
        if (animated > 0.001f) {
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 360f * animated,
                useCenter = false,
                topLeft = Offset(
                    (this.size.width - radius * 2f) / 2f,
                    (this.size.height - radius * 2f) / 2f
                ),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(strokePx, cap = StrokeCap.Round)
            )
        }
    }
}

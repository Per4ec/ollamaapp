package io.zephyr.local.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.zephyr.local.ui.theme.Ink
import io.zephyr.local.ui.theme.MoteColor
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** One drifting mote of the Lumen sky. Velocities are fractions of the screen per second. */
private class Mote(
    val bx: Float,
    val by: Float,
    val depth: Float,
    val radius: Float,
    val baseAlpha: Float,
    val phase: Float,
    val vx: Float,
    val vy: Float,
    val twinkle: Float
)

internal data class Ripple(val center: Offset, val startedAt: Long)

/**
 * Shared interaction state for the stardust sky. The root layout feeds it raw
 * pointer events; the sky turns them into ripples and a press-and-hold gravity
 * well. Nothing here consumes input.
 */
class StardustState {
    internal val ripples = mutableStateListOf<Ripple>()
    internal var hold by mutableStateOf<Offset?>(null)
    internal var frame by mutableLongStateOf(0L)
    internal var pressStart by mutableLongStateOf(0L)
}

/** Observes every pointer event in the window without consuming it. */
fun Modifier.stardustTouch(state: StardustState): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.lastOrNull() ?: continue
            val pos = change.position
            when {
                change.pressed && !change.previousPressed -> {
                    state.pressStart = event.changes.first().uptimeMillis
                    state.ripples += Ripple(pos, event.changes.first().uptimeMillis)
                    if (state.ripples.size > 8) state.ripples.removeAt(0)
                    state.hold = pos
                }
                change.pressed -> state.hold = pos
                else -> state.hold = null
            }
        }
    }
}

/**
 * "Stardust" backdrop: soft white motes at different depths that drift upwards
 * forever, wrap around, twinkle, react to the accelerometer, and are pushed by
 * taps or attracted by a long press. It is the one sky shared by every screen.
 *
 * Animation pauses only when the system animation scale is zero. Battery saver
 * simply reduces the number of stars. During token generation the sky drops to
 * 30 fps and a smaller field so it can never compete with inference.
 */
@Composable
fun LumenSky(
    touch: StardustState,
    calm: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    val scaleAllowed = remember(context) { animatorScale(context) > 0f }
    var batterySaver by remember(context) { mutableStateOf(power?.isPowerSaveMode == true) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                batterySaver = power?.isPowerSaveMode == true
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        val registered = runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }
    val lifecycle = LocalLifecycleOwner.current
    var resumed by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> resumed = false
                else -> Unit
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }

    var tiltX by remember { mutableFloatStateOf(0f) }
    var tiltY by remember { mutableFloatStateOf(0f) }
    DisposableEffect(resumed, scaleAllowed) {
        if (!resumed || !scaleAllowed) return@DisposableEffect onDispose {}
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (manager == null || sensor == null) return@DisposableEffect onDispose {}
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0].coerceIn(-9f, 9f)
                val y = event.values[1].coerceIn(-9f, 9f)
                tiltX = tiltX * 0.88f + (x / 9f) * 0.12f
                tiltY = tiltY * 0.88f + (y / 9f) * 0.12f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { manager.unregisterListener(listener) }
    }

    val count = when {
        calm -> 58
        batterySaver -> 74
        else -> 136
    }
    val motes = remember(count) { makeMotes(count) }

    val animate = resumed && scaleAllowed
    LaunchedEffect(animate, calm) {
        if (!animate) return@LaunchedEffect
        val interval = if (calm) 33_000_000L else 16_000_000L
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last == 0L || now - last >= interval) {
                    last = now
                    touch.frame = now
                    val cutoff = now - 1_400_000_000L
                    if (touch.ripples.isNotEmpty() && touch.ripples.first().startedAt < cutoff) {
                        touch.ripples.removeAll { it.startedAt < cutoff }
                    }
                }
            }
        }
    }

    Box(modifier.fillMaxSize().background(Ink)) {
        Canvas(Modifier.fillMaxSize()) {
            val now = touch.frame
            val t = now / 1_000_000_000f
            drawMotes(motes, touch, t, tiltX, tiltY, calm)
        }
    }
}

private fun makeMotes(count: Int): List<Mote> {
    val random = Random(0x4120)
    return List(count) {
        val depth = 0.18f + random.nextFloat() * 0.82f
        // Far stars drift a few px/s, near ones ~15-20 px/s on a 1080p panel.
        val speed = 0.0016f + depth * 0.0135f
        val angle = -1.5708f + (random.nextFloat() - 0.5f) * 0.55f
        Mote(
            bx = random.nextFloat(),
            by = random.nextFloat(),
            depth = depth,
            radius = 0.55f + random.nextFloat() * 1.6f,
            baseAlpha = 0.07f + random.nextFloat() * 0.38f,
            phase = random.nextFloat() * 6.2832f,
            vx = cos(angle) * speed,
            vy = sin(angle) * speed,
            twinkle = 0.2f + random.nextFloat() * 0.8f
        )
    }
}

private fun DrawScope.drawMotes(
    motes: List<Mote>,
    touch: StardustState,
    t: Float,
    tiltX: Float,
    tiltY: Float,
    calm: Boolean
) {
    val hold = touch.hold
    val now = touch.frame
    val rippleCount = touch.ripples.size
    for (index in 0 until motes.size) {
        val mote = motes[index]
        val depth = mote.depth
        // Continuous wrap-around drift: base position + velocity × time.
        var fx = mote.bx + mote.vx * t
        var fy = mote.by + mote.vy * t
        fx -= kotlin.math.floor(fx)
        fy -= kotlin.math.floor(fy)
        var x = fx * size.width
        var y = fy * size.height

        // Fine parallax and a tiny organic wobble keep the field alive.
        x += (sin(t * 0.22f + mote.phase) * 4.5f + tiltX * 22f) * depth
        y += (cos(t * 0.18f + mote.phase) * 3.5f + tiltY * 18f) * depth

        var glow = 0f
        for (r in 0 until rippleCount) {
            val ripple = touch.ripples[r]
            val age = (now - ripple.startedAt) / 1_000_000_000f
            if (age < 0f || age > 1.6f) continue
            val radius = age * 320f
            val dx = x - ripple.center.x
            val dy = y - ripple.center.y
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.001f)
            val band = (dist - radius) / 70f
            val force = exp(-(band * band).toDouble()).toFloat() * (1f - age / 1.6f) * 34f
            if (force > 0.2f) {
                x += dx / dist * force
                y += dy / dist * force
            }
        }

        if (hold != null) {
            val dx = hold.x - x
            val dy = hold.y - y
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val range = size.minDimension * 0.34f
            if (dist < range && dist > 1f) {
                val pull = (1f - dist / range) * 12f * depth
                x += dx / dist * pull
                y += dy / dist * pull
                glow = (1f - dist / range).coerceIn(0f, 1f) * 0.55f
            }
        }

        val twinkle = if (calm) 0.72f else 0.78f + 0.22f * sin(t * mote.twinkle * 2f + mote.phase)
        val alpha = (mote.baseAlpha * twinkle + glow).coerceIn(0f, 1f)
        val radius = (mote.radius * density) * (0.8f + depth * 0.8f + glow * 1.2f)
        if (glow > 0.02f) {
            drawCircle(
                color = MoteColor.copy(alpha = glow * 0.18f),
                radius = radius * 3.2f,
                center = Offset(x, y)
            )
        }
        drawCircle(
            color = MoteColor.copy(alpha = alpha),
            radius = radius,
            center = Offset(x, y)
        )
    }
}

/** Only the system animation-scale switch is allowed to freeze the sky. */
fun animatorScale(context: Context): Float = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
}.getOrDefault(1f)

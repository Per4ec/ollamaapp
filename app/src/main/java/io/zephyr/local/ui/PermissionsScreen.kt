package io.zephyr.local.ui

import io.zephyr.local.ui.theme.PanelHigh
import io.zephyr.local.ui.components.liquidGlass
import io.zephyr.local.ui.components.appleClickable
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.zephyr.local.ui.theme.Accent
import io.zephyr.local.ui.theme.wash
import io.zephyr.local.ui.theme.AccentInk
import io.zephyr.local.ui.theme.Panel
import io.zephyr.local.ui.theme.TextPrimary
import io.zephyr.local.ui.theme.TextSecondary
import io.zephyr.local.ui.theme.TextTertiary

internal fun notificationGranted(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED

internal fun preferredMediaPermission(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE

internal fun mediaGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, preferredMediaPermission()) == PackageManager.PERMISSION_GRANTED

internal fun batteryGranted(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
        ?.isIgnoringBatteryOptimizations(context.packageName) == true

internal fun openBatteryPage(context: Context) {
    val direct = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}")
    )
    runCatching { context.startActivity(direct) }.onFailure {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}

/**
 * One permissions page, shown once after the splash and before any model download.
 * Three rows, each individually requestable, plus one button that walks them in
 * order: notifications → media → battery. Continue is always available.
 */
@Composable
fun PermissionsScreen(
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var allRun by remember { mutableStateOf(false) }
    var pendingStep by remember { mutableIntStateOf(0) }
    var batteryAsked by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }

    fun finish() {
        if (advanced) return
        advanced = true
        onDone()
    }

    val notifOk = remember(tick) { notificationGranted(context) }
    val mediaOk = remember(tick) { mediaGranted(context) }
    val batteryOk = remember(tick) { batteryGranted(context) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        tick++
        if (allRun) pendingStep = if (!mediaGranted(context)) 2 else if (!batteryGranted(context)) 3 else 4
    }
    val mediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        tick++
        if (allRun) pendingStep = if (!batteryGranted(context)) 3 else 4
    }

    fun requestAll() {
        allRun = true
        batteryAsked = false
        pendingStep = when {
            Build.VERSION.SDK_INT >= 33 && !notificationGranted(context) -> 1
            !mediaGranted(context) -> 2
            !batteryGranted(context) -> 3
            else -> 4
        }
    }

    LaunchedEffect(pendingStep) {
        when (pendingStep) {
            1 -> notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            2 -> mediaLauncher.launch(preferredMediaPermission())
            3 -> {
                batteryAsked = true
                openBatteryPage(context)
            }
            4 -> {
                // The «Разрешить всё» walk is finished: continue automatically
                // instead of parking the user on a page they already answered.
                allRun = false
                finish()
            }
        }
    }

    // Everything already granted (or granted one by one): no reason to keep
    // showing the checklist.
    LaunchedEffect(notifOk, mediaOk, batteryOk) {
        if (notifOk && mediaOk && batteryOk && !advanced) {
            kotlinx.coroutines.delay(220)
            finish()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                tick++
                if (allRun && pendingStep == 3 && batteryAsked) pendingStep = 4
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "Разрешения",
                style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.SemiBold),
                color = TextPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Три коротких доступа — и Lumen готов к работе.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextTertiary
            )
            Spacer(Modifier.height(26.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (Build.VERSION.SDK_INT >= 33) {
                    PermissionRow(
                        title = "Уведомления",
                        subtitle = "Прогресс загрузки модели в фоне",
                        granted = notifOk,
                        onClick = {
                            if (!notifOk) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        }
                                    )
                                }
                            }
                        }
                    )
                }
                PermissionRow(
                    title = "Работа в фоне",
                    subtitle = "Android не выгрузит модель во время ответа",
                    granted = batteryOk,
                    onClick = {
                        if (batteryOk) {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            }
                        } else {
                            batteryAsked = true
                            openBatteryPage(context)
                        }
                    }
                )
                PermissionRow(
                    title = "Файлы и медиа",
                    subtitle = "Импорт фото и документов в чат",
                    granted = mediaOk,
                    onClick = {
                        if (!mediaOk) mediaLauncher.launch(preferredMediaPermission())
                        else runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(Uri.parse("package:${context.packageName}"))
                            )
                        }
                    }
                )
            }

            Spacer(Modifier.height(24.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (allRun) wash(0.10f) else Accent)
                    .appleClickable(enabled = !allRun, glowColor = AccentInk) { requestAll() }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (allRun) "Запрашиваю…" else "Разрешить всё",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (allRun) TextSecondary else AccentInk
                )
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .appleClickable(onClick = onDone)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Продолжить", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Можно изменить позже в Настройках.",
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(
                shape = RoundedCornerShape(18.dp),
                corner = 18.dp,
                tintTop = PanelHigh,
                tintBottom = Panel,
                elevation = 5.dp,
                sheen = false
            )
            .appleClickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            if (granted) "Разрешено" else "Не разрешено",
            style = MaterialTheme.typography.labelSmall,
            color = if (granted) Accent else TextTertiary,
            modifier = Modifier
                .clip(CircleShape)
                .background(
                    if (granted) Accent.copy(alpha = 0.10f) else wash(0.04f)
                )
                .padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

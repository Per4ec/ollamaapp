package io.zephyr.local.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.zephyr.local.MainActivity
import io.zephyr.local.ZephyrApp
import io.zephyr.local.data.DownloadProgress
import io.zephyr.local.data.DownloadStatus
import io.zephyr.local.data.ModelCatalog
import io.zephyr.local.data.formatBytes
import io.zephyr.local.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground-сервис загрузки моделей (тип dataSync).
 *
 * Пока идёт скачивание — держит уведомление с прогрессом (сколько скачано,
 * сколько осталось, процент) и partial wake lock, чтобы загрузка продолжалась
 * при свёрнутом приложении и заблокированном экране.
 * Как только активных загрузок нет — снимает уведомление и останавливается.
 */
class DownloadService : android.app.Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var observing = false
    private var foreground = false
    private var lastNotifyAt = 0L
    private var idleSince: Long? = null

    override fun onCreate() {
        super.onCreate()
        AppLog.lifecycle("DownloadService", "onCreate")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foreground) {
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(null),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
                foreground = true
                AppLog.log("DownloadService", "foreground-уведомление показано")
            } catch (t: Throwable) {
                // Например, ForegroundServiceStartNotAllowedException из фонового состояния.
                AppLog.log("DownloadService", "startForeground не удался — продолжаю без уведомления", t)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (!observing) {
            observing = true
            val downloader = (application as ZephyrApp).container.downloader
            scope.launch {
                runCatching {
                    downloader.states.collect { states -> onStates(states) }
                }.onFailure { AppLog.log("DownloadService", "наблюдение прервано", it) }
            }
        }
        return START_NOT_STICKY
    }

    private fun onStates(states: Map<String, DownloadProgress>) {
        val active = states.values.filter { it.isActive }
        val now = System.currentTimeMillis()
        if (active.isNotEmpty()) {
            idleSince = null
            acquireWakeLock()
            if (now - lastNotifyAt >= NOTIFY_INTERVAL_MS) {
                lastNotifyAt = now
                updateNotification(active)
            }
        } else {
            // Небольшая задержка, чтобы не мигать при старте/перезапуске сервиса.
            if (idleSince == null) idleSince = now
            if (now - (idleSince ?: now) >= IDLE_GRACE_MS) {
                AppLog.log("DownloadService", "активных загрузок нет — уведомление снято")
                runCatching {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                }
                foreground = false
                releaseWakeLock()
                stopSelf()
            }
        }
    }

    private fun updateNotification(active: List<DownloadProgress>) {
        runCatching {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(active))
        }.onFailure { AppLog.log("DownloadService", "notify failed", it) }
    }

    private fun buildNotification(active: List<DownloadProgress>?): Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Загрузка моделей",
                NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) }
            manager.createNotificationChannel(channel)
        }

        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)

        val primary = active?.firstOrNull()
        if (primary == null) {
            builder
                .setContentTitle("Загрузка модели")
                .setContentText("Соединяюсь с Hugging Face…")
                .setProgress(0, 0, true)
        } else {
            val name = ModelCatalog.find(primary.modelId)?.name ?: primary.modelId
            if (primary.status == DownloadStatus.VERIFYING) {
                builder
                    .setContentTitle("Проверяю SHA-256 · $name")
                    .setContentText("${formatBytes(primary.downloaded)} из ${formatBytes(primary.total)}")
                    .setProgress(0, 0, true)
            } else {
                val percent = (primary.fraction * 100).toInt()
                val line = buildString {
                    append(percent).append("% · скачано ")
                    append(formatBytes(primary.downloaded))
                    append(" из ").append(formatBytes(primary.total))
                    append(" · осталось ").append(formatBytes(primary.remainingBytes))
                }
                builder
                    .setContentTitle("Загрузка · $name")
                    .setContentText(line)
                    .setProgress(1000, (primary.fraction * 1000).toInt(), false)
                if (active.size > 1) {
                    builder.setSubText("Ещё моделей в очереди: ${active.size - 1}")
                }
            }
        }
        return builder.build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "zephyr:model-download").apply {
                setReferenceCounted(false)
                acquire()
            }
            AppLog.log("DownloadService", "wake lock взят — загрузка не прервётся в фоне")
        }.onFailure { AppLog.log("DownloadService", "wake lock недоступен", it) }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
    }

    override fun onDestroy() {
        AppLog.lifecycle("DownloadService", "onDestroy")
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "zephyr_downloads"
        private const val NOTIFICATION_ID = 4201
        private const val NOTIFY_INTERVAL_MS = 500L
        private const val IDLE_GRACE_MS = 2000L

        /** Запускает сервис (идемпотентно). Вызывается при старте каждой загрузки. */
        fun ensureStarted(context: Context) {
            val intent = Intent(context.applicationContext, DownloadService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                AppLog.log("DownloadService", "сервис не запустился из текущего состояния", it)
            }
        }
    }
}

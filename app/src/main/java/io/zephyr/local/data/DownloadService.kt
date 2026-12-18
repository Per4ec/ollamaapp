package io.zephyr.local.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.zephyr.local.MainActivity
import io.zephyr.local.R

/**
 * Everything the foreground notification needs, computed once by
 * [ModelDownloader] so the service never touches download state directly.
 *
 * The downloader owns the numbers (it sums them over every active model) and
 * pushes a fresh snapshot on each publish; the service only renders it.
 */
data class DownloadNotice(
    val title: String,
    val percent: Int,
    val downloaded: Long,
    val total: Long,
    val speedBps: Long,
    val etaSeconds: Long,
    val verifying: Boolean = false,
    val stalled: Boolean = false,
    val activeCount: Int = 1
)

/**
 * Keeps model downloads alive while the app is in the background: a low-importance
 * dataSync foreground service with a progress notification. Started by
 * [ModelDownloader] when the first download becomes active, stopped by itself as
 * soon as it has nothing left to show.
 *
 * The transfer itself still runs in the downloader's coroutine scope; the service
 * only owns the notification and the process importance that keeps the scope
 * alive. [setNotice] is a plain volatile hand-off because both live in the same
 * process — no binder, no Intent extras, no serialization.
 */
class DownloadService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastRendered: DownloadNotice? = null
    private var foregroundStarted = false

    /** Full-colour Lumen launcher icon for the expanded notification shade. */
    private val largeAppIcon: Bitmap? by lazy {
        runCatching {
            val drawable = ContextCompat.getDrawable(this, R.mipmap.ic_launcher) ?: return@runCatching null
            val size = 144
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            bitmap
        }.getOrNull()
    }

    private val ticker = object : Runnable {
        override fun run() {
            val notice = pendingNotice
            if (notice == null) {
                stopSelf()
                return
            }
            render(notice)
            handler.removeCallbacks(this)
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notice = pendingNotice ?: DownloadNotice(
            title = "Загрузка моделей",
            percent = 0,
            downloaded = 0L,
            total = 0L,
            speedBps = 0L,
            etaSeconds = 0L
        )
        if (!startInForeground(build(notice))) {
            // Android 14 throws when the type/permission is missing. Never take the
            // download down with it — give up on the notification and let the
            // transfer continue inside the app process.
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    private fun render(notice: DownloadNotice) {
        if (notice == lastRendered && foregroundStarted) return
        lastRendered = notice
        val notification = build(notice)
        if (!foregroundStarted) {
            startInForeground(notification)
            return
        }
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification) }
            .onFailure { AppLog.log("[Net] notify failed: ${it.message}") }
    }

    private fun startInForeground(notification: Notification): Boolean {
        if (foregroundStarted) return true
        val ok = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } catch (t: Throwable) {
                    AppLog.log("[Net] dataSync|specialUse rejected (${t.message}), trying dataSync")
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (t: Throwable) {
            AppLog.log("[Net] startForeground failed: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
        if (ok) foregroundStarted = true
        return ok
    }

    /**
     * Android 15+ limits dataSync foreground services to 6 hours per 24 h. When
     * the system calls this we degrade gracefully: drop the foreground state and
     * stop the service, while the downloader keeps transferring as long as the
     * process lives. The next start() re-arms the notification where allowed.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.log("[Net] foreground service timeout (type=$fgsType) — notification stopped, transfer continues")
        handler.removeCallbacks(ticker)
        foregroundStarted = false
        isRunning = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf(startId)
    }

    private fun build(notice: DownloadNotice): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val detail = "${notice.percent}% · ${formatGigabytes(notice.downloaded)} / " +
            "${formatGigabytes(notice.total)} ГБ"
        val status = when {
            notice.verifying -> "Проверяю SHA-256…"
            notice.stalled -> "соединение потеряно, переподключаюсь"
            notice.etaSeconds > 0L ->
                "${formatSpeed(notice.speedBps)} · осталось ${formatEta(notice.etaSeconds)}"
            else -> formatSpeed(notice.speedBps)
        }
        val title = if (notice.activeCount > 1) {
            "Загрузка моделей · ${notice.activeCount}"
        } else {
            notice.title
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_lumen)
            .apply { largeAppIcon?.let { setLargeIcon(it) } }
            .setContentTitle(title)
            .setContentText("$detail · $status")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$detail · $status"))
            .setContentIntent(openApp)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        // No linear progress bar in the shade: percent + speed live in the text.
        return builder.build()
    }

    companion object {

        private const val CHANNEL_ID = "lumen_model_downloads"
        private const val CHANNEL_NAME = "Lumen · загрузка моделей"
        private const val NOTIFICATION_ID = 0x5A17
        private const val TICK_MS = 500L

        @Volatile
        var isRunning: Boolean = false
            internal set

        @Volatile
        var pendingNotice: DownloadNotice? = null
            internal set

        /** Latest snapshot; called by [ModelDownloader] on every publish (<=2 Hz). */
        fun setNotice(notice: DownloadNotice?) {
            pendingNotice = notice
        }

        /** Starts (or reuses) the foreground service. Safe to call repeatedly. */
        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { AppLog.log("[Net] service start failed: ${it.message}") }
        }

        /** Clears the snapshot and asks the system to tear the service down. */
        fun stop(context: Context) {
            pendingNotice = null
            runCatching { context.stopService(Intent(context, DownloadService::class.java)) }
                .onFailure { AppLog.log("[Net] service stop failed: ${it.message}") }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Прогресс скачивания моделей в фоне"
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            runCatching { manager.createNotificationChannel(channel) }
                .onFailure { AppLog.log("[Net] channel failed: ${it.message}") }
        }
    }
}

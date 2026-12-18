package io.zephyr.local

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ComponentCallbacks2
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.zephyr.local.data.AppContainer
import io.zephyr.local.data.AppLog
import io.zephyr.local.data.NativeGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LumenApp : Application(), DefaultLifecycleObserver {

    lateinit var container: AppContainer
        private set

    @Volatile
    private var backgroundSince: Long = 0L

    override fun onCreate() {
        super<Application>.onCreate()
        AppLog.init(this)
        NativeGuard.init(this)
        NativeGuard.checkPrevious()
        logPreviousExit()
        AppLog.log("[Load] app start · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        logBuildInfo()
        installCrashHandler()
        container = AppContainer(this)
        AppLog.logStartup(container.hardware, container.prefs)

        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        // Background idle unload: after `idleUnloadMinutes` in background (default
        // 10, configurable in Settings) the weights are freed, so the phone gets
        // its RAM back. The model reloads on the next message.
        container.scope.launch {
            while (true) {
                delay(15_000L)
                val since = backgroundSince
                if (since <= 0L) continue
                if (!container.engine.isLoaded || container.engine.isBusy) continue
                val limitMs = container.prefs.idleUnloadMinutes * 60_000L
                if (System.currentTimeMillis() - since >= limitMs) {
                    AppLog.log("[Load] простой в фоне ${container.prefs.idleUnloadMinutes} мин — выгружаю модель из ОЗУ")
                    withContext(Dispatchers.IO) { runCatching { container.unload() } }
                }
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        backgroundSince = 0L
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundSince = System.currentTimeMillis()
    }

    override fun onTrimMemory(level: Int) {
        super<Application>.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            AppLog.log("[Load] onTrimMemory($level)" + if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) " — приложение ушло в фон" else " — нехватка памяти")
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE) {
            if (container.engine.isLoaded && !container.engine.isBusy) {
                AppLog.log("[Load] onTrimMemory($level): выгружаю модель из ОЗУ")
                Thread { runCatching { container.unload() } }.start()
            }
        }
    }

    /**
     * Android 11+ keeps a ring of process exit records. Logging the previous
     * reason at startup makes silent LMK kills and crashes visible in the app log.
     */
    private fun logPreviousExit() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val am = getSystemService(ActivityManager::class.java) ?: return
            val reasons = am.getHistoricalProcessExitReasons(packageName, 0, 3)
            if (reasons.isEmpty()) {
                AppLog.log("[Exit] прошлых завершений процесса нет")
                return
            }
            for (info in reasons) {
                val reason = when (info.reason) {
                    ApplicationExitInfo.REASON_EXIT_SELF -> "exit_self"
                    ApplicationExitInfo.REASON_SIGNALED -> "signal"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
                    ApplicationExitInfo.REASON_CRASH -> "crash"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash_native"
                    ApplicationExitInfo.REASON_ANR -> "anr"
                    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "init_failure"
                    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission_change"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "user_requested"
                    ApplicationExitInfo.REASON_USER_STOPPED -> "user_stopped"
                    ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency_died"
                    ApplicationExitInfo.REASON_OTHER -> "other"
                    ApplicationExitInfo.REASON_FREEZER -> "freezer"
                    else -> "reason_${info.reason}"
                }
                AppLog.log(
                    "[Exit] прошлый выход: $reason · status=${info.status} · signal=${info.status} · " +
                        "desc=${info.description ?: "-"} · время=${java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.US).format(java.util.Date(info.timestamp))}"
                )
            }
        }.onFailure { AppLog.log("[Exit] не удалось прочитать ApplicationExitInfo: ${it.message}") }
    }

    private fun logBuildInfo() {
        runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            AppLog.log(
                "[Load] сборка: $packageName · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · " +
                    "targetSdk=${info.applicationInfo?.targetSdkVersion} · " +
                    "minSdk=${info.applicationInfo?.minSdkVersion} · native=${Build.SUPPORTED_ABIS.firstOrNull()}"
            )
        }.onFailure {
            AppLog.log("[Load] сборка: $packageName · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                AppLog.error("[Crash] необработанное исключение в потоке ${thread.name}", error)
            }
            previous?.uncaughtException(thread, error)
        }
    }
}

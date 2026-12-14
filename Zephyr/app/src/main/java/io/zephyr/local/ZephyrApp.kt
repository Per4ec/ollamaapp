package io.zephyr.local

import android.app.Application
import io.zephyr.local.data.AppContainer
import io.zephyr.local.log.AppLog

class ZephyrApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Логирование и обработчик падений — самое первое, до любых других шагов.
        AppLog.init(this)
        AppLog.lifecycle("ZephyrApp", "onCreate")
        container = runCatching {
            AppContainer(this)
        }.getOrElse { t ->
            AppLog.log("ZephyrApp", "сбой инициализации контейнера", t)
            throw t
        }
    }
}

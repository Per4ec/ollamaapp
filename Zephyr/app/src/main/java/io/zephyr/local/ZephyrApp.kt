package io.zephyr.local

import android.app.Application
import io.zephyr.local.data.AppContainer

class ZephyrApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

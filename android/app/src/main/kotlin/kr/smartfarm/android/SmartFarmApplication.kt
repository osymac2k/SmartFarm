package kr.smartfarm.android

import android.app.Application
import kr.smartfarm.android.data.ServiceLocator

class SmartFarmApplication : Application() {

    lateinit var locator: ServiceLocator
        private set

    override fun onCreate() {
        super.onCreate()
        locator = ServiceLocator(this, enableLogging = BuildConfig.DEBUG)
    }
}

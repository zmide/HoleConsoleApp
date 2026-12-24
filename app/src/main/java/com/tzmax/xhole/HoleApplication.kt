package com.tzmax.xhole

import android.app.Application
import android.content.Context
import android.util.Log
import com.tzmax.xhole.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import rikka.sui.Sui

class HoleApplication : Application() {

    lateinit var container: AppContainer
        private set

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.shizukuBridgeManager.initialize()
        container.usbAdbBridgeManager.initialize()

        applicationScope.launch {
            runCatching {
                val migrated = container.legacyScriptMigrator.migrateIfNeeded()
                if (migrated > 0) {
                    Log.i(TAG, "Migrated $migrated legacy scripts into Room database")
                }
            }.onFailure { error ->
                Log.e(TAG, "Legacy script migration failed", error)
            }
        }
    }

    override fun onTerminate() {
        super.onTerminate()
        container.multiMonitorEngine.stop()
        container.monitorEngine.stop()
        container.wirelessAdbBridgeManager.release()
        container.usbAdbBridgeManager.release()
        container.shizukuBridgeManager.release()
    }

    companion object {
        private const val TAG = "HoleApplication"

        val isSui: Boolean = runCatching {
            Sui.init(BuildConfig.APPLICATION_ID)
        }.getOrDefault(false)

        fun from(context: Context): HoleApplication {
            return context.applicationContext as HoleApplication
        }
    }
}

package com.tzmax.xhole.di

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.tzmax.xhole.core.cdp.OkHttpCdpClient
import com.tzmax.xhole.core.monitor.DevToolsMonitorEngine
import com.tzmax.xhole.core.shizuku.ShizukuBridgeManager
import com.tzmax.xhole.data.db.HoleDatabase
import com.tzmax.xhole.data.migration.AndroidLegacyMigrationStateStore
import com.tzmax.xhole.data.migration.LegacyScriptMigrator
import com.tzmax.xhole.data.repository.ExecutionLogRepository
import com.tzmax.xhole.data.repository.ScriptRepository
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val gson: Gson = Gson()

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val database: HoleDatabase = HoleDatabase.create(appContext)

    val scriptRepository: ScriptRepository = ScriptRepository(database.scriptDao())

    val executionLogRepository: ExecutionLogRepository = ExecutionLogRepository(
        dao = database.executionLogDao(),
        maxRetentionRows = 500
    )

    val legacyScriptMigrator: LegacyScriptMigrator = LegacyScriptMigrator(
        stateStore = AndroidLegacyMigrationStateStore(appContext),
        scriptStore = scriptRepository,
        gson = gson
    )

    val cdpClient: OkHttpCdpClient = OkHttpCdpClient(
        okHttpClient = okHttpClient,
        gson = gson
    )

    val monitorEngine: DevToolsMonitorEngine = DevToolsMonitorEngine(
        cdpClient = cdpClient,
        scriptStore = scriptRepository,
        logStore = executionLogRepository
    )

    val shizukuBridgeManager: ShizukuBridgeManager = ShizukuBridgeManager(
        context = appContext,
        gson = gson
    )

    val settingsPrefs: SharedPreferences =
        appContext.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val SETTINGS_PREFS_NAME = "hole_settings"
    }
}

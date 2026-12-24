package com.tzmax.xhole.di

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.tzmax.userscript.UserScriptEngine
import com.tzmax.xhole.core.bridge.ActiveBridgeCoordinator
import com.tzmax.xhole.core.bridge.InstalledAppsProvider
import com.tzmax.xhole.core.bridge.WirelessAdbBridgeManager
import com.tzmax.xhole.core.bridge.WirelessPairingCoordinator
import com.tzmax.xhole.core.bridge.usb.UsbAdbBridgeManager
import com.tzmax.xhole.core.cdp.DocumentStartScriptBuilder
import com.tzmax.xhole.core.cdp.OkHttpCdpClient
import com.tzmax.xhole.core.monitor.DevToolsMonitorEngine
import com.tzmax.xhole.core.monitor.MultiEndpointMonitorEngine
import com.tzmax.xhole.core.shizuku.ShizukuBridgeManager
import com.tzmax.xhole.core.userscript.AndroidScriptHostActionHandler
import com.tzmax.xhole.core.userscript.OkHttpScriptHttpClient
import com.tzmax.xhole.core.userscript.OkHttpScriptResourceFetcher
import com.tzmax.xhole.core.userscript.RoomScriptAssetCache
import com.tzmax.xhole.core.userscript.RoomScriptValueStore
import com.tzmax.xhole.data.db.HoleDatabase
import com.tzmax.xhole.data.migration.AndroidLegacyMigrationStateStore
import com.tzmax.xhole.data.migration.LegacyScriptMigrator
import com.tzmax.xhole.data.repository.CustomEndpointRepository
import com.tzmax.xhole.data.repository.ExclusionRuleRepository
import com.tzmax.xhole.data.repository.ExecutionLogRepository
import com.tzmax.xhole.data.repository.PrefsMonitorPolicyRepository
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

    val settingsPrefs: SharedPreferences =
        appContext.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)

    val database: HoleDatabase = HoleDatabase.create(appContext)

    val scriptRepository: ScriptRepository = ScriptRepository(
        dao = database.scriptDao(),
        storageDao = database.scriptStorageDao()
    )

    val scriptValueStore: RoomScriptValueStore = RoomScriptValueStore(database.scriptStorageDao())

    val scriptAssetCache: RoomScriptAssetCache = RoomScriptAssetCache(database.scriptAssetCacheDao())

    val scriptHttpClient: OkHttpScriptHttpClient = OkHttpScriptHttpClient(okHttpClient)

    val scriptResourceFetcher: OkHttpScriptResourceFetcher = OkHttpScriptResourceFetcher(okHttpClient)

    val scriptHostActionHandler: AndroidScriptHostActionHandler =
        AndroidScriptHostActionHandler(appContext)

    val userScriptEngine: UserScriptEngine = UserScriptEngine(
        valueStore = scriptValueStore,
        httpClient = scriptHttpClient,
        resourceFetcher = scriptResourceFetcher,
        assetCache = scriptAssetCache,
        actionHandler = scriptHostActionHandler,
        legacyReportBindingName = DocumentStartScriptBuilder.REPORT_BINDING_NAME,
        scriptHandlerName = "HoleConsole",
        scriptHandlerVersion = "2.1.0"
    )

    val executionLogRepository: ExecutionLogRepository = ExecutionLogRepository(
        dao = database.executionLogDao(),
        maxRetentionRows = 500
    )

    val customEndpointRepository: CustomEndpointRepository =
        CustomEndpointRepository(database.customEndpointDao())

    val exclusionRuleRepository: ExclusionRuleRepository =
        ExclusionRuleRepository(database.exclusionRuleDao())

    val monitorPolicyRepository: PrefsMonitorPolicyRepository =
        PrefsMonitorPolicyRepository(settingsPrefs)

    val legacyScriptMigrator: LegacyScriptMigrator = LegacyScriptMigrator(
        stateStore = AndroidLegacyMigrationStateStore(appContext),
        scriptStore = scriptRepository,
        gson = gson
    )

    val cdpClient: OkHttpCdpClient = OkHttpCdpClient(
        okHttpClient = okHttpClient,
        gson = gson
    )

    val shizukuBridgeManager: ShizukuBridgeManager = ShizukuBridgeManager(
        context = appContext,
        gson = gson
    )

    val wirelessAdbBridgeManager: WirelessAdbBridgeManager = WirelessAdbBridgeManager(
        context = appContext
    )

    val usbAdbBridgeManager: UsbAdbBridgeManager = UsbAdbBridgeManager(
        context = appContext
    )

    val activeBridgeCoordinator: ActiveBridgeCoordinator = ActiveBridgeCoordinator(
        usbAdb = usbAdbBridgeManager,
        wirelessAdb = wirelessAdbBridgeManager,
        shizuku = shizukuBridgeManager
    )

    val installedAppsProvider: InstalledAppsProvider = InstalledAppsProvider(appContext)

    val monitorEngine: DevToolsMonitorEngine = DevToolsMonitorEngine(
        cdpClient = cdpClient,
        scriptStore = scriptRepository,
        logStore = executionLogRepository,
        userScriptEngine = userScriptEngine
    )

    val multiMonitorEngine: MultiEndpointMonitorEngine = MultiEndpointMonitorEngine(
        cdpClient = cdpClient,
        scriptStore = scriptRepository,
        logStore = executionLogRepository,
        customEndpointStore = customEndpointRepository,
        exclusionRuleStore = exclusionRuleRepository,
        policyStore = monitorPolicyRepository,
        bridgeProviderSelector = { activeBridgeCoordinator.getActiveProvider() },
        activeTargetKeySelector = { activeBridgeCoordinator.getActiveTargetKey() },
        isRemoteBridgeSelector = { activeBridgeCoordinator.isActiveTargetRemoteDevice() },
        appLabelResolver = { pkg -> installedAppsProvider.resolveAppLabel(pkg) },
        userScriptEngine = userScriptEngine,
        gson = gson
    ).also { engine ->
        usbAdbBridgeManager.setConnectionChangedListener {
            engine.triggerImmediateRefresh()
        }
    }

    val wirelessPairingCoordinator: WirelessPairingCoordinator = WirelessPairingCoordinator(
        pairFn = { host, port, code, fallbackHost ->
            wirelessAdbBridgeManager.pair(
                host = host,
                port = port,
                pairingCode = code,
                fallbackHost = fallbackHost
            )
        },
        autoConnectFn = { pairedHost ->
            wirelessAdbBridgeManager.autoConnectRemoteHost(pairedHost)
        },
        onConnected = { multiMonitorEngine.triggerImmediateRefresh() }
    ).also { coordinator ->
        wirelessAdbBridgeManager.setPairingServiceListener { service ->
            coordinator.onDiscoveredServiceChanged(service)
        }
    }

    companion object {
        private const val SETTINGS_PREFS_NAME = "hole_settings"
    }
}

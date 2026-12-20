package com.tzmax.xhole.core.bridge

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.tzmax.xhole.core.shizuku.ShizukuBridgeManager
import com.tzmax.xhole.core.shizuku.ShizukuState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isDebuggable: Boolean,
    val isSystemApp: Boolean
)

/**
 * Selects the best ready privileged bridge provider automatically:
 * 1. Wireless ADB (`adbd`) — preferred on non-root Android 11-15 (no SELinux connectto denial)
 * 2. Shizuku Root (UID 0) — direct LocalSocket without pairing
 * 3. Shizuku Shell (UID 2000) — socket discovery & LocalSocket on permissive/root environments
 */
class ActiveBridgeCoordinator(
    val wirelessAdb: WirelessAdbBridgeManager,
    val shizuku: ShizukuBridgeManager
) {
    fun getActiveProvider(): DeviceBridgeProvider? {
        if (wirelessAdb.isReady) return wirelessAdb
        if (shizuku.isReady) return shizuku
        return null
    }

    fun getActiveSummary(): String {
        val adbState = wirelessAdb.state.value
        val shizukuState = shizuku.shizukuState.value
        return when {
            adbState is WirelessAdbState.Connected -> "无线调试 ADB 已就绪 (${adbState.endpointLabel})"
            shizukuState is ShizukuState.Connected && shizukuState.uid == 0 -> "Shizuku Root (UID 0) 已就绪"
            shizukuState is ShizukuState.Connected -> "Shizuku Shell (UID ${shizukuState.uid}) 已就绪（非 Root 建议优先连接无线调试 ADB）"
            else -> "未连接自动发现通道（可配对无线调试 ADB、启动 Shizuku 或直接监控自定义端口）"
        }
    }
}

class InstalledAppsProvider(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val pm: PackageManager = context.applicationContext.packageManager
    private val labelCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun resolveAppLabel(packageName: String?): String? {
        val pkg = packageName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        labelCache[pkg]?.let { return it }
        val label = runCatching {
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrNull()
        if (label != null) {
            labelCache[pkg] = label
        }
        return label
    }

    suspend fun loadInstalledApps(includeSystemApps: Boolean = false): List<InstalledAppInfo> =
        withContext(ioDispatcher) {
            val apps = runCatching {
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
            }.getOrDefault(emptyList())

            apps.mapNotNull { info ->
                if (info.packageName.contains(".overlay.", ignoreCase = true) ||
                    info.packageName.endsWith(".overlay", ignoreCase = true)
                ) {
                    return@mapNotNull null
                }
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isDebuggable = (info.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
                val isBrowserLike = info.packageName.contains("chrome", ignoreCase = true) ||
                    info.packageName.contains("browser", ignoreCase = true) ||
                    info.packageName.contains("webview", ignoreCase = true) ||
                    info.packageName.contains("edge", ignoreCase = true)
                if (!includeSystemApps && isSystem && !isDebuggable && !isBrowserLike) {
                    return@mapNotNull null
                }
                val label = runCatching { pm.getApplicationLabel(info).toString() }
                    .getOrDefault(info.packageName)
                labelCache[info.packageName] = label
                InstalledAppInfo(
                    packageName = info.packageName,
                    label = label,
                    isDebuggable = isDebuggable,
                    isSystemApp = isSystem
                )
            }.sortedWith(
                compareByDescending<InstalledAppInfo> { it.isDebuggable }
                    .thenBy { it.label.lowercase() }
            )
        }
}

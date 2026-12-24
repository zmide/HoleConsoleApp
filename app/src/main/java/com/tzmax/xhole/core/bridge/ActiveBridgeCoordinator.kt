package com.tzmax.xhole.core.bridge

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.tzmax.xhole.core.bridge.usb.UsbAdbBridgeManager
import com.tzmax.xhole.core.bridge.usb.UsbAdbState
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
 * 1. USB OTG ADB (`usb_adb`) — highest priority when an external Android device is explicitly connected
 * 2. Wireless ADB (`wireless_adb`) — local or LAN/hotspot Android 11+ TLS / TCP ADB
 * 3. Shizuku Root (UID 0) — direct LocalSocket without pairing
 * 4. Shizuku Shell (UID 2000) — socket discovery & LocalSocket on permissive/root environments
 */
class ActiveBridgeCoordinator(
    val usbAdb: UsbAdbBridgeManager,
    val wirelessAdb: WirelessAdbBridgeManager,
    val shizuku: ShizukuBridgeManager
) {
    fun getActiveProvider(): DeviceBridgeProvider? {
        if (usbAdb.isReady) return usbAdb
        if (wirelessAdb.isReady) return wirelessAdb
        if (shizuku.isReady) return shizuku
        return null
    }

    fun getActiveTargetKey(): String? {
        if (usbAdb.isReady) return usbAdb.activeTargetKey ?: usbAdb.providerId
        if (wirelessAdb.isReady) return wirelessAdb.activeTargetKey ?: wirelessAdb.providerId
        if (shizuku.isReady) return "shizuku:${shizuku.shizukuState.value}"
        return null
    }

    fun isActiveTargetRemoteDevice(): Boolean {
        if (usbAdb.isReady) return true
        if (wirelessAdb.isReady) return wirelessAdb.isConnectedToRemoteDevice
        return false
    }

    fun getActiveSummary(): String {
        val usbState = usbAdb.state.value
        val adbState = wirelessAdb.state.value
        val shizukuState = shizuku.shizukuState.value
        return when {
            usbState is UsbAdbState.Connected ->
                "当前监控目标：USB 远端设备「${usbState.device.modelLabel}」（断开 USB 后自动回退本机）"
            adbState is WirelessAdbState.Connected && adbState.isRemoteDevice ->
                "当前监控目标：局域网远端设备 (${adbState.endpointLabel})"
            adbState is WirelessAdbState.Connected ->
                "无线调试 ADB 已就绪 (${adbState.endpointLabel})"
            shizukuState is ShizukuState.Connected && shizukuState.uid == 0 ->
                "Shizuku Root (UID 0) 已就绪"
            shizukuState is ShizukuState.Connected ->
                "Shizuku Shell (UID ${shizukuState.uid}) 已就绪（非 Root 建议优先连接无线调试 ADB）"
            else ->
                "未连接自动发现通道（可连接本机/局域网无线 ADB、插入 USB OTG 调试其他设备、启动 Shizuku 或监控自定义端口）"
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

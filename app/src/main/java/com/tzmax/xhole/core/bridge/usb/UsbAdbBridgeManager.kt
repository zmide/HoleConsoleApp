package com.tzmax.xhole.core.bridge.usb

import android.content.Context
import android.hardware.usb.UsbDevice
import android.util.Log
import com.tzmax.xhole.core.bridge.AdbIdentityStore
import com.tzmax.xhole.core.bridge.DeviceBridgeProvider
import com.tzmax.xhole.core.shizuku.DevToolsSocketInfo
import com.tzmax.xhole.core.shizuku.ForwardEntry
import com.tzmax.xhole.core.shizuku.LocalSocketForwarder
import com.tzmax.xhole.core.shizuku.ProcNetUnixParser
import com.tzmax.xhole.core.shizuku.UpstreamConnection
import com.tzmax.xhole.core.shizuku.UpstreamConnector
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

data class UsbConnectedDeviceInfo(
    val deviceId: Int,
    val modelLabel: String,
    val serialNumber: String?,
    val banner: AdbDeviceBanner
)

data class RemoteTcpIpResult(
    val ipAddress: String?,
    val port: Int,
    val rawOutput: String
)

sealed interface UsbAdbState {
    data object NoDevice : UsbAdbState
    data class DeviceAvailable(val devices: List<UsbAdbDeviceInfo>) : UsbAdbState
    data class RequestingPermission(val device: UsbAdbDeviceInfo) : UsbAdbState
    data class Connecting(val deviceLabel: String) : UsbAdbState
    data class AwaitingDeviceAuthorization(val deviceLabel: String) : UsbAdbState
    data class Connected(val device: UsbConnectedDeviceInfo) : UsbAdbState
    data class Error(val message: String) : UsbAdbState
}

/**
 * Pure on-device USB Host (OTG) ADB bridge provider.
 * Connects to another Android device over USB-C / OTG (Android 5–16, zero Wi-Fi / zero Root),
 * discovers remote Chrome/WebView DevTools sockets, and tunnels `localabstract:<socket>`
 * streams to local loopback TCP ports for MultiEndpointMonitorEngine.
 */
class UsbAdbBridgeManager(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : DeviceBridgeProvider {

    private val appContext = context.applicationContext
    private val identityDir = File(appContext.filesDir, "adb_identity")
    private val managerScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val connectMutex = Mutex()

    @Volatile
    private var activeConnection: UsbAdbConnection? = null

    @Volatile
    private var activeDeviceId: Int? = null

    @Volatile
    private var pendingPermissionDeviceId: Int? = null

    @Volatile
    private var connectionChangedListener: (() -> Unit)? = null

    private val scanner = UsbAdbDeviceScanner(
        context = appContext,
        onDeviceAttached = {
            syncIdleDeviceState()
        },
        onDeviceDetached = { detached ->
            if (activeDeviceId == detached.deviceId || pendingPermissionDeviceId == detached.deviceId) {
                managerScope.launch {
                    disconnectInternal(refreshAfter = true)
                }
            } else {
                syncIdleDeviceState()
            }
        }
    )

    private val usbConnector = UpstreamConnector { socketName ->
        val conn = activeConnection
        if (conn == null || !conn.isConnected) {
            throw IOException("USB ADB 未连接")
        }
        val stream = conn.openStream("localabstract:$socketName")
        object : UpstreamConnection {
            override val inputStream: InputStream = stream.inputStream
            override val outputStream: OutputStream = stream.outputStream

            override fun shutdownOutput() {
                runCatching { outputStream.flush() }
            }

            override fun close() {
                runCatching { stream.close() }
            }
        }
    }

    private val forwarder = LocalSocketForwarder(connector = usbConnector)

    private val _state = MutableStateFlow<UsbAdbState>(UsbAdbState.NoDevice)
    val state: StateFlow<UsbAdbState> = _state.asStateFlow()

    val attachedDevices: StateFlow<List<UsbAdbDeviceInfo>> = scanner.attachedDevices

    private val _activeForwards = MutableStateFlow<List<ForwardEntry>>(emptyList())
    override val activeForwards: StateFlow<List<ForwardEntry>> = _activeForwards.asStateFlow()

    override val providerId: String = PROVIDER_ID

    override val displayName: String
        get() = when (val s = _state.value) {
            is UsbAdbState.Connected -> "USB ADB (${s.device.modelLabel})"
            else -> "USB OTG ADB"
        }

    override val isReady: Boolean
        get() = _state.value is UsbAdbState.Connected && activeConnection?.isConnected == true

    val activeTargetKey: String?
        get() = (_state.value as? UsbAdbState.Connected)?.let { connected ->
            "usb:${connected.device.deviceId}:${connected.device.serialNumber ?: connected.device.modelLabel}"
        }

    fun initialize() {
        scanner.startMonitoring()
        syncIdleDeviceState()
    }

    fun setConnectionChangedListener(listener: (() -> Unit)?) {
        connectionChangedListener = listener
    }

    fun refreshDevices(): List<UsbAdbDeviceInfo> {
        val list = scanner.refreshDevices()
        syncIdleDeviceState(list)
        return list
    }

    fun requestConnect(deviceId: Int? = null): Result<Unit> {
        val rawDevice = scanner.findRawDevice(deviceId)
        if (rawDevice == null) {
            syncIdleDeviceState()
            return Result.failure(
                IllegalStateException(
                    "未检测到开启 USB 调试的设备（请确认对方已开 USB 调试、线缆支持数据，且本机处于 USB 主机/OTG 模式）"
                )
            )
        }

        val info = scanner.toDeviceInfo(rawDevice)
        if (!scanner.hasPermission(rawDevice)) {
            pendingPermissionDeviceId = rawDevice.deviceId
            _state.value = UsbAdbState.RequestingPermission(info)
            val launched = scanner.requestPermission(rawDevice)
            if (!launched) {
                pendingPermissionDeviceId = null
                _state.value = UsbAdbState.Error("无法发起 USB 访问授权请求")
                return Result.failure(IOException("无法发起 USB 访问授权请求"))
            }
            return Result.success(Unit)
        }

        managerScope.launch {
            connectWithPermission(rawDevice)
        }
        return Result.success(Unit)
    }

    fun onUsbPermissionResult(device: UsbDevice?, granted: Boolean) {
        scanner.refreshDevices()
        val targetDevice = device ?: pendingPermissionDeviceId?.let { scanner.findRawDevice(it) }
        pendingPermissionDeviceId = null

        if (!granted || targetDevice == null) {
            _state.value = UsbAdbState.Error("未授予 USB 设备访问权限")
            return
        }

        managerScope.launch {
            connectWithPermission(targetDevice)
        }
    }

    suspend fun disconnect() = withContext(ioDispatcher) {
        disconnectInternal(refreshAfter = true)
    }

    /**
     * Runs `tcpip:<port>` on the USB-connected remote device and reads its current Wi-Fi IPv4 address
     * so users (especially on Android 10 and below) can unplug USB and keep debugging over Wi-Fi.
     */
    suspend fun enableRemoteTcpIp(port: Int = 5555): Result<RemoteTcpIpResult> = withContext(ioDispatcher) {
        if (port !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("端口号必须在 1-65535 之间"))
        }
        val conn = activeConnection
        if (conn == null || !conn.isConnected) {
            return@withContext Result.failure(IllegalStateException("USB ADB 未连接"))
        }

        runCatching {
            val ipOutput = runCatching {
                runShellCommand(conn, "ip -f inet addr show wlan0 2>/dev/null; ip route 2>/dev/null")
            }.getOrDefault("")
            val wifiIp = parseRemoteIpv4Address(ipOutput)

            val output = conn.openStream("tcpip:$port").use { stream ->
                stream.inputStream.readBytes().toString(StandardCharsets.UTF_8).trim()
            }
            RemoteTcpIpResult(
                ipAddress = wifiIp,
                port = port,
                rawOutput = output
            )
        }
    }

    override suspend fun scanSockets(): Result<List<DevToolsSocketInfo>> = withContext(ioDispatcher) {
        val conn = activeConnection
        if (!isReady || conn == null) {
            return@withContext Result.failure(IllegalStateException("USB ADB 未连接"))
        }
        runCatching {
            val unixOutput = runShellCommand(conn, "cat /proc/net/unix")
            val rawSockets = ProcNetUnixParser.parse(unixOutput) { null }
            val pids = rawSockets.mapNotNull { it.pid }.distinct()
            val pidToPkg = if (pids.isNotEmpty()) resolveProcessNamesBatch(conn, pids) else emptyMap()
            rawSockets.map { info ->
                val resolved = info.pid?.let { pidToPkg[it] }
                if (resolved != null) info.copy(processName = resolved) else info
            }.sortedWith(
                compareBy<DevToolsSocketInfo> { it.processName ?: "\uFFFF" }
                    .thenBy { it.socketName }
            )
        }.onFailure { error ->
            Log.e(TAG, "scanSockets failed over USB ADB", error)
            if (activeConnection?.isConnected != true) {
                disconnectInternal(refreshAfter = true)
            }
        }
    }

    override suspend fun ensureForward(
        socketName: String,
        preferredPort: Int
    ): Result<ForwardEntry> = withContext(ioDispatcher) {
        if (!isReady) {
            return@withContext Result.failure(IllegalStateException("USB ADB 未连接"))
        }
        runCatching {
            val entry = forwarder.startForward(socketName, preferredPort)
            _activeForwards.value = forwarder.getActiveForwards()
            entry
        }
    }

    override suspend fun stopForward(localPort: Int): Result<Boolean> = withContext(ioDispatcher) {
        runCatching {
            val stopped = forwarder.stopForward(localPort)
            _activeForwards.value = forwarder.getActiveForwards()
            stopped
        }
    }

    override suspend fun stopAllForwards(): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            forwarder.stopAll()
            _activeForwards.value = emptyList()
        }
    }

    fun release() {
        scanner.stopMonitoring()
        forwarder.shutdown()
        runCatching { activeConnection?.close() }
        activeConnection = null
        activeDeviceId = null
        managerScope.cancel()
    }

    private suspend fun connectWithPermission(rawDevice: UsbDevice) = connectMutex.withLock {
        val info = scanner.toDeviceInfo(rawDevice)
        val label = info.displayTitle
        disconnectInternal(refreshAfter = false)

        _state.value = UsbAdbState.Connecting(label)

        val endpoints = UsbAdbDeviceScanner.findAdbInterface(rawDevice)
        if (endpoints == null) {
            _state.value = UsbAdbState.Error("该 USB 设备未暴露标准 ADB 接口，请确认已开启「USB 调试」")
            return@withLock
        }

        val usbConn = scanner.openDeviceConnection(rawDevice)
        if (usbConn == null) {
            _state.value = UsbAdbState.Error("无法打开 USB 设备连接，请重新插拔数据线后再试")
            return@withLock
        }

        if (!usbConn.claimInterface(endpoints.usbInterface, true)) {
            runCatching { usbConn.close() }
            _state.value = UsbAdbState.Error("占用 USB ADB 接口失败（可能被其他调试工具占用）")
            return@withLock
        }

        val transport = AndroidUsbBulkTransport(
            connection = usbConn,
            usbInterface = endpoints.usbInterface,
            epIn = endpoints.epIn,
            epOut = endpoints.epOut
        )

        val identity = runCatching { AdbIdentityStore.getOrCreate(identityDir) }.getOrElse { error ->
            transport.close()
            _state.value = UsbAdbState.Error("初始化 ADB 密钥失败: ${error.message}")
            return@withLock
        }

        val adbConn = UsbAdbConnection(
            transport = transport,
            identity = identity,
            onDisconnected = { error ->
                if (activeDeviceId == rawDevice.deviceId) {
                    Log.w(TAG, "USB ADB disconnected unexpectedly", error)
                    managerScope.launch {
                        disconnectInternal(refreshAfter = true)
                    }
                }
            }
        )

        runCatching {
            val banner = adbConn.connect(
                onAwaitingAuthorization = {
                    _state.value = UsbAdbState.AwaitingDeviceAuthorization(label)
                }
            )
            val modelLabel = banner.productModel?.takeIf { it.isNotBlank() }
                ?: info.displayTitle
            activeConnection = adbConn
            activeDeviceId = rawDevice.deviceId
            _state.value = UsbAdbState.Connected(
                UsbConnectedDeviceInfo(
                    deviceId = rawDevice.deviceId,
                    modelLabel = modelLabel,
                    serialNumber = info.serialNumber,
                    banner = banner
                )
            )
            connectionChangedListener?.invoke()
        }.onFailure { error ->
            Log.e(TAG, "USB ADB handshake failed", error)
            runCatching { adbConn.close() }
            activeConnection = null
            activeDeviceId = null
            _state.value = UsbAdbState.Error(error.message ?: "USB ADB 连接失败")
        }
    }

    private fun disconnectInternal(refreshAfter: Boolean) {
        val wasConnected = activeConnection != null || _state.value is UsbAdbState.Connected
        forwarder.stopAll()
        _activeForwards.value = emptyList()
        runCatching { activeConnection?.close() }
        activeConnection = null
        activeDeviceId = null
        pendingPermissionDeviceId = null

        if (refreshAfter) {
            val devices = scanner.refreshDevices()
            _state.value = if (devices.isEmpty()) {
                UsbAdbState.NoDevice
            } else {
                UsbAdbState.DeviceAvailable(devices)
            }
            if (wasConnected) {
                connectionChangedListener?.invoke()
            }
        }
    }

    private fun syncIdleDeviceState(devices: List<UsbAdbDeviceInfo> = scanner.attachedDevices.value) {
        val current = _state.value
        if (current is UsbAdbState.Connected ||
            current is UsbAdbState.Connecting ||
            current is UsbAdbState.AwaitingDeviceAuthorization ||
            current is UsbAdbState.RequestingPermission
        ) {
            return
        }
        _state.value = if (devices.isEmpty()) {
            UsbAdbState.NoDevice
        } else {
            UsbAdbState.DeviceAvailable(devices)
        }
    }

    private fun runShellCommand(conn: UsbAdbConnection, command: String): String {
        return conn.openStream("shell:$command").use { stream ->
            stream.inputStream.readBytes().toString(StandardCharsets.UTF_8)
        }
    }

    private fun resolveProcessNamesBatch(conn: UsbAdbConnection, pids: List<Int>): Map<Int, String> {
        val cmd = pids.joinToString("; ") { pid ->
            "printf '$pid:'; tr '\\0' ' ' < /proc/$pid/cmdline 2>/dev/null; echo ''"
        }
        val output = runCatching { runShellCommand(conn, cmd) }.getOrDefault("")
        val map = LinkedHashMap<Int, String>()
        output.lineSequence().forEach { line ->
            val sep = line.indexOf(':')
            if (sep > 0) {
                val pid = line.substring(0, sep).trim().toIntOrNull()
                val proc = line.substring(sep + 1).trim().substringBefore(' ')
                if (pid != null && proc.isNotEmpty()) {
                    map[pid] = proc
                }
            }
        }
        return map
    }

    companion object {
        private const val TAG = "UsbAdbBridge"
        const val PROVIDER_ID = "usb_adb"

        private val INET_ADDR_REGEX = Regex("""inet\s+(\d{1,3}(?:\.\d{1,3}){3})/\d+""")
        private val ROUTE_SRC_REGEX = Regex("""src\s+(\d{1,3}(?:\.\d{1,3}){3})""")

        internal fun parseRemoteIpv4Address(shellOutput: String): String? {
            INET_ADDR_REGEX.findAll(shellOutput).forEach { match ->
                val ip = match.groupValues[1]
                if (!ip.startsWith("127.")) return ip
            }
            ROUTE_SRC_REGEX.findAll(shellOutput).forEach { match ->
                val ip = match.groupValues[1]
                if (!ip.startsWith("127.")) return ip
            }
            return null
        }
    }
}

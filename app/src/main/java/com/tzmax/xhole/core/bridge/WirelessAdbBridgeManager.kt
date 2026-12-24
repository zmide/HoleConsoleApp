package com.tzmax.xhole.core.bridge

import android.content.Context
import android.os.Build
import android.util.Log
import com.tzmax.xhole.core.shizuku.DevToolsSocketInfo
import com.tzmax.xhole.core.shizuku.ForwardEntry
import com.tzmax.xhole.core.shizuku.LocalSocketForwarder
import com.tzmax.xhole.core.shizuku.ProcNetUnixParser
import com.tzmax.xhole.core.shizuku.UpstreamConnection
import com.tzmax.xhole.core.shizuku.UpstreamConnector
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.SafeAdbChannelHelper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.TimeUnit

sealed interface WirelessAdbState {
    data object Disconnected : WirelessAdbState
    data object Pairing : WirelessAdbState
    data object Connecting : WirelessAdbState
    data object PairingRequired : WirelessAdbState
    data class Connected(
        val endpointLabel: String,
        val isRemoteDevice: Boolean = false
    ) : WirelessAdbState
    data class Error(val message: String) : WirelessAdbState
}

/**
 * Pure on-device ADB client (Android 11+ Wireless Debugging TLS/SPAKE2 + legacy TCP) powered by libadb-android.
 * Opens `localabstract:<socket>` streams through `u:r:adbd:s0`, bypassing `u:r:shell:s0` SELinux restrictions
 * on non-root Android 11-15 devices with zero external binaries.
 */
class WirelessAdbBridgeManager(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : DeviceBridgeProvider {

    private val appContext = context.applicationContext
    private val identityDir = File(appContext.filesDir, "adb_identity")

    private val connectionManager: HoleAdbConnectionManager by lazy {
        val identity = AdbIdentityStore.getOrCreate(identityDir)
        HoleAdbConnectionManager(identity).apply {
            setApi(Build.VERSION.SDK_INT)
            setHostAddress(DEFAULT_HOST)
            setTimeout(8, TimeUnit.SECONDS)
        }
    }

    private val adbConnector = UpstreamConnector { socketName ->
        val conn = connectionManager.adbConnection
        if (conn == null || !connectionManager.isConnected) {
            throw IOException("无线调试 ADB 未连接")
        }
        val stream: AdbStream = try {
            SafeAdbChannelHelper.openStreamSafe(conn, "localabstract:$socketName")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("打开 ADB localabstract 通道被中断", e)
        }
        object : UpstreamConnection {
            override val inputStream: InputStream = SafeAdbChannelHelper.openInputStreamSafe(stream)
            override val outputStream: OutputStream = SafeAdbChannelHelper.openOutputStreamSafe(stream)

            override fun shutdownOutput() {
                runCatching { outputStream.flush() }
            }

            override fun close() {
                runCatching { stream.close() }
            }
        }
    }

    private val forwarder = LocalSocketForwarder(connector = adbConnector)

    private val _state = MutableStateFlow<WirelessAdbState>(WirelessAdbState.Disconnected)
    val state: StateFlow<WirelessAdbState> = _state.asStateFlow()

    private val _discoveredPairingService = MutableStateFlow<DiscoveredPairingService?>(null)
    val discoveredPairingService: StateFlow<DiscoveredPairingService?> = _discoveredPairingService.asStateFlow()

    private val _discoveredPairingPort = MutableStateFlow<Int?>(null)
    val discoveredPairingPort: StateFlow<Int?> = _discoveredPairingPort.asStateFlow()

    private val _activeForwards = MutableStateFlow<List<ForwardEntry>>(emptyList())
    override val activeForwards: StateFlow<List<ForwardEntry>> = _activeForwards.asStateFlow()

    private val discoveryLock = Any()
    private val discoveryOwners = LinkedHashSet<String>()

    private val lanDiscoveryLock = Any()
    private val lanDiscoveryOwners = LinkedHashSet<String>()
    private val lanMdnsDiscovery = LanAdbMdnsDiscovery(
        context = appContext,
        ioDispatcher = ioDispatcher
    )
    val lanEndpoints: StateFlow<List<LanAdbEndpoint>> = lanMdnsDiscovery.endpoints

    @Volatile
    private var pairingMdns: LocalAdbMdnsDiscovery? = null

    @Volatile
    private var pairingServiceListener: ((DiscoveredPairingService?) -> Unit)? = null

    override val providerId: String = PROVIDER_ID
    override val displayName: String
        get() = when (val s = _state.value) {
            is WirelessAdbState.Connected ->
                if (s.isRemoteDevice) "局域网无线 ADB (${s.endpointLabel})" else "无线调试 ADB (adbd)"
            else -> "无线调试 ADB (adbd)"
        }
    override val isReady: Boolean
        get() = _state.value is WirelessAdbState.Connected && runCatching { connectionManager.isConnected }.getOrDefault(false)

    val isConnectedToRemoteDevice: Boolean
        get() = (_state.value as? WirelessAdbState.Connected)?.isRemoteDevice == true

    val activeTargetKey: String?
        get() = (_state.value as? WirelessAdbState.Connected)?.let { "wireless:${it.endpointLabel}" }

    fun startLanDiscovery(ownerId: String) {
        val shouldStart = synchronized(lanDiscoveryLock) {
            val wasEmpty = lanDiscoveryOwners.isEmpty()
            lanDiscoveryOwners.add(ownerId)
            wasEmpty
        }
        if (shouldStart) {
            lanMdnsDiscovery.start()
        }
    }

    fun stopLanDiscovery(ownerId: String) {
        val shouldStop = synchronized(lanDiscoveryLock) {
            lanDiscoveryOwners.remove(ownerId)
            lanDiscoveryOwners.isEmpty()
        }
        if (shouldStop) {
            lanMdnsDiscovery.stop()
        }
    }

    fun restartLanDiscovery() {
        val hasOwners = synchronized(lanDiscoveryLock) { lanDiscoveryOwners.isNotEmpty() }
        if (hasOwners) {
            lanMdnsDiscovery.restart()
        }
    }

    fun setPairingServiceListener(listener: ((DiscoveredPairingService?) -> Unit)?) {
        pairingServiceListener = listener
        listener?.invoke(_discoveredPairingService.value)
    }

    fun startPairingPortDiscovery(ownerId: String = DEFAULT_DISCOVERY_OWNER) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val shouldStart = synchronized(discoveryLock) {
            discoveryOwners.add(ownerId)
            pairingMdns == null
        }
        if (shouldStart) {
            startDiscoveryInternal()
        }
    }

    fun stopPairingPortDiscovery(ownerId: String = DEFAULT_DISCOVERY_OWNER) {
        val toStop = synchronized(discoveryLock) {
            discoveryOwners.remove(ownerId)
            if (discoveryOwners.isEmpty()) {
                val existing = pairingMdns
                pairingMdns = null
                existing
            } else {
                null
            }
        }
        if (toStop != null) {
            runCatching { toStop.release() }
            updateDiscoveredPairingService(null)
        }
    }

    fun restartPairingPortDiscovery() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val old = synchronized(discoveryLock) {
            val existing = pairingMdns
            pairingMdns = null
            existing
        }
        runCatching { old?.release() }
        updateDiscoveredPairingService(null)
        val hasOwners = synchronized(discoveryLock) { discoveryOwners.isNotEmpty() }
        if (hasOwners) {
            startDiscoveryInternal()
        }
    }

    private fun startDiscoveryInternal() {
        val mdns = LocalAdbMdnsDiscovery(
            context = appContext,
            ioDispatcher = ioDispatcher,
            onServiceFound = { service ->
                updateDiscoveredPairingService(service)
            },
            onServiceLost = {
                updateDiscoveredPairingService(null)
            }
        )
        val started = synchronized(discoveryLock) {
            if (discoveryOwners.isEmpty() || pairingMdns != null) {
                false
            } else {
                pairingMdns = mdns
                true
            }
        }
        if (started) {
            mdns.start()
        } else {
            mdns.release()
        }
    }

    private fun updateDiscoveredPairingService(service: DiscoveredPairingService?) {
        _discoveredPairingService.value = service
        _discoveredPairingPort.value = service?.port
        pairingServiceListener?.invoke(service)
    }

    suspend fun pair(
        host: String = DEFAULT_HOST,
        port: Int,
        pairingCode: String,
        fallbackHost: String? = null
    ): Result<Unit> = withContext(ioDispatcher) {
        val cleanHost = host.trim().ifEmpty { DEFAULT_HOST }
        val cleanCode = PairingInputParser.normalizeInput(pairingCode).filter { it.isDigit() }
        val cleanFallback = fallbackHost?.trim()?.takeIf { it.isNotEmpty() && it != cleanHost }
        if (port !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("配对端口必须在 1-65535 之间"))
        }
        if (cleanCode.length < 4) {
            return@withContext Result.failure(IllegalArgumentException("请输入有效的 6 位无线调试配对码"))
        }

        _state.value = WirelessAdbState.Pairing
        runCatching {
            val ok = try {
                connectionManager.pair(cleanHost, port, cleanCode)
            } catch (connectError: ConnectException) {
                if (cleanFallback != null) {
                    Log.w(TAG, "Pairing TCP connect refused on $cleanHost:$port, retrying $cleanFallback:$port")
                    connectionManager.pair(cleanFallback, port, cleanCode)
                } else {
                    throw connectError
                }
            }
            if (!ok) {
                throw IOException("无线调试配对未成功，请确认配对码和端口是否正确")
            }
            _state.value = WirelessAdbState.Disconnected
        }.onFailure { error ->
            Log.e(TAG, "Wireless ADB pairing failed", error)
            val friendly = formatPairingError(error, cleanHost, port)
            _state.value = WirelessAdbState.Error(friendly)
        }.recoverCatching { error ->
            throw IOException(formatPairingError(error, cleanHost, port), error)
        }
    }

    suspend fun autoConnect(timeoutMs: Long = 6_000L): Result<Unit> = withContext(ioDispatcher) {
        _state.value = WirelessAdbState.Connecting
        runCatching {
            val ok = connectionManager.autoConnect(appContext, timeoutMs)
            if (!ok || !connectionManager.isConnected) {
                throw IOException("未发现可用无线调试端口，请确认已在开发者选项开启「无线调试」")
            }
            _state.value = WirelessAdbState.Connected("本机无线调试 (mDNS)", isRemoteDevice = false)
        }.onFailure { error ->
            handleConnectError(error)
        }
    }

    /**
     * Automatically finds the active `_adb-tls-connect._tcp` (or `_adb._tcp`) port for a specific
     * remote LAN/hotspot host via mDNS and connects to it.
     */
    suspend fun autoConnectRemoteHost(
        host: String,
        timeoutMs: Long = 6_000L
    ): Result<Unit> = withContext(ioDispatcher) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || isLocalHostAddress(cleanHost)) {
            return@withContext autoConnect(timeoutMs)
        }

        val ownerId = "remote_auto_connect_${System.nanoTime()}"
        startLanDiscovery(ownerId)
        try {
            val deadline = System.currentTimeMillis() + timeoutMs
            var matched: LanAdbEndpoint? = null
            while (System.currentTimeMillis() < deadline) {
                matched = lanEndpoints.value.firstOrNull { ep ->
                    ep.host == cleanHost &&
                        (ep.kind == LanAdbServiceKind.TLS_CONNECT || ep.kind == LanAdbServiceKind.TCP_ADB)
                }
                if (matched != null) break
                delay(200L)
            }
            val target = matched
                ?: return@withContext Result.failure(
                    IOException("已配对 $cleanHost，但暂未通过 mDNS 探测到其连接端口，请在局域网设备列表中点选或手动直连")
                )
            connectDirect(host = target.host, port = target.port)
        } finally {
            stopLanDiscovery(ownerId)
        }
    }

    suspend fun connectDirect(
        host: String = DEFAULT_HOST,
        port: Int
    ): Result<Unit> = withContext(ioDispatcher) {
        val cleanHost = host.trim().ifEmpty { DEFAULT_HOST }
        if (port !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("ADB 端口必须在 1-65535 之间"))
        }
        _state.value = WirelessAdbState.Connecting
        runCatching {
            val ok = connectionManager.connect(cleanHost, port)
            if (!ok || !connectionManager.isConnected) {
                throw IOException("连接 $cleanHost:$port 失败")
            }
            val remote = !isLocalHostAddress(cleanHost)
            _state.value = WirelessAdbState.Connected("$cleanHost:$port", isRemoteDevice = remote)
        }.onFailure { error ->
            handleConnectError(error)
        }
    }

    suspend fun disconnect() = withContext(ioDispatcher) {
        forwarder.stopAll()
        _activeForwards.value = emptyList()
        runCatching { connectionManager.disconnect() }
        _state.value = WirelessAdbState.Disconnected
    }

    override suspend fun scanSockets(): Result<List<DevToolsSocketInfo>> = withContext(ioDispatcher) {
        if (!isReady) {
            return@withContext Result.failure(IllegalStateException("无线调试 ADB 未连接"))
        }
        runCatching {
            val unixOutput = runShellCommand("cat /proc/net/unix")
            val rawSockets = ProcNetUnixParser.parse(unixOutput) { null }
            val pids = rawSockets.mapNotNull { it.pid }.distinct()
            val pidToPkg = if (pids.isNotEmpty()) resolveProcessNamesBatch(pids) else emptyMap()
            rawSockets.map { info ->
                val resolved = info.pid?.let { pidToPkg[it] }
                if (resolved != null) info.copy(processName = resolved) else info
            }.sortedWith(
                compareBy<DevToolsSocketInfo> { it.processName ?: "\uFFFF" }
                    .thenBy { it.socketName }
            )
        }.onFailure { error ->
            Log.e(TAG, "scanSockets failed over Wireless ADB", error)
            if (!runCatching { connectionManager.isConnected }.getOrDefault(false)) {
                _state.value = WirelessAdbState.Disconnected
            }
        }
    }

    override suspend fun ensureForward(
        socketName: String,
        preferredPort: Int
    ): Result<ForwardEntry> = withContext(ioDispatcher) {
        if (!isReady) {
            return@withContext Result.failure(IllegalStateException("无线调试 ADB 未连接"))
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
        val toStop = synchronized(discoveryLock) {
            discoveryOwners.clear()
            val existing = pairingMdns
            pairingMdns = null
            existing
        }
        synchronized(lanDiscoveryLock) {
            lanDiscoveryOwners.clear()
        }
        runCatching { toStop?.release() }
        runCatching { lanMdnsDiscovery.release() }
        updateDiscoveredPairingService(null)
        forwarder.shutdown()
        runCatching { connectionManager.close() }
    }

    private fun isLocalHostAddress(host: String): Boolean {
        if (host == DEFAULT_HOST || host.equals("localhost", ignoreCase = true) || host == "::1") {
            return true
        }
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val addrs = interfaces.nextElement().inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement().hostAddress?.substringBefore('%')
                    if (addr == host) return true
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun formatPairingError(error: Throwable, host: String, port: Int): String {
        val raw = error.message.orEmpty()
        return when {
            error is ConnectException ->
                "无法连接配对端口 $host:$port，请确认系统「使用配对码配对设备」弹窗保持打开且端口正确"
            error is SocketTimeoutException ->
                "连接配对端口超时 ($host:$port)，请确认处于同一 Wi-Fi 且配对弹窗未关闭"
            raw.contains("EOF", ignoreCase = true) ||
                raw.contains("spake", ignoreCase = true) ||
                raw.contains("decryption", ignoreCase = true) ||
                raw.contains("bad record", ignoreCase = true) ||
                raw.contains("alert", ignoreCase = true) ||
                raw.contains("failed", ignoreCase = true) ->
                "配对码校验失败或弹窗已刷新，请核对系统当前显示的 6 位配对码后重试"
            raw.isNotBlank() -> "配对失败：$raw"
            else -> "配对失败：${error.javaClass.simpleName}"
        }
    }

    private fun runShellCommand(command: String): String {
        val conn = connectionManager.adbConnection
            ?: throw IOException("无线调试 ADB 未连接")
        val stream = try {
            SafeAdbChannelHelper.openStreamSafe(conn, "shell:$command")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("执行 ADB shell 命令被中断", e)
        }
        return stream.use { s ->
            SafeAdbChannelHelper.openInputStreamSafe(s)
                .readBytes()
                .toString(StandardCharsets.UTF_8)
        }
    }

    private fun resolveProcessNamesBatch(pids: List<Int>): Map<Int, String> {
        val cmd = pids.joinToString("; ") { pid ->
            "printf '$pid:'; tr '\\0' ' ' < /proc/$pid/cmdline 2>/dev/null; echo ''"
        }
        val output = runCatching { runShellCommand(cmd) }.getOrDefault("")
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

    private fun handleConnectError(error: Throwable) {
        Log.e(TAG, "Wireless ADB connect failed", error)
        _state.value = when (error) {
            is AdbPairingRequiredException -> WirelessAdbState.PairingRequired
            else -> WirelessAdbState.Error(error.message ?: error.javaClass.simpleName)
        }
    }

    private class HoleAdbConnectionManager(
        private val identity: AdbIdentity
    ) : AbsAdbConnectionManager() {
        override fun getPrivateKey(): PrivateKey = identity.privateKey
        override fun getCertificate(): Certificate = identity.certificate
        override fun getDeviceName(): String = "HoleConsole"
    }

    companion object {
        private const val TAG = "WirelessAdbBridge"
        const val PROVIDER_ID = "wireless_adb"
        private const val DEFAULT_HOST = "127.0.0.1"
        private const val DEFAULT_DISCOVERY_OWNER = "default"
    }
}

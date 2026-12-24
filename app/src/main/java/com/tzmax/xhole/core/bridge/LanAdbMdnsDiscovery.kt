package com.tzmax.xhole.core.bridge

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

enum class LanAdbServiceKind(val serviceType: String, val label: String) {
    TLS_CONNECT("_adb-tls-connect._tcp", "无线调试连接"),
    TLS_PAIRING("_adb-tls-pairing._tcp", "无线配对服务"),
    TCP_ADB("_adb._tcp", "TCP ADB 端口")
}

data class LanAdbEndpoint(
    val id: String,
    val kind: LanAdbServiceKind,
    val serviceName: String,
    val host: String,
    val port: Int,
    val isLocalDevice: Boolean,
    val discoveredAt: Long = System.currentTimeMillis()
) {
    val addressLabel: String
        get() = "$host:$port"
}

/**
 * Multi-service mDNS browser that discovers BOTH local and remote LAN / hotspot Android devices
 * advertising Wireless Debugging (`_adb-tls-connect._tcp`, `_adb-tls-pairing._tcp`) or TCP ADB (`_adb._tcp`).
 */
class LanAdbMdnsDiscovery(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    private val nsdManager: NsdManager? =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val discoveredMap = ConcurrentHashMap<String, LanAdbEndpoint>()
    private val browsers = listOf(
        ServiceTypeBrowser(LanAdbServiceKind.TLS_CONNECT),
        ServiceTypeBrowser(LanAdbServiceKind.TLS_PAIRING),
        ServiceTypeBrowser(LanAdbServiceKind.TCP_ADB)
    )

    private val _endpoints = MutableStateFlow<List<LanAdbEndpoint>>(emptyList())
    val endpoints: StateFlow<List<LanAdbEndpoint>> = _endpoints.asStateFlow()

    fun start() {
        browsers.forEach { it.start() }
    }

    fun stop() {
        browsers.forEach { it.stop() }
        discoveredMap.clear()
        _endpoints.value = emptyList()
    }

    fun restart() {
        stop()
        start()
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun publishSnapshot() {
        val sorted = discoveredMap.values.sortedWith(
            compareBy<LanAdbEndpoint> { it.isLocalDevice } // remote LAN devices first!
                .thenBy { it.kind.ordinal }
                .thenBy { it.host }
                .thenBy { it.port }
        )
        _endpoints.value = sorted
    }

    private fun isLocalDeviceAddress(hostAddress: String): Boolean {
        if (hostAddress == "127.0.0.1" || hostAddress == "::1") return true
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement().hostAddress
                    if (addr != null && addr.substringBefore('%') == hostAddress.substringBefore('%')) {
                        return true
                    }
                }
            }
            false
        }.getOrDefault(false)
    }

    private inner class ServiceTypeBrowser(
        private val kind: LanAdbServiceKind
    ) {
        private val lock = Any()
        private val resolveQueue = ArrayDeque<PendingResolve>()
        private var running = false
        private var registered = false
        private var stopPending = false
        private var resolving = false
        private var discoveryListener: NsdManager.DiscoveryListener? = null

        fun start() {
            val manager = nsdManager ?: return
            val listenerToStart: NsdManager.DiscoveryListener
            synchronized(lock) {
                if (running) return
                running = true
                stopPending = false
                resolveQueue.clear()
                resolving = false
                listenerToStart = createListener()
                discoveryListener = listenerToStart
            }
            runCatching {
                manager.discoverServices(kind.serviceType, NsdManager.PROTOCOL_DNS_SD, listenerToStart)
            }.onFailure { error ->
                Log.w(TAG, "LAN mDNS start failed for ${kind.serviceType}", error)
                synchronized(lock) {
                    if (discoveryListener === listenerToStart) {
                        running = false
                        registered = false
                        discoveryListener = null
                    }
                }
            }
        }

        fun stop() {
            val manager = nsdManager
            val listenerToStop: NsdManager.DiscoveryListener?
            synchronized(lock) {
                if (!running && !registered) return
                running = false
                resolveQueue.clear()
                resolving = false
                if (registered) {
                    listenerToStop = discoveryListener
                    stopPending = false
                } else {
                    stopPending = true
                    listenerToStop = null
                }
            }
            if (manager != null && listenerToStop != null) {
                runCatching { manager.stopServiceDiscovery(listenerToStop) }
            }
        }

        private fun createListener(): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                val shouldStopNow: Boolean
                synchronized(lock) {
                    registered = true
                    shouldStopNow = stopPending || !running
                    if (shouldStopNow) stopPending = false
                }
                if (shouldStopNow) {
                    runCatching { nsdManager?.stopServiceDiscovery(this) }
                }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "LAN mDNS onStartDiscoveryFailed(${kind.serviceType}): $errorCode")
                synchronized(lock) {
                    if (discoveryListener === this) {
                        running = false
                        registered = false
                        stopPending = false
                        discoveryListener = null
                    }
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                synchronized(lock) {
                    if (discoveryListener === this) {
                        registered = false
                        stopPending = false
                        discoveryListener = null
                    }
                }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                synchronized(lock) {
                    if (discoveryListener === this) {
                        registered = false
                        stopPending = false
                        discoveryListener = null
                    }
                }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(lock) {
                    if (!running || discoveryListener !== this) return
                    resolveQueue.addLast(PendingResolve(serviceInfo, attempts = 0))
                }
                drainQueue()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val key = buildEndpointId(kind, serviceInfo.serviceName.orEmpty())
                if (discoveredMap.remove(key) != null) {
                    publishSnapshot()
                }
            }
        }

        @Suppress("DEPRECATION")
        private fun drainQueue() {
            val manager = nsdManager ?: return
            val next = synchronized(lock) {
                if (!running || resolving || resolveQueue.isEmpty()) return
                resolving = true
                resolveQueue.removeFirst()
            }

            runCatching {
                manager.resolveService(next.info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        var retry = false
                        synchronized(lock) {
                            resolving = false
                            if (running &&
                                errorCode == NsdManager.FAILURE_ALREADY_ACTIVE &&
                                next.attempts < MAX_RESOLVE_RETRIES
                            ) {
                                retry = true
                            }
                        }
                        if (retry) {
                            scope.launch {
                                delay(RESOLVE_RETRY_DELAY_MS)
                                synchronized(lock) {
                                    if (running) {
                                        resolveQueue.addLast(PendingResolve(serviceInfo, next.attempts + 1))
                                    }
                                }
                                drainQueue()
                            }
                        } else {
                            drainQueue()
                        }
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        synchronized(lock) { resolving = false }
                        val hostObj = serviceInfo.host
                        val rawHost = hostObj?.hostAddress?.substringBefore('%')
                        val port = serviceInfo.port
                        val name = serviceInfo.serviceName.orEmpty()
                        if (!rawHost.isNullOrBlank() && port in 1..65535 && hostObj is Inet4Address) {
                            scope.launch {
                                val stillRunning = synchronized(lock) { running }
                                if (!stillRunning) return@launch
                                val local = isLocalDeviceAddress(rawHost)
                                val id = buildEndpointId(kind, name)
                                discoveredMap[id] = LanAdbEndpoint(
                                    id = id,
                                    kind = kind,
                                    serviceName = name,
                                    host = rawHost,
                                    port = port,
                                    isLocalDevice = local
                                )
                                publishSnapshot()
                            }
                        }
                        drainQueue()
                    }
                })
            }.onFailure { error ->
                Log.w(TAG, "LAN resolveService failed for ${kind.serviceType}", error)
                synchronized(lock) { resolving = false }
                drainQueue()
            }
        }
    }

    private data class PendingResolve(
        val info: NsdServiceInfo,
        val attempts: Int
    )

    companion object {
        private const val TAG = "LanAdbMdnsDiscovery"
        private const val MAX_RESOLVE_RETRIES = 3
        private const val RESOLVE_RETRY_DELAY_MS = 200L

        internal fun buildEndpointId(kind: LanAdbServiceKind, serviceName: String): String =
            "${kind.name}:$serviceName"
    }
}

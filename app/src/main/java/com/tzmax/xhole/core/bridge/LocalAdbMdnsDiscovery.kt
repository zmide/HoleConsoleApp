package com.tzmax.xhole.core.bridge

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.ArrayDeque

/**
 * Reliable Android 11+ NsdManager wrapper for discovering the local device's
 * `_adb-tls-pairing._tcp` service.
 *
 * Compared to libadb-android's AdbMdns, this implementation:
 * 1. Serializes NsdManager.resolveService() calls via a queue (preventing FAILURE_ALREADY_ACTIVE
 *    when multiple Android devices advertise pairing on the same LAN).
 * 2. Safely handles stop() called before onDiscoveryStarted() completes so listeners never leak.
 * 3. Verifies local network interface ownership and port liveness off the binder callback thread.
 * 4. Properly clears state on onServiceLost().
 */
class LocalAdbMdnsDiscovery(
    context: Context,
    private val serviceType: String = SERVICE_TYPE_TLS_PAIRING,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onServiceFound: (DiscoveredPairingService) -> Unit,
    private val onServiceLost: () -> Unit
) {

    private val nsdManager: NsdManager? =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val lock = Any()
    private val resolveQueue = ArrayDeque<PendingResolve>()

    private var running = false
    private var registered = false
    private var stopPending = false
    private var resolving = false
    private var activeServiceName: String? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val manager = nsdManager ?: return

        val listenerToStart: NsdManager.DiscoveryListener
        synchronized(lock) {
            if (running) return
            running = true
            stopPending = false
            activeServiceName = null
            resolveQueue.clear()
            resolving = false
            listenerToStart = createDiscoveryListener()
            discoveryListener = listenerToStart
        }

        runCatching {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listenerToStart)
        }.onFailure { error ->
            Log.w(TAG, "Failed to start mDNS discovery for $serviceType", error)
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
            activeServiceName = null
            resolveQueue.clear()
            resolving = false
            if (registered) {
                listenerToStop = discoveryListener
                stopPending = false
            } else {
                // Discovery start callback has not fired yet; defer stop until onDiscoveryStarted
                stopPending = true
                listenerToStop = null
            }
        }

        if (manager != null && listenerToStop != null) {
            runCatching {
                manager.stopServiceDiscovery(listenerToStop)
            }.onFailure { error ->
                Log.w(TAG, "Failed to stop mDNS discovery", error)
            }
        }
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun createDiscoveryListener(): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                val shouldStopNow: Boolean
                synchronized(lock) {
                    registered = true
                    shouldStopNow = stopPending || !running
                    if (shouldStopNow) {
                        stopPending = false
                    }
                }
                if (shouldStopNow) {
                    runCatching { nsdManager?.stopServiceDiscovery(this) }
                }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "mDNS onStartDiscoveryFailed: code=$errorCode")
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
                Log.w(TAG, "mDNS onStopDiscoveryFailed: code=$errorCode")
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
                drainResolveQueue()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val lostActive = synchronized(lock) {
                    val matched = activeServiceName != null && activeServiceName == serviceInfo.serviceName
                    if (matched) {
                        activeServiceName = null
                    }
                    matched
                }
                if (lostActive) {
                    onServiceLost()
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun drainResolveQueue() {
        val manager = nsdManager ?: return
        val next: PendingResolve = synchronized(lock) {
            if (!running || resolving || resolveQueue.isEmpty()) return
            resolving = true
            resolveQueue.removeFirst()
        }

        runCatching {
            manager.resolveService(next.info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    var shouldRetry = false
                    synchronized(lock) {
                        resolving = false
                        if (running &&
                            errorCode == NsdManager.FAILURE_ALREADY_ACTIVE &&
                            next.attempts < MAX_RESOLVE_RETRIES
                        ) {
                            shouldRetry = true
                        }
                    }
                    if (shouldRetry) {
                        scope.launch {
                            delay(RESOLVE_RETRY_DELAY_MS)
                            synchronized(lock) {
                                if (running) {
                                    resolveQueue.addLast(
                                        PendingResolve(serviceInfo, next.attempts + 1)
                                    )
                                }
                            }
                            drainResolveQueue()
                        }
                    } else {
                        drainResolveQueue()
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    synchronized(lock) {
                        resolving = false
                    }
                    val hostAddress = serviceInfo.host?.hostAddress
                    val port = serviceInfo.port
                    val name = serviceInfo.serviceName.orEmpty()
                    if (!hostAddress.isNullOrBlank() && port in 1..65535) {
                        verifyAndDispatchResolvedService(name, hostAddress, port)
                    }
                    drainResolveQueue()
                }
            })
        }.onFailure { error ->
            Log.w(TAG, "resolveService failed", error)
            synchronized(lock) {
                resolving = false
            }
            drainResolveQueue()
        }
    }

    private fun verifyAndDispatchResolvedService(
        serviceName: String,
        hostAddress: String,
        port: Int
    ) {
        scope.launch {
            val stillRunning = synchronized(lock) { running }
            if (!stillRunning) return@launch

            if (!isLocalDeviceAddress(hostAddress)) {
                return@launch
            }
            if (!isLocalPortListening(hostAddress, port)) {
                return@launch
            }

            val dispatch = synchronized(lock) {
                if (!running) {
                    false
                } else {
                    activeServiceName = serviceName
                    true
                }
            }
            if (dispatch) {
                onServiceFound(
                    DiscoveredPairingService(
                        host = hostAddress,
                        port = port,
                        serviceName = serviceName
                    )
                )
            }
        }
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
                    if (addr != null && stripIpv6Zone(addr) == stripIpv6Zone(hostAddress)) {
                        return true
                    }
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun isLocalPortListening(hostAddress: String, port: Int): Boolean {
        // If binding fails with IOException/BindException, adbd is actively listening on this port.
        if (isAddressPortOccupied(PairingInputParser.DEFAULT_HOST, port)) return true
        if (hostAddress != PairingInputParser.DEFAULT_HOST && isAddressPortOccupied(hostAddress, port)) {
            return true
        }
        return false
    }

    private fun isAddressPortOccupied(host: String, port: Int): Boolean {
        return try {
            ServerSocket().use { socket ->
                socket.reuseAddress = false
                socket.bind(InetSocketAddress(host, port), 1)
                false
            }
        } catch (_: IOException) {
            true
        }
    }

    private fun stripIpv6Zone(address: String): String = address.substringBefore('%')

    private data class PendingResolve(
        val info: NsdServiceInfo,
        val attempts: Int
    )

    companion object {
        private const val TAG = "LocalAdbMdnsDiscovery"
        const val SERVICE_TYPE_TLS_PAIRING = "_adb-tls-pairing._tcp"
        private const val MAX_RESOLVE_RETRIES = 3
        private const val RESOLVE_RETRY_DELAY_MS = 200L
    }
}

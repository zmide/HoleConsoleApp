package com.tzmax.xhole.core.bridge

import com.tzmax.xhole.core.shizuku.DevToolsSocketInfo
import com.tzmax.xhole.core.shizuku.ForwardEntry
import kotlinx.coroutines.flow.StateFlow

/**
 * Unified privileged device channel capable of discovering DevTools abstract unix sockets
 * and bridging them to local loopback TCP ports.
 * Implemented by both WirelessAdbBridgeManager (non-root Android 11-15 via u:r:adbd:s0)
 * and ShizukuBridgeManager (Root / Shizuku UserService).
 */
interface DeviceBridgeProvider {
    val providerId: String
    val displayName: String
    val isReady: Boolean
    val activeForwards: StateFlow<List<ForwardEntry>>

    suspend fun scanSockets(): Result<List<DevToolsSocketInfo>>
    suspend fun ensureForward(socketName: String, preferredPort: Int = 0): Result<ForwardEntry>
    suspend fun stopForward(localPort: Int): Result<Boolean>
    suspend fun stopAllForwards(): Result<Unit>
}

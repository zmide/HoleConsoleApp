package com.tzmax.xhole.core.monitor

import com.tzmax.xhole.core.cdp.DevToolsTarget

data class MonitorConfig(
    val host: String = "127.0.0.1",
    val port: Int,
    val pollIntervalMs: Long = 1_500L,
    val includeNonPageTargets: Boolean = false
)

enum class MonitorPhase {
    IDLE,
    WAITING_PORT,
    CONNECTED,
    ERROR
}

data class MonitorState(
    val phase: MonitorPhase = MonitorPhase.IDLE,
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val targets: List<DevToolsTarget> = emptyList(),
    val injectedCount: Int = 0,
    val failedCount: Int = 0,
    val lastSyncTimeMs: Long = 0L,
    val statusMessage: String = "未启动监控"
) {
    val isRunning: Boolean
        get() = phase == MonitorPhase.WAITING_PORT || phase == MonitorPhase.CONNECTED
}

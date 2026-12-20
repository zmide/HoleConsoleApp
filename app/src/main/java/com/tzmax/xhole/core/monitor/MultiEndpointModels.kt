package com.tzmax.xhole.core.monitor

import com.tzmax.xhole.core.cdp.DevToolsTarget

enum class EndpointSource {
    AUTO_APP,
    CUSTOM_PORT
}

enum class EndpointHealth {
    CONNECTING,
    CONNECTED,
    WAITING,
    FROZEN_OR_UNREACHABLE,
    EXCLUDED
}

data class ManagedEndpointUi(
    val endpointId: String,
    val source: EndpointSource,
    val displayName: String,
    val packageName: String? = null,
    val socketName: String? = null,
    val browser: String? = null,
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val health: EndpointHealth = EndpointHealth.CONNECTING,
    val healthMessage: String = "",
    val targets: List<DevToolsTarget> = emptyList(),
    val persistentCount: Int = 0
)

data class GlobalMonitorState(
    val isRunning: Boolean = false,
    val activeBridgeName: String? = null,
    val endpoints: List<ManagedEndpointUi> = emptyList(),
    val totalTargets: Int = 0,
    val injectedCount: Int = 0,
    val failedCount: Int = 0,
    val summaryMessage: String = "未启动全自动监控"
) {
    val activeEndpointCount: Int
        get() = endpoints.count { it.health == EndpointHealth.CONNECTED }
}

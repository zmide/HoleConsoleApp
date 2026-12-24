package com.tzmax.xhole.core.bridge

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface PairingSessionPhase {
    data object Idle : PairingSessionPhase
    data object Searching : PairingSessionPhase
    data class ServiceFound(val service: DiscoveredPairingService) : PairingSessionPhase
    data class Pairing(val host: String, val port: Int) : PairingSessionPhase
    data class PairedConnecting(val host: String, val port: Int) : PairingSessionPhase
    data class Completed(val message: String, val autoConnected: Boolean) : PairingSessionPhase
    data class Failed(
        val message: String,
        val activeService: DiscoveredPairingService?
    ) : PairingSessionPhase
}

data class WirelessPairingUiState(
    val isServiceRunning: Boolean = false,
    val isOverlayVisible: Boolean = false,
    val isOverlayMinimized: Boolean = false,
    val phase: PairingSessionPhase = PairingSessionPhase.Idle,
    val discoveredService: DiscoveredPairingService? = null
)

sealed interface PairingSubmitResult {
    data class Success(val message: String, val autoConnected: Boolean) : PairingSubmitResult
    data class Failure(val message: String) : PairingSubmitResult
    data object Busy : PairingSubmitResult
}

/**
 * Single source of truth for the multi-channel Wireless ADB pairing workflow
 * (Notification Direct Reply, Floating Overlay Window, Quick Settings Tile, and Pairing Activity).
 */
class WirelessPairingCoordinator(
    private val pairFn: suspend (host: String, port: Int, code: String, fallbackHost: String?) -> Result<Unit>,
    private val autoConnectFn: suspend (pairedHost: String) -> Result<Unit>,
    private val onConnected: () -> Unit = {},
    private val settleDelayMs: Long = 450L,
    private val retryConnectDelayMs: Long = 650L
) {

    private val submitMutex = Mutex()
    private val _uiState = MutableStateFlow(WirelessPairingUiState())
    val uiState: StateFlow<WirelessPairingUiState> = _uiState.asStateFlow()

    fun onServiceStarted(initialDiscovered: DiscoveredPairingService?) {
        _uiState.update { current ->
            val service = initialDiscovered ?: current.discoveredService
            val nextPhase = when (current.phase) {
                is PairingSessionPhase.Pairing,
                is PairingSessionPhase.PairedConnecting -> current.phase
                else -> if (service != null) {
                    PairingSessionPhase.ServiceFound(service)
                } else {
                    PairingSessionPhase.Searching
                }
            }
            current.copy(
                isServiceRunning = true,
                discoveredService = service,
                phase = nextPhase
            )
        }
    }

    fun onServiceStopped() {
        _uiState.update { current ->
            val nextPhase = when (current.phase) {
                is PairingSessionPhase.Completed -> current.phase
                else -> PairingSessionPhase.Idle
            }
            current.copy(
                isServiceRunning = false,
                isOverlayVisible = false,
                isOverlayMinimized = false,
                phase = nextPhase
            )
        }
    }

    fun onOverlayStateChanged(visible: Boolean, minimized: Boolean) {
        _uiState.update { current ->
            current.copy(
                isOverlayVisible = visible,
                isOverlayMinimized = if (visible) minimized else false
            )
        }
    }

    fun onDiscoveredServiceChanged(service: DiscoveredPairingService?) {
        _uiState.update { current ->
            val nextPhase = when (val phase = current.phase) {
                is PairingSessionPhase.Pairing,
                is PairingSessionPhase.PairedConnecting,
                is PairingSessionPhase.Completed -> phase

                is PairingSessionPhase.Failed -> {
                    val previousPort = phase.activeService?.port
                    if (service != null && service.port != previousPort) {
                        // A brand-new pairing dialog opened with a fresh port -> clear stale error
                        PairingSessionPhase.ServiceFound(service)
                    } else {
                        phase.copy(activeService = service)
                    }
                }

                PairingSessionPhase.Idle -> {
                    if (current.isServiceRunning) {
                        if (service != null) {
                            PairingSessionPhase.ServiceFound(service)
                        } else {
                            PairingSessionPhase.Searching
                        }
                    } else {
                        PairingSessionPhase.Idle
                    }
                }

                PairingSessionPhase.Searching,
                is PairingSessionPhase.ServiceFound -> {
                    if (service != null) {
                        PairingSessionPhase.ServiceFound(service)
                    } else if (current.isServiceRunning) {
                        PairingSessionPhase.Searching
                    } else {
                        PairingSessionPhase.Idle
                    }
                }
            }
            current.copy(
                discoveredService = service,
                phase = nextPhase
            )
        }
    }

    fun resetToSearching() {
        _uiState.update { current ->
            val service = current.discoveredService
            val nextPhase = when {
                service != null -> PairingSessionPhase.ServiceFound(service)
                current.isServiceRunning -> PairingSessionPhase.Searching
                else -> PairingSessionPhase.Idle
            }
            current.copy(phase = nextPhase)
        }
    }

    suspend fun submitRawReply(rawInput: String): PairingSubmitResult {
        val discovered = _uiState.value.discoveredService
        val parsed = PairingInputParser.parse(
            rawInput = rawInput,
            fallbackHost = PairingInputParser.DEFAULT_HOST,
            discoveredPort = discovered?.port,
            discoveredHost = discovered?.host
        )
        return executeParsed(parsed)
    }

    suspend fun submitExplicit(
        host: String = PairingInputParser.DEFAULT_HOST,
        portRaw: String,
        codeRaw: String
    ): PairingSubmitResult {
        val discovered = _uiState.value.discoveredService
        val parsed = PairingInputParser.parseExplicit(
            hostRaw = host,
            portRaw = portRaw,
            codeRaw = codeRaw,
            discoveredHost = discovered?.host
        )
        return executeParsed(parsed)
    }

    private suspend fun executeParsed(parsed: ParsedPairingInput): PairingSubmitResult {
        if (!submitMutex.tryLock()) {
            return PairingSubmitResult.Busy
        }
        return try {
            when (parsed) {
                is ParsedPairingInput.Invalid -> {
                    val active = _uiState.value.discoveredService
                    _uiState.update {
                        it.copy(phase = PairingSessionPhase.Failed(parsed.reason, active))
                    }
                    PairingSubmitResult.Failure(parsed.reason)
                }

                is ParsedPairingInput.Valid -> {
                    _uiState.update {
                        it.copy(phase = PairingSessionPhase.Pairing(parsed.host, parsed.port))
                    }

                    val pairResult = pairFn(
                        parsed.host,
                        parsed.port,
                        parsed.pairingCode,
                        parsed.fallbackHost
                    )

                    if (pairResult.isFailure) {
                        val errorMsg = pairResult.exceptionOrNull()?.message
                            ?: "配对失败，请核对 6 位配对码和端口是否正确"
                        val active = _uiState.value.discoveredService
                        _uiState.update {
                            it.copy(phase = PairingSessionPhase.Failed(errorMsg, active))
                        }
                        return PairingSubmitResult.Failure(errorMsg)
                    }

                    _uiState.update {
                        it.copy(
                            phase = PairingSessionPhase.PairedConnecting(parsed.host, parsed.port)
                        )
                    }

                    val connected = attemptAutoConnectWithRetry(parsed.host)
                    val completionMsg = if (connected) {
                        if (parsed.host != PairingInputParser.DEFAULT_HOST && !parsed.host.equals("localhost", ignoreCase = true)) {
                            "已与 ${parsed.host} 配对成功，并自动建立无线调试连接"
                        } else {
                            "配对成功，并已自动连接无线调试 ADB"
                        }
                    } else {
                        "无线调试配对成功！返回应用后在设备列表或「自动连接 ADB」即可连接"
                    }
                    if (connected) {
                        onConnected()
                    }
                    _uiState.update {
                        it.copy(
                            phase = PairingSessionPhase.Completed(
                                message = completionMsg,
                                autoConnected = connected
                            )
                        )
                    }
                    PairingSubmitResult.Success(
                        message = completionMsg,
                        autoConnected = connected
                    )
                }
            }
        } finally {
            submitMutex.unlock()
        }
    }

    private suspend fun attemptAutoConnectWithRetry(pairedHost: String): Boolean {
        if (settleDelayMs > 0L) {
            delay(settleDelayMs)
        }
        if (autoConnectFn(pairedHost).isSuccess) {
            return true
        }
        if (retryConnectDelayMs > 0L) {
            delay(retryConnectDelayMs)
        }
        return autoConnectFn(pairedHost).isSuccess
    }
}

package com.tzmax.xhole.core.bridge

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WirelessPairingCoordinatorTest {

    @Test
    fun serviceLifecycle_tracksSearchingFoundAndLostTransitions() {
        val coordinator = WirelessPairingCoordinator(
            pairFn = { _, _, _, _ -> Result.success(Unit) },
            autoConnectFn = { _ -> Result.success(Unit) },
            settleDelayMs = 0L,
            retryConnectDelayMs = 0L
        )

        coordinator.onServiceStarted(null)
        assertTrue(coordinator.uiState.value.isServiceRunning)
        assertEquals(PairingSessionPhase.Searching, coordinator.uiState.value.phase)

        val discovered = DiscoveredPairingService(host = "192.168.1.5", port = 37123)
        coordinator.onDiscoveredServiceChanged(discovered)
        assertEquals(PairingSessionPhase.ServiceFound(discovered), coordinator.uiState.value.phase)
        assertEquals(discovered, coordinator.uiState.value.discoveredService)

        coordinator.onDiscoveredServiceChanged(null)
        assertEquals(PairingSessionPhase.Searching, coordinator.uiState.value.phase)
        assertNull(coordinator.uiState.value.discoveredService)

        coordinator.onServiceStopped()
        assertFalse(coordinator.uiState.value.isServiceRunning)
        assertEquals(PairingSessionPhase.Idle, coordinator.uiState.value.phase)
    }

    @Test
    fun submitRawReply_pairsAndRetriesAutoConnectToSuccess() = runTest {
        var pairCall: Triple<String, Int, String>? = null
        var fallbackSeen: String? = null
        var connectAttempts = 0
        var connectedCallbackCount = 0

        var lastAutoConnectHost: String? = null
        val coordinator = WirelessPairingCoordinator(
            pairFn = { host, port, code, fallbackHost ->
                pairCall = Triple(host, port, code)
                fallbackSeen = fallbackHost
                Result.success(Unit)
            },
            autoConnectFn = { pairedHost ->
                lastAutoConnectHost = pairedHost
                connectAttempts += 1
                if (connectAttempts == 1) Result.failure(IOException("transient"))
                else Result.success(Unit)
            },
            onConnected = { connectedCallbackCount += 1 },
            settleDelayMs = 0L,
            retryConnectDelayMs = 0L
        )

        coordinator.onServiceStarted(DiscoveredPairingService(host = "192.168.1.9", port = 41520))
        val result = coordinator.submitRawReply("654321")

        assertTrue(result is PairingSubmitResult.Success)
        val success = result as PairingSubmitResult.Success
        assertTrue(success.autoConnected)
        assertEquals("127.0.0.1", lastAutoConnectHost)
        assertEquals(Triple("127.0.0.1", 41520, "654321"), pairCall)
        assertEquals("192.168.1.9", fallbackSeen)
        assertEquals(2, connectAttempts)
        assertEquals(1, connectedCallbackCount)
        assertTrue(coordinator.uiState.value.phase is PairingSessionPhase.Completed)
    }

    @Test
    fun submitRawReply_whenPairSucceedsButAutoConnectFails_stillCompletesPairing() = runTest {
        val coordinator = WirelessPairingCoordinator(
            pairFn = { _, _, _, _ -> Result.success(Unit) },
            autoConnectFn = { _ -> Result.failure(IOException("no connect port")) },
            settleDelayMs = 0L,
            retryConnectDelayMs = 0L
        )

        coordinator.onServiceStarted(null)
        val result = coordinator.submitRawReply("37123 123456")

        assertTrue(result is PairingSubmitResult.Success)
        val success = result as PairingSubmitResult.Success
        assertFalse(success.autoConnected)
        val phase = coordinator.uiState.value.phase as PairingSessionPhase.Completed
        assertFalse(phase.autoConnected)
    }

    @Test
    fun submitExplicit_failurePreservesServiceAndClearsWhenNewPortDiscovered() = runTest {
        val coordinator = WirelessPairingCoordinator(
            pairFn = { _, _, _, _ -> Result.failure(IOException("wrong pairing code")) },
            autoConnectFn = { _ -> Result.success(Unit) },
            settleDelayMs = 0L,
            retryConnectDelayMs = 0L
        )

        val firstService = DiscoveredPairingService(host = "192.168.1.2", port = 37001)
        coordinator.onServiceStarted(firstService)

        val failure = coordinator.submitExplicit(portRaw = "37001", codeRaw = "000000")
        assertTrue(failure is PairingSubmitResult.Failure)
        val failedPhase = coordinator.uiState.value.phase as PairingSessionPhase.Failed
        assertEquals(firstService, failedPhase.activeService)

        // When user reopens Settings pairing dialog and a new port appears, stale failure resets cleanly
        val secondService = DiscoveredPairingService(host = "192.168.1.2", port = 37002)
        coordinator.onDiscoveredServiceChanged(secondService)
        assertEquals(PairingSessionPhase.ServiceFound(secondService), coordinator.uiState.value.phase)
    }

    @Test
    fun concurrentSubmit_isRejectedWithBusy() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val coordinator = WirelessPairingCoordinator(
            pairFn = { _, _, _, _ ->
                calls += 1
                gate.await()
                Result.success(Unit)
            },
            autoConnectFn = { _ -> Result.success(Unit) },
            settleDelayMs = 0L,
            retryConnectDelayMs = 0L
        )

        coordinator.onServiceStarted(DiscoveredPairingService("127.0.0.1", 37123))

        val firstJob = async { coordinator.submitRawReply("123456") }
        // Yield until firstJob acquires the lock and enters pairFn
        kotlinx.coroutines.yield()
        val secondResult = coordinator.submitRawReply("123456")
        assertEquals(PairingSubmitResult.Busy, secondResult)

        gate.complete(Unit)
        assertTrue(firstJob.await() is PairingSubmitResult.Success)
        assertEquals(1, calls)
    }

    @Test
    fun submitExplicit_remoteLanHost_passesRemoteHostToAutoConnect() = runTest {
        var connectedHost: String? = null
        val coordinator = WirelessPairingCoordinator(
            pairFn = { _, _, _, _ -> Result.success(Unit) },
            autoConnectFn = { pairedHost ->
                connectedHost = pairedHost
                Result.success(Unit)
            },
            settleDelayMs = 0L,
            retryConnectDelayMs = 0L
        )

        val result = coordinator.submitExplicit(
            host = "192.168.43.88",
            portRaw = "39123",
            codeRaw = "778899"
        )
        assertTrue(result is PairingSubmitResult.Success)
        assertEquals("192.168.43.88", connectedHost)
        assertTrue((result as PairingSubmitResult.Success).message.contains("192.168.43.88"))
    }
}

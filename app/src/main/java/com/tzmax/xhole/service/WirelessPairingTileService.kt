package com.tzmax.xhole.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.R
import com.tzmax.xhole.core.bridge.PairingSessionPhase
import com.tzmax.xhole.ui.pairing.WirelessSettingsNavigator

/**
 * Optional Quick Settings Tile allowing users to launch the Wireless ADB pairing
 * floating window or notification search directly while already inside Android Settings.
 */
class WirelessPairingTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        val coordinator = HoleApplication.from(this).container.wirelessPairingCoordinator
        val state = coordinator.uiState.value

        if (!state.isServiceRunning) {
            if (WirelessSettingsNavigator.canDrawOverlays(this)) {
                WirelessPairingService.showOverlay(this, startMinimized = false)
            } else {
                WirelessPairingService.startSearch(this)
            }
        } else if (!state.isOverlayVisible && WirelessSettingsNavigator.canDrawOverlays(this)) {
            WirelessPairingService.showOverlay(this, startMinimized = false)
        } else {
            WirelessPairingService.stop(this)
        }

        refreshTileState()
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val state = HoleApplication.from(this).container.wirelessPairingCoordinator.uiState.value

        tile.state = if (state.isServiceRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_wireless_pairing_label)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (val phase = state.phase) {
                is PairingSessionPhase.ServiceFound -> getString(R.string.tile_subtitle_found, phase.service.port)
                is PairingSessionPhase.Pairing -> getString(R.string.overlay_bubble_pairing)
                is PairingSessionPhase.PairedConnecting -> getString(R.string.overlay_bubble_connecting)
                is PairingSessionPhase.Completed -> getString(R.string.overlay_bubble_completed)
                is PairingSessionPhase.Failed -> getString(R.string.overlay_bubble_failed)
                PairingSessionPhase.Searching -> getString(R.string.tile_subtitle_searching)
                PairingSessionPhase.Idle -> getString(R.string.tile_subtitle_idle)
            }
        }
        tile.updateTile()
    }
}

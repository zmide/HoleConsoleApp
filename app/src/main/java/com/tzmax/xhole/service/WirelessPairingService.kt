package com.tzmax.xhole.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.R
import com.tzmax.xhole.core.bridge.PairingSessionPhase
import com.tzmax.xhole.core.bridge.WirelessPairingUiState
import com.tzmax.xhole.ui.MainActivity
import com.tzmax.xhole.ui.pairing.PairingFloatingWindow
import com.tzmax.xhole.ui.pairing.WirelessPairingActivity
import com.tzmax.xhole.ui.pairing.WirelessSettingsNavigator
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Shizuku-style Foreground Service for Android 11+ Wireless ADB Pairing:
 * 1. Discovers `_adb-tls-pairing._tcp` in the background via LocalAdbMdnsDiscovery.
 * 2. Provides Notification Bar direct reply (RemoteInput) so users can enter the 6-digit code
 *    (or `port code` fallback) directly without leaving Android's Settings pairing dialog.
 * 3. Hosts the optional draggable Floating Overlay Window (`PairingFloatingWindow`) for OEM ROMs
 *    where notification direct reply is restricted or hidden.
 */
class WirelessPairingService : LifecycleService() {

    private var stateObserverJob: Job? = null
    private var floatingWindow: PairingFloatingWindow? = null
    private var lastAlertedPort: Int? = null
    private var foregroundStarted: Boolean = false

    private val container by lazy { HoleApplication.from(this).container }

    override fun onCreate() {
        super.onCreate()
        WirelessSettingsNavigator.ensurePairingNotificationChannel(this)
        floatingWindow = PairingFloatingWindow(
            serviceContext = this,
            onSubmitPair = { portRaw, codeRaw ->
                lifecycleScope.launch {
                    container.wirelessPairingCoordinator.submitExplicit(
                        portRaw = portRaw,
                        codeRaw = codeRaw
                    )
                }
            },
            onReturnToApp = {
                openMainAppAndStop()
            },
            onCloseOverlay = {
                hideOverlayWindow()
                if (container.wirelessPairingCoordinator.uiState.value.phase is PairingSessionPhase.Completed) {
                    stopSelfSafely()
                }
            },
            onFinishAndStop = {
                stopSelfSafely()
            },
            onVisibilityChanged = { visible, minimized ->
                container.wirelessPairingCoordinator.onOverlayStateChanged(visible, minimized)
                if (foregroundStarted) {
                    updateNotification(container.wirelessPairingCoordinator.uiState.value, forceAlert = false)
                }
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: ACTION_START_SEARCH

        when (action) {
            ACTION_STOP -> {
                stopSelfSafely()
                return START_NOT_STICKY
            }

            ACTION_OPEN_APP_AND_STOP -> {
                openMainAppAndStop()
                return START_NOT_STICKY
            }

            ACTION_HIDE_OVERLAY -> {
                hideOverlayWindow()
                if (container.wirelessPairingCoordinator.uiState.value.phase is PairingSessionPhase.Completed) {
                    stopSelfSafely()
                }
                return START_NOT_STICKY
            }

            ACTION_RESTART_DISCOVERY -> {
                lastAlertedPort = null
                ensureSessionActive()
                container.wirelessPairingCoordinator.resetToSearching()
                container.wirelessAdbBridgeManager.restartPairingPortDiscovery()
                return START_REDELIVER_INTENT
            }

            ACTION_SHOW_OVERLAY -> {
                val startMinimized = intent?.getBooleanExtra(EXTRA_START_MINIMIZED, false) ?: false
                ensureSessionActive()
                showOverlayWindow(startMinimized = startMinimized)
                return START_REDELIVER_INTENT
            }

            ACTION_REPLY -> {
                val replyText = intent?.let { RemoteInput.getResultsFromIntent(it) }
                    ?.getCharSequence(KEY_PAIRING_CODE)
                    ?.toString()
                    .orEmpty()
                ensureSessionActive()
                if (replyText.isNotBlank()) {
                    lifecycleScope.launch {
                        container.wirelessPairingCoordinator.submitRawReply(replyText)
                    }
                } else {
                    updateNotification(container.wirelessPairingCoordinator.uiState.value, forceAlert = false)
                }
                return START_REDELIVER_INTENT
            }

            ACTION_START_SEARCH -> {
                val alsoShowOverlay = intent?.getBooleanExtra(EXTRA_SHOW_OVERLAY, false) ?: false
                val startMinimized = intent?.getBooleanExtra(EXTRA_START_MINIMIZED, false) ?: false
                ensureSessionActive()
                if (alsoShowOverlay) {
                    showOverlayWindow(startMinimized = startMinimized)
                }
                return START_REDELIVER_INTENT
            }

            else -> {
                ensureSessionActive()
                return START_REDELIVER_INTENT
            }
        }
    }

    override fun onDestroy() {
        stateObserverJob?.cancel()
        stateObserverJob = null
        floatingWindow?.hide()
        floatingWindow = null
        container.wirelessAdbBridgeManager.stopPairingPortDiscovery(DISCOVERY_OWNER)
        container.wirelessPairingCoordinator.onServiceStopped()
        foregroundStarted = false
        requestTileRefresh()
        super.onDestroy()
    }

    private fun ensureSessionActive() {
        val coordinator = container.wirelessPairingCoordinator
        val adbManager = container.wirelessAdbBridgeManager
        adbManager.startPairingPortDiscovery(DISCOVERY_OWNER)
        coordinator.onServiceStarted(adbManager.discoveredPairingService.value)

        if (!foregroundStarted) {
            startForegroundWithNotification(coordinator.uiState.value)
            foregroundStarted = true
        }
        observeCoordinatorState()
        requestTileRefresh()
    }

    private fun showOverlayWindow(startMinimized: Boolean) {
        if (!WirelessSettingsNavigator.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                getString(R.string.toast_overlay_permission_required),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val state = container.wirelessPairingCoordinator.uiState.value
        val shown = floatingWindow?.show(startMinimized = startMinimized, currentState = state) ?: false
        if (!shown) {
            Toast.makeText(
                this,
                getString(R.string.toast_overlay_show_failed),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun hideOverlayWindow() {
        floatingWindow?.hide()
    }

    private fun observeCoordinatorState() {
        if (stateObserverJob != null) return
        stateObserverJob = lifecycleScope.launch {
            container.wirelessPairingCoordinator.uiState.collectLatest { state ->
                floatingWindow?.render(state)
                requestTileRefresh()

                when (val phase = state.phase) {
                    is PairingSessionPhase.ServiceFound -> {
                        val isNewPort = phase.service.port != lastAlertedPort
                        if (isNewPort) {
                            lastAlertedPort = phase.service.port
                        }
                        updateNotification(state, forceAlert = isNewPort)
                    }

                    is PairingSessionPhase.Completed -> {
                        container.wirelessAdbBridgeManager.stopPairingPortDiscovery(DISCOVERY_OWNER)
                        if (floatingWindow?.showing == true) {
                            // Keep service alive while the floating success card is visible
                            updateNotification(state, forceAlert = true)
                        } else {
                            // Pure notification mode: post standalone auto-cancel result notification & stop FGS
                            postCompletedResultNotification(phase)
                            stopSelfSafely()
                        }
                    }

                    is PairingSessionPhase.Failed -> {
                        updateNotification(state, forceAlert = true)
                    }

                    else -> {
                        updateNotification(state, forceAlert = false)
                    }
                }
            }
        }
    }

    private fun startForegroundWithNotification(state: WirelessPairingUiState) {
        val notification = buildNotification(state, silent = true)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, FOREGROUND_NOTIFICATION_ID, notification, serviceType)
    }

    private fun updateNotification(state: WirelessPairingUiState, forceAlert: Boolean) {
        if (!foregroundStarted) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(FOREGROUND_NOTIFICATION_ID, buildNotification(state, silent = !forceAlert))
    }

    private fun buildNotification(state: WirelessPairingUiState, silent: Boolean): Notification {
        val openPairingPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_PAIRING,
            Intent(this, WirelessPairingActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            Intent(this, WirelessPairingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showOverlayPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_SHOW_OVERLAY,
            Intent(this, WirelessPairingService::class.java).apply {
                action = ACTION_SHOW_OVERLAY
                putExtra(EXTRA_START_MINIMIZED, false)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Use PendingIntent.getActivity directly (no Service trampoline on Android 12+)
        val openMainAndStopPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_MAIN,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_STOP_PAIRING_SERVICE, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canOfferOverlayAction =
            WirelessSettingsNavigator.canDrawOverlays(this) && !state.isOverlayVisible

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wireless_pair)
            .setOngoing(true)
            .setOnlyAlertOnce(silent)
            .setSilent(silent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPairingPendingIntent)

        when (val phase = state.phase) {
            is PairingSessionPhase.ServiceFound -> {
                val port = phase.service.port
                builder
                    .setContentTitle(getString(R.string.notif_pairing_found_title, port))
                    .setContentText(getString(R.string.notif_pairing_found_text))
                    .setStyle(
                        NotificationCompat.BigTextStyle()
                            .bigText(getString(R.string.notif_pairing_found_big_text, port))
                    )
                    .addAction(
                        buildRemoteInputAction(
                            actionLabel = getString(R.string.notif_action_enter_code),
                            inputHint = getString(R.string.notif_input_hint_with_port, port)
                        )
                    )
                if (canOfferOverlayAction) {
                    builder.addAction(0, getString(R.string.notif_action_show_overlay), showOverlayPendingIntent)
                }
                builder.addAction(0, getString(R.string.notif_action_stop_pairing), stopPendingIntent)
            }

            is PairingSessionPhase.Pairing -> {
                builder
                    .setContentTitle(getString(R.string.notif_pairing_working_title))
                    .setContentText(getString(R.string.notif_pairing_working_text, phase.host, phase.port))
                    .setProgress(0, 0, true)
            }

            is PairingSessionPhase.PairedConnecting -> {
                builder
                    .setContentTitle(getString(R.string.notif_pairing_connecting_title))
                    .setContentText(getString(R.string.notif_pairing_connecting_text))
                    .setProgress(0, 0, true)
            }

            is PairingSessionPhase.Completed -> {
                builder
                    .setContentTitle(getString(R.string.notif_pairing_success_title))
                    .setContentText(phase.message)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(phase.message))
                    .setContentIntent(openMainAndStopPendingIntent)
                    .addAction(0, getString(R.string.overlay_action_return_app), openMainAndStopPendingIntent)
                    .addAction(0, getString(R.string.overlay_action_close), stopPendingIntent)
            }

            is PairingSessionPhase.Failed -> {
                val activePort = phase.activeService?.port
                val hint = if (activePort != null) {
                    getString(R.string.notif_input_hint_with_port, activePort)
                } else {
                    getString(R.string.notif_input_hint_manual)
                }
                builder
                    .setContentTitle(getString(R.string.notif_pairing_failed_title))
                    .setContentText(phase.message)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(phase.message))
                    .addAction(
                        buildRemoteInputAction(
                            actionLabel = getString(R.string.notif_action_retry_code),
                            inputHint = hint
                        )
                    )
                if (canOfferOverlayAction) {
                    builder.addAction(0, getString(R.string.notif_action_show_overlay), showOverlayPendingIntent)
                }
                builder.addAction(0, getString(R.string.notif_action_stop_pairing), stopPendingIntent)
            }

            PairingSessionPhase.Searching,
            PairingSessionPhase.Idle -> {
                builder
                    .setContentTitle(getString(R.string.notif_pairing_searching_title))
                    .setContentText(getString(R.string.notif_pairing_searching_text))
                    .setStyle(
                        NotificationCompat.BigTextStyle()
                            .bigText(getString(R.string.notif_pairing_searching_big_text))
                    )
                    .addAction(
                        buildRemoteInputAction(
                            actionLabel = getString(R.string.notif_action_manual_reply),
                            inputHint = getString(R.string.notif_input_hint_manual)
                        )
                    )
                if (canOfferOverlayAction) {
                    builder.addAction(0, getString(R.string.notif_action_show_overlay), showOverlayPendingIntent)
                }
                builder.addAction(0, getString(R.string.notif_action_stop_pairing), stopPendingIntent)
            }
        }

        return builder.build()
    }

    private fun buildRemoteInputAction(
        actionLabel: String,
        inputHint: String
    ): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel(inputHint)
            .build()

        val replyIntent = Intent(this, WirelessPairingService::class.java).apply {
            action = ACTION_REPLY
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_REPLY,
            replyIntent,
            flags
        )

        return NotificationCompat.Action.Builder(
            R.drawable.ic_wireless_pair,
            actionLabel,
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
    }

    private fun postCompletedResultNotification(phase: PairingSessionPhase.Completed) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val openMainIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openMainPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_RESULT_OPEN,
            openMainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val resultNotification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wireless_pair)
            .setContentTitle(getString(R.string.notif_pairing_success_title))
            .setContentText(phase.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(phase.message))
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openMainPendingIntent)
            .build()

        manager.notify(RESULT_NOTIFICATION_ID, resultNotification)
    }

    private fun openMainAppAndStop() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        runCatching { startActivity(openIntent) }
        stopSelfSafely()
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, WirelessPairingTileService::class.java)
            )
        }
    }

    private fun stopSelfSafely() {
        // Cancel observer BEFORE hiding overlay so Completed + !overlayVisible doesn't repost RESULT_NOTIFICATION_ID
        stateObserverJob?.cancel()
        stateObserverJob = null
        floatingWindow?.hide()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foregroundStarted = false
        stopSelf()
    }

    companion object {
        const val CHANNEL_ID = "hole_wireless_pairing"
        private const val FOREGROUND_NOTIFICATION_ID = 1002
        private const val RESULT_NOTIFICATION_ID = 1003
        private const val DISCOVERY_OWNER = "wireless_pairing_service"

        const val EXTRA_STOP_PAIRING_SERVICE = "extra_stop_pairing_service"
        private const val KEY_PAIRING_CODE = "wireless_pairing_code"
        private const val EXTRA_SHOW_OVERLAY = "extra_show_overlay"
        private const val EXTRA_START_MINIMIZED = "extra_start_minimized"

        private const val REQUEST_CODE_OPEN_PAIRING = 2001
        private const val REQUEST_CODE_REPLY = 2002
        private const val REQUEST_CODE_SHOW_OVERLAY = 2003
        private const val REQUEST_CODE_STOP = 2004
        private const val REQUEST_CODE_OPEN_MAIN = 2005
        private const val REQUEST_CODE_RESULT_OPEN = 2006

        const val ACTION_START_SEARCH = "com.tzmax.xhole.action.WIRELESS_PAIR_START_SEARCH"
        const val ACTION_SHOW_OVERLAY = "com.tzmax.xhole.action.WIRELESS_PAIR_SHOW_OVERLAY"
        const val ACTION_HIDE_OVERLAY = "com.tzmax.xhole.action.WIRELESS_PAIR_HIDE_OVERLAY"
        const val ACTION_REPLY = "com.tzmax.xhole.action.WIRELESS_PAIR_REPLY"
        const val ACTION_RESTART_DISCOVERY = "com.tzmax.xhole.action.WIRELESS_PAIR_RESTART_DISCOVERY"
        const val ACTION_OPEN_APP_AND_STOP = "com.tzmax.xhole.action.WIRELESS_PAIR_OPEN_APP_AND_STOP"
        const val ACTION_STOP = "com.tzmax.xhole.action.WIRELESS_PAIR_STOP"

        fun startSearch(
            context: Context,
            showOverlay: Boolean = false,
            startMinimized: Boolean = false
        ) {
            val intent = Intent(context, WirelessPairingService::class.java).apply {
                action = ACTION_START_SEARCH
                putExtra(EXTRA_SHOW_OVERLAY, showOverlay)
                putExtra(EXTRA_START_MINIMIZED, startMinimized)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun showOverlay(context: Context, startMinimized: Boolean = false) {
            val intent = Intent(context, WirelessPairingService::class.java).apply {
                action = ACTION_SHOW_OVERLAY
                putExtra(EXTRA_START_MINIMIZED, startMinimized)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun hideOverlay(context: Context) {
            val intent = Intent(context, WirelessPairingService::class.java).apply {
                action = ACTION_HIDE_OVERLAY
            }
            runCatching { context.startService(intent) }
        }

        fun restartDiscovery(context: Context) {
            val intent = Intent(context, WirelessPairingService::class.java).apply {
                action = ACTION_RESTART_DISCOVERY
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WirelessPairingService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}

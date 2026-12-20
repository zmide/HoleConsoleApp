package com.tzmax.xhole.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.R
import com.tzmax.xhole.core.monitor.GlobalMonitorState
import com.tzmax.xhole.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service hosting MultiEndpointMonitorEngine so auto-discovery,
 * custom port monitoring, and document_start/document_idle injections survive backgrounding.
 */
class MonitorForegroundService : LifecycleService() {

    private var stateObserverJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val engine = HoleApplication.from(this).container.multiMonitorEngine

        when (intent?.action) {
            ACTION_STOP -> {
                engine.stop()
                stopSelfSafely()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                startForegroundWithNotification(engine.state.value)
                engine.start()
                observeEngineState()
                return START_REDELIVER_INTENT
            }
            else -> {
                if (!engine.state.value.isRunning) {
                    stopSelfSafely()
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        stateObserverJob?.cancel()
        stateObserverJob = null
        super.onDestroy()
    }

    private fun observeEngineState() {
        if (stateObserverJob != null) return
        val engine = HoleApplication.from(this).container.multiMonitorEngine
        stateObserverJob = lifecycleScope.launch {
            engine.state.collectLatest { state ->
                if (!state.isRunning) {
                    stopSelfSafely()
                } else {
                    updateNotification(state)
                }
            }
        }
    }

    private fun startForegroundWithNotification(state: GlobalMonitorState) {
        val notification = buildNotification(state)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }

    private fun updateNotification(state: GlobalMonitorState) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun buildNotification(state: GlobalMonitorState): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MonitorForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = getString(
            R.string.notif_global_title,
            state.activeEndpointCount,
            state.totalTargets
        )
        val bridgeLabel = state.activeBridgeName ?: getString(R.string.notif_bridge_custom_only)
        val summary = getString(
            R.string.notif_global_summary,
            bridgeLabel,
            state.injectedCount,
            state.failedCount
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_monitor)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${state.summaryMessage}\n$summary"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(0, getString(R.string.action_stop_monitor), stopPendingIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_monitor_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_monitor_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun stopSelfSafely() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "hole_devtools_monitor"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.tzmax.xhole.action.START_MONITOR"
        const val ACTION_STOP = "com.tzmax.xhole.action.STOP_MONITOR"

        fun start(context: Context) {
            val intent = Intent(context, MonitorForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, MonitorForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}

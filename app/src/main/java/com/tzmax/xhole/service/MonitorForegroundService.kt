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
import com.tzmax.xhole.core.monitor.MonitorConfig
import com.tzmax.xhole.core.monitor.MonitorPhase
import com.tzmax.xhole.core.monitor.MonitorState
import com.tzmax.xhole.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service hosting DevToolsMonitorEngine so monitoring and JS injection survive
 * backgrounding and activity configuration changes.
 */
class MonitorForegroundService : LifecycleService() {

    private var stateObserverJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val engine = HoleApplication.from(this).container.monitorEngine

        when (intent?.action) {
            ACTION_STOP -> {
                engine.stop()
                stopSelfSafely()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val host = intent.getStringExtra(EXTRA_HOST)?.trim().orEmpty().ifEmpty { "127.0.0.1" }
                val port = intent.getIntExtra(EXTRA_PORT, -1)
                val pollIntervalMs = intent.getLongExtra(EXTRA_POLL_INTERVAL_MS, 1_500L)
                val includeNonPage = intent.getBooleanExtra(EXTRA_INCLUDE_NON_PAGE, false)

                if (port !in 1..65535) {
                    stopSelfSafely()
                    return START_NOT_STICKY
                }

                startForegroundWithNotification(engine.state.value)
                engine.start(
                    MonitorConfig(
                        host = host,
                        port = port,
                        pollIntervalMs = pollIntervalMs,
                        includeNonPageTargets = includeNonPage
                    )
                )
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
        val engine = HoleApplication.from(this).container.monitorEngine
        stateObserverJob = lifecycleScope.launch {
            engine.state.collectLatest { state ->
                if (state.phase == MonitorPhase.IDLE) {
                    stopSelfSafely()
                } else {
                    updateNotification(state)
                }
            }
        }
    }

    private fun startForegroundWithNotification(state: MonitorState) {
        val notification = buildNotification(state)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
    }

    private fun updateNotification(state: MonitorState) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun buildNotification(state: MonitorState): Notification {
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

        val title = when (state.phase) {
            MonitorPhase.CONNECTED -> getString(R.string.notif_title_connected, state.host, state.port)
            MonitorPhase.WAITING_PORT -> getString(R.string.notif_title_waiting, state.host, state.port)
            MonitorPhase.ERROR -> getString(R.string.notif_title_error)
            MonitorPhase.IDLE -> getString(R.string.app_name)
        }

        val summary = getString(
            R.string.notif_content_summary,
            state.targets.size,
            state.injectedCount,
            state.failedCount
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_monitor)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${state.statusMessage}\n$summary"))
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

        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_POLL_INTERVAL_MS = "extra_poll_interval_ms"
        const val EXTRA_INCLUDE_NON_PAGE = "extra_include_non_page"

        fun start(context: Context, config: MonitorConfig) {
            val intent = Intent(context, MonitorForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_HOST, config.host)
                putExtra(EXTRA_PORT, config.port)
                putExtra(EXTRA_POLL_INTERVAL_MS, config.pollIntervalMs)
                putExtra(EXTRA_INCLUDE_NON_PAGE, config.includeNonPageTargets)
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

package com.tzmax.xhole.ui.pairing

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.tzmax.xhole.R
import com.tzmax.xhole.service.WirelessPairingService

enum class SettingsLaunchResult {
    OPENED_DEVELOPER_OPTIONS,
    OPENED_ABOUT_PHONE_NEED_DEV_MODE,
    OPENED_GENERAL_SETTINGS,
    FAILED
}

/**
 * Helper for checking permissions and jumping cleanly to Developer Options /
 * Wireless Debugging, Notification Channel Settings, and Overlay Permission Settings
 * across AOSP and Chinese OEM ROMs (MIUI/HyperOS, ColorOS, OriginOS, HarmonyOS, OneUI).
 */
object WirelessSettingsNavigator {

    private const val WIRELESS_DEBUGGING_PREF_KEY = "toggle_adb_wireless"

    fun isAndroid11OrAbove(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun isDeveloperOptionsEnabled(context: Context): Boolean {
        return runCatching {
            Settings.Global.getInt(
                context.contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                0
            ) == 1
        }.getOrDefault(true)
    }

    fun isNotificationPermissionGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun ensurePairingNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(WirelessPairingService.CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            WirelessPairingService.CHANNEL_ID,
            context.getString(R.string.notif_channel_pairing_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_pairing_desc)
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 60L)
            setShowBadge(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setAllowBubbles(false)
            }
        }
        manager.createNotificationChannel(channel)
    }

    fun arePairingNotificationsEnabled(context: Context): Boolean {
        if (!isNotificationPermissionGranted(context)) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ensurePairingNotificationChannel(context)
            val manager = context.getSystemService(NotificationManager::class.java) ?: return true
            val channel = manager.getNotificationChannel(WirelessPairingService.CHANNEL_ID)
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                return false
            }
        }
        return true
    }

    fun canDrawOverlays(context: Context): Boolean {
        return Settings.canDrawOverlays(context)
    }

    fun openWirelessDebuggingSettings(context: Context): SettingsLaunchResult {
        if (!isDeveloperOptionsEnabled(context)) {
            val aboutIntent = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStartActivity(context, aboutIntent)) {
                return SettingsLaunchResult.OPENED_ABOUT_PHONE_NEED_DEV_MODE
            }
        }

        // Primary: open Developer Options with AOSP highlight key for "Wireless debugging"
        val highlightedDevIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(":settings:fragment_args_key", WIRELESS_DEBUGGING_PREF_KEY)
            putExtra(
                ":settings:show_fragment_args",
                Bundle().apply {
                    putString(":settings:fragment_args_key", WIRELESS_DEBUGGING_PREF_KEY)
                }
            )
        }
        if (tryStartActivity(context, highlightedDevIntent)) {
            return SettingsLaunchResult.OPENED_DEVELOPER_OPTIONS
        }

        // Fallback 1: plain Developer Options
        val plainDevIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, plainDevIntent)) {
            return SettingsLaunchResult.OPENED_DEVELOPER_OPTIONS
        }

        // Fallback 2: About phone
        val aboutIntent = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, aboutIntent)) {
            return SettingsLaunchResult.OPENED_ABOUT_PHONE_NEED_DEV_MODE
        }

        // Fallback 3: General Settings
        val settingsIntent = Intent(Settings.ACTION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, settingsIntent)) {
            return SettingsLaunchResult.OPENED_GENERAL_SETTINGS
        }

        return SettingsLaunchResult.FAILED
    }

    fun openPairingNotificationSettings(context: Context): Boolean {
        ensurePairingNotificationChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channelIntent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, WirelessPairingService.CHANNEL_ID)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStartActivity(context, channelIntent)) return true

            val appNotifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStartActivity(context, appNotifIntent)) return true
        }
        return openAppDetailsSettings(context)
    }

    fun openOverlayPermissionSettings(context: Context): Boolean {
        val overlayIntent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, overlayIntent)) return true

        val genericOverlayIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, genericOverlayIntent)) return true

        return openAppDetailsSettings(context)
    }

    private fun openAppDetailsSettings(context: Context): Boolean {
        val detailsIntent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivity(context, detailsIntent)
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}

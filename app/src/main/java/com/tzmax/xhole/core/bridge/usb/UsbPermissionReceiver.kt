package com.tzmax.xhole.core.bridge.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.IntentCompat
import com.tzmax.xhole.HoleApplication

/**
 * Explicit BroadcastReceiver for `UsbManager.requestPermission(...)` callbacks.
 * Required on Android 14+ (targetSdk 34+) where `PendingIntent.FLAG_MUTABLE` is only
 * allowed on explicit Intents targeting a concrete component.
 */
class UsbPermissionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_USB_PERMISSION) return
        val device = IntentCompat.getParcelableExtra(
            intent,
            UsbManager.EXTRA_DEVICE,
            UsbDevice::class.java
        )
        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
        HoleApplication.from(context).container.usbAdbBridgeManager
            .onUsbPermissionResult(device, granted)
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.tzmax.xhole.action.USB_ADB_PERMISSION"
    }
}

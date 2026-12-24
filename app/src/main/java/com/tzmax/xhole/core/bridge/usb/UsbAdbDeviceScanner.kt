package com.tzmax.xhole.core.bridge.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UsbAdbEndpointPair(
    val usbInterface: UsbInterface,
    val epIn: UsbEndpoint,
    val epOut: UsbEndpoint
)

data class UsbAdbDeviceInfo(
    val deviceId: Int,
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val manufacturerName: String?,
    val productName: String?,
    val serialNumber: String?,
    val hasPermission: Boolean
) {
    val displayTitle: String
        get() {
            val parts = listOfNotNull(
                manufacturerName?.trim()?.takeIf { it.isNotEmpty() },
                productName?.trim()?.takeIf { it.isNotEmpty() }
            )
            return if (parts.isNotEmpty()) {
                parts.joinToString(" ")
            } else {
                String.format("USB 设备 (%04X:%04X)", vendorId, productId)
            }
        }
}

/**
 * Discovers USB-connected Android devices exposing the standard ADB bulk interface
 * (`class=0xFF, subclass=0x42, protocol=0x01`), tracks hot-plug events, and issues
 * Android 14/15-compliant USB permission requests.
 */
class UsbAdbDeviceScanner(
    context: Context,
    private val onDeviceAttached: (UsbDevice) -> Unit = {},
    private val onDeviceDetached: (UsbDevice) -> Unit = {}
) {

    private val appContext = context.applicationContext
    private val usbManager: UsbManager? =
        appContext.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val _attachedDevices = MutableStateFlow<List<UsbAdbDeviceInfo>>(emptyList())
    val attachedDevices: StateFlow<List<UsbAdbDeviceInfo>> = _attachedDevices.asStateFlow()

    @Volatile
    private var receiverRegistered = false

    private val hotplugReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_DEVICE,
                UsbDevice::class.java
            )
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    refreshDevices()
                    if (device != null && findAdbInterface(device) != null) {
                        onDeviceAttached(device)
                    }
                }

                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    refreshDevices()
                    if (device != null) {
                        onDeviceDetached(device)
                    }
                }
            }
        }
    }

    fun startMonitoring() {
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    hotplugReceiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED
                )
                receiverRegistered = true
            }.onFailure { error ->
                Log.w(TAG, "Failed to register USB hot-plug receiver", error)
            }
        }
        refreshDevices()
    }

    fun stopMonitoring() {
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(hotplugReceiver) }
            receiverRegistered = false
        }
    }

    fun refreshDevices(): List<UsbAdbDeviceInfo> {
        val manager = usbManager ?: return emptyList()
        val list = runCatching {
            manager.deviceList.values
                .filter { findAdbInterface(it) != null }
                .map { toDeviceInfo(manager, it) }
                .sortedBy { it.deviceId }
        }.getOrDefault(emptyList())
        _attachedDevices.value = list
        return list
    }

    fun findRawDevice(deviceId: Int? = null): UsbDevice? {
        val manager = usbManager ?: return null
        val devices = runCatching { manager.deviceList.values }.getOrDefault(emptyList())
        val candidates = devices.filter { findAdbInterface(it) != null }
        return if (deviceId != null) {
            candidates.firstOrNull { it.deviceId == deviceId }
        } else {
            candidates.firstOrNull()
        }
    }

    fun hasPermission(device: UsbDevice): Boolean {
        return usbManager?.hasPermission(device) == true
    }

    fun requestPermission(device: UsbDevice): Boolean {
        val manager = usbManager ?: return false
        val intent = Intent(appContext, UsbPermissionReceiver::class.java).apply {
            action = UsbPermissionReceiver.ACTION_USB_PERMISSION
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            device.deviceId,
            intent,
            flags
        )
        return runCatching {
            manager.requestPermission(device, pendingIntent)
            true
        }.onFailure { error ->
            Log.e(TAG, "requestPermission failed for USB device ${device.deviceName}", error)
        }.getOrDefault(false)
    }

    fun openDeviceConnection(device: UsbDevice) = usbManager?.openDevice(device)

    fun toDeviceInfo(device: UsbDevice): UsbAdbDeviceInfo {
        val manager = usbManager
        val permitted = manager?.hasPermission(device) == true
        return toDeviceInfo(manager, device, permitted)
    }

    private fun toDeviceInfo(
        manager: UsbManager?,
        device: UsbDevice,
        permitted: Boolean = manager?.hasPermission(device) == true
    ): UsbAdbDeviceInfo {
        // Android 10+ throws SecurityException if serialNumber is accessed without USB permission
        val serial = if (permitted) {
            runCatching { device.serialNumber }.getOrNull()
        } else {
            null
        }
        return UsbAdbDeviceInfo(
            deviceId = device.deviceId,
            deviceName = device.deviceName,
            vendorId = device.vendorId,
            productId = device.productId,
            manufacturerName = runCatching { device.manufacturerName }.getOrNull(),
            productName = runCatching { device.productName }.getOrNull(),
            serialNumber = serial,
            hasPermission = permitted
        )
    }

    companion object {
        private const val TAG = "UsbAdbDeviceScanner"
        const val ADB_CLASS = UsbConstants.USB_CLASS_VENDOR_SPEC // 0xFF
        const val ADB_SUBCLASS = 0x42
        const val ADB_PROTOCOL = 0x01

        fun findAdbInterface(device: UsbDevice): UsbAdbEndpointPair? {
            for (i in 0 until device.interfaceCount) {
                val iface = device.getInterface(i)
                if (iface.interfaceClass != ADB_CLASS ||
                    iface.interfaceSubclass != ADB_SUBCLASS ||
                    iface.interfaceProtocol != ADB_PROTOCOL
                ) {
                    continue
                }
                var epIn: UsbEndpoint? = null
                var epOut: UsbEndpoint? = null
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                    if (ep.direction == UsbConstants.USB_DIR_IN) {
                        epIn = ep
                    } else if (ep.direction == UsbConstants.USB_DIR_OUT) {
                        epOut = ep
                    }
                }
                if (epIn != null && epOut != null) {
                    return UsbAdbEndpointPair(iface, epIn, epOut)
                }
            }
            return null
        }
    }
}

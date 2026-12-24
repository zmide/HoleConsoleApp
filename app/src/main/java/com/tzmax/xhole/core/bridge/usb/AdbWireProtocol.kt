package com.tzmax.xhole.core.bridge.usb

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

data class AdbPacket(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val payload: ByteArray = ByteArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AdbPacket) return false
        return command == other.command &&
            arg0 == other.arg0 &&
            arg1 == other.arg1 &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = command
        result = 31 * result + arg0
        result = 31 * result + arg1
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

data class AdbHeader(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val dataLength: Int,
    val dataChecksum: Int,
    val magic: Int
) {
    val isValid: Boolean
        get() = magic == (command xor -1) &&
            dataLength in 0..AdbWireProtocol.MAX_ACCEPTED_PAYLOAD &&
            command in AdbWireProtocol.KNOWN_COMMANDS
}

data class AdbDeviceBanner(
    val raw: String,
    val state: String,
    val productName: String?,
    val productModel: String?,
    val productDevice: String?
) {
    val displayLabel: String
        get() = productModel?.takeIf { it.isNotBlank() }
            ?: productDevice?.takeIf { it.isNotBlank() }
            ?: productName?.takeIf { it.isNotBlank() }
            ?: "Android USB 设备"
}

/**
 * Pure-Kotlin ADB v1 wire protocol framing and banner parser used by USB OTG ADB transport.
 */
object AdbWireProtocol {

    const val ADB_HEADER_LENGTH = 24

    const val A_SYNC = 0x434e5953 // "SYNC"
    const val A_CNXN = 0x4e584e43 // "CNXN"
    const val A_AUTH = 0x48545541 // "AUTH"
    const val A_OPEN = 0x4e45504f // "OPEN"
    const val A_OKAY = 0x59414b4f // "OKAY"
    const val A_CLSE = 0x45534c43 // "CLSE"
    const val A_WRTE = 0x45545257 // "WRTE"

    const val A_VERSION = 0x01000000
    const val A_VERSION_SKIP_CHECKSUM = 0x01000001

    const val ADB_AUTH_TOKEN = 1
    const val ADB_AUTH_SIGNATURE = 2
    const val ADB_AUTH_RSAPUBLICKEY = 3

    const val MAX_USB_PAYLOAD = 256 * 1024
    const val MAX_ACCEPTED_PAYLOAD = 1024 * 1024

    val KNOWN_COMMANDS = setOf(A_SYNC, A_CNXN, A_AUTH, A_OPEN, A_OKAY, A_CLSE, A_WRTE)

    fun computeChecksum(data: ByteArray, offset: Int = 0, length: Int = data.size): Int {
        var sum = 0
        val end = offset + length
        for (i in offset until end) {
            sum += data[i].toInt() and 0xFF
        }
        return sum
    }

    fun encodeHeader(packet: AdbPacket): ByteArray {
        val checksum = computeChecksum(packet.payload)
        return ByteBuffer.allocate(ADB_HEADER_LENGTH)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(packet.command)
            .putInt(packet.arg0)
            .putInt(packet.arg1)
            .putInt(packet.payload.size)
            .putInt(checksum)
            .putInt(packet.command xor -1)
            .array()
    }

    fun decodeHeader(bytes: ByteArray, offset: Int = 0): AdbHeader? {
        if (bytes.size - offset < ADB_HEADER_LENGTH) return null
        val buf = ByteBuffer.wrap(bytes, offset, ADB_HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        val header = AdbHeader(
            command = buf.int,
            arg0 = buf.int,
            arg1 = buf.int,
            dataLength = buf.int,
            dataChecksum = buf.int,
            magic = buf.int
        )
        return if (header.isValid) header else null
    }

    fun connectPacket(maxData: Int = MAX_USB_PAYLOAD, identity: String = "host::\u0000"): AdbPacket {
        val bytes = identity.toByteArray(StandardCharsets.UTF_8)
        return AdbPacket(
            command = A_CNXN,
            arg0 = A_VERSION,
            arg1 = maxData,
            payload = bytes
        )
    }

    fun authSignaturePacket(signature: ByteArray): AdbPacket = AdbPacket(
        command = A_AUTH,
        arg0 = ADB_AUTH_SIGNATURE,
        arg1 = 0,
        payload = signature
    )

    fun authPublicKeyPacket(publicKeyPayload: ByteArray): AdbPacket = AdbPacket(
        command = A_AUTH,
        arg0 = ADB_AUTH_RSAPUBLICKEY,
        arg1 = 0,
        payload = publicKeyPayload
    )

    fun openPacket(localId: Int, destination: String): AdbPacket {
        val destBytes = (destination + "\u0000").toByteArray(StandardCharsets.UTF_8)
        return AdbPacket(
            command = A_OPEN,
            arg0 = localId,
            arg1 = 0,
            payload = destBytes
        )
    }

    fun okayPacket(localId: Int, remoteId: Int): AdbPacket = AdbPacket(
        command = A_OKAY,
        arg0 = localId,
        arg1 = remoteId
    )

    fun writePacket(localId: Int, remoteId: Int, data: ByteArray): AdbPacket = AdbPacket(
        command = A_WRTE,
        arg0 = localId,
        arg1 = remoteId,
        payload = data
    )

    fun closePacket(localId: Int, remoteId: Int): AdbPacket = AdbPacket(
        command = A_CLSE,
        arg0 = localId,
        arg1 = remoteId
    )

    /**
     * Parses target `A_CNXN` banner such as:
     * `device::ro.product.name=shiba;ro.product.model=Pixel 8;ro.product.device=shiba;features=...`
     */
    fun parseBanner(payload: ByteArray): AdbDeviceBanner {
        val raw = payload.toString(StandardCharsets.UTF_8).trimEnd('\u0000').trim()
        val state = raw.substringBefore(':', missingDelimiterValue = "device").ifBlank { "device" }
        val propsPart = raw.substringAfter("::", missingDelimiterValue = "")
        val props = LinkedHashMap<String, String>()
        if (propsPart.isNotEmpty()) {
            propsPart.split(';').forEach { entry ->
                val eq = entry.indexOf('=')
                if (eq > 0) {
                    val key = entry.substring(0, eq).trim()
                    val value = entry.substring(eq + 1).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) {
                        props[key] = value
                    }
                }
            }
        }
        return AdbDeviceBanner(
            raw = raw,
            state = state,
            productName = props["ro.product.name"],
            productModel = props["ro.product.model"],
            productDevice = props["ro.product.device"]
        )
    }
}

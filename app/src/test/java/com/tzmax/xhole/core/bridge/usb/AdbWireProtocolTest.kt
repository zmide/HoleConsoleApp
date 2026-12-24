package com.tzmax.xhole.core.bridge.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.StandardCharsets

class AdbWireProtocolTest {

    @Test
    fun encodeAndDecodeHeader_roundTripsAllFieldsAndChecksum() {
        val payload = "localabstract:chrome_devtools_remote\u0000".toByteArray(StandardCharsets.UTF_8)
        val packet = AdbPacket(
            command = AdbWireProtocol.A_OPEN,
            arg0 = 7,
            arg1 = 0,
            payload = payload
        )

        val headerBytes = AdbWireProtocol.encodeHeader(packet)
        assertEquals(AdbWireProtocol.ADB_HEADER_LENGTH, headerBytes.size)

        val decoded = AdbWireProtocol.decodeHeader(headerBytes)
        assertNotNull(decoded)
        assertEquals(AdbWireProtocol.A_OPEN, decoded!!.command)
        assertEquals(7, decoded.arg0)
        assertEquals(0, decoded.arg1)
        assertEquals(payload.size, decoded.dataLength)
        assertEquals(AdbWireProtocol.computeChecksum(payload), decoded.dataChecksum)
        assertEquals(AdbWireProtocol.A_OPEN xor -1, decoded.magic)
    }

    @Test
    fun decodeHeader_rejectsCorruptedMagicAndUnknownCommand() {
        val header = AdbWireProtocol.encodeHeader(AdbWireProtocol.okayPacket(1, 2))
        // Corrupt magic byte
        header[23] = (header[23].toInt() xor 0xFF).toByte()
        assertNull(AdbWireProtocol.decodeHeader(header))

        // Unknown command with matching magic still rejected
        val bogus = AdbWireProtocol.encodeHeader(AdbPacket(0x12345678, 0, 0))
        assertNull(AdbWireProtocol.decodeHeader(bogus))
    }

    @Test
    fun parseBanner_extractsModelDeviceAndProduct() {
        val raw = "device::ro.product.name=shiba;ro.product.model=Pixel 8;ro.product.device=shiba;features=shell_v2\u0000"
        val banner = AdbWireProtocol.parseBanner(raw.toByteArray(StandardCharsets.UTF_8))
        assertEquals("device", banner.state)
        assertEquals("Pixel 8", banner.productModel)
        assertEquals("shiba", banner.productDevice)
        assertEquals("shiba", banner.productName)
        assertEquals("Pixel 8", banner.displayLabel)
    }

    @Test
    fun parseRemoteIpv4Address_extractsWlanIpAndSkipsLoopback() {
        val ipAddrOutput = """
            1: lo: <LOOPBACK,UP,LOWER_UP>
                inet 127.0.0.1/8 scope host lo
            26: wlan0: <BROADCAST,MULTICAST,UP,LOWER_UP>
                inet 192.168.31.108/24 brd 192.168.31.255 scope global wlan0
        """.trimIndent()
        assertEquals("192.168.31.108", UsbAdbBridgeManager.parseRemoteIpv4Address(ipAddrOutput))

        val routeOnlyOutput = "default via 192.168.43.1 dev wlan0 proto static src 192.168.43.55"
        assertEquals("192.168.43.55", UsbAdbBridgeManager.parseRemoteIpv4Address(routeOnlyOutput))

        assertNull(UsbAdbBridgeManager.parseRemoteIpv4Address("inet 127.0.0.1/8 scope host lo"))
    }
}

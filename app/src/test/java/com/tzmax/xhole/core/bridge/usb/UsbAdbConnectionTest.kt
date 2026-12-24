package com.tzmax.xhole.core.bridge.usb

import com.tzmax.xhole.core.bridge.AdbIdentityStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class UsbAdbConnectionTest {

    private class FakeAdbPacketTransport(
        private val onHostWrite: (AdbPacket, FakeAdbPacketTransport) -> Unit
    ) : AdbPacketTransport {

        private val incomingQueue = LinkedBlockingQueue<AdbPacket>()
        val sentByHost = mutableListOf<AdbPacket>()
        private val closedFlag = AtomicBoolean(false)

        override val isClosed: Boolean
            get() = closedFlag.get()

        fun enqueueFromDevice(packet: AdbPacket) {
            incomingQueue.offer(packet)
        }

        override fun readPacket(timeoutMs: Int): AdbPacket? {
            if (closedFlag.get()) throw IOException("closed")
            val packet = incomingQueue.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            if (closedFlag.get()) throw IOException("closed")
            return packet
        }

        override fun writePacket(packet: AdbPacket, timeoutMs: Int) {
            if (closedFlag.get()) throw IOException("closed")
            synchronized(sentByHost) {
                sentByHost.add(packet)
            }
            onHostWrite(packet, this)
        }

        override fun close() {
            closedFlag.set(true)
        }
    }

    @Test
    fun connect_trustedKeyHandshake_succeedsWithoutPublicKeyPromptAndIgnoresStalePackets() {
        val identity = AdbIdentityStore.generateIdentity("UnitTest")
        val challenge = ByteArray(20) { (it + 1).toByte() }
        var awaitingPromptCalled = false

        val transport = FakeAdbPacketTransport { packet, t ->
            when (packet.command) {
                AdbWireProtocol.A_CNXN -> {
                    // Simulate a stale WRTE sitting in USB FIFO before the AUTH token
                    t.enqueueFromDevice(AdbPacket(AdbWireProtocol.A_WRTE, 99, 1, "stale".toByteArray()))
                    t.enqueueFromDevice(AdbPacket(AdbWireProtocol.A_AUTH, AdbWireProtocol.ADB_AUTH_TOKEN, 0, challenge))
                }
                AdbWireProtocol.A_AUTH -> {
                    assertEquals(AdbWireProtocol.ADB_AUTH_SIGNATURE, packet.arg0)
                    assertEquals(256, packet.payload.size)
                    t.enqueueFromDevice(
                        AdbPacket(
                            AdbWireProtocol.A_CNXN,
                            AdbWireProtocol.A_VERSION,
                            65536,
                            "device::ro.product.model=Pixel 9 Pro;ro.product.device=caiman\u0000".toByteArray()
                        )
                    )
                }
            }
        }

        val conn = UsbAdbConnection(transport, identity)
        val banner = conn.connect(onAwaitingAuthorization = { awaitingPromptCalled = true })
        assertFalse(awaitingPromptCalled)
        assertTrue(conn.isConnected)
        assertEquals("Pixel 9 Pro", banner.productModel)
        assertEquals(65536, conn.remoteMaxData)
        conn.close()
        assertFalse(conn.isConnected)
    }

    @Test
    fun connect_untrustedKey_sendsPublicKeyTriggersPromptAndCompletes() {
        val identity = AdbIdentityStore.generateIdentity("UnitTest")
        val challenge1 = ByteArray(20) { 0x11 }
        val challenge2 = ByteArray(20) { 0x22 }
        var awaitingPromptCalled = false

        val transport = FakeAdbPacketTransport { packet, t ->
            when (packet.command) {
                AdbWireProtocol.A_CNXN -> {
                    t.enqueueFromDevice(AdbPacket(AdbWireProtocol.A_AUTH, AdbWireProtocol.ADB_AUTH_TOKEN, 0, challenge1))
                }
                AdbWireProtocol.A_AUTH -> {
                    if (packet.arg0 == AdbWireProtocol.ADB_AUTH_SIGNATURE) {
                        // Reject signature -> request public key
                        t.enqueueFromDevice(AdbPacket(AdbWireProtocol.A_AUTH, AdbWireProtocol.ADB_AUTH_TOKEN, 0, challenge2))
                    } else if (packet.arg0 == AdbWireProtocol.ADB_AUTH_RSAPUBLICKEY) {
                        val pubText = packet.payload.toString(StandardCharsets.UTF_8)
                        assertTrue(pubText.contains("hole@HoleConsole"))
                        t.enqueueFromDevice(
                            AdbPacket(
                                AdbWireProtocol.A_CNXN,
                                AdbWireProtocol.A_VERSION,
                                16384,
                                "device::ro.product.model=Xiaomi 15\u0000".toByteArray()
                            )
                        )
                    }
                }
            }
        }

        val conn = UsbAdbConnection(transport, identity)
        val banner = conn.connect(onAwaitingAuthorization = { awaitingPromptCalled = true })
        assertTrue(awaitingPromptCalled)
        assertEquals("Xiaomi 15", banner.productModel)
        conn.close()
    }

    @Test
    fun openStream_multiplexesReadWriteFlowControlAndCleanEof() {
        val identity = AdbIdentityStore.generateIdentity("UnitTest")
        val remoteWritten = mutableListOf<ByteArray>()
        val remoteId = 42

        val transport = FakeAdbPacketTransport { packet, t ->
            when (packet.command) {
                AdbWireProtocol.A_CNXN -> {
                    t.enqueueFromDevice(
                        AdbPacket(
                            AdbWireProtocol.A_CNXN,
                            AdbWireProtocol.A_VERSION,
                            4096,
                            "device::ro.product.model=TestPhone\u0000".toByteArray()
                        )
                    )
                }
                AdbWireProtocol.A_OPEN -> {
                    val dest = packet.payload.toString(StandardCharsets.UTF_8).trimEnd('\u0000')
                    val localId = packet.arg0
                    if (dest == "localabstract:rejected_socket") {
                        t.enqueueFromDevice(AdbWireProtocol.closePacket(0, localId))
                    } else {
                        t.enqueueFromDevice(AdbWireProtocol.okayPacket(remoteId, localId))
                        t.enqueueFromDevice(
                            AdbWireProtocol.writePacket(
                                remoteId,
                                localId,
                                "HTTP/1.1 200 OK\r\n\r\n".toByteArray()
                            )
                        )
                        t.enqueueFromDevice(
                            AdbWireProtocol.writePacket(
                                remoteId,
                                localId,
                                "[{\"id\":\"tab1\"}]".toByteArray()
                            )
                        )
                        t.enqueueFromDevice(AdbWireProtocol.closePacket(remoteId, localId))
                    }
                }
                AdbWireProtocol.A_WRTE -> {
                    remoteWritten.add(packet.payload)
                    t.enqueueFromDevice(AdbWireProtocol.okayPacket(remoteId, packet.arg0))
                }
            }
        }

        val conn = UsbAdbConnection(transport, identity)
        conn.connect()

        // 1. Valid stream: read multi-chunk response through clean EOF (-1)
        conn.openStream("localabstract:chrome_devtools_remote").use { stream ->
            val response = stream.inputStream.readBytes().toString(StandardCharsets.UTF_8)
            assertEquals("HTTP/1.1 200 OK\r\n\r\n[{\"id\":\"tab1\"}]", response)
        }

        // 2. Rejected stream throws ConnectException promptly
        var rejected = false
        try {
            conn.openStream("localabstract:rejected_socket")
        } catch (_: ConnectException) {
            rejected = true
        }
        assertTrue(rejected)

        // 3. Multi-chunk write exceeding remoteMaxData (4096) obeys A_OKAY pacing
        val bigPayload = ByteArray(9000) { (it % 251).toByte() }
        val writeTransport = FakeAdbPacketTransport { packet, t ->
            when (packet.command) {
                AdbWireProtocol.A_CNXN -> t.enqueueFromDevice(
                    AdbPacket(AdbWireProtocol.A_CNXN, AdbWireProtocol.A_VERSION, 4096, "device::\u0000".toByteArray())
                )
                AdbWireProtocol.A_OPEN -> t.enqueueFromDevice(AdbWireProtocol.okayPacket(77, packet.arg0))
                AdbWireProtocol.A_WRTE -> {
                    remoteWritten.add(packet.payload)
                    t.enqueueFromDevice(AdbWireProtocol.okayPacket(77, packet.arg0))
                }
            }
        }
        val conn2 = UsbAdbConnection(writeTransport, identity)
        conn2.connect()
        conn2.openStream("localabstract:chrome_devtools_remote").use { s ->
            s.outputStream.write(bigPayload)
        }
        val combined = remoteWritten.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
        assertArrayEquals(bigPayload, combined)
        assertEquals(3, remoteWritten.size) // 4096 + 4096 + 808

        conn.close()
        conn2.close()
    }
}

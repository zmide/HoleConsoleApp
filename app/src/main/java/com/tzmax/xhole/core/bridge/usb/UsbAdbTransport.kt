package com.tzmax.xhole.core.bridge.usb

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Abstract packet-level transport for ADB over USB (or in-memory test fakes).
 */
interface AdbPacketTransport : Closeable {
    /**
     * Reads one complete ADB packet, or returns `null` if no packet arrived within [timeoutMs].
     * Throws [IOException] when the transport is closed or encounters an unrecoverable error.
     */
    @Throws(IOException::class)
    fun readPacket(timeoutMs: Int): AdbPacket?

    @Throws(IOException::class)
    fun writePacket(packet: AdbPacket, timeoutMs: Int = DEFAULT_WRITE_TIMEOUT_MS)

    val isClosed: Boolean

    companion object {
        const val DEFAULT_WRITE_TIMEOUT_MS = 5_000
    }
}

/**
 * Android USB Host bulk-transfer implementation of [AdbPacketTransport].
 *
 * Implements ADB USB framing requirements faithfully:
 * 1. Sends the 24-byte ADB header and the payload in separate USB bulk transfers.
 * 2. Chunks large writes into <= 16KB transfers for kernel USBFS compatibility.
 * 3. Emits a Zero-Length Packet (ZLP) whenever payload length is a non-zero multiple of
 *    `epOut.maxPacketSize` (512 / 1024 bytes), preventing `adbd` stalls on large CDP payloads.
 * 4. Skips stale non-header packets left in the USB FIFO from aborted prior sessions.
 */
class AndroidUsbBulkTransport(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint
) : AdbPacketTransport {

    private val closed = AtomicBoolean(false)
    private val writeLock = Any()
    private val readLock = Any()

    // Sized to at least epIn.maxPacketSize so bulkTransfer never truncates a single USB packet
    private val headerReadBuf = ByteArray(maxOf(AdbWireProtocol.ADB_HEADER_LENGTH, epIn.maxPacketSize))

    override val isClosed: Boolean
        get() = closed.get()

    override fun readPacket(timeoutMs: Int): AdbPacket? {
        synchronized(readLock) {
            if (closed.get()) throw IOException("USB ADB transport closed")

            val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(100)
            while (!closed.get()) {
                val remaining = (deadline - System.currentTimeMillis()).toInt()
                if (remaining <= 0) return null

                val stepTimeout = remaining.coerceIn(100, 1_000)
                val readLen = connection.bulkTransfer(
                    epIn,
                    headerReadBuf,
                    headerReadBuf.size,
                    stepTimeout
                )
                if (closed.get()) throw IOException("USB ADB transport closed")

                if (readLen < 0) {
                    // Timeout or USB detach; keep looping until deadline unless closed
                    continue
                }
                if (readLen == 0) {
                    // Zero-length packet between transfers
                    continue
                }
                if (readLen != AdbWireProtocol.ADB_HEADER_LENGTH) {
                    // Stale payload bytes from a previous aborted session; keep draining until a valid 24-byte header
                    continue
                }

                val header = AdbWireProtocol.decodeHeader(headerReadBuf, 0) ?: continue
                val payload = if (header.dataLength > 0) {
                    readPayloadExact(header.dataLength)
                } else {
                    ByteArray(0)
                }
                return AdbPacket(
                    command = header.command,
                    arg0 = header.arg0,
                    arg1 = header.arg1,
                    payload = payload
                )
            }
            throw IOException("USB ADB transport closed")
        }
    }

    override fun writePacket(packet: AdbPacket, timeoutMs: Int) {
        synchronized(writeLock) {
            if (closed.get()) throw IOException("USB ADB transport closed")

            val headerBytes = AdbWireProtocol.encodeHeader(packet)
            writeChunked(headerBytes, timeoutMs, sendZlp = false)

            val payload = packet.payload
            if (payload.isNotEmpty()) {
                val needsZlp = epOut.maxPacketSize > 0 && payload.size % epOut.maxPacketSize == 0
                writeChunked(payload, timeoutMs, sendZlp = needsZlp)
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { connection.releaseInterface(usbInterface) }
        runCatching { connection.close() }
    }

    private fun readPayloadExact(expectedLength: Int): ByteArray {
        val result = ByteArray(expectedLength)
        val chunkSize = maxOf(epIn.maxPacketSize, USB_CHUNK_SIZE)
        val scratch = ByteArray(chunkSize)
        var offset = 0
        var consecutiveTimeouts = 0

        while (offset < expectedLength) {
            if (closed.get()) throw IOException("USB ADB transport closed while reading payload")
            val toRead = minOf(expectedLength - offset, scratch.size)
            val n = connection.bulkTransfer(epIn, scratch, toRead, PAYLOAD_STEP_TIMEOUT_MS)
            if (n < 0) {
                consecutiveTimeouts++
                if (consecutiveTimeouts >= MAX_PAYLOAD_TIMEOUT_RETRIES) {
                    throw IOException("USB ADB payload read timed out ($offset/$expectedLength bytes)")
                }
                continue
            }
            consecutiveTimeouts = 0
            if (n == 0) continue
            val copyLen = minOf(n, expectedLength - offset)
            System.arraycopy(scratch, 0, result, offset, copyLen)
            offset += copyLen
        }
        return result
    }

    private fun writeChunked(data: ByteArray, timeoutMs: Int, sendZlp: Boolean) {
        var offset = 0
        while (offset < data.size) {
            if (closed.get()) throw IOException("USB ADB transport closed")
            val len = minOf(data.size - offset, USB_CHUNK_SIZE)
            val written = connection.bulkTransfer(epOut, data, offset, len, timeoutMs)
            if (written < 0) {
                throw IOException("USB bulkTransfer write failed at offset $offset/$len (ret=$written)")
            }
            if (written == 0) {
                throw IOException("USB bulkTransfer wrote 0 bytes unexpectedly")
            }
            offset += written
        }

        if (sendZlp && !closed.get()) {
            val zlpRet = connection.bulkTransfer(epOut, EMPTY_BYTES, 0, timeoutMs)
            if (zlpRet < 0) {
                throw IOException("USB bulkTransfer ZLP failed (ret=$zlpRet)")
            }
        }
    }

    companion object {
        private const val USB_CHUNK_SIZE = 16 * 1024
        private const val PAYLOAD_STEP_TIMEOUT_MS = 1_500
        private const val MAX_PAYLOAD_TIMEOUT_RETRIES = 4
        private val EMPTY_BYTES = ByteArray(0)
    }
}

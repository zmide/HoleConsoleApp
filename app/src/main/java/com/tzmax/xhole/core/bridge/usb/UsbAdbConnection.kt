package com.tzmax.xhole.core.bridge.usb

import android.util.Log
import com.tzmax.xhole.core.bridge.AdbIdentity
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.security.interfaces.RSAPublicKey
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deadlock-free multiplexed ADB connection over [AdbPacketTransport] (USB OTG bulk transport or test fake).
 *
 * Key design properties:
 * 1. Synchronous RSA authentication handshake before launching the daemon multiplexer thread.
 * 2. Registers local streams and acquires stream monitor BEFORE sending `A_OPEN` (zero lost-wakeup).
 * 3. Strict per-stream `A_OKAY` flow control and clean EOF (`-1`) signaling on `A_CLSE`.
 * 4. Lock ordering never nests stream lock around transport writes, preventing read/write deadlocks.
 */
class UsbAdbConnection(
    private val transport: AdbPacketTransport,
    private val identity: AdbIdentity,
    private val hostIdentityLabel: String = "hole@HoleConsole",
    private val onDisconnected: ((Throwable?) -> Unit)? = null
) : Closeable {

    private val nextLocalId = AtomicInteger(0)
    private val openStreams = ConcurrentHashMap<Int, UsbAdbStream>()
    private val established = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    @Volatile
    var remoteMaxData: Int = DEFAULT_MAX_DATA
        private set

    @Volatile
    var deviceBanner: AdbDeviceBanner? = null
        private set

    @Volatile
    private var readerThread: Thread? = null

    val isConnected: Boolean
        get() = established.get() && !closed.get() && !transport.isClosed

    @Throws(IOException::class)
    fun connect(
        initialTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
        authorizationTimeoutMs: Long = DEFAULT_AUTH_TIMEOUT_MS,
        onAwaitingAuthorization: () -> Unit = {}
    ): AdbDeviceBanner {
        if (closed.get()) throw IOException("USB ADB connection already closed")
        if (established.get()) {
            return deviceBanner ?: AdbDeviceBanner("", "device", null, null, null)
        }

        val rsaPublicKey = identity.certificate.publicKey as? RSAPublicKey
            ?: throw IOException("ADB 证书公钥不是 RSA 类型")

        transport.writePacket(AdbWireProtocol.connectPacket(AdbWireProtocol.MAX_USB_PAYLOAD))

        var sentSignature = false
        var sentPublicKey = false
        var deadline = System.currentTimeMillis() + initialTimeoutMs

        while (!closed.get()) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) {
                close()
                throw IOException(
                    if (sentPublicKey) {
                        "等待被调试设备点击「允许 USB 调试」超时，请在对方屏幕上确认授权后重试"
                    } else {
                        "USB ADB 握手超时，请确认被调试设备已开启「USB 调试」且处于正确 USB 模式"
                    }
                )
            }

            val packet = transport.readPacket(remaining.coerceAtMost(1_000L).toInt()) ?: continue
            when (packet.command) {
                AdbWireProtocol.A_CNXN -> {
                    remoteMaxData = packet.arg1.coerceIn(MIN_MAX_DATA, AdbWireProtocol.MAX_USB_PAYLOAD)
                    val banner = AdbWireProtocol.parseBanner(packet.payload)
                    deviceBanner = banner
                    established.set(true)
                    startReaderLoop()
                    return banner
                }

                AdbWireProtocol.A_AUTH -> {
                    if (packet.arg0 != AdbWireProtocol.ADB_AUTH_TOKEN) continue
                    if (!sentSignature) {
                        sentSignature = true
                        val signature = try {
                            AdbRsaAuth.signAuthToken(identity.privateKey, packet.payload)
                        } catch (e: Exception) {
                            close()
                            throw IOException("RSA 认证签名失败: ${e.message}", e)
                        }
                        transport.writePacket(AdbWireProtocol.authSignaturePacket(signature))
                    } else if (!sentPublicKey) {
                        sentPublicKey = true
                        val pubKeyPayload = try {
                            AdbRsaAuth.encodeAndroidPublicKeyPayload(rsaPublicKey, hostIdentityLabel)
                        } catch (e: Exception) {
                            close()
                            throw IOException("编码 ADB 公钥失败: ${e.message}", e)
                        }
                        transport.writePacket(AdbWireProtocol.authPublicKeyPacket(pubKeyPayload))
                        deadline = System.currentTimeMillis() + authorizationTimeoutMs
                        onAwaitingAuthorization()
                    } else {
                        close()
                        throw IOException("目标设备拒绝了 USB 调试授权")
                    }
                }

                AdbWireProtocol.A_OPEN,
                AdbWireProtocol.A_WRTE -> {
                    // Drain stale packets from an interrupted prior session
                    runCatching {
                        transport.writePacket(AdbWireProtocol.closePacket(0, packet.arg0))
                    }
                }

                else -> {
                    // Ignore stale CLSE / OKAY / SYNC before CNXN completes
                }
            }
        }

        throw IOException("USB ADB 连接已取消")
    }

    @Throws(IOException::class)
    fun openStream(
        destination: String,
        timeoutMs: Long = DEFAULT_OPEN_TIMEOUT_MS
    ): UsbAdbStream {
        if (!isConnected) {
            throw IOException("USB ADB 未连接")
        }

        val localId = nextLocalId.incrementAndGet()
        val stream = UsbAdbStream(this, localId)
        openStreams[localId] = stream

        try {
            sendPacketSafe(AdbWireProtocol.openPacket(localId, destination))
        } catch (e: IOException) {
            openStreams.remove(localId)
            stream.markTransportClosed()
            throw e
        }

        val accepted = stream.awaitOpen(timeoutMs)
        if (!accepted) {
            openStreams.remove(localId)
            stream.markTransportClosed()
            throw ConnectException("远端设备拒绝打开 ADB 通道: $destination")
        }
        return stream
    }

    override fun close() {
        closeInternal(error = null, notifyCallback = false)
    }

    internal fun sendPacketSafe(packet: AdbPacket) {
        if (closed.get()) throw IOException("USB ADB 连接已关闭")
        try {
            transport.writePacket(packet)
        } catch (e: IOException) {
            closeInternal(error = e, notifyCallback = true)
            throw e
        }
    }

    internal fun removeStream(localId: Int, remoteId: Int, sendClosePacket: Boolean) {
        openStreams.remove(localId)
        if (sendClosePacket && remoteId != 0 && !closed.get()) {
            runCatching {
                transport.writePacket(AdbWireProtocol.closePacket(localId, remoteId))
            }
        }
    }

    private fun startReaderLoop() {
        val thread = Thread({
            var fatalError: Throwable? = null
            try {
                while (!closed.get() && !transport.isClosed) {
                    val packet = transport.readPacket(READ_LOOP_POLL_MS) ?: continue
                    dispatchIncomingPacket(packet)
                }
            } catch (e: Throwable) {
                if (!closed.get()) {
                    fatalError = e
                    Log.w(TAG, "USB ADB reader loop terminated", e)
                }
            } finally {
                closeInternal(error = fatalError, notifyCallback = true)
            }
        }, "HoleUsbAdbReader").apply {
            isDaemon = true
        }
        readerThread = thread
        thread.start()
    }

    private fun dispatchIncomingPacket(packet: AdbPacket) {
        when (packet.command) {
            AdbWireProtocol.A_OKAY -> {
                val remoteId = packet.arg0
                val localId = packet.arg1
                openStreams[localId]?.onOkayReceived(remoteId)
            }

            AdbWireProtocol.A_WRTE -> {
                val remoteId = packet.arg0
                val localId = packet.arg1
                val stream = openStreams[localId]
                if (stream != null && !stream.isLocallyClosed) {
                    stream.onDataReceived(packet.payload)
                    runCatching {
                        transport.writePacket(AdbWireProtocol.okayPacket(localId, remoteId))
                    }
                } else {
                    runCatching {
                        transport.writePacket(AdbWireProtocol.closePacket(0, remoteId))
                    }
                }
            }

            AdbWireProtocol.A_CLSE -> {
                val remoteId = packet.arg0
                val localId = packet.arg1
                val stream = openStreams.remove(localId)
                if (stream != null) {
                    val shouldReplyClose = !stream.isLocallyClosed
                    stream.onRemoteClosed()
                    if (shouldReplyClose && remoteId != 0 && !closed.get()) {
                        runCatching {
                            transport.writePacket(AdbWireProtocol.closePacket(localId, remoteId))
                        }
                    }
                }
            }

            AdbWireProtocol.A_CNXN -> {
                // Unexpected reset by remote adbd
                throw IOException("远端设备重置了 ADB 连接")
            }
        }
    }

    private fun closeInternal(error: Throwable?, notifyCallback: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        established.set(false)
        val streams = openStreams.values.toList()
        openStreams.clear()
        streams.forEach { it.markTransportClosed() }
        runCatching { transport.close() }
        if (notifyCallback) {
            onDisconnected?.invoke(error)
        }
    }

    companion object {
        private const val TAG = "UsbAdbConnection"
        private const val DEFAULT_MAX_DATA = 4096
        private const val MIN_MAX_DATA = 4096
        private const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000L
        private const val DEFAULT_AUTH_TIMEOUT_MS = 60_000L
        private const val DEFAULT_OPEN_TIMEOUT_MS = 8_000L
        private const val READ_LOOP_POLL_MS = 1_000
    }
}

class UsbAdbStream internal constructor(
    private val connection: UsbAdbConnection,
    val localId: Int
) : Closeable {

    private val stateLock = Object()
    private val readQueue = ArrayDeque<ByteArray>()

    @Volatile
    private var remoteId: Int = 0

    @Volatile
    private var writeReady: Boolean = false

    @Volatile
    private var remoteClosed: Boolean = false

    @Volatile
    private var locallyClosed: Boolean = false

    val isLocallyClosed: Boolean
        get() = locallyClosed

    val inputStream: InputStream = StreamInput()
    val outputStream: OutputStream = StreamOutput()

    internal fun awaitOpen(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(stateLock) {
            while (remoteId == 0 && !remoteClosed && !locallyClosed) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) {
                    return false
                }
                try {
                    stateLock.wait(remaining)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            return remoteId != 0 && !locallyClosed
        }
    }

    internal fun onOkayReceived(peerRemoteId: Int) {
        synchronized(stateLock) {
            if (remoteId == 0) {
                remoteId = peerRemoteId
            }
            writeReady = true
            stateLock.notifyAll()
        }
    }

    internal fun onDataReceived(payload: ByteArray) {
        if (payload.isEmpty()) return
        synchronized(stateLock) {
            if (!locallyClosed) {
                readQueue.addLast(payload)
                stateLock.notifyAll()
            }
        }
    }

    internal fun onRemoteClosed() {
        synchronized(stateLock) {
            remoteClosed = true
            stateLock.notifyAll()
        }
    }

    internal fun markTransportClosed() {
        synchronized(stateLock) {
            remoteClosed = true
            locallyClosed = true
            stateLock.notifyAll()
        }
    }

    override fun close() {
        val peerId: Int
        val shouldNotifyPeer: Boolean
        synchronized(stateLock) {
            if (locallyClosed) return
            locallyClosed = true
            peerId = remoteId
            shouldNotifyPeer = !remoteClosed && peerId != 0
            stateLock.notifyAll()
        }
        connection.removeStream(localId, peerId, sendClosePacket = shouldNotifyPeer)
    }

    private inner class StreamInput : InputStream() {
        private var currentChunk: ByteArray? = null
        private var currentOffset: Int = 0

        @Synchronized
        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n == -1) -1 else (one[0].toInt() and 0xFF)
        }

        @Synchronized
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (off < 0 || len < 0 || off + len > b.size) {
                throw IndexOutOfBoundsException("off=$off, len=$len, size=${b.size}")
            }
            if (len == 0) return 0

            val existing = currentChunk
            if (existing != null) {
                val copyLen = minOf(len, existing.size - currentOffset)
                System.arraycopy(existing, currentOffset, b, off, copyLen)
                currentOffset += copyLen
                if (currentOffset >= existing.size) {
                    currentChunk = null
                    currentOffset = 0
                }
                return copyLen
            }

            synchronized(stateLock) {
                while (true) {
                    val next = readQueue.pollFirst()
                    if (next != null) {
                        if (next.isEmpty()) continue
                        val copyLen = minOf(len, next.size)
                        System.arraycopy(next, 0, b, off, copyLen)
                        if (copyLen < next.size) {
                            currentChunk = next
                            currentOffset = copyLen
                        }
                        return copyLen
                    }
                    if (remoteClosed || locallyClosed) {
                        return -1
                    }
                    try {
                        stateLock.wait(READ_WAIT_SLICE_MS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw IOException("USB ADB stream read interrupted", e)
                    }
                }
            }
        }

        @Synchronized
        override fun available(): Int {
            val existing = currentChunk
            if (existing != null) return existing.size - currentOffset
            synchronized(stateLock) {
                return readQueue.peekFirst()?.size ?: 0
            }
        }

        override fun close() {
            this@UsbAdbStream.close()
        }
    }

    private inner class StreamOutput : OutputStream() {

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        @Synchronized
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (off < 0 || len < 0 || off + len > b.size) {
                throw IndexOutOfBoundsException("off=$off, len=$len, size=${b.size}")
            }
            if (len == 0) return

            val maxChunk = connection.remoteMaxData.coerceAtLeast(4096)
            var cursor = off
            var remaining = len

            while (remaining > 0) {
                val peerId: Int
                synchronized(stateLock) {
                    val deadline = System.currentTimeMillis() + WRITE_TIMEOUT_MS
                    while (!remoteClosed && !locallyClosed && !writeReady) {
                        val waitMs = deadline - System.currentTimeMillis()
                        if (waitMs <= 0L) {
                            throw IOException("USB ADB stream write timed out waiting for A_OKAY")
                        }
                        try {
                            stateLock.wait(waitMs)
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw IOException("USB ADB stream write interrupted", e)
                        }
                    }
                    if (remoteClosed || locallyClosed || remoteId == 0) {
                        throw IOException("USB ADB stream closed")
                    }
                    writeReady = false
                    peerId = remoteId
                }

                val chunkSize = minOf(remaining, maxChunk)
                val chunk = ByteArray(chunkSize)
                System.arraycopy(b, cursor, chunk, 0, chunkSize)
                connection.sendPacketSafe(AdbWireProtocol.writePacket(localId, peerId, chunk))
                cursor += chunkSize
                remaining -= chunkSize
            }
        }

        override fun flush() {
            if (remoteClosed || locallyClosed) {
                throw IOException("USB ADB stream closed")
            }
        }

        override fun close() {
            this@UsbAdbStream.close()
        }
    }

    companion object {
        private const val READ_WAIT_SLICE_MS = 2_000L
        private const val WRITE_TIMEOUT_MS = 10_000L
    }
}

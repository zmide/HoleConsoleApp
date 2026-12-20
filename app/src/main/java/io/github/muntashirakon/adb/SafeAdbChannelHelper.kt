package io.github.muntashirakon.adb

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.util.Queue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe, deadlock-free stream opener and I/O wrappers for libadb-android 3.1.1.
 *
 * Fixes four upstream bugs verified in libadb-android 3.1.1 bytecode:
 * 1. `AdbConnection.open(String)` sends `A_OPEN` BEFORE `synchronized(stream) { stream.wait(); }`,
 *    causing a permanent lost-wakeup deadlock on fast localhost `adbd` responses.
 * 2. `AdbConnection.open(String)` increments `mLastLocalId` non-atomically without synchronization.
 * 3. `AdbStream.read()` waits on `mReadQueue` without checking `mPendingClose`, deadlocking on EOF,
 *    and throws `IOException("Stream closed.")` instead of returning `-1`.
 * 4. `AdbStream.write()` ignores `mPendingClose` while waiting for `mWriteReady` and does not wait
 *    for `A_OKAY` between multi-chunk writes.
 */
object SafeAdbChannelHelper {

    private const val DEFAULT_OPEN_TIMEOUT_MS = 8_000L
    private const val DEFAULT_WRITE_TIMEOUT_MS = 10_000L
    private const val READ_POLL_WAIT_MS = 2_000L

    private val localIdLock = Any()

    private val lastLocalIdField = AdbConnection::class.java
        .getDeclaredField("mLastLocalId")
        .apply { isAccessible = true }

    private val openedStreamsField = AdbConnection::class.java
        .getDeclaredField("mOpenedStreams")
        .apply { isAccessible = true }

    private val localIdField = AdbStream::class.java
        .getDeclaredField("mLocalId")
        .apply { isAccessible = true }

    private val remoteIdField = AdbStream::class.java
        .getDeclaredField("mRemoteId")
        .apply { isAccessible = true }

    private val writeReadyField = AdbStream::class.java
        .getDeclaredField("mWriteReady")
        .apply { isAccessible = true }

    private val readQueueField = AdbStream::class.java
        .getDeclaredField("mReadQueue")
        .apply { isAccessible = true }

    private val pendingCloseField = AdbStream::class.java
        .getDeclaredField("mPendingClose")
        .apply { isAccessible = true }

    private val adbConnectionField = AdbStream::class.java
        .getDeclaredField("mAdbConnection")
        .apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    @Throws(IOException::class, InterruptedException::class)
    fun openStreamSafe(
        connection: AdbConnection,
        destination: String,
        timeoutMs: Long = DEFAULT_OPEN_TIMEOUT_MS
    ): AdbStream {
        if (!connection.isConnectionEstablished || !connection.isConnected) {
            throw IOException("ADB connection is not established")
        }

        val localId = synchronized(localIdLock) {
            val next = lastLocalIdField.getInt(connection) + 1
            lastLocalIdField.setInt(connection, next)
            next
        }

        val openedStreams = openedStreamsField.get(connection) as ConcurrentHashMap<Int, AdbStream>
        val stream = try {
            AdbStream(connection, localId)
        } catch (e: AdbPairingRequiredException) {
            throw IOException("ADB pairing required", e)
        }

        openedStreams[localId] = stream

        // Acquire stream monitor BEFORE sending A_OPEN so mConnectionThread cannot deliver
        // A_OKAY or A_CLSE before we enter wait(). Lock order matches mConnectionThread
        // (synchronized(stream) -> sendPacket's synchronized(mLock)).
        val lockObj = stream as Object
        synchronized(lockObj) {
            try {
                connection.sendPacket(AdbProtocol.generateOpen(localId, destination))
            } catch (e: IOException) {
                openedStreams.remove(localId)
                stream.notifyClose(false)
                throw e
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            while (!stream.isClosed && getRemoteId(stream) == 0) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) {
                    openedStreams.remove(localId)
                    stream.notifyClose(false)
                    throw IOException("ADB stream open timed out (${timeoutMs}ms): $destination")
                }
                lockObj.wait(remaining)
            }
        }

        if (stream.isClosed) {
            openedStreams.remove(localId)
            throw ConnectException("Stream open rejected by remote peer: $destination")
        }
        return stream
    }

    fun openInputStreamSafe(stream: AdbStream): InputStream = SafeAdbInputStream(stream)

    fun openOutputStreamSafe(
        stream: AdbStream,
        writeTimeoutMs: Long = DEFAULT_WRITE_TIMEOUT_MS
    ): OutputStream = SafeAdbOutputStream(stream, writeTimeoutMs)

    internal fun getRemoteId(stream: AdbStream): Int = remoteIdField.getInt(stream)

    internal fun isPendingClose(stream: AdbStream): Boolean = pendingCloseField.getBoolean(stream)

    @Suppress("UNCHECKED_CAST")
    internal fun getReadQueue(stream: AdbStream): Queue<ByteArray> =
        readQueueField.get(stream) as Queue<ByteArray>

    internal fun getWriteReady(stream: AdbStream): AtomicBoolean =
        writeReadyField.get(stream) as AtomicBoolean

    internal fun getLocalId(stream: AdbStream): Int = localIdField.getInt(stream)

    internal fun getConnection(stream: AdbStream): AdbConnection =
        adbConnectionField.get(stream) as AdbConnection

    private class SafeAdbInputStream(
        private val stream: AdbStream
    ) : InputStream() {

        private val readQueue: Queue<ByteArray> = getReadQueue(stream)
        private var currentChunk: ByteArray? = null
        private var currentOffset: Int = 0

        @Synchronized
        override fun read(): Int {
            val single = ByteArray(1)
            val n = read(single, 0, 1)
            return if (n == -1) -1 else (single[0].toInt() and 0xFF)
        }

        @Synchronized
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (off < 0 || len < 0 || off + len > b.size) {
                throw IndexOutOfBoundsException("off=$off, len=$len, size=${b.size}")
            }
            if (len == 0) return 0

            val existing = currentChunk
            if (existing != null) {
                val remaining = existing.size - currentOffset
                val toCopy = minOf(len, remaining)
                System.arraycopy(existing, currentOffset, b, off, toCopy)
                currentOffset += toCopy
                if (currentOffset >= existing.size) {
                    currentChunk = null
                    currentOffset = 0
                }
                return toCopy
            }

            val queueLock = readQueue as Object
            synchronized(queueLock) {
                while (true) {
                    val next = readQueue.poll()
                    if (next != null) {
                        if (next.isEmpty()) continue
                        val toCopy = minOf(len, next.size)
                        System.arraycopy(next, 0, b, off, toCopy)
                        if (toCopy < next.size) {
                            currentChunk = next
                            currentOffset = toCopy
                        }
                        return toCopy
                    }

                    if (stream.isClosed || isPendingClose(stream)) {
                        return -1
                    }

                    try {
                        queueLock.wait(READ_POLL_WAIT_MS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw IOException("ADB stream read interrupted", e)
                    }
                }
            }
        }

        @Synchronized
        override fun available(): Int {
            val existing = currentChunk
            if (existing != null) {
                return existing.size - currentOffset
            }
            return readQueue.peek()?.size ?: 0
        }

        override fun close() {
            currentChunk = null
            currentOffset = 0
            runCatching { stream.close() }
        }
    }

    private class SafeAdbOutputStream(
        private val stream: AdbStream,
        private val writeTimeoutMs: Long
    ) : OutputStream() {

        private val connection: AdbConnection = getConnection(stream)
        private val localId: Int = getLocalId(stream)
        private val writeReady: AtomicBoolean = getWriteReady(stream)

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        @Synchronized
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (off < 0 || len < 0 || off + len > b.size) {
                throw IndexOutOfBoundsException("off=$off, len=$len, size=${b.size}")
            }
            if (len == 0) return

            val maxData = try {
                connection.maxData.coerceAtLeast(4096)
            } catch (e: Exception) {
                throw IOException("Failed to query ADB maxData", e)
            }

            var cursor = off
            var remaining = len
            val lockObj = stream as Object

            while (remaining > 0) {
                synchronized(lockObj) {
                    val deadline = System.currentTimeMillis() + writeTimeoutMs
                    while (!stream.isClosed && !isPendingClose(stream) && !writeReady.compareAndSet(true, false)) {
                        val waitMs = deadline - System.currentTimeMillis()
                        if (waitMs <= 0L) {
                            throw IOException("ADB stream write timed out waiting for A_OKAY")
                        }
                        try {
                            lockObj.wait(waitMs)
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw IOException("ADB stream write interrupted", e)
                        }
                    }
                    if (stream.isClosed || isPendingClose(stream)) {
                        throw IOException("Stream closed")
                    }
                }

                val chunkSize = minOf(remaining, maxData)
                val remoteId = getRemoteId(stream)
                connection.sendPacket(
                    AdbProtocol.generateWrite(localId, remoteId, b, cursor, chunkSize)
                )
                cursor += chunkSize
                remaining -= chunkSize
            }
        }

        override fun flush() {
            if (stream.isClosed || isPendingClose(stream)) {
                throw IOException("Stream closed")
            }
            connection.flushPacket()
        }

        override fun close() {
            runCatching { stream.close() }
        }
    }
}

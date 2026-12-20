package com.tzmax.xhole.core.shizuku

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

interface UpstreamConnection : Closeable {
    val inputStream: InputStream
    val outputStream: OutputStream
    fun shutdownOutput()
}

fun interface UpstreamConnector {
    @Throws(IOException::class)
    fun connect(socketName: String): UpstreamConnection
}

class AndroidLocalSocketConnector : UpstreamConnector {
    override fun connect(socketName: String): UpstreamConnection {
        val localSocket = LocalSocket()
        try {
            localSocket.connect(
                LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT)
            )
        } catch (e: IOException) {
            runCatching { localSocket.close() }
            throw e
        }
        return object : UpstreamConnection {
            override val inputStream: InputStream = localSocket.inputStream
            override val outputStream: OutputStream = localSocket.outputStream

            override fun shutdownOutput() {
                runCatching { localSocket.shutdownOutput() }
            }

            override fun close() {
                runCatching { localSocket.close() }
            }
        }
    }
}

/**
 * Pure Java/Kotlin loopback TCP (`127.0.0.1`) <-> abstract Unix domain socket bidirectional forwarder.
 * Replaces external `/data/local/tmp/adb forward` binaries with managed sockets and clean lifecycle teardown.
 */
class LocalSocketForwarder(
    private val connector: UpstreamConnector = AndroidLocalSocketConnector()
) {
    private class ActiveForward(
        val entry: ForwardEntry,
        val serverSocket: ServerSocket,
        val running: AtomicBoolean = AtomicBoolean(true),
        val activeConnections: MutableSet<Closeable> = ConcurrentHashMap.newKeySet()
    ) {
        fun stop() {
            if (!running.compareAndSet(true, false)) return
            runCatching { serverSocket.close() }
            val snapshot = activeConnections.toList()
            activeConnections.clear()
            snapshot.forEach { closeable ->
                runCatching { closeable.close() }
            }
        }
    }

    private val threadCounter = AtomicInteger(1)
    private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "HoleForwarder-${threadCounter.getAndIncrement()}").apply {
            isDaemon = true
        }
    }

    private val forwardsByPort = ConcurrentHashMap<Int, ActiveForward>()

    @Synchronized
    @Throws(IOException::class)
    fun startForward(socketName: String, preferredPort: Int = 0): ForwardEntry {
        val normalizedSocket = socketName.trim()
        require(normalizedSocket.isNotEmpty()) { "socketName cannot be blank" }
        require(preferredPort in 0..65535) { "preferredPort must be in 0..65535" }

        // Reuse existing forward if already forwarding the exact same socket and compatible port
        val existingForSocket = forwardsByPort.values.firstOrNull {
            it.running.get() &&
                it.entry.socketName == normalizedSocket &&
                (preferredPort == 0 || it.entry.localPort == preferredPort)
        }
        if (existingForSocket != null) {
            return existingForSocket.entry
        }

        // If preferredPort is already managed by us for a different socket, release it first
        if (preferredPort != 0) {
            forwardsByPort.remove(preferredPort)?.stop()
        }

        val serverSocket = ServerSocket()
        try {
            serverSocket.reuseAddress = true
            serverSocket.bind(
                InetSocketAddress(InetAddress.getByName(LOOPBACK_HOST), preferredPort),
                ACCEPT_BACKLOG
            )
        } catch (e: IOException) {
            runCatching { serverSocket.close() }
            throw e
        }

        val boundPort = serverSocket.localPort
        val entry = ForwardEntry(
            localPort = boundPort,
            socketName = normalizedSocket,
            createdAt = System.currentTimeMillis()
        )
        val active = ActiveForward(entry = entry, serverSocket = serverSocket)
        forwardsByPort[boundPort] = active

        executor.execute {
            runAcceptLoop(active)
        }
        return entry
    }

    fun stopForward(localPort: Int): Boolean {
        val active = forwardsByPort.remove(localPort) ?: return false
        active.stop()
        return true
    }

    fun stopAll() {
        val all = forwardsByPort.values.toList()
        forwardsByPort.clear()
        all.forEach { it.stop() }
    }

    fun shutdown() {
        stopAll()
        executor.shutdownNow()
    }

    fun getActiveForwards(): List<ForwardEntry> {
        return forwardsByPort.values
            .filter { it.running.get() && !it.serverSocket.isClosed }
            .map { it.entry }
            .sortedBy { it.localPort }
    }

    private fun runAcceptLoop(active: ActiveForward) {
        while (active.running.get() && !active.serverSocket.isClosed) {
            val clientSocket = try {
                active.serverSocket.accept()
            } catch (_: IOException) {
                break
            }

            if (!active.running.get()) {
                runCatching { clientSocket.close() }
                break
            }

            executor.execute {
                bridgeConnection(active, clientSocket)
            }
        }
        forwardsByPort.remove(active.entry.localPort, active)
        active.stop()
    }

    private fun bridgeConnection(active: ActiveForward, clientSocket: Socket) {
        val upstream = try {
            connector.connect(active.entry.socketName)
        } catch (_: IOException) {
            runCatching { clientSocket.close() }
            return
        }

        active.activeConnections.add(clientSocket)
        active.activeConnections.add(upstream)

        val latch = CountDownLatch(2)
        val broken = AtomicBoolean(false)

        fun closeBoth() {
            runCatching { clientSocket.close() }
            runCatching { upstream.close() }
        }

        // Direction 1: client TCP -> upstream socket
        executor.execute {
            try {
                pump(clientSocket.getInputStream(), upstream.outputStream)
                upstream.shutdownOutput()
            } catch (_: IOException) {
                if (broken.compareAndSet(false, true)) {
                    closeBoth()
                }
            } finally {
                latch.countDown()
            }
        }

        // Direction 2: upstream socket -> client TCP
        executor.execute {
            try {
                pump(upstream.inputStream, clientSocket.getOutputStream())
                runCatching { clientSocket.shutdownOutput() }
            } catch (_: IOException) {
                if (broken.compareAndSet(false, true)) {
                    closeBoth()
                }
            } finally {
                latch.countDown()
            }
        }

        try {
            latch.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            closeBoth()
            active.activeConnections.remove(clientSocket)
            active.activeConnections.remove(upstream)
        }
    }

    private fun pump(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val bytesRead = input.read(buffer)
            if (bytesRead == -1) break
            if (bytesRead > 0) {
                output.write(buffer, 0, bytesRead)
                output.flush()
            }
        }
    }

    companion object {
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val ACCEPT_BACKLOG = 50
        private const val BUFFER_SIZE = 16 * 1024
    }
}

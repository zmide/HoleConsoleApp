package com.tzmax.xhole.core.shizuku

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class LocalSocketForwarderTest {

    private var upstreamServer: ServerSocket? = null
    private var forwarder: LocalSocketForwarder? = null

    @After
    fun tearDown() {
        forwarder?.shutdown()
        runCatching { upstreamServer?.close() }
    }

    @Test
    fun forward_bidirectionalEchoWithHalfCloseAndConcurrentClients() {
        val echoServer = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        upstreamServer = echoServer
        val echoExecutor = Executors.newCachedThreadPool()
        echoExecutor.execute {
            while (!echoServer.isClosed) {
                val socket = runCatching { echoServer.accept() }.getOrNull() ?: break
                echoExecutor.execute {
                    socket.use { s ->
                        val payload = s.getInputStream().readBytes()
                        s.getOutputStream().write("ECHO:".toByteArray(StandardCharsets.UTF_8))
                        s.getOutputStream().write(payload)
                        s.getOutputStream().flush()
                    }
                }
            }
        }

        val connector = UpstreamConnector {
            val s = Socket("127.0.0.1", echoServer.localPort)
            object : UpstreamConnection {
                override val inputStream: InputStream = s.getInputStream()
                override val outputStream: OutputStream = s.getOutputStream()
                override fun shutdownOutput() {
                    runCatching { s.shutdownOutput() }
                }
                override fun close() {
                    runCatching { s.close() }
                }
            }
        }

        val fwd = LocalSocketForwarder(connector)
        forwarder = fwd

        val entry = fwd.startForward("webview_devtools_remote_123", preferredPort = 0)
        assertTrue(entry.localPort in 1..65535)

        // Starting the same socket with preferredPort=0 reuses the existing listener
        val reused = fwd.startForward("webview_devtools_remote_123", preferredPort = 0)
        assertEquals(entry.localPort, reused.localPort)

        // Send 5 concurrent client payloads through the forwarded port
        val clientPool = Executors.newFixedThreadPool(5)
        val tasks = (1..5).map { idx ->
            Callable {
                Socket("127.0.0.1", entry.localPort).use { client ->
                    client.soTimeout = 5_000
                    val msg = "hello-cdp-$idx"
                    client.getOutputStream().write(msg.toByteArray(StandardCharsets.UTF_8))
                    client.getOutputStream().flush()
                    client.shutdownOutput()
                    val reply = client.getInputStream().readBytes().toString(StandardCharsets.UTF_8)
                    assertEquals("ECHO:$msg", reply)
                }
            }
        }
        clientPool.invokeAll(tasks).forEach { it.get() }
        clientPool.shutdownNow()

        assertEquals(1, fwd.getActiveForwards().size)
        assertTrue(fwd.stopForward(entry.localPort))
        assertFalse(fwd.stopForward(entry.localPort))
        assertTrue(fwd.getActiveForwards().isEmpty())

        echoExecutor.shutdownNow()
    }
}

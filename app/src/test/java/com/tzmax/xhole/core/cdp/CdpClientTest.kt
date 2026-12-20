package com.tzmax.xhole.core.cdp

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CdpClientTest {

    private lateinit var server: MockWebServer
    private lateinit var okHttpClient: OkHttpClient
    private lateinit var client: OkHttpCdpClient

    private open class AutoClosingServerListener : WebSocketListener() {
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        okHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
        client = OkHttpCdpClient(okHttpClient = okHttpClient)
    }

    @After
    fun tearDown() {
        okHttpClient.dispatcher.executorService.shutdown()
        okHttpClient.connectionPool.evictAll()
        server.shutdown()
    }

    @Test
    fun fetchVersion_parsesAndroidPackageAndBrowser() = runBlocking {
        val json = """
            {
              "Android-Package": "com.android.chrome",
              "Browser": "Chrome/124.0.6367.219",
              "Protocol-Version": "1.3",
              "webSocketDebuggerUrl": "/devtools/browser"
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(json))

        val result = client.fetchVersion(server.hostName, server.port)
        assertTrue(result.isSuccess)
        val info = result.getOrThrow()
        assertEquals("com.android.chrome", info.androidPackage)
        assertEquals("Chrome/124.0.6367.219", info.browser)
        assertEquals("ws://${server.hostName}:${server.port}/devtools/browser", info.webSocketDebuggerUrl)
    }

    @Test
    fun fetchTargets_parsesAndNormalizesWsUrls() = runBlocking {
        val json = """
            [
              {
                "id": "page-1",
                "title": "Demo",
                "type": "page",
                "url": "https://example.com/",
                "webSocketDebuggerUrl": "/devtools/page/page-1"
              },
              {
                "id": "page-2",
                "title": "Localhost No Port",
                "type": "page",
                "url": "https://example.org/",
                "webSocketDebuggerUrl": "ws://localhost/devtools/page/page-2"
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(json))

        val result = client.fetchTargets(server.hostName, server.port)
        assertTrue(result.isSuccess)
        val targets = result.getOrThrow()
        assertEquals(2, targets.size)
        assertEquals(
            "ws://${server.hostName}:${server.port}/devtools/page/page-1",
            targets[0].webSocketDebuggerUrl
        )
        assertEquals(
            "ws://${server.hostName}:${server.port}/devtools/page/page-2",
            targets[1].webSocketDebuggerUrl
        )
    }

    @Test
    fun fetchTargets_httpErrorReturnsFailure() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        val result = client.fetchTargets(server.hostName, server.port)
        assertTrue(result.isFailure)
    }

    @Test
    fun evaluateScript_sendsValidJsonRpcAndClosesSocket() = runBlocking {
        val received = CopyOnWriteArrayList<String>()
        val closedLatch = CountDownLatch(1)

        server.enqueue(MockResponse().withWebSocketUpgrade(object : AutoClosingServerListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                received.add(text)
                val req = JsonParser.parseString(text).asJsonObject
                val id = req.get("id").asInt
                val method = req.get("method").asString
                when (method) {
                    "Runtime.enable" -> {
                        // Send a push event before response to verify event ignoring
                        webSocket.send("""{"method":"Runtime.executionContextCreated","params":{}}""")
                        webSocket.send("""{"id":$id,"result":{}}""")
                    }
                    "Runtime.evaluate" -> {
                        webSocket.send("""{"id":$id,"result":{"result":{"type":"string","value":"hello-ok"}}}""")
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                closedLatch.countDown()
            }
        }))

        val wsUrl = "ws://${server.hostName}:${server.port}/devtools/page/1"
        val evalResult = client.evaluateScript(wsUrl, "'hello-ok'")

        assertTrue("Expected Success but got $evalResult", evalResult is CdpEvalResult.Success)
        val success = evalResult as CdpEvalResult.Success
        assertEquals("hello-ok", success.valuePreview)
        assertEquals("string", success.valueType)

        assertEquals(2, received.size)
        val firstCmd = JsonParser.parseString(received[0]).asJsonObject
        assertEquals("Runtime.enable", firstCmd.get("method").asString)
        assertTrue(firstCmd.get("params").isJsonObject)
        assertFalse(firstCmd.get("params").isJsonNull)

        assertTrue("WebSocket should close cleanly after evaluation", closedLatch.await(3, TimeUnit.SECONDS))
    }

    @Test
    fun evaluateScript_capturesJsExceptionDetails() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : AutoClosingServerListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val req = JsonParser.parseString(text).asJsonObject
                val id = req.get("id").asInt
                when (req.get("method").asString) {
                    "Runtime.enable" -> webSocket.send("""{"id":$id,"result":{}}""")
                    "Runtime.evaluate" -> webSocket.send(
                        """
                        {
                          "id": $id,
                          "result": {
                            "exceptionDetails": {
                              "text": "Uncaught",
                              "lineNumber": 0,
                              "columnNumber": 4,
                              "exception": {
                                "type": "object",
                                "subtype": "error",
                                "description": "ReferenceError: foo is not defined\n    at <anonymous>:1:5"
                              }
                            }
                          }
                        }
                        """.trimIndent()
                    )
                }
            }
        }))

        val wsUrl = "ws://${server.hostName}:${server.port}/devtools/page/err"
        val result = client.evaluateScript(wsUrl, "foo()")

        assertTrue("Expected JsException but got $result", result is CdpEvalResult.JsException)
        val jsErr = result as CdpEvalResult.JsException
        assertTrue(jsErr.summary.contains("ReferenceError"))
    }

    @Test
    fun evaluateScript_capturesProtocolError() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : AutoClosingServerListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val req = JsonParser.parseString(text).asJsonObject
                val id = req.get("id").asInt
                when (req.get("method").asString) {
                    "Runtime.enable" -> webSocket.send("""{"id":$id,"result":{}}""")
                    "Runtime.evaluate" -> webSocket.send(
                        """{"id":$id,"error":{"code":-32000,"message":"Execution context was destroyed"}}"""
                    )
                }
            }
        }))

        val wsUrl = "ws://${server.hostName}:${server.port}/devtools/page/protoerr"
        val result = client.evaluateScript(wsUrl, "1+1")

        assertTrue("Expected ProtocolError but got $result", result is CdpEvalResult.ProtocolError)
        val protoErr = result as CdpEvalResult.ProtocolError
        assertEquals(-32000, protoErr.code)
        assertTrue(protoErr.message.contains("Execution context"))
    }

    @Test
    fun evaluateScript_timesOutCleanlyWithoutHanging() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : AutoClosingServerListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                // Intentionally never reply to trigger timeout
            }
        }))

        val wsUrl = "ws://${server.hostName}:${server.port}/devtools/page/timeout"
        val result = client.evaluateScript(wsUrl, "1+1", timeoutMs = 400L)

        assertTrue("Expected NetworkError but got $result", result is CdpEvalResult.NetworkError)
        assertTrue((result as CdpEvalResult.NetworkError).message.contains("超时"))
    }
}

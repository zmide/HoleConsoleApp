package com.tzmax.xhole.core.cdp

import com.google.gson.JsonParser
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptRunAt
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PersistentTargetSessionTest {

    private lateinit var server: MockWebServer
    private lateinit var okHttpClient: OkHttpClient
    private lateinit var client: OkHttpCdpClient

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
    fun persistentSession_registersReconcilesAndReceivesBindingReports() = runBlocking {
        val methods = CopyOnWriteArrayList<String>()
        val scriptCounter = AtomicInteger(1)
        val reportLatch = CountDownLatch(1)
        var receivedReport: DocumentStartReport? = null

        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val req = JsonParser.parseString(text).asJsonObject
                val id = req.get("id").asInt
                val method = req.get("method").asString
                methods.add(method)
                when (method) {
                    "Page.addScriptToEvaluateOnNewDocument" -> {
                        val ident = scriptCounter.getAndIncrement().toString()
                        webSocket.send("""{"id":$id,"result":{"identifier":"$ident"}}""")
                        // Simulate browser firing Runtime.bindingCalled when page loads
                        if (ident == "1") {
                            val payload = """{"scriptId":"s1","scriptName":"Early","url":"https://example.com/","readyState":"loading","ok":true,"output":"injected","durationMs":2}"""
                            val escaped = com.google.gson.Gson().toJson(payload)
                            webSocket.send(
                                """{"method":"Runtime.bindingCalled","params":{"name":"__holeReport","payload":$escaped}}"""
                            )
                        }
                    }
                    else -> webSocket.send("""{"id":$id,"result":{}}""")
                }
            }
        }))

        val wsUrl = "ws://${server.hostName}:${server.port}/devtools/page/p1"
        val session = PersistentTargetSession(
            cdpClient = client,
            targetId = "p1",
            wsUrl = wsUrl,
            onReport = { report ->
                receivedReport = report
                reportLatch.countDown()
            },
            onClosed = {}
        )

        try {
            assertTrue(session.ensureConnected())
            val scriptV1 = ScriptEntity(
                id = "s1",
                name = "Early",
                urlRule = "<all_urls>",
                scriptContent = "return 'injected';",
                runAt = ScriptRunAt.DOCUMENT_START.name,
                updatedAt = 100L
            )
            assertTrue(session.reconcileScripts(listOf(scriptV1), emptyList()))
            assertTrue(reportLatch.await(3, TimeUnit.SECONDS))
            assertEquals("s1", receivedReport?.scriptId)
            assertEquals("loading", receivedReport?.readyState)
            assertTrue(receivedReport?.ok == true)

            // Updating script should remove old identifier and register updated one
            val scriptV2 = scriptV1.copy(scriptContent = "return 'v2';", updatedAt = 200L)
            assertTrue(session.reconcileScripts(listOf(scriptV2), emptyList()))

            assertTrue(methods.contains("Runtime.enable"))
            assertTrue(methods.contains("Page.enable"))
            assertTrue(methods.contains("Runtime.addBinding"))
            assertTrue(methods.contains("Page.removeScriptToEvaluateOnNewDocument"))
            assertEquals(2, methods.count { it == "Page.addScriptToEvaluateOnNewDocument" })
        } finally {
            session.close()
        }
    }
}

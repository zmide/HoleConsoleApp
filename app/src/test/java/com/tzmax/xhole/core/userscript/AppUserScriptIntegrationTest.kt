package com.tzmax.xhole.core.userscript

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.tzmax.userscript.UserScriptEngine
import com.tzmax.userscript.bridge.GmHttpRequest
import com.tzmax.userscript.bridge.InMemoryScriptAssetCache
import com.tzmax.userscript.bridge.InMemoryScriptValueStore
import com.tzmax.xhole.core.cdp.DocumentStartReport
import com.tzmax.xhole.core.cdp.DocumentStartScriptBuilder
import com.tzmax.xhole.core.cdp.OkHttpCdpClient
import com.tzmax.xhole.core.cdp.PersistentTargetSession
import com.tzmax.xhole.data.db.ScriptRunAt
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AppUserScriptIntegrationTest {

    private lateinit var apiServer: MockWebServer
    private lateinit var cdpServer: MockWebServer
    private lateinit var okHttp: OkHttpClient

    @Before
    fun setUp() {
        apiServer = MockWebServer()
        cdpServer = MockWebServer()
        apiServer.start()
        cdpServer.start()
        okHttp = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun tearDown() {
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
        apiServer.shutdown()
        cdpServer.shutdown()
    }

    @Test
    fun adapter_fromUserScriptSourcePopulatesEntityMetadataAndRules() {
        val raw = """
            // ==UserScript==
            // @name         GitHub Enhancer
            // @namespace    https://github.com/tzmax
            // @version      1.5.0
            // @description  Enhances GitHub pages
            // @author       tzmax
            // @homepageURL  https://github.com/tzmax/xhole
            // @match        https://github.com/*
            // @match        https://gist.github.com/*
            // @exclude      https://github.com/login*
            // @run-at       document-body
            // @grant        GM_addStyle
            // ==/UserScript==
            GM_addStyle('body { opacity: 0.99; }');
        """.trimIndent()

        val entity = AppUserScriptAdapter.fromUserScriptSource(raw, localeTag = "en-US")
        assertTrue(entity.isUserScript)
        assertEquals("GitHub Enhancer", entity.name)
        assertEquals("1.5.0", entity.version)
        assertEquals("tzmax", entity.author)
        assertEquals("https://github.com/tzmax/xhole", entity.website)
        assertEquals(ScriptRunAt.DOCUMENT_BODY, entity.runAtMode)
        assertTrue(AppUserScriptAdapter.matchesScript(entity, "https://github.com/a/b").matched)
        assertTrue(AppUserScriptAdapter.matchesScript(entity, "https://gist.github.com/x").matched)
        assertTrue(!AppUserScriptAdapter.matchesScript(entity, "https://github.com/login?return_to=/").matched)
    }

    @Test
    fun okHttpClients_executeGmXhrAndFetchRemoteAssets() = runBlocking {
        apiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/api/echo" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody("""{"echo":"${request.body.readUtf8()}","hdr":"${request.getHeader("X-Token")}"}""")
                    "/assets/bin" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/octet-stream")
                        .setBody(okio.Buffer().write(byteArrayOf(1, 2, 3, 4)))
                    "/assets/lib.js" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/javascript")
                        .setBody("window.__LIB__ = 7;")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val httpClient = OkHttpScriptHttpClient(okHttp)
        val postResp = httpClient.execute(
            GmHttpRequest(
                method = "POST",
                url = apiServer.url("/api/echo").toString(),
                headers = mapOf("X-Token" to "abc"),
                data = "payload123"
            )
        )
        assertEquals(200, postResp.status)
        assertTrue(postResp.responseText.orEmpty().contains("payload123"))
        assertTrue(postResp.responseText.orEmpty().contains("abc"))

        val binResp = httpClient.execute(
            GmHttpRequest(
                method = "GET",
                url = apiServer.url("/assets/bin").toString(),
                responseType = "arraybuffer"
            )
        )
        assertEquals(200, binResp.status)
        assertNotNull(binResp.responseBase64)
        assertEquals(listOf<Byte>(1, 2, 3, 4), Base64.getDecoder().decode(binResp.responseBase64).toList())

        val fetcher = OkHttpScriptResourceFetcher(okHttp)
        val libAsset = fetcher.fetch(apiServer.url("/assets/lib.js").toString(), binary = false).getOrThrow()
        assertEquals("window.__LIB__ = 7;", libAsset.text)
    }

    @Test
    fun persistentSession_fullUserScriptBridgeRoundTripOverCdpWebSocket() = runBlocking {
        apiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/lib.js" -> MockResponse().setBody("const HELPER = 'READY';")
                    "/api/data" -> MockResponse()
                        .addHeader("Content-Type", "application/json")
                        .setBody("""{"answer":42}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val valueStore = InMemoryScriptValueStore()
        valueStore.set("us-1", "savedKey", "\"initial\"")

        val engine = UserScriptEngine(
            valueStore = valueStore,
            httpClient = OkHttpScriptHttpClient(okHttp),
            resourceFetcher = OkHttpScriptResourceFetcher(okHttp),
            assetCache = InMemoryScriptAssetCache(),
            legacyReportBindingName = DocumentStartScriptBuilder.REPORT_BINDING_NAME
        )

        val installedSources = CopyOnWriteArrayList<String>()
        val evalExpressions = CopyOnWriteArrayList<String>()
        val dispatchLatch = CountDownLatch(1)
        val reportLatch = CountDownLatch(1)
        var capturedReport: DocumentStartReport? = null
        val gson = Gson()
        val apiDataUrl = apiServer.url("/api/data").toString()

        cdpServer.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val req = JsonParser.parseString(text).asJsonObject
                val id = req.get("id").asInt
                when (val method = req.get("method").asString) {
                    "Page.addScriptToEvaluateOnNewDocument" -> {
                        installedSources.add(req.getAsJsonObject("params").get("source").asString)
                        webSocket.send("""{"id":$id,"result":{"identifier":"doc-1"}}""")

                        // Simulate page emitting storage.set, xhr.request, and report via __usBridge
                        val storagePayload = gson.toJson(
                            """{"type":"storage.set","scriptId":"us-1","key":"savedKey","valueJson":"\"updated\""}"""
                        )
                        webSocket.send("""{"method":"Runtime.bindingCalled","params":{"name":"__usBridge","payload":$storagePayload}}""")

                        val xhrPayload = gson.toJson(
                            """{"type":"xhr.request","requestId":"req-9","scriptId":"us-1","pageUrl":"https://example.com/","method":"GET","url":"$apiDataUrl"}"""
                        )
                        webSocket.send("""{"method":"Runtime.bindingCalled","params":{"name":"__usBridge","payload":$xhrPayload}}""")

                        val reportPayload = gson.toJson(
                            """{"type":"report","scriptId":"us-1","scriptName":"DemoUS","url":"https://example.com/","runAt":"document-body","readyState":"interactive","ok":true,"output":"done","durationMs":4}"""
                        )
                        webSocket.send("""{"method":"Runtime.bindingCalled","params":{"name":"__usBridge","payload":$reportPayload}}""")
                    }
                    "Runtime.evaluate" -> {
                        val expr = req.getAsJsonObject("params").get("expression").asString
                        evalExpressions.add(expr)
                        webSocket.send("""{"id":$id,"result":{"result":{"type":"boolean","value":true}}}""")
                        if (expr.contains("window.__usDispatch") && expr.contains("req-9")) {
                            dispatchLatch.countDown()
                        }
                    }
                    else -> {
                        if (method == "Runtime.addBinding") {
                            // acknowledge
                        }
                        webSocket.send("""{"id":$id,"result":{}}""")
                    }
                }
            }
        }))

        val script = AppUserScriptAdapter.fromUserScriptSource(
            rawSource = """
                // ==UserScript==
                // @name DemoUS
                // @match https://example.com/*
                // @run-at document-body
                // @require ${apiServer.url("/lib.js")}
                // @grant GM_getValue
                // @grant GM_setValue
                // @grant GM_xmlhttpRequest
                // ==/UserScript==
                console.log(HELPER);
            """.trimIndent(),
            existingId = "us-1"
        )

        val cdpClient = OkHttpCdpClient(okHttp)
        val session = PersistentTargetSession(
            cdpClient = cdpClient,
            targetId = "p1",
            wsUrl = "ws://${cdpServer.hostName}:${cdpServer.port}/devtools/page/p1",
            userScriptEngine = engine,
            onReport = { report ->
                capturedReport = report
                reportLatch.countDown()
            },
            onClosed = {}
        )

        try {
            assertTrue(session.ensureConnected())
            assertTrue(session.reconcileScripts(listOf(script), emptyList()))
            assertTrue("Expected host to dispatch XHR response back to page", dispatchLatch.await(4, TimeUnit.SECONDS))
            assertTrue("Expected report callback from __usBridge", reportLatch.await(4, TimeUnit.SECONDS))

            // Verify @require and initial storage snapshot were compiled into the new-document bundle
            assertEquals(1, installedSources.size)
            assertTrue(installedSources[0].contains("const HELPER = 'READY';"))
            assertTrue(installedSources[0].contains("savedKey"))

            // Verify host persisted storage.set update
            delay(100)
            assertEquals("\"updated\"", valueStore.get("us-1", "savedKey"))

            // Verify XHR response was dispatched with body from MockWebServer
            assertTrue(evalExpressions.any { it.contains("req-9") && it.contains("answer") && it.contains("42") })

            // Verify report carried document-body runAt
            assertEquals("document-body", capturedReport?.runAt)
            assertEquals("us-1", capturedReport?.scriptId)
            assertTrue(capturedReport?.ok == true)
        } finally {
            session.close()
        }
    }
}

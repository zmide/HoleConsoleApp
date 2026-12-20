package com.tzmax.userscript

import com.tzmax.userscript.bridge.FetchedAsset
import com.tzmax.userscript.bridge.GmHttpRequest
import com.tzmax.userscript.bridge.GmHttpResponse
import com.tzmax.userscript.bridge.InMemoryScriptAssetCache
import com.tzmax.userscript.bridge.InMemoryScriptValueStore
import com.tzmax.userscript.bridge.PageCallbackChannel
import com.tzmax.userscript.bridge.ScriptExecutionReport
import com.tzmax.userscript.bridge.ScriptHostActionHandler
import com.tzmax.userscript.bridge.ScriptHttpClient
import com.tzmax.userscript.bridge.ScriptResourceFetcher
import com.tzmax.userscript.bridge.UserScriptAssetResolver
import com.tzmax.userscript.bridge.UserScriptBridgeDispatcher
import com.tzmax.userscript.model.UserScriptDocument
import com.tzmax.userscript.parser.UserScriptParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class UserScriptBridgeAndAssetsTest {

    @Test
    fun assetResolver_fetchesCachesAndHashesRequiresResourcesAndStorage() = runTest {
        val fetchCount = AtomicInteger(0)
        var shouldFailFetch = false
        val fetcher = object : ScriptResourceFetcher {
            override suspend fun fetch(url: String, binary: Boolean): Result<FetchedAsset> {
                fetchCount.incrementAndGet()
                if (shouldFailFetch) return Result.failure(RuntimeException("offline"))
                return when (url) {
                    "https://cdn.test/lib.js" -> Result.success(
                        FetchedAsset(url = url, text = "const LIB_VER = 42;", mimeType = "application/javascript", fetchedAt = 1_000L)
                    )
                    "https://cdn.test/theme.css" -> Result.success(
                        FetchedAsset(
                            url = url,
                            text = "body { color: teal; }",
                            bytesBase64 = Base64.getEncoder().encodeToString("body { color: teal; }".toByteArray()),
                            mimeType = "text/css",
                            fetchedAt = 1_000L
                        )
                    )
                    else -> Result.failure(IllegalArgumentException("404"))
                }
            }
        }

        val store = InMemoryScriptValueStore()
        store.set("script-1", "theme", "\"dark\"")
        val cache = InMemoryScriptAssetCache()
        var now = 2_000L

        val resolver = UserScriptAssetResolver(
            valueStore = store,
            resourceFetcher = fetcher,
            assetCache = cache,
            cacheTtlMs = 60_000L,
            nowProvider = { now }
        )

        val parsed = UserScriptParser.parse(
            """
            // ==UserScript==
            // @name AssetTest
            // @match *://*/*
            // @require https://cdn.test/lib.js
            // @resource themeCss https://cdn.test/theme.css
            // @grant GM_getValue
            // @grant GM_getResourceText
            // ==/UserScript==
            console.log(LIB_VER);
            """.trimIndent()
        )
        val doc = UserScriptDocument(id = "script-1", parsed = parsed)

        val assets1 = resolver.resolve(doc)
        assertEquals(2, fetchCount.get())
        assertEquals(1, assets1.requires.size)
        assertEquals("const LIB_VER = 42;", assets1.requires[0].code)
        assertEquals("body { color: teal; }", assets1.resources["themeCss"]?.text)
        assertTrue(assets1.resources["themeCss"]?.dataUrl.orEmpty().startsWith("data:text/css;base64,"))
        assertEquals("\"dark\"", assets1.storageSnapshot["theme"])

        // Second resolve within TTL hits cache without re-fetching
        val assets2 = resolver.resolve(doc)
        assertEquals(2, fetchCount.get())
        assertEquals(assets1.revisionHash, assets2.revisionHash)

        // Updating storage changes revisionHash
        store.set("script-1", "theme", "\"light\"")
        val assets3 = resolver.resolve(doc)
        assertNotEquals(assets1.revisionHash, assets3.revisionHash)

        // When TTL expires and network is offline, stale cache is still returned gracefully
        now = 120_000L
        shouldFailFetch = true
        val assetsOffline = resolver.resolve(doc)
        assertEquals(1, assetsOffline.requires.size)
        assertNotNull(assetsOffline.resources["themeCss"])
    }

    @Test
    fun bridgeDispatcher_routesStorageXhrConnectPolicyAbortAndActions() = runBlocking {
        val valueStore = InMemoryScriptValueStore()
        val callbacksSentToPage = CopyOnWriteArrayList<String>()
        val pageLatch = CountDownLatch(2)

        val pageChannel = PageCallbackChannel { expr ->
            callbacksSentToPage.add(expr)
            pageLatch.countDown()
            true
        }

        val httpCalls = CopyOnWriteArrayList<GmHttpRequest>()
        val httpClient = object : ScriptHttpClient {
            override suspend fun execute(request: GmHttpRequest): GmHttpResponse {
                httpCalls.add(request)
                if (request.url.contains("slow")) {
                    delay(5_000L)
                }
                return GmHttpResponse(
                    status = 200,
                    statusText = "OK",
                    responseHeaders = "content-type: application/json\r\n",
                    responseText = """{"ok":true}""",
                    finalUrl = request.url,
                    contentType = "application/json"
                )
            }
        }

        val reports = CopyOnWriteArrayList<ScriptExecutionReport>()
        val clipboardCalls = CopyOnWriteArrayList<String>()
        val actionLatch = CountDownLatch(2)
        val actionHandler = object : ScriptHostActionHandler {
            override suspend fun onReport(report: ScriptExecutionReport) {
                reports.add(report)
                actionLatch.countDown()
            }

            override suspend fun onSetClipboard(scriptId: String, data: String, mimeType: String?) {
                clipboardCalls.add("$scriptId:$data")
                actionLatch.countDown()
            }
        }

        val doc = UserScriptDocument(
            id = "s1",
            parsed = UserScriptParser.parse(
                """
                // ==UserScript==
                // @name XhrTest
                // @match *://*/*
                // @connect api.allowed.com
                // @grant GM_xmlhttpRequest
                // ==/UserScript==
                """.trimIndent()
            )
        )

        val dispatcher = UserScriptBridgeDispatcher(
            pageChannel = pageChannel,
            valueStore = valueStore,
            httpClient = httpClient,
            actionHandler = actionHandler,
            scriptLookup = { id -> if (id == "s1") doc else null },
            dispatcher = Dispatchers.IO
        )

        try {
            // 1. Storage set + delete
            dispatcher.onBridgeMessage("""{"type":"storage.set","scriptId":"s1","key":"count","valueJson":"42"}""")
            dispatcher.onBridgeMessage("""{"type":"storage.set","scriptId":"s1","key":"temp","valueJson":"\"bye\""}""")
            delay(150)
            assertEquals("42", valueStore.get("s1", "count"))
            assertEquals("\"bye\"", valueStore.get("s1", "temp"))

            dispatcher.onBridgeMessage("""{"type":"storage.delete","scriptId":"s1","key":"temp"}""")
            delay(100)
            assertNull(valueStore.get("s1", "temp"))

            // 2. Allowed XHR + blocked XHR (@connect)
            dispatcher.onBridgeMessage(
                """{"type":"xhr.request","requestId":"r1","scriptId":"s1","pageUrl":"https://app.test/","method":"POST","url":"https://api.allowed.com/data","headers":{"X-Test":"1"},"data":"hello"}"""
            )
            dispatcher.onBridgeMessage(
                """{"type":"xhr.request","requestId":"r2","scriptId":"s1","pageUrl":"https://app.test/","method":"GET","url":"https://evil.blocked.com/secret"}"""
            )

            assertTrue(pageLatch.await(3, TimeUnit.SECONDS))
            assertEquals(1, httpCalls.size)
            assertEquals("https://api.allowed.com/data", httpCalls[0].url)
            assertEquals("1", httpCalls[0].headers["X-Test"])
            assertTrue(callbacksSentToPage.any { it.contains("r1") && it.contains("\"status\":200") })
            assertTrue(callbacksSentToPage.any { it.contains("r2") && it.contains("Blocked by @connect policy") })

            // 3. Report & Clipboard actions
            dispatcher.onBridgeMessage(
                """{"type":"report","scriptId":"s1","scriptName":"XhrTest","url":"https://app.test/","runAt":"document-start","readyState":"loading","ok":true,"output":"ok","durationMs":3}"""
            )
            dispatcher.onBridgeMessage(
                """{"type":"clipboard.set","scriptId":"s1","data":"copied-text","mimeType":"text/plain"}"""
            )
            assertTrue(actionLatch.await(3, TimeUnit.SECONDS))
            assertEquals(1, reports.size)
            assertEquals("document-start", reports[0].runAt)
            assertEquals(listOf("s1:copied-text"), clipboardCalls)

            // 4. Abort slow XHR does not emit callback
            val countBeforeAbort = callbacksSentToPage.size
            dispatcher.onBridgeMessage(
                """{"type":"xhr.request","requestId":"r-slow","scriptId":"s1","pageUrl":"https://app.test/","method":"GET","url":"https://api.allowed.com/slow"}"""
            )
            delay(80)
            dispatcher.onBridgeMessage("""{"type":"xhr.abort","requestId":"r-slow"}""")
            delay(150)
            assertEquals(countBeforeAbort, callbacksSentToPage.size)
            assertFalse(callbacksSentToPage.any { it.contains("r-slow") })
        } finally {
            dispatcher.close()
        }
    }
}

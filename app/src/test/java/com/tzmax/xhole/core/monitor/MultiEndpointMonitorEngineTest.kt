package com.tzmax.xhole.core.monitor

import com.google.gson.JsonParser
import com.tzmax.xhole.core.bridge.DeviceBridgeProvider
import com.tzmax.xhole.core.cdp.CdpEvalResult
import com.tzmax.xhole.core.cdp.DevToolsClient
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.cdp.DevToolsVersionInfo
import com.tzmax.xhole.core.cdp.OkHttpCdpClient
import com.tzmax.xhole.core.cdp.PersistentTargetSession
import com.tzmax.xhole.core.shizuku.DevToolsSocketInfo
import com.tzmax.xhole.core.shizuku.ForwardEntry
import com.tzmax.xhole.data.db.CustomEndpointEntity
import com.tzmax.xhole.data.db.ExclusionRuleEntity
import com.tzmax.xhole.data.db.ExclusionRuleType
import com.tzmax.xhole.data.db.ExecutionLogEntity
import com.tzmax.xhole.data.db.ExecutionStatus
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptRunAt
import com.tzmax.xhole.data.repository.CustomEndpointStore
import com.tzmax.xhole.data.repository.ExclusionRuleStore
import com.tzmax.xhole.data.repository.ExecutionLogStore
import com.tzmax.xhole.data.repository.MonitorPolicy
import com.tzmax.xhole.data.repository.MonitorPolicyStore
import com.tzmax.xhole.data.repository.ScriptStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MultiEndpointMonitorEngineTest {

    private class FakeBridgeProvider(
        var sockets: List<DevToolsSocketInfo>
    ) : DeviceBridgeProvider {
        override val providerId = "fake"
        override val displayName = "Fake ADB"
        override val isReady = true
        override val activeForwards = MutableStateFlow<List<ForwardEntry>>(emptyList())
        private var nextPort = 40000
        val forwardedSockets = linkedMapOf<String, Int>()
        val stoppedPorts = mutableListOf<Int>()

        override suspend fun scanSockets() = Result.success(sockets)

        override suspend fun ensureForward(socketName: String, preferredPort: Int): Result<ForwardEntry> {
            val port = forwardedSockets.getOrPut(socketName) { nextPort++ }
            return Result.success(ForwardEntry(localPort = port, socketName = socketName))
        }

        override suspend fun stopForward(localPort: Int): Result<Boolean> {
            stoppedPorts.add(localPort)
            forwardedSockets.entries.removeIf { it.value == localPort }
            return Result.success(true)
        }

        override suspend fun stopAllForwards(): Result<Unit> {
            forwardedSockets.clear()
            return Result.success(Unit)
        }
    }

    private class FakeCdpClient(
        private val versionByPort: Map<Int, DevToolsVersionInfo>,
        private val targetsByPort: Map<Int, List<DevToolsTarget>>
    ) : DevToolsClient {
        val evaluated = mutableListOf<Pair<String, String>>()

        override suspend fun fetchVersion(host: String, port: Int): Result<DevToolsVersionInfo> {
            val info = versionByPort[port] ?: DevToolsVersionInfo()
            return Result.success(info)
        }

        override suspend fun fetchTargets(host: String, port: Int): Result<List<DevToolsTarget>> {
            val list = targetsByPort[port] ?: return Result.failure(java.io.IOException("frozen"))
            return Result.success(list)
        }

        override suspend fun evaluateScript(wsUrl: String, expression: String, timeoutMs: Long): CdpEvalResult {
            evaluated.add(wsUrl to expression)
            return CdpEvalResult.Success("ok", "string", 4L)
        }
    }

    @Test
    fun discoverOnce_excludesBlacklistedAppAfterVersionLookupAndRunsCustomPortAlongsideAllowedApp() = runTest {
        val bridge = FakeBridgeProvider(
            sockets = listOf(
                DevToolsSocketInfo("chrome_devtools_remote", null, null),
                DevToolsSocketInfo("webview_devtools_remote_200", 200, "com.example.allowed")
            )
        )
        // Port 40000 -> chrome_devtools_remote (resolves to com.android.chrome, which is blacklisted!)
        // Port 40001 -> webview_devtools_remote_200 (allowed)
        // Port 9222 -> custom endpoint
        val cdpClient = FakeCdpClient(
            versionByPort = mapOf(
                40000 to DevToolsVersionInfo(androidPackage = "com.android.chrome", browser = "Chrome/124"),
                40001 to DevToolsVersionInfo(androidPackage = "com.example.allowed", browser = "WebView/124"),
                9222 to DevToolsVersionInfo(androidPackage = "com.custom.remote", browser = "Chrome/124")
            ),
            targetsByPort = mapOf(
                40001 to listOf(
                    DevToolsTarget("t-app", "Allowed Page", "page", "https://allowed.test/", webSocketDebuggerUrl = "ws://127.0.0.1:40001/devtools/page/t-app")
                ),
                9222 to listOf(
                    DevToolsTarget("t-custom", "Custom Page", "page", "https://custom.test/", webSocketDebuggerUrl = "ws://127.0.0.1:9222/devtools/page/t-custom")
                )
            )
        )

        val scriptStore = object : ScriptStore {
            val scripts = listOf(ScriptEntity(id = "s1", name = "All", urlRule = "<all_urls>", scriptContent = "1+1"))
            override fun observeAll(): Flow<List<ScriptEntity>> = MutableStateFlow(scripts)
            override fun observeGroups(): Flow<List<String>> = MutableStateFlow(listOf("默认分组"))
            override suspend fun getEnabledSnapshot() = scripts
            override suspend fun getGroupsSnapshot() = listOf("默认分组")
            override suspend fun getById(id: String) = scripts.firstOrNull { it.id == id }
            override suspend fun save(script: ScriptEntity) = script
            override suspend fun saveAll(scripts: List<ScriptEntity>) = Unit
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun duplicate(id: String): ScriptEntity? = null
            override suspend fun deleteById(id: String) = Unit
        }

        val logs = mutableListOf<ExecutionLogEntity>()
        val logStore = object : ExecutionLogStore {
            override fun observeRecent(limit: Int) = MutableStateFlow(logs)
            override fun observeByStatus(status: ExecutionStatus, limit: Int) = MutableStateFlow(logs)
            override suspend fun record(log: ExecutionLogEntity) {
                logs.add(log)
            }
            override suspend fun clearAll() {
                logs.clear()
            }
        }

        val customStore = object : CustomEndpointStore {
            val items = listOf(CustomEndpointEntity(id = "c1", name = "Manual 9222", host = "127.0.0.1", port = 9222))
            override fun observeAll() = MutableStateFlow(items)
            override suspend fun getEnabledSnapshot() = items
            override suspend fun addOrUpdate(name: String, host: String, port: Int, enabled: Boolean) = items.first()
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun deleteById(id: String) = Unit
        }

        val exclusionStore = object : ExclusionRuleStore {
            val items = listOf(ExclusionRuleEntity(ruleType = ExclusionRuleType.APP_PACKAGE.name, pattern = "com.android.chrome"))
            override fun observeAll() = MutableStateFlow(items)
            override suspend fun getEnabledSnapshot() = items
            override suspend fun addOrUpdate(type: ExclusionRuleType, pattern: String, note: String?, enabled: Boolean) = items.first()
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun deleteById(id: String) = Unit
            override suspend fun deleteByTypeAndPattern(type: ExclusionRuleType, pattern: String) = Unit
        }

        val policyStore = object : MonitorPolicyStore {
            private val flow = MutableStateFlow(MonitorPolicy(autoDiscoverEnabled = true))
            override val policy: StateFlow<MonitorPolicy> = flow
            override fun update(transform: (MonitorPolicy) -> MonitorPolicy) {
                flow.value = transform(flow.value)
            }
        }

        val engine = MultiEndpointMonitorEngine(
            cdpClient = cdpClient,
            scriptStore = scriptStore,
            logStore = logStore,
            customEndpointStore = customStore,
            exclusionRuleStore = exclusionStore,
            policyStore = policyStore,
            bridgeProviderSelector = { bridge },
            ioDispatcher = Dispatchers.Unconfined
        )

        engine.discoverOnce()

        val uiById = engine.state.value.endpoints.associateBy { it.endpointId }
        assertEquals(EndpointHealth.EXCLUDED, uiById["auto:chrome_devtools_remote"]?.health)
        assertTrue("Blacklisted Chrome forward port must be stopped immediately", bridge.stoppedPorts.contains(40000))
        assertTrue(uiById.containsKey("auto:webview_devtools_remote_200"))
        assertTrue(uiById.containsKey("custom:c1"))

        engine.stop()
    }

    @Test
    fun pollEndpointOnce_reusesPersistentSessionForDocumentIdleWithoutSecondWebSocket() = runBlocking {
        val wsUpgrades = AtomicInteger(0)
        val server = MockWebServer()
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/json/version" -> MockResponse().setBody(
                        """{"Browser":"Chrome/124","Android-Package":"com.android.chrome"}"""
                    )
                    "/json" -> MockResponse().setBody(
                        """[{"id":"0","title":"Example","type":"page","url":"https://example.com/","webSocketDebuggerUrl":"ws://${server.hostName}:${server.port}/devtools/page/0"}]"""
                    )
                    "/devtools/page/0" -> {
                        wsUpgrades.incrementAndGet()
                        MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(code, reason)
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val req = JsonParser.parseString(text).asJsonObject
                                val id = req.get("id").asInt
                                when (req.get("method").asString) {
                                    "Page.addScriptToEvaluateOnNewDocument" ->
                                        webSocket.send("""{"id":$id,"result":{"identifier":"1"}}""")
                                    "Runtime.evaluate" ->
                                        webSocket.send("""{"id":$id,"result":{"result":{"type":"string","value":"idle-ok"}}}""")
                                    else ->
                                        webSocket.send("""{"id":$id,"result":{}}""")
                                }
                            }
                        })
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        val persistentSessions = ConcurrentHashMap<String, PersistentTargetSession>()
        try {
            val cdpClient = OkHttpCdpClient(okHttpClient = okHttp)
            val scripts = listOf(
                ScriptEntity(
                    id = "s-start",
                    name = "DocStart",
                    urlRule = "https://example.com/*",
                    scriptContent = "document.title = 'early';",
                    runAt = ScriptRunAt.DOCUMENT_START.name
                ),
                ScriptEntity(
                    id = "s-idle",
                    name = "DocIdle",
                    urlRule = "<all_urls>",
                    scriptContent = "'idle-ok'",
                    runAt = ScriptRunAt.DOCUMENT_IDLE.name
                )
            )
            val scriptStore = object : ScriptStore {
                override fun observeAll(): Flow<List<ScriptEntity>> = MutableStateFlow(scripts)
                override fun observeGroups(): Flow<List<String>> = MutableStateFlow(listOf("默认分组"))
                override suspend fun getEnabledSnapshot() = scripts
                override suspend fun getGroupsSnapshot() = listOf("默认分组")
                override suspend fun getById(id: String) = scripts.firstOrNull { it.id == id }
                override suspend fun save(script: ScriptEntity) = script
                override suspend fun saveAll(scripts: List<ScriptEntity>) = Unit
                override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
                override suspend fun duplicate(id: String): ScriptEntity? = null
                override suspend fun deleteById(id: String) = Unit
            }
            val logs = mutableListOf<ExecutionLogEntity>()
            val logStore = object : ExecutionLogStore {
                override fun observeRecent(limit: Int) = MutableStateFlow(logs)
                override fun observeByStatus(status: ExecutionStatus, limit: Int) = MutableStateFlow(logs)
                override suspend fun record(log: ExecutionLogEntity) {
                    logs.add(log)
                }
                override suspend fun clearAll() = logs.clear()
            }
            val customStore = object : CustomEndpointStore {
                override fun observeAll() = MutableStateFlow(emptyList<CustomEndpointEntity>())
                override suspend fun getEnabledSnapshot() = emptyList<CustomEndpointEntity>()
                override suspend fun addOrUpdate(name: String, host: String, port: Int, enabled: Boolean) =
                    CustomEndpointEntity(name = name, host = host, port = port)
                override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
                override suspend fun deleteById(id: String) = Unit
            }
            val exclusionStore = object : ExclusionRuleStore {
                override fun observeAll() = MutableStateFlow(emptyList<ExclusionRuleEntity>())
                override suspend fun getEnabledSnapshot() = emptyList<ExclusionRuleEntity>()
                override suspend fun addOrUpdate(type: ExclusionRuleType, pattern: String, note: String?, enabled: Boolean) =
                    ExclusionRuleEntity(ruleType = type.name, pattern = pattern)
                override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
                override suspend fun deleteById(id: String) = Unit
                override suspend fun deleteByTypeAndPattern(type: ExclusionRuleType, pattern: String) = Unit
            }
            val policyStore = object : MonitorPolicyStore {
                private val flow = MutableStateFlow(MonitorPolicy())
                override val policy: StateFlow<MonitorPolicy> = flow
                override fun update(transform: (MonitorPolicy) -> MonitorPolicy) {
                    flow.value = transform(flow.value)
                }
            }

            val engine = MultiEndpointMonitorEngine(
                cdpClient = cdpClient,
                scriptStore = scriptStore,
                logStore = logStore,
                customEndpointStore = customStore,
                exclusionRuleStore = exclusionStore,
                policyStore = policyStore,
                bridgeProviderSelector = { null }
            )

            val spec = MultiEndpointMonitorEngine.EndpointSpec(
                endpointId = "custom:test",
                source = EndpointSource.CUSTOM_PORT,
                host = server.hostName,
                port = server.port,
                initialDisplayName = "Test Chrome"
            )

            val ok = engine.pollEndpointOnce(spec, persistentSessions)
            assertTrue(ok)
            assertEquals(
                "Must open ONLY 1 WebSocket and reuse it for DOCUMENT_IDLE",
                1,
                wsUpgrades.get()
            )
            assertEquals(1, logs.size)
            assertEquals("DocIdle", logs.first().scriptName)
            assertEquals(ExecutionStatus.SUCCESS.name, logs.first().status)
            assertTrue(logs.first().output.orEmpty().contains("idle-ok"))
            assertEquals(EndpointHealth.CONNECTED, engine.state.value.endpoints.first().health)
            assertEquals(1, engine.state.value.endpoints.first().persistentCount)
        } finally {
            persistentSessions.values.forEach { it.close() }
            okHttp.dispatcher.executorService.shutdown()
            okHttp.connectionPool.evictAll()
            server.shutdown()
        }
    }

    @Test
    fun discoverOnce_dynamicExcludeAndUnexcludeTransitionsImmediately() = runTest {
        val bridge = FakeBridgeProvider(
            sockets = listOf(DevToolsSocketInfo("chrome_devtools_remote", null, null))
        )
        val cdpClient = FakeCdpClient(
            versionByPort = mapOf(
                40000 to DevToolsVersionInfo(androidPackage = "com.android.chrome", browser = "Chrome/124"),
                40001 to DevToolsVersionInfo(androidPackage = "com.android.chrome", browser = "Chrome/124")
            ),
            targetsByPort = mapOf(
                40000 to listOf(DevToolsTarget("0", "Example", "page", "https://example.com/")),
                40001 to listOf(DevToolsTarget("0", "Example", "page", "https://example.com/"))
            )
        )
        val rules = mutableListOf<ExclusionRuleEntity>()
        val exclusionStore = object : ExclusionRuleStore {
            override fun observeAll() = MutableStateFlow(rules.toList())
            override suspend fun getEnabledSnapshot() = rules.toList()
            override suspend fun addOrUpdate(type: ExclusionRuleType, pattern: String, note: String?, enabled: Boolean) =
                ExclusionRuleEntity(ruleType = type.name, pattern = pattern).also { rules.add(it) }
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun deleteById(id: String) = Unit
            override suspend fun deleteByTypeAndPattern(type: ExclusionRuleType, pattern: String) {
                rules.removeIf { it.ruleType == type.name && it.pattern == pattern }
            }
        }
        val scriptStore = object : ScriptStore {
            override fun observeAll(): Flow<List<ScriptEntity>> = MutableStateFlow(emptyList())
            override fun observeGroups(): Flow<List<String>> = MutableStateFlow(listOf("默认分组"))
            override suspend fun getEnabledSnapshot() = emptyList<ScriptEntity>()
            override suspend fun getGroupsSnapshot() = listOf("默认分组")
            override suspend fun getById(id: String): ScriptEntity? = null
            override suspend fun save(script: ScriptEntity) = script
            override suspend fun saveAll(scripts: List<ScriptEntity>) = Unit
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun duplicate(id: String): ScriptEntity? = null
            override suspend fun deleteById(id: String) = Unit
        }
        val logStore = object : ExecutionLogStore {
            override fun observeRecent(limit: Int) = MutableStateFlow(emptyList<ExecutionLogEntity>())
            override fun observeByStatus(status: ExecutionStatus, limit: Int) = MutableStateFlow(emptyList<ExecutionLogEntity>())
            override suspend fun record(log: ExecutionLogEntity) = Unit
            override suspend fun clearAll() = Unit
        }
        val customStore = object : CustomEndpointStore {
            override fun observeAll() = MutableStateFlow(emptyList<CustomEndpointEntity>())
            override suspend fun getEnabledSnapshot() = emptyList<CustomEndpointEntity>()
            override suspend fun addOrUpdate(name: String, host: String, port: Int, enabled: Boolean) =
                CustomEndpointEntity(name = name, host = host, port = port)
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun deleteById(id: String) = Unit
        }
        val policyStore = object : MonitorPolicyStore {
            private val flow = MutableStateFlow(MonitorPolicy(autoDiscoverEnabled = true))
            override val policy: StateFlow<MonitorPolicy> = flow
            override fun update(transform: (MonitorPolicy) -> MonitorPolicy) {
                flow.value = transform(flow.value)
            }
        }

        val engine = MultiEndpointMonitorEngine(
            cdpClient = cdpClient,
            scriptStore = scriptStore,
            logStore = logStore,
            customEndpointStore = customStore,
            exclusionRuleStore = exclusionStore,
            policyStore = policyStore,
            bridgeProviderSelector = { bridge },
            ioDispatcher = Dispatchers.Unconfined
        )

        // 1. Initially allowed
        engine.discoverOnce()
        val firstHealth = engine.state.value.endpoints.first().health
        assertTrue(firstHealth == EndpointHealth.CONNECTED || firstHealth == EndpointHealth.CONNECTING)

        // 2. Dynamically exclude com.android.chrome
        rules.add(ExclusionRuleEntity(ruleType = ExclusionRuleType.APP_PACKAGE.name, pattern = "com.android.chrome"))
        engine.discoverOnce()
        assertEquals(EndpointHealth.EXCLUDED, engine.state.value.endpoints.first().health)
        assertTrue(bridge.stoppedPorts.contains(40000))

        // 3. Dynamically un-exclude com.android.chrome
        rules.clear()
        engine.discoverOnce()
        val restoredHealth = engine.state.value.endpoints.first().health
        assertTrue(restoredHealth == EndpointHealth.CONNECTED || restoredHealth == EndpointHealth.CONNECTING)

        engine.stop()
    }

    @Test
    fun discoverOnce_switchingBridgeProviderClearsStaleVersionCacheAndStopsPreviousForwards() = runTest {
        val localBridge = FakeBridgeProvider(
            sockets = listOf(DevToolsSocketInfo("chrome_devtools_remote", null, null))
        )
        val usbBridge = object : DeviceBridgeProvider {
            override val providerId = "usb_adb"
            override val displayName = "USB ADB (Pixel 8)"
            override val isReady = true
            override val activeForwards = MutableStateFlow<List<ForwardEntry>>(emptyList())
            val stoppedPorts = mutableListOf<Int>()

            override suspend fun scanSockets() =
                Result.success(listOf(DevToolsSocketInfo("chrome_devtools_remote", null, null)))

            override suspend fun ensureForward(socketName: String, preferredPort: Int) =
                Result.success(ForwardEntry(localPort = 41000, socketName = socketName))

            override suspend fun stopForward(localPort: Int): Result<Boolean> {
                stoppedPorts.add(localPort)
                return Result.success(true)
            }

            override suspend fun stopAllForwards() = Result.success(Unit)
        }

        var activeBridge: DeviceBridgeProvider = localBridge
        var activeKey = "wireless:local"
        var isRemote = false

        val cdpClient = FakeCdpClient(
            versionByPort = mapOf(
                40000 to DevToolsVersionInfo(androidPackage = "com.android.chrome", browser = "Chrome/Local"),
                41000 to DevToolsVersionInfo(androidPackage = "com.brave.browser", browser = "Brave/Remote")
            ),
            targetsByPort = mapOf(
                40000 to listOf(DevToolsTarget("t1", "Local", "page", "https://local.test/", webSocketDebuggerUrl = "ws://127.0.0.1:40000/p/1")),
                41000 to listOf(DevToolsTarget("t2", "Remote", "page", "https://remote.test/", webSocketDebuggerUrl = "ws://127.0.0.1:41000/p/2"))
            )
        )

        val scriptStore = object : ScriptStore {
            override fun observeAll(): Flow<List<ScriptEntity>> = MutableStateFlow(emptyList())
            override fun observeGroups(): Flow<List<String>> = MutableStateFlow(emptyList())
            override suspend fun getEnabledSnapshot() = emptyList<ScriptEntity>()
            override suspend fun getGroupsSnapshot() = emptyList<String>()
            override suspend fun getById(id: String) = null
            override suspend fun save(script: ScriptEntity) = script
            override suspend fun saveAll(scripts: List<ScriptEntity>) = Unit
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun duplicate(id: String): ScriptEntity? = null
            override suspend fun deleteById(id: String) = Unit
        }
        val logStore = object : ExecutionLogStore {
            override fun observeRecent(limit: Int) = MutableStateFlow(emptyList<ExecutionLogEntity>())
            override fun observeByStatus(status: ExecutionStatus, limit: Int) = MutableStateFlow(emptyList<ExecutionLogEntity>())
            override suspend fun record(log: ExecutionLogEntity) = Unit
            override suspend fun clearAll() = Unit
        }
        val customStore = object : CustomEndpointStore {
            override fun observeAll() = MutableStateFlow(emptyList<CustomEndpointEntity>())
            override suspend fun getEnabledSnapshot() = emptyList<CustomEndpointEntity>()
            override suspend fun addOrUpdate(name: String, host: String, port: Int, enabled: Boolean) =
                CustomEndpointEntity(name = name, host = host, port = port)
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun deleteById(id: String) = Unit
        }
        val exclusionStore = object : ExclusionRuleStore {
            override fun observeAll() = MutableStateFlow(emptyList<ExclusionRuleEntity>())
            override suspend fun getEnabledSnapshot() = emptyList<ExclusionRuleEntity>()
            override suspend fun addOrUpdate(type: ExclusionRuleType, pattern: String, note: String?, enabled: Boolean) =
                ExclusionRuleEntity(ruleType = type.name, pattern = pattern)
            override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun deleteById(id: String) = Unit
            override suspend fun deleteByTypeAndPattern(type: ExclusionRuleType, pattern: String) = Unit
        }
        val policyStore = object : MonitorPolicyStore {
            private val flow = MutableStateFlow(MonitorPolicy(autoDiscoverEnabled = true))
            override val policy: StateFlow<MonitorPolicy> = flow
            override fun update(transform: (MonitorPolicy) -> MonitorPolicy) {
                flow.value = transform(flow.value)
            }
        }

        val engine = MultiEndpointMonitorEngine(
            cdpClient = cdpClient,
            scriptStore = scriptStore,
            logStore = logStore,
            customEndpointStore = customStore,
            exclusionRuleStore = exclusionStore,
            policyStore = policyStore,
            bridgeProviderSelector = { activeBridge },
            activeTargetKeySelector = { activeKey },
            isRemoteBridgeSelector = { isRemote },
            appLabelResolver = { pkg -> "HostLabel($pkg)" },
            ioDispatcher = Dispatchers.Unconfined
        )

        // 1. Discover on local bridge -> uses host app label and Chrome/Local
        engine.discoverOnce()
        val localEp = engine.state.value.endpoints.first()
        assertEquals("com.android.chrome", localEp.packageName)
        assertEquals("HostLabel(com.android.chrome) (com.android.chrome)", localEp.displayName)
        assertEquals(40000, localEp.port)

        // 2. Switch to USB remote device with identical socket name `chrome_devtools_remote`
        activeBridge = usbBridge
        activeKey = "usb:1:PIXEL8"
        isRemote = true
        engine.discoverOnce()

        assertTrue("Expected previous local forward 40000 to be stopped", localBridge.stoppedPorts.contains(40000))
        val remoteEp = engine.state.value.endpoints.first()
        assertEquals("com.brave.browser", remoteEp.packageName)
        assertEquals("com.brave.browser", remoteEp.displayName) // Host label skipped for remote device
        assertEquals(41000, remoteEp.port)

        engine.stop()
    }
}

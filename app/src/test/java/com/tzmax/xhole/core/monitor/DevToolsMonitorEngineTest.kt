package com.tzmax.xhole.core.monitor

import com.tzmax.xhole.core.cdp.CdpEvalResult
import com.tzmax.xhole.core.cdp.DevToolsClient
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.data.db.ExecutionLogEntity
import com.tzmax.xhole.data.db.ExecutionStatus
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.repository.ExecutionLogStore
import com.tzmax.xhole.data.repository.ScriptStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class DevToolsMonitorEngineTest {

    private class FakeScriptStore(initial: List<ScriptEntity>) : ScriptStore {
        private val flow = MutableStateFlow(initial)
        override fun observeAll(): Flow<List<ScriptEntity>> = flow
        override fun observeGroups(): Flow<List<String>> = flow.map { l -> l.map { it.groupName }.distinct() }
        override suspend fun getEnabledSnapshot(): List<ScriptEntity> = flow.value.filter { it.enabled }
        override suspend fun getGroupsSnapshot(): List<String> = flow.value.map { it.groupName }.distinct()
        override suspend fun getById(id: String): ScriptEntity? = flow.value.firstOrNull { it.id == id }
        override suspend fun save(script: ScriptEntity): ScriptEntity {
            flow.value = flow.value.filterNot { it.id == script.id } + script
            return script
        }
        override suspend fun saveAll(scripts: List<ScriptEntity>) {
            flow.value = flow.value + scripts
        }
        override suspend fun setEnabled(id: String, enabled: Boolean) {
            flow.value = flow.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        }
        override suspend fun duplicate(id: String): ScriptEntity? = null
        override suspend fun deleteById(id: String) {
            flow.value = flow.value.filterNot { it.id == id }
        }
    }

    private class FakeLogStore : ExecutionLogStore {
        val logs = mutableListOf<ExecutionLogEntity>()
        override fun observeRecent(limit: Int): Flow<List<ExecutionLogEntity>> = MutableStateFlow(logs)
        override fun observeByStatus(status: ExecutionStatus, limit: Int): Flow<List<ExecutionLogEntity>> =
            MutableStateFlow(logs.filter { it.status == status.name })
        override suspend fun record(log: ExecutionLogEntity) {
            logs.add(log)
        }
        override suspend fun clearAll() {
            logs.clear()
        }
    }

    private class FakeCdpClient : DevToolsClient {
        var targetsResult: Result<List<DevToolsTarget>> = Result.success(emptyList())
        var nextEvalResult: CdpEvalResult = CdpEvalResult.Success("ok", "string", 12L)
        val evaluatedCalls = mutableListOf<Pair<String, String>>()

        override suspend fun fetchVersion(host: String, port: Int) =
            Result.success(com.tzmax.xhole.core.cdp.DevToolsVersionInfo())

        override suspend fun fetchTargets(host: String, port: Int): Result<List<DevToolsTarget>> = targetsResult

        override suspend fun evaluateScript(
            wsUrl: String,
            expression: String,
            timeoutMs: Long
        ): CdpEvalResult {
            evaluatedCalls.add(wsUrl to expression)
            return nextEvalResult
        }
    }

    @Test
    fun pollOnce_deduplicatesAcrossTitleChangesAndReinjectsOnUrlOrScriptUpdate() = runTest {
        var fakeClock = 1_000L
        val script = ScriptEntity(
            id = "s1",
            name = "Inject Banner",
            urlRule = "*://example.com/*",
            scriptContent = "console.log(1)",
            enabled = true,
            updatedAt = 100L
        )
        val disabledScript = ScriptEntity(
            id = "s2",
            name = "Disabled",
            urlRule = "<all_urls>",
            scriptContent = "console.log(2)",
            enabled = false,
            updatedAt = 100L
        )

        val scriptStore = FakeScriptStore(listOf(script, disabledScript))
        val logStore = FakeLogStore()
        val cdpClient = FakeCdpClient()
        val engine = DevToolsMonitorEngine(
            cdpClient = cdpClient,
            scriptStore = scriptStore,
            logStore = logStore,
            ioDispatcher = Dispatchers.Unconfined,
            nowProvider = { fakeClock }
        )

        val config = MonitorConfig(host = "127.0.0.1", port = 9222)
        val pageTarget = DevToolsTarget(
            id = "t1",
            title = "Title A",
            type = "page",
            url = "https://example.com/home",
            webSocketDebuggerUrl = "ws://127.0.0.1:9222/devtools/page/t1"
        )
        val unattachableTarget = DevToolsTarget(
            id = "t2",
            title = "Attached Elsewhere",
            type = "page",
            url = "https://example.com/busy",
            webSocketDebuggerUrl = null
        )
        val workerTarget = DevToolsTarget(
            id = "w1",
            title = "SW",
            type = "service_worker",
            url = "https://example.com/sw.js",
            webSocketDebuggerUrl = "ws://127.0.0.1:9222/devtools/page/w1"
        )

        // Poll 1: injects only s1 on pageTarget
        cdpClient.targetsResult = Result.success(listOf(pageTarget, unattachableTarget, workerTarget))
        assertTrue(engine.pollOnce(config))
        assertEquals(1, cdpClient.evaluatedCalls.size)
        assertEquals(1, logStore.logs.size)
        assertEquals(ExecutionStatus.SUCCESS.name, logStore.logs[0].status)

        // Poll 2: title changes ONLY -> must NOT re-inject!
        cdpClient.targetsResult = Result.success(listOf(pageTarget.copy(title = "Title B")))
        assertTrue(engine.pollOnce(config))
        assertEquals(1, cdpClient.evaluatedCalls.size)

        // Poll 3: URL navigates -> MUST inject again
        cdpClient.targetsResult = Result.success(listOf(pageTarget.copy(url = "https://example.com/detail")))
        assertTrue(engine.pollOnce(config))
        assertEquals(2, cdpClient.evaluatedCalls.size)

        // Poll 4: Script updated (updatedAt incremented) -> MUST inject updated script
        scriptStore.save(script.copy(scriptContent = "console.log('v2')", updatedAt = 200L))
        assertTrue(engine.pollOnce(config))
        assertEquals(3, cdpClient.evaluatedCalls.size)
        assertEquals("console.log('v2')", cdpClient.evaluatedCalls.last().second)

        // Poll 5: Port disconnects -> transitions cleanly to WAITING_PORT
        cdpClient.targetsResult = Result.failure(IOException("Connection refused"))
        assertFalse(engine.pollOnce(config))
        assertEquals(MonitorPhase.WAITING_PORT, engine.state.value.phase)
        assertTrue(engine.state.value.targets.isEmpty())

        // Poll 6: Port reconnects -> transitions back to CONNECTED
        cdpClient.targetsResult = Result.success(listOf(pageTarget.copy(url = "https://example.com/detail")))
        assertTrue(engine.pollOnce(config))
        assertEquals(MonitorPhase.CONNECTED, engine.state.value.phase)
        // Same target+url+scriptVersion still deduplicated
        assertEquals(3, cdpClient.evaluatedCalls.size)

        // Manual cache clear triggers fresh injection
        engine.clearInjectionCache()
        assertTrue(engine.pollOnce(config))
        assertEquals(4, cdpClient.evaluatedCalls.size)
    }

    @Test
    fun pollOnce_capsFailureRetries() = runTest {
        var fakeClock = 0L
        val script = ScriptEntity(
            id = "s1",
            name = "Broken JS",
            urlRule = "<all_urls>",
            scriptContent = "throw new Error('bad')",
            enabled = true,
            updatedAt = 1L
        )
        val scriptStore = FakeScriptStore(listOf(script))
        val logStore = FakeLogStore()
        val cdpClient = FakeCdpClient().apply {
            nextEvalResult = CdpEvalResult.JsException(
                summary = "ReferenceError: bad is not defined",
                details = "ReferenceError: bad is not defined\n    at <anonymous>:1:1",
                durationMs = 5L
            )
            targetsResult = Result.success(
                listOf(
                    DevToolsTarget(
                        id = "t1",
                        title = "Page",
                        type = "page",
                        url = "https://example.com/",
                        webSocketDebuggerUrl = "ws://127.0.0.1:9222/devtools/page/t1"
                    )
                )
            )
        }
        val engine = DevToolsMonitorEngine(
            cdpClient = cdpClient,
            scriptStore = scriptStore,
            logStore = logStore,
            ioDispatcher = Dispatchers.Unconfined,
            nowProvider = { fakeClock }
        )
        val config = MonitorConfig(host = "127.0.0.1", port = 9222)

        repeat(6) {
            fakeClock += 20_000L
            engine.pollOnce(config)
        }

        // Max retry attempts is capped at 3
        assertEquals(3, cdpClient.evaluatedCalls.size)
        assertEquals(3, engine.state.value.failedCount)
        assertEquals(
            "ReferenceError: bad is not defined\n    at <anonymous>:1:1",
            logStore.logs.first().output
        )
    }
}

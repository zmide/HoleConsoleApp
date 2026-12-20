package com.tzmax.xhole.core.monitor

import com.tzmax.userscript.UserScriptEngine
import com.tzmax.xhole.core.cdp.CdpEvalResult
import com.tzmax.xhole.core.cdp.DevToolsClient
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.cdp.DocumentStartScriptBuilder
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
import com.tzmax.xhole.data.db.ExecutionLogEntity
import com.tzmax.xhole.data.db.ExecutionStatus
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.repository.ExecutionLogStore
import com.tzmax.xhole.data.repository.ScriptStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Coroutine-driven DevTools monitor & script injection engine.
 * - No busy-wait loops; uses cooperative coroutine delays and exponential backoff on disconnect.
 * - Deduplicates injections by (targetId, url, scriptId, scriptUpdatedAt) instead of global MD5.
 * - Records every injection result into ExecutionLogStore.
 */
class DevToolsMonitorEngine(
    private val cdpClient: DevToolsClient,
    private val scriptStore: ScriptStore,
    private val logStore: ExecutionLogStore,
    private val userScriptEngine: UserScriptEngine = UserScriptEngine(
        legacyReportBindingName = DocumentStartScriptBuilder.REPORT_BINDING_NAME
    ),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowProvider: () -> Long = System::currentTimeMillis
) {
    private data class InjectionKey(
        val targetId: String,
        val url: String,
        val scriptId: String,
        val scriptUpdatedAt: Long
    )

    private data class InjectionAttempt(
        val succeeded: Boolean,
        val attempts: Int,
        val lastAttemptAt: Long
    )

    private val engineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val injectionCache = ConcurrentHashMap<InjectionKey, InjectionAttempt>()

    private val _state = MutableStateFlow(MonitorState())
    val state: StateFlow<MonitorState> = _state.asStateFlow()

    @Volatile
    private var monitorJob: Job? = null

    @Volatile
    private var currentConfig: MonitorConfig? = null

    fun start(config: MonitorConfig) {
        require(config.host.isNotBlank()) { "Host cannot be blank" }
        require(config.port in 1..65535) { "Port must be between 1 and 65535" }

        stopInternal(resetToIdle = false)
        currentConfig = config
        injectionCache.clear()

        _state.value = MonitorState(
            phase = MonitorPhase.WAITING_PORT,
            host = config.host,
            port = config.port,
            statusMessage = "正在连接 ${config.host}:${config.port}..."
        )

        monitorJob = engineScope.launch {
            runMonitorLoop(config)
        }
    }

    fun stop() {
        stopInternal(resetToIdle = true)
    }

    fun clearInjectionCache() {
        injectionCache.clear()
    }

    suspend fun injectManually(target: DevToolsTarget, script: ScriptEntity): CdpEvalResult {
        val wsUrl = target.webSocketDebuggerUrl
        if (wsUrl.isNullOrBlank()) {
            val error = CdpEvalResult.NetworkError("目标页面无可用 WebSocket 调试地址", 0L)
            recordLog(target, script, error)
            return error
        }
        val result = executeAndRecord(target, script)
        if (result is CdpEvalResult.Success) {
            val key = InjectionKey(
                targetId = target.safeId,
                url = target.url.orEmpty(),
                scriptId = script.id,
                scriptUpdatedAt = script.updatedAt
            )
            injectionCache[key] = InjectionAttempt(
                succeeded = true,
                attempts = 1,
                lastAttemptAt = nowProvider()
            )
        }
        return result
    }

    /**
     * Executes a single poll iteration. Exposed internally for deterministic testing.
     */
    internal suspend fun pollOnce(config: MonitorConfig): Boolean {
        val targetsResult = cdpClient.fetchTargets(config.host, config.port)
        val targets = targetsResult.getOrElse { error ->
            _state.update { current ->
                current.copy(
                    phase = MonitorPhase.WAITING_PORT,
                    targets = emptyList(),
                    statusMessage = "等待调试端口 ${config.host}:${config.port} (${error.message ?: "不可达"})"
                )
            }
            return false
        }

        val now = nowProvider()
        val eligibleTargets = targets.filter { target ->
            config.includeNonPageTargets || target.isPageTarget
        }

        _state.update { current ->
            current.copy(
                phase = MonitorPhase.CONNECTED,
                targets = targets,
                lastSyncTimeMs = now,
                statusMessage = "已连接 ${config.host}:${config.port} · ${targets.size} 个目标"
            )
        }

        // Prune cache entries for targets that no longer exist
        val activeTargetIds = eligibleTargets.mapTo(HashSet()) { it.safeId }
        injectionCache.keys.removeIf { key -> key.targetId !in activeTargetIds }

        val enabledScripts = scriptStore.getEnabledSnapshot()
        if (enabledScripts.isEmpty()) {
            return true
        }

        for (target in eligibleTargets) {
            if (!target.isAttachable) continue
            val targetUrl = target.url.orEmpty()
            for (script in enabledScripts) {
                if (!AppUserScriptAdapter.matchesScript(script, targetUrl).matched) continue

                val key = InjectionKey(
                    targetId = target.safeId,
                    url = targetUrl,
                    scriptId = script.id,
                    scriptUpdatedAt = script.updatedAt
                )

                val previous = injectionCache[key]
                if (previous != null) {
                    if (previous.succeeded) continue
                    if (previous.attempts >= MAX_RETRY_ATTEMPTS) continue
                    val backoffMs = previous.attempts * RETRY_BASE_BACKOFF_MS
                    if (nowProvider() - previous.lastAttemptAt < backoffMs) continue
                }

                val evalResult = executeAndRecord(target, script)
                val attemptCount = (previous?.attempts ?: 0) + 1
                injectionCache[key] = InjectionAttempt(
                    succeeded = evalResult is CdpEvalResult.Success,
                    attempts = attemptCount,
                    lastAttemptAt = nowProvider()
                )
            }
        }
        return true
    }

    private suspend fun runMonitorLoop(config: MonitorConfig) {
        var consecutiveFailures = 0
        try {
            while (engineScope.isActive) {
                val ok = pollOnce(config)
                if (ok) {
                    consecutiveFailures = 0
                    delay(config.pollIntervalMs.coerceAtLeast(MIN_POLL_INTERVAL_MS))
                } else {
                    consecutiveFailures++
                    val backoffMs = computeBackoffMs(consecutiveFailures)
                    delay(backoffMs)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _state.update { current ->
                current.copy(
                    phase = MonitorPhase.ERROR,
                    statusMessage = "监控异常中止: ${t.message ?: t.javaClass.simpleName}"
                )
            }
        }
    }

    private suspend fun executeAndRecord(target: DevToolsTarget, script: ScriptEntity): CdpEvalResult {
        val wsUrl = target.webSocketDebuggerUrl.orEmpty()
        val doc = AppUserScriptAdapter.toDocument(script)
        val (compiledExpression, _) = userScriptEngine.compileForImmediateEval(doc)
        val result = cdpClient.evaluateScript(wsUrl = wsUrl, expression = compiledExpression)
        recordLog(target, script, result)
        _state.update { current ->
            if (result is CdpEvalResult.Success) {
                current.copy(injectedCount = current.injectedCount + 1)
            } else {
                current.copy(failedCount = current.failedCount + 1)
            }
        }
        return result
    }

    private suspend fun recordLog(
        target: DevToolsTarget,
        script: ScriptEntity,
        result: CdpEvalResult
    ) {
        val (status, output) = when (result) {
            is CdpEvalResult.Success -> {
                val typeSuffix = result.valueType?.let { " ($it)" }.orEmpty()
                ExecutionStatus.SUCCESS to "${result.valuePreview}$typeSuffix"
            }
            is CdpEvalResult.JsException -> {
                val outputText = when {
                    result.details.isNullOrBlank() -> result.summary
                    result.details.startsWith(result.summary) -> result.details
                    else -> "${result.summary}\n${result.details}"
                }
                ExecutionStatus.JS_EXCEPTION to outputText
            }
            is CdpEvalResult.ProtocolError -> {
                val codePrefix = result.code?.let { "[$it] " }.orEmpty()
                ExecutionStatus.PROTOCOL_ERROR to "$codePrefix${result.message}"
            }
            is CdpEvalResult.NetworkError -> {
                ExecutionStatus.NETWORK_ERROR to result.message
            }
        }

        logStore.record(
            ExecutionLogEntity(
                timestamp = nowProvider(),
                scriptId = script.id,
                scriptName = script.name,
                targetId = target.safeId,
                targetTitle = target.displayTitle,
                targetUrl = target.url.orEmpty(),
                status = status.name,
                output = output,
                durationMs = result.durationMs
            )
        )
    }

    private fun stopInternal(resetToIdle: Boolean) {
        monitorJob?.cancel()
        monitorJob = null
        currentConfig = null
        if (resetToIdle) {
            _state.update { current ->
                MonitorState(
                    phase = MonitorPhase.IDLE,
                    host = current.host,
                    port = current.port,
                    targets = emptyList(),
                    injectedCount = current.injectedCount,
                    failedCount = current.failedCount,
                    statusMessage = "已停止监控"
                )
            }
        }
    }

    companion object {
        private const val MIN_POLL_INTERVAL_MS = 300L
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val RETRY_BASE_BACKOFF_MS = 3_000L

        internal fun computeBackoffMs(consecutiveFailures: Int): Long {
            return when {
                consecutiveFailures <= 1 -> 1_000L
                consecutiveFailures == 2 -> 2_000L
                consecutiveFailures == 3 -> 3_000L
                else -> 5_000L
            }
        }
    }
}

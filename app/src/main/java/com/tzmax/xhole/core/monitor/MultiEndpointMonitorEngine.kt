package com.tzmax.xhole.core.monitor

import android.util.Log
import com.google.gson.Gson
import com.tzmax.userscript.UserScriptEngine
import com.tzmax.xhole.core.bridge.DeviceBridgeProvider
import com.tzmax.xhole.core.cdp.CdpEvalResult
import com.tzmax.xhole.core.cdp.DevToolsClient
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.cdp.DevToolsVersionInfo
import com.tzmax.xhole.core.cdp.DocumentStartReport
import com.tzmax.xhole.core.cdp.DocumentStartScriptBuilder
import com.tzmax.xhole.core.cdp.PersistentTargetSession
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-endpoint auto-discovery and auto-injection orchestrator:
 * - Concurrently monitors all auto-discovered debuggable apps/WebViews (via Wireless ADB or Shizuku)
 *   AND all enabled custom `host:port` endpoints.
 * - Isolates each endpoint in its own coroutine so frozen Android 15 background apps never block
 *   active foreground apps or custom debug ports.
 * - Supports both `DOCUMENT_IDLE` (short-lived deduplicated `Runtime.evaluate`) and
 *   `DOCUMENT_START` (persistent `Page.addScriptToEvaluateOnNewDocument` + `Runtime.addBinding`).
 */
class MultiEndpointMonitorEngine(
    private val cdpClient: DevToolsClient,
    private val scriptStore: ScriptStore,
    private val logStore: ExecutionLogStore,
    private val customEndpointStore: CustomEndpointStore,
    private val exclusionRuleStore: ExclusionRuleStore,
    private val policyStore: MonitorPolicyStore,
    private val bridgeProviderSelector: () -> DeviceBridgeProvider?,
    private val activeTargetKeySelector: () -> String? = { bridgeProviderSelector()?.providerId },
    private val isRemoteBridgeSelector: () -> Boolean = { false },
    private val appLabelResolver: (String?) -> String? = { null },
    private val userScriptEngine: UserScriptEngine = UserScriptEngine(
        legacyReportBindingName = DocumentStartScriptBuilder.REPORT_BINDING_NAME
    ),
    private val gson: Gson = Gson(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowProvider: () -> Long = System::currentTimeMillis
) {
    internal data class EndpointSpec(
        val endpointId: String,
        val source: EndpointSource,
        val host: String,
        val port: Int,
        val socketName: String? = null,
        val initialPackageName: String? = null,
        val initialDisplayName: String,
        val initialBrowser: String? = null
    )

    private data class ActiveWorker(
        val spec: EndpointSpec,
        val job: Job,
        val persistentSessions: ConcurrentHashMap<String, PersistentTargetSession> = ConcurrentHashMap(),
        val cancelled: AtomicBoolean = AtomicBoolean(false)
    )

    private data class InjectionKey(
        val endpointId: String,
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
    private val running = AtomicBoolean(false)
    private val discoveryMutex = Mutex()
    private val workers = ConcurrentHashMap<String, ActiveWorker>()
    private val manualBridgeSessions = ConcurrentHashMap<String, PersistentTargetSession>()
    private val endpointStates = ConcurrentHashMap<String, ManagedEndpointUi>()
    private val autoForwardedPorts = ConcurrentHashMap<String, Int>()
    private val versionCache = ConcurrentHashMap<String, DevToolsVersionInfo>()
    private val injectionCache = ConcurrentHashMap<InjectionKey, InjectionAttempt>()

    private val injectedCounter = AtomicInteger(0)
    private val failedCounter = AtomicInteger(0)

    private val _state = MutableStateFlow(GlobalMonitorState())
    val state: StateFlow<GlobalMonitorState> = _state.asStateFlow()

    @Volatile
    private var discoveryJob: Job? = null

    @Volatile
    private var lastActiveProvider: DeviceBridgeProvider? = null

    @Volatile
    private var lastActiveTargetKey: String? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        injectionCache.clear()
        endpointStates.clear()
        versionCache.clear()
        lastActiveProvider = null
        lastActiveTargetKey = null
        publishState()

        discoveryJob = engineScope.launch {
            runDiscoveryLoop()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        discoveryJob?.cancel()
        discoveryJob = null

        val allWorkers = workers.values.toList()
        workers.clear()
        allWorkers.forEach { teardownWorker(it) }
        closeAllPersistent(manualBridgeSessions)

        val portsToStop = autoForwardedPorts.values.toList()
        autoForwardedPorts.clear()
        val provider = lastActiveProvider ?: bridgeProviderSelector()
        lastActiveProvider = null
        lastActiveTargetKey = null
        if (provider != null && portsToStop.isNotEmpty()) {
            engineScope.launch {
                portsToStop.forEach { port -> runCatching { provider.stopForward(port) } }
            }
        }

        endpointStates.clear()
        versionCache.clear()
        _state.value = GlobalMonitorState(
            isRunning = false,
            activeBridgeName = provider?.displayName,
            endpoints = emptyList(),
            totalTargets = 0,
            injectedCount = injectedCounter.get(),
            failedCount = failedCounter.get(),
            summaryMessage = "已停止监控"
        )
    }

    fun clearInjectionCache() {
        injectionCache.clear()
    }

    fun triggerImmediateRefresh() {
        if (!running.get()) return
        engineScope.launch {
            runCatching { discoverOnce() }
                .onFailure { error ->
                    if (error !is CancellationException) {
                        Log.w(TAG, "triggerImmediateRefresh failed", error)
                    }
                }
        }
    }

    suspend fun injectManually(
        target: DevToolsTarget,
        script: ScriptEntity
    ): CdpEvalResult {
        val wsUrl = target.webSocketDebuggerUrl
        if (wsUrl.isNullOrBlank()) {
            val error = CdpEvalResult.NetworkError("目标页面无可用 WebSocket 调试地址", 0L)
            recordEvalLog(target, script, error)
            return error
        }
        val doc = AppUserScriptAdapter.toDocument(script)
        val (compiledExpression, _) = userScriptEngine.compileForImmediateEval(doc)
        val activeSession = findAlivePersistentSession(wsUrl) ?: if (doc.parsed.requiresHostBridge) {
            ensureManualBridgeSession(target, wsUrl)
        } else {
            null
        }
        val result = if (activeSession != null) {
            activeSession.registerActiveDocument(doc)
            activeSession.evaluateScript(expression = compiledExpression)
        } else {
            cdpClient.evaluateScript(wsUrl = wsUrl, expression = compiledExpression)
        }
        recordEvalLog(target, script, result)
        if (result is CdpEvalResult.Success) {
            injectedCounter.incrementAndGet()
        } else {
            failedCounter.incrementAndGet()
        }
        publishState()
        return result
    }

    internal suspend fun discoverOnce() = discoveryMutex.withLock {
        val policy = policyStore.policy.value
        val rules = exclusionRuleStore.getEnabledSnapshot()
        val customEndpoints = customEndpointStore.getEnabledSnapshot()
        val provider = bridgeProviderSelector()
        val currentTargetKey = if (provider != null && provider.isReady) {
            activeTargetKeySelector() ?: provider.providerId
        } else {
            null
        }

        if (lastActiveProvider !== provider || lastActiveTargetKey != currentTargetKey) {
            val previousProvider = lastActiveProvider
            val stalePorts = autoForwardedPorts.values.toList()
            autoForwardedPorts.clear()
            if (previousProvider != null && stalePorts.isNotEmpty()) {
                stalePorts.forEach { port -> runCatching { previousProvider.stopForward(port) } }
            }
            versionCache.keys.removeIf { it.startsWith("auto:") }
            injectionCache.keys.removeIf { it.endpointId.startsWith("auto:") }
            val obsoleteAutoWorkers = workers.keys.filter { it.startsWith("auto:") }
            obsoleteAutoWorkers.forEach { id ->
                workers.remove(id)?.let { teardownWorker(it) }
            }
            lastActiveProvider = provider
            lastActiveTargetKey = currentTargetKey
        }

        val desiredSpecs = LinkedHashMap<String, EndpointSpec>()
        val excludedUiEntries = LinkedHashMap<String, ManagedEndpointUi>()

        // 1. Custom host:port endpoints
        for (ep in customEndpoints) {
            val endpointId = "custom:${ep.id}"
            val cachedVer = versionCache[endpointId]
            val pkg = cachedVer?.androidPackage
            val decision = ExclusionEvaluator.evaluateEndpoint(
                packageName = pkg,
                socketName = null,
                isCustomPort = true,
                policy = policy,
                rules = rules
            )
            if (!decision.allowed) {
                excludedUiEntries[endpointId] = ManagedEndpointUi(
                    endpointId = endpointId,
                    source = EndpointSource.CUSTOM_PORT,
                    displayName = ep.name,
                    packageName = pkg,
                    browser = cachedVer?.browser,
                    host = ep.host,
                    port = ep.port,
                    health = EndpointHealth.EXCLUDED,
                    healthMessage = decision.reason ?: "已排除"
                )
            } else {
                desiredSpecs[endpointId] = EndpointSpec(
                    endpointId = endpointId,
                    source = EndpointSource.CUSTOM_PORT,
                    host = ep.host,
                    port = ep.port,
                    initialPackageName = pkg,
                    initialDisplayName = ep.name,
                    initialBrowser = cachedVer?.browser
                )
            }
        }

        // 2. Auto-discovered on-device debuggable apps & WebViews
        val liveAutoSockets = HashSet<String>()
        if (policy.autoDiscoverEnabled && provider != null && provider.isReady) {
            val scanned = provider.scanSockets().getOrDefault(emptyList())
            for (socketInfo in scanned) {
                val socketName = socketInfo.socketName
                liveAutoSockets.add(socketName)
                val endpointId = "auto:$socketName"

                val cachedVer = versionCache[endpointId]
                val prePkg = cachedVer?.androidPackage ?: socketInfo.processName

                // Fast pre-filter before forwarding when socketName or PID package is already known
                val preDecision = ExclusionEvaluator.evaluateEndpoint(
                    packageName = prePkg,
                    socketName = socketName,
                    isCustomPort = false,
                    policy = policy,
                    rules = rules
                )
                if (!preDecision.allowed && (prePkg != null || preDecision.reason?.contains("Socket") == true)) {
                    stopAutoForwardIfAny(provider, socketName)
                    excludedUiEntries[endpointId] = ManagedEndpointUi(
                        endpointId = endpointId,
                        source = EndpointSource.AUTO_APP,
                        displayName = buildDisplayName(prePkg, socketInfo.displayName),
                        packageName = prePkg,
                        socketName = socketName,
                        browser = cachedVer?.browser,
                        health = EndpointHealth.EXCLUDED,
                        healthMessage = preDecision.reason ?: "已排除"
                    )
                    continue
                }

                // Ensure loopback forward via active privileged provider
                val forwardEntry = provider.ensureForward(socketName, preferredPort = 0).getOrNull()
                if (forwardEntry == null) {
                    excludedUiEntries[endpointId] = ManagedEndpointUi(
                        endpointId = endpointId,
                        source = EndpointSource.AUTO_APP,
                        displayName = buildDisplayName(prePkg, socketInfo.displayName),
                        packageName = prePkg,
                        socketName = socketName,
                        health = EndpointHealth.FROZEN_OR_UNREACHABLE,
                        healthMessage = "建立本地转发通道失败"
                    )
                    continue
                }
                autoForwardedPorts[socketName] = forwardEntry.localPort

                // Probe /json/version once to resolve authoritative Android-Package (e.g. chrome_devtools_remote)
                val versionInfo = cachedVer ?: cdpClient.fetchVersion("127.0.0.1", forwardEntry.localPort)
                    .getOrNull()
                    ?.also { versionCache[endpointId] = it }

                val finalPkg = versionInfo?.androidPackage?.takeIf { it.isNotBlank() } ?: prePkg
                val finalDecision = ExclusionEvaluator.evaluateEndpoint(
                    packageName = finalPkg,
                    socketName = socketName,
                    isCustomPort = false,
                    policy = policy,
                    rules = rules
                )

                if (!finalDecision.allowed) {
                    stopAutoForwardIfAny(provider, socketName)
                    excludedUiEntries[endpointId] = ManagedEndpointUi(
                        endpointId = endpointId,
                        source = EndpointSource.AUTO_APP,
                        displayName = buildDisplayName(finalPkg, socketInfo.displayName),
                        packageName = finalPkg,
                        socketName = socketName,
                        browser = versionInfo?.browser,
                        health = EndpointHealth.EXCLUDED,
                        healthMessage = finalDecision.reason ?: "已排除"
                    )
                    continue
                }

                desiredSpecs[endpointId] = EndpointSpec(
                    endpointId = endpointId,
                    source = EndpointSource.AUTO_APP,
                    host = "127.0.0.1",
                    port = forwardEntry.localPort,
                    socketName = socketName,
                    initialPackageName = finalPkg,
                    initialDisplayName = buildDisplayName(finalPkg, socketInfo.displayName),
                    initialBrowser = versionInfo?.browser
                )
            }
        }

        // Release forwards for auto-discovered sockets that exited
        if (provider != null) {
            val staleSockets = autoForwardedPorts.keys.filter { it !in liveAutoSockets }
            for (stale in staleSockets) {
                stopAutoForwardIfAny(provider, stale)
                versionCache.remove("auto:$stale")
            }
        }

        // Tear down workers no longer in desiredSpecs
        val obsoleteIds = workers.keys.filter { id ->
            val desired = desiredSpecs[id]
            val existing = workers[id]?.spec
            desired == null || existing == null || existing.host != desired.host || existing.port != desired.port
        }
        for (id in obsoleteIds) {
            workers.remove(id)?.let { teardownWorker(it) }
        }

        // Remove stale UI entries not in desiredSpecs or excludedUiEntries
        val validIds = desiredSpecs.keys + excludedUiEntries.keys
        endpointStates.keys.removeIf { it !in validIds }
        excludedUiEntries.forEach { (id, ui) -> endpointStates[id] = ui }

        // Spawn isolated worker coroutine for every new desired endpoint
        for ((id, spec) in desiredSpecs) {
            if (!workers.containsKey(id)) {
                endpointStates[id] = ManagedEndpointUi(
                    endpointId = id,
                    source = spec.source,
                    displayName = spec.initialDisplayName,
                    packageName = spec.initialPackageName,
                    socketName = spec.socketName,
                    browser = spec.initialBrowser,
                    host = spec.host,
                    port = spec.port,
                    health = EndpointHealth.CONNECTING,
                    healthMessage = "正在连接 ${spec.host}:${spec.port}..."
                )
                val persistentSessions = ConcurrentHashMap<String, PersistentTargetSession>()
                val cancelled = AtomicBoolean(false)
                val workerJob = engineScope.launch {
                    runEndpointWorker(spec, persistentSessions) {
                        !cancelled.get() && running.get()
                    }
                }
                workers[id] = ActiveWorker(spec, workerJob, persistentSessions, cancelled)
            }
        }

        publishState()
    }

    internal suspend fun pollEndpointOnce(
        spec: EndpointSpec,
        persistentSessions: ConcurrentHashMap<String, PersistentTargetSession>,
        isStillActive: () -> Boolean = { true }
    ): Boolean {
        if (!isStillActive()) return false
        val policy = policyStore.policy.value
        val rules = exclusionRuleStore.getEnabledSnapshot()

        val targetsResult = cdpClient.fetchTargets(spec.host, spec.port)
        if (!isStillActive()) return false
        val targets = targetsResult.getOrElse { error ->
            closeAllPersistent(persistentSessions)
            val isAuto = spec.source == EndpointSource.AUTO_APP
            val existing = endpointStates[spec.endpointId]
            val isShizukuShell = bridgeProviderSelector()?.displayName == "Shizuku (Shell)"
            if (isStillActive()) {
                endpointStates[spec.endpointId] = ManagedEndpointUi(
                    endpointId = spec.endpointId,
                    source = spec.source,
                    displayName = existing?.displayName ?: spec.initialDisplayName,
                    packageName = existing?.packageName ?: spec.initialPackageName,
                    socketName = spec.socketName,
                    browser = existing?.browser ?: spec.initialBrowser,
                    host = spec.host,
                    port = spec.port,
                    health = if (isAuto) EndpointHealth.FROZEN_OR_UNREACHABLE else EndpointHealth.WAITING,
                    healthMessage = when {
                        isAuto && isShizukuShell ->
                            "连接失败（非 Root Shizuku 受 SELinux 限制，请改用「无线调试 ADB」）"
                        isAuto ->
                            "应用可能处于后台冻结或未响应 (${error.message ?: "超时"})"
                        else ->
                            "等待端口 ${spec.host}:${spec.port} (${error.message ?: "不可达"})"
                    },
                    targets = emptyList(),
                    persistentCount = 0
                )
                publishState()
            }
            return false
        }

        // Resolve package/browser once if still unknown (e.g. custom port)
        val cachedVer = versionCache[spec.endpointId]
            ?: cdpClient.fetchVersion(spec.host, spec.port).getOrNull()?.also {
                versionCache[spec.endpointId] = it
            }
        if (!isStillActive()) return false

        val packageName = cachedVer?.androidPackage?.takeIf { it.isNotBlank() } ?: spec.initialPackageName
        val browser = cachedVer?.browser ?: spec.initialBrowser
        val displayName = if (spec.source == EndpointSource.AUTO_APP) {
            buildDisplayName(packageName, spec.initialDisplayName)
        } else {
            spec.initialDisplayName
        }

        // Publish CONNECTED + live targets immediately so the UI does not stay stuck in
        // "连接中" while persistent attachment or script evaluation runs.
        publishConnectedEndpoint(
            spec = spec,
            displayName = displayName,
            packageName = packageName,
            browser = browser,
            targets = targets,
            activePersistent = persistentSessions.values.count { it.isAlive },
            isStillActive = isStillActive
        )

        // Filter allowed targets
        val allowedTargets = targets.filter { target ->
            ExclusionEvaluator.evaluateTarget(target, policy, rules).allowed
        }

        // Prune idle injection cache for vanished targets on this endpoint
        val activeTargetIds = allowedTargets.mapTo(HashSet()) { it.safeId }
        injectionCache.keys.removeIf { key ->
            key.endpointId == spec.endpointId && key.targetId !in activeTargetIds
        }

        val enabledScripts = scriptStore.getEnabledSnapshot()
        val idleScripts = enabledScripts.filter {
            AppUserScriptAdapter.effectiveRunAt(it) == ScriptRunAt.DOCUMENT_IDLE
        }
        val newDocScripts = enabledScripts.filter { script ->
            AppUserScriptAdapter.effectiveRunAt(script).requiresNewDocumentRegistration &&
                isScriptScopedToPackage(script, packageName)
        }
        val globalExcludeUrls = rules
            .filter { it.enabled && it.type == ExclusionRuleType.TARGET_URL }
            .map { it.pattern }

        val targetsNeedingBridge = allowedTargets
            .filter { target ->
                if (!target.isAttachable) return@filter false
                val targetUrl = target.url.orEmpty()
                idleScripts.any { script ->
                    ExclusionEvaluator.evaluateScript(script, packageName, targetUrl).allowed &&
                        AppUserScriptAdapter.toDocument(script).parsed.requiresHostBridge
                }
            }
            .mapTo(HashSet()) { it.safeId }

        // 1. Reconcile persistent sessions for early lifecycle scripts (document-start/body/end)
        //    and for any idle UserScripts that require the bidirectional GM_* host bridge.
        if (newDocScripts.isEmpty() && targetsNeedingBridge.isEmpty()) {
            closeAllPersistent(persistentSessions)
        } else {
            val desiredSessionIds = allowedTargets
                .filter { target ->
                    target.isAttachable && (newDocScripts.isNotEmpty() || target.safeId in targetsNeedingBridge)
                }
                .mapTo(HashSet()) { it.safeId }
            val obsoleteSessionIds = persistentSessions.keys.filter { it !in desiredSessionIds }
            obsoleteSessionIds.forEach { tid ->
                persistentSessions.remove(tid)?.close()
            }

            for (target in allowedTargets) {
                if (!isStillActive()) return false
                if (target.safeId !in desiredSessionIds) continue
                val tid = target.safeId
                val wsUrl = target.webSocketDebuggerUrl.orEmpty()
                val existing = persistentSessions[tid]
                    ?: manualBridgeSessions.remove(wsUrl)?.takeIf { it.isAlive }?.also {
                        persistentSessions[tid] = it
                    }
                val session = if (existing != null && existing.isAlive && existing.wsUrl == wsUrl) {
                    existing
                } else {
                    existing?.close()
                    PersistentTargetSession(
                        cdpClient = cdpClient,
                        targetId = tid,
                        wsUrl = wsUrl,
                        userScriptEngine = userScriptEngine,
                        gson = gson,
                        nowProvider = nowProvider,
                        onReport = { report -> handleDocumentStartReport(target, report) },
                        onClosed = { closedId -> persistentSessions.remove(closedId) }
                    ).also { persistentSessions[tid] = it }
                }

                if (session.ensureConnected()) {
                    session.reconcileScripts(newDocScripts, globalExcludeUrls)
                } else {
                    persistentSessions.remove(tid)?.close()
                }
            }
        }

        // 2. Run deduplicated `document_idle` injections (reusing live PersistentTargetSession
        // when present to avoid exclusive single-client WebSocket collision on Android Chrome/WebView)
        for (target in allowedTargets) {
            if (!isStillActive()) return false
            if (!target.isAttachable) continue
            val targetUrl = target.url.orEmpty()
            for (script in idleScripts) {
                if (!isStillActive()) return false
                if (!ExclusionEvaluator.evaluateScript(script, packageName, targetUrl).allowed) continue

                val key = InjectionKey(
                    endpointId = spec.endpointId,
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

                val doc = AppUserScriptAdapter.toDocument(script)
                val (compiledExpression, _) = userScriptEngine.compileForImmediateEval(doc)
                val activePersistentSession = persistentSessions[target.safeId]?.takeIf { it.isAlive }
                    ?: manualBridgeSessions[target.webSocketDebuggerUrl.orEmpty()]?.takeIf { it.isAlive }
                val result = if (activePersistentSession != null) {
                    activePersistentSession.registerActiveDocument(doc)
                    activePersistentSession.evaluateScript(expression = compiledExpression)
                } else {
                    cdpClient.evaluateScript(
                        wsUrl = target.webSocketDebuggerUrl.orEmpty(),
                        expression = compiledExpression
                    )
                }
                recordEvalLog(target, script, result)
                if (result is CdpEvalResult.Success) {
                    injectedCounter.incrementAndGet()
                } else {
                    failedCounter.incrementAndGet()
                }
                injectionCache[key] = InjectionAttempt(
                    succeeded = result is CdpEvalResult.Success,
                    attempts = (previous?.attempts ?: 0) + 1,
                    lastAttemptAt = nowProvider()
                )
            }
        }

        val activePersistent = persistentSessions.values.count { it.isAlive }
        publishConnectedEndpoint(
            spec = spec,
            displayName = displayName,
            packageName = packageName,
            browser = browser,
            targets = targets,
            activePersistent = activePersistent,
            isStillActive = isStillActive
        )
        return true
    }

    private fun publishConnectedEndpoint(
        spec: EndpointSpec,
        displayName: String,
        packageName: String?,
        browser: String?,
        targets: List<DevToolsTarget>,
        activePersistent: Int,
        isStillActive: () -> Boolean
    ) {
        if (!isStillActive()) return
        endpointStates[spec.endpointId] = ManagedEndpointUi(
            endpointId = spec.endpointId,
            source = spec.source,
            displayName = displayName,
            packageName = packageName,
            socketName = spec.socketName,
            browser = browser,
            host = spec.host,
            port = spec.port,
            health = EndpointHealth.CONNECTED,
            healthMessage = buildString {
                append("已连接 · ${targets.size} 个目标")
                if (activePersistent > 0) {
                    append(" · $activePersistent 个预加载附着")
                }
            },
            targets = targets,
            persistentCount = activePersistent
        )
        publishState()
    }

    private fun findAlivePersistentSession(wsUrl: String): PersistentTargetSession? {
        for (worker in workers.values) {
            val match = worker.persistentSessions.values.firstOrNull {
                it.isAlive && it.wsUrl == wsUrl
            }
            if (match != null) return match
        }
        return manualBridgeSessions[wsUrl]?.takeIf { it.isAlive }
    }

    private suspend fun ensureManualBridgeSession(
        target: DevToolsTarget,
        wsUrl: String
    ): PersistentTargetSession? {
        manualBridgeSessions[wsUrl]?.takeIf { it.isAlive }?.let { return it }
        manualBridgeSessions.remove(wsUrl)?.close()
        val created = PersistentTargetSession(
            cdpClient = cdpClient,
            targetId = target.safeId,
            wsUrl = wsUrl,
            userScriptEngine = userScriptEngine,
            gson = gson,
            nowProvider = nowProvider,
            onReport = { report -> handleDocumentStartReport(target, report) },
            onClosed = { manualBridgeSessions.remove(wsUrl) }
        )
        return if (created.ensureConnected()) {
            manualBridgeSessions[wsUrl] = created
            created
        } else {
            created.close()
            null
        }
    }

    private suspend fun runDiscoveryLoop() {
        try {
            while (engineScope.isActive && running.get()) {
                runCatching { discoverOnce() }
                    .onFailure { error ->
                        if (error is CancellationException) throw error
                        Log.w(TAG, "discoverOnce failed", error)
                    }
                delay(DISCOVERY_INTERVAL_MS)
            }
        } catch (e: CancellationException) {
            throw e
        }
    }

    private suspend fun runEndpointWorker(
        spec: EndpointSpec,
        persistentSessions: ConcurrentHashMap<String, PersistentTargetSession>,
        isStillActive: () -> Boolean
    ) {
        var consecutiveFailures = 0
        try {
            while (engineScope.isActive && isStillActive()) {
                val ok = pollEndpointOnce(spec, persistentSessions, isStillActive)
                if (!isStillActive()) break
                if (ok) {
                    consecutiveFailures = 0
                    val interval = policyStore.policy.value.pollIntervalMs.coerceAtLeast(MIN_POLL_INTERVAL_MS)
                    delay(interval)
                } else {
                    consecutiveFailures++
                    delay(DevToolsMonitorEngine.computeBackoffMs(consecutiveFailures))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            closeAllPersistent(persistentSessions)
        }
    }

    private fun handleDocumentStartReport(target: DevToolsTarget, report: DocumentStartReport) {
        engineScope.launch {
            val status = if (report.ok) ExecutionStatus.SUCCESS else ExecutionStatus.JS_EXCEPTION
            val stage = report.runAt.ifBlank { "document-start" }
            val prefix = if (report.readyState.isNotBlank()) "[$stage:${report.readyState}] " else "[$stage] "
            logStore.record(
                ExecutionLogEntity(
                    timestamp = nowProvider(),
                    scriptId = report.scriptId.ifBlank { null },
                    scriptName = report.scriptName.ifBlank { stage },
                    targetId = target.safeId,
                    targetTitle = target.displayTitle,
                    targetUrl = report.url.ifBlank { target.url.orEmpty() },
                    status = status.name,
                    output = "$prefix${report.output}",
                    durationMs = report.durationMs
                )
            )
            if (report.ok) {
                injectedCounter.incrementAndGet()
            } else {
                failedCounter.incrementAndGet()
            }
            publishState()
        }
    }

    private suspend fun recordEvalLog(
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

    private fun isScriptScopedToPackage(script: ScriptEntity, packageName: String?): Boolean {
        val scoped = script.targetPackageList
        if (scoped.isEmpty()) return true
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return false
        return scoped.any { it.equals(pkg, ignoreCase = true) || com.tzmax.xhole.core.matcher.UrlPatternMatcher.matches(it, pkg) }
    }

    private fun buildDisplayName(packageName: String?, fallback: String): String {
        val label = if (isRemoteBridgeSelector()) null else appLabelResolver(packageName)
        return when {
            !label.isNullOrBlank() && !packageName.isNullOrBlank() && label != packageName -> "$label ($packageName)"
            !packageName.isNullOrBlank() -> packageName
            else -> fallback
        }
    }

    private suspend fun stopAutoForwardIfAny(provider: DeviceBridgeProvider, socketName: String) {
        val port = autoForwardedPorts.remove(socketName) ?: return
        runCatching { provider.stopForward(port) }
    }

    private fun teardownWorker(worker: ActiveWorker) {
        worker.cancelled.set(true)
        worker.job.cancel()
        closeAllPersistent(worker.persistentSessions)
    }

    private fun closeAllPersistent(map: ConcurrentHashMap<String, PersistentTargetSession>) {
        val sessions = map.values.toList()
        map.clear()
        sessions.forEach { runCatching { it.close() } }
    }

    private fun publishState() {
        val sorted = endpointStates.values.sortedWith(
            compareBy<ManagedEndpointUi> {
                when (it.health) {
                    EndpointHealth.CONNECTED -> 0
                    EndpointHealth.CONNECTING -> 1
                    EndpointHealth.WAITING -> 2
                    EndpointHealth.FROZEN_OR_UNREACHABLE -> 3
                    EndpointHealth.EXCLUDED -> 4
                }
            }.thenBy { it.source.ordinal }.thenBy { it.displayName.lowercase() }
        )
        val connectedCount = sorted.count { it.health == EndpointHealth.CONNECTED }
        val totalTargets = sorted.sumOf { it.targets.size }
        val providerName = bridgeProviderSelector()?.displayName
        val isRun = running.get()

        val summary = when {
            !isRun -> "未启动全自动监控"
            sorted.isEmpty() -> "监控中 · 暂无活跃调试应用或自定义端口"
            else -> "监控中 · $connectedCount/${sorted.size} 个端点在线 · $totalTargets 个页面"
        }

        _state.update {
            GlobalMonitorState(
                isRunning = isRun,
                activeBridgeName = providerName,
                endpoints = sorted,
                totalTargets = totalTargets,
                injectedCount = injectedCounter.get(),
                failedCount = failedCounter.get(),
                summaryMessage = summary
            )
        }
    }

    companion object {
        private const val TAG = "MultiEndpointMonitor"
        private const val DISCOVERY_INTERVAL_MS = 2_500L
        private const val MIN_POLL_INTERVAL_MS = 300L
        private const val MAX_RETRY_ATTEMPTS = 3
        private const val RETRY_BASE_BACKOFF_MS = 3_000L
    }
}

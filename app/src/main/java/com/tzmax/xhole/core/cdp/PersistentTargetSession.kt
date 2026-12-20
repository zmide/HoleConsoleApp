package com.tzmax.xhole.core.cdp

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.tzmax.userscript.UserScriptEngine
import com.tzmax.userscript.bridge.PageCallbackChannel
import com.tzmax.userscript.bridge.ScriptExecutionReport
import com.tzmax.userscript.bridge.ScriptHostActionHandler
import com.tzmax.userscript.bridge.UserScriptBridgeDispatcher
import com.tzmax.userscript.model.UserScriptDocument
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
import com.tzmax.xhole.data.db.ScriptEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent per-page CDP session powering:
 * 1. Early lifecycle script injection (`document-start`, `document-body`, `document-end`) via
 *    `Page.addScriptToEvaluateOnNewDocument`
 * 2. Bidirectional UserScript host bridge (`GM_*Value`, `GM_xmlhttpRequest`, host actions,
 *    execution reports) via `Runtime.addBinding("__usBridge")` + `Runtime.evaluate` callbacks
 * 3. Legacy `__holeReport` compatibility
 *
 * Compatible across both Chrome and Android System WebView.
 */
class PersistentTargetSession(
    private val cdpClient: DevToolsClient,
    val targetId: String,
    val wsUrl: String,
    private val userScriptEngine: UserScriptEngine = UserScriptEngine(
        legacyReportBindingName = DocumentStartScriptBuilder.REPORT_BINDING_NAME
    ),
    private val gson: Gson = Gson(),
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val onReport: (DocumentStartReport) -> Unit,
    private val onClosed: (targetId: String) -> Unit
) : AutoCloseable {

    private data class RegisteredScript(
        val signature: String,
        val cdpIdentifier: String
    )

    private val mutex = Mutex()
    private val closed = AtomicBoolean(false)
    private val registered = ConcurrentHashMap<String, RegisteredScript>()
    private val activeDocuments = ConcurrentHashMap<String, UserScriptDocument>()

    @Volatile
    private var session: CdpSession? = null

    @Volatile
    private var bridgeDispatcher: UserScriptBridgeDispatcher? = null

    val isAlive: Boolean
        get() = !closed.get() && session?.isOpen == true

    fun registerActiveDocument(document: UserScriptDocument) {
        activeDocuments[document.id] = document
    }

    suspend fun ensureConnected(timeoutMs: Long = 3_000L): Boolean = mutex.withLock {
        if (closed.get()) return false
        if (session?.isOpen == true) return true

        val created = cdpClient.createPersistentSession(
            wsUrl = wsUrl,
            onEvent = { method, params -> handleCdpEvent(method, params) },
            onDisconnected = {
                registered.clear()
                bridgeDispatcher?.close()
                bridgeDispatcher = null
                onClosed(targetId)
            }
        ) ?: return false

        return try {
            created.connect(timeoutMs)
            created.sendCommand("Runtime.enable", JsonObject(), timeoutMs)
            created.sendCommand("Page.enable", JsonObject(), timeoutMs)

            // Register both UserScript bridge binding and legacy report binding
            val bridgeBindParams = JsonObject().apply {
                addProperty("name", userScriptEngine.bindingName)
            }
            created.sendCommand("Runtime.addBinding", bridgeBindParams, timeoutMs)

            if (DocumentStartScriptBuilder.REPORT_BINDING_NAME != userScriptEngine.bindingName) {
                val legacyBindParams = JsonObject().apply {
                    addProperty("name", DocumentStartScriptBuilder.REPORT_BINDING_NAME)
                }
                created.sendCommand("Runtime.addBinding", legacyBindParams, timeoutMs)
            }

            bridgeDispatcher?.close()
            bridgeDispatcher = userScriptEngine.createBridgeDispatcher(
                pageChannel = PageCallbackChannel { expr ->
                    val s = session ?: return@PageCallbackChannel false
                    if (closed.get() || !s.isOpen) return@PageCallbackChannel false
                    runCatching {
                        s.sendCommand(
                            method = "Runtime.evaluate",
                            params = RuntimeEvaluateParams(
                                expression = expr,
                                silent = true,
                                returnByValue = false,
                                generatePreview = false
                            ),
                            timeoutMs = 5_000L
                        )
                        true
                    }.getOrDefault(false)
                },
                scriptLookup = { scriptId -> activeDocuments[scriptId] },
                actionHandlerOverride = DelegatingActionHandler(
                    delegate = userScriptEngine.actionHandler,
                    onReportCallback = onReport
                )
            )

            session = created
            true
        } catch (_: Throwable) {
            bridgeDispatcher?.close()
            bridgeDispatcher = null
            created.close()
            false
        }
    }

    /**
     * Reconciles the set of new-document scripts (`document-start`, `document-body`, `document-end`)
     * installed on this target. Adds new/updated scripts and removes deleted/disabled ones without
     * duplicating registrations.
     */
    suspend fun reconcileScripts(
        scripts: List<ScriptEntity>,
        globalExcludeUrls: List<String>,
        timeoutMs: Long = 5_000L
    ): Boolean = mutex.withLock {
        val activeSession = session ?: return false
        if (closed.get() || !activeSession.isOpen) return false

        val excludeHash = globalExcludeUrls.sorted().joinToString("|").hashCode()
        val resolvedEntries = LinkedHashMap<String, Triple<UserScriptDocument, String, String?>>()

        for (script in scripts) {
            val doc = AppUserScriptAdapter.toDocument(script)
            activeDocuments[script.id] = doc
            val assets = userScriptEngine.resolveAssets(doc)
            val sig = "${script.updatedAt}:${assets.revisionHash}:$excludeHash"
            val existingSig = registered[script.id]?.signature
            val compiledSource = if (existingSig == sig) {
                null
            } else {
                userScriptEngine.compileForNewDocument(
                    document = doc,
                    globalExcludeRules = globalExcludeUrls,
                    preResolvedAssets = assets
                ).first
            }
            resolvedEntries[script.id] = Triple(doc, sig, compiledSource)
        }

        // 1. Remove scripts no longer desired or whose content/assets/exclusions changed
        val existingIds = registered.keys.toList()
        for (scriptId in existingIds) {
            val current = registered[scriptId] ?: continue
            val desired = resolvedEntries[scriptId]
            if (desired == null || current.signature != desired.second) {
                runCatching {
                    val params = JsonObject().apply {
                        addProperty("identifier", current.cdpIdentifier)
                    }
                    activeSession.sendCommand(
                        "Page.removeScriptToEvaluateOnNewDocument",
                        params,
                        timeoutMs
                    )
                }
                registered.remove(scriptId)
            }
        }

        // 2. Register missing or updated scripts
        for ((scriptId, entry) in resolvedEntries) {
            val (_, sig, guardedSource) = entry
            if (registered[scriptId]?.signature == sig) continue
            if (guardedSource.isNullOrEmpty()) continue

            val params = JsonObject().apply {
                addProperty("source", guardedSource)
            }
            val resp = runCatching {
                activeSession.sendCommand("Page.addScriptToEvaluateOnNewDocument", params, timeoutMs)
            }.getOrNull() ?: return false

            val identifier = resp.getAsJsonObject("result")
                ?.get("identifier")
                ?.takeIf { it.isJsonPrimitive }
                ?.asString
                ?: continue
            registered[scriptId] = RegisteredScript(signature = sig, cdpIdentifier = identifier)
        }
        return true
    }

    /**
     * Evaluates a script directly over this already-attached persistent WebSocket session,
     * avoiding opening a second conflicting WebSocket to an exclusive Android DevTools target.
     */
    suspend fun evaluateScript(
        expression: String,
        timeoutMs: Long = 10_000L
    ): CdpEvalResult {
        val startMs = nowProvider()
        val activeSession = session
        if (closed.get() || activeSession == null || !activeSession.isOpen) {
            return CdpEvalResult.NetworkError(
                message = "持久 CDP 会话未连接",
                durationMs = nowProvider() - startMs
            )
        }
        return try {
            val response = activeSession.sendCommand(
                method = "Runtime.evaluate",
                params = RuntimeEvaluateParams(expression = expression),
                timeoutMs = timeoutMs
            )
            OkHttpCdpClient.parseEvaluateResponse(response, nowProvider() - startMs)
        } catch (_: TimeoutCancellationException) {
            CdpEvalResult.NetworkError(
                message = "CDP 执行超时 (${timeoutMs}ms)",
                durationMs = nowProvider() - startMs
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            CdpEvalResult.NetworkError(
                message = t.message ?: t.javaClass.simpleName,
                durationMs = nowProvider() - startMs
            )
        }
    }

    private fun handleCdpEvent(method: String, params: JsonObject) {
        if (method != "Runtime.bindingCalled") return
        val name = params.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: return
        val payload = params.get("payload")?.takeIf { it.isJsonPrimitive }?.asString ?: return

        if (name == userScriptEngine.bindingName) {
            bridgeDispatcher?.onBridgeMessage(payload)
            return
        }

        if (name == DocumentStartScriptBuilder.REPORT_BINDING_NAME) {
            val report = runCatching {
                gson.fromJson(payload, DocumentStartReport::class.java)
            }.getOrNull() ?: return
            onReport(report)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        registered.clear()
        activeDocuments.clear()
        bridgeDispatcher?.close()
        bridgeDispatcher = null
        val s = session
        session = null
        s?.close()
    }

    private class DelegatingActionHandler(
        private val delegate: ScriptHostActionHandler,
        private val onReportCallback: (DocumentStartReport) -> Unit
    ) : ScriptHostActionHandler {
        override suspend fun onReport(report: ScriptExecutionReport) {
            onReportCallback(
                DocumentStartReport(
                    scriptId = report.scriptId,
                    scriptName = report.scriptName,
                    url = report.url,
                    runAt = report.runAt,
                    readyState = report.readyState,
                    ok = report.ok,
                    output = report.output,
                    durationMs = report.durationMs
                )
            )
            delegate.onReport(report)
        }

        override suspend fun onOpenInTab(scriptId: String, url: String, active: Boolean) {
            delegate.onOpenInTab(scriptId, url, active)
        }

        override suspend fun onSetClipboard(scriptId: String, data: String, mimeType: String?) {
            delegate.onSetClipboard(scriptId, data, mimeType)
        }

        override suspend fun onNotification(
            scriptId: String,
            title: String?,
            text: String,
            imageUrl: String?
        ) {
            delegate.onNotification(scriptId, title, text, imageUrl)
        }

        override suspend fun onLog(
            scriptId: String,
            scriptName: String,
            level: String,
            message: String
        ) {
            delegate.onLog(scriptId, scriptName, level, message)
        }

        override suspend fun onMenuCommandRegistered(
            scriptId: String,
            commandId: String,
            caption: String
        ) {
            delegate.onMenuCommandRegistered(scriptId, commandId, caption)
        }

        override suspend fun onMenuCommandUnregistered(scriptId: String, commandId: String) {
            delegate.onMenuCommandUnregistered(scriptId, commandId)
        }
    }
}

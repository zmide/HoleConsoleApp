package com.tzmax.xhole.core.cdp

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.tzmax.xhole.data.db.ScriptEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent per-page CDP session powering `document_start` injection via
 * `Page.addScriptToEvaluateOnNewDocument` + `Runtime.addBinding("__holeReport")`.
 * Compatible across both Chrome and Android System WebView.
 */
class PersistentTargetSession(
    private val cdpClient: DevToolsClient,
    val targetId: String,
    val wsUrl: String,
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

    @Volatile
    private var session: CdpSession? = null

    val isAlive: Boolean
        get() = !closed.get() && session?.isOpen == true

    suspend fun ensureConnected(timeoutMs: Long = 3_000L): Boolean = mutex.withLock {
        if (closed.get()) return false
        if (session?.isOpen == true) return true

        val created = cdpClient.createPersistentSession(
            wsUrl = wsUrl,
            onEvent = { method, params -> handleCdpEvent(method, params) },
            onDisconnected = {
                registered.clear()
                onClosed(targetId)
            }
        ) ?: return false

        return try {
            created.connect(timeoutMs)
            created.sendCommand("Runtime.enable", JsonObject(), timeoutMs)
            created.sendCommand("Page.enable", JsonObject(), timeoutMs)
            val bindParams = JsonObject().apply {
                addProperty("name", DocumentStartScriptBuilder.REPORT_BINDING_NAME)
            }
            created.sendCommand("Runtime.addBinding", bindParams, timeoutMs)
            session = created
            true
        } catch (_: Throwable) {
            created.close()
            false
        }
    }

    /**
     * Reconciles the set of `document_start` scripts installed on this target.
     * Adds new/updated scripts and removes deleted/disabled ones without duplicating registrations.
     */
    suspend fun reconcileScripts(
        scripts: List<ScriptEntity>,
        globalExcludeUrls: List<String>,
        timeoutMs: Long = 5_000L
    ): Boolean = mutex.withLock {
        val activeSession = session ?: return false
        if (closed.get() || !activeSession.isOpen) return false

        val excludeHash = globalExcludeUrls.sorted().joinToString("|").hashCode()
        val desiredById = scripts.associateBy { it.id }

        // 1. Remove scripts no longer desired or whose content/exclusions changed
        val existingIds = registered.keys.toList()
        for (scriptId in existingIds) {
            val current = registered[scriptId] ?: continue
            val desired = desiredById[scriptId]
            val desiredSig = desired?.let { "${it.updatedAt}:$excludeHash" }
            if (desired == null || current.signature != desiredSig) {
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
        for (script in scripts) {
            val sig = "${script.updatedAt}:$excludeHash"
            if (registered[script.id]?.signature == sig) continue
            val guardedSource = DocumentStartScriptBuilder.build(script, globalExcludeUrls) ?: continue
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
            registered[script.id] = RegisteredScript(signature = sig, cdpIdentifier = identifier)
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
        if (name != DocumentStartScriptBuilder.REPORT_BINDING_NAME) return
        val payload = params.get("payload")?.takeIf { it.isJsonPrimitive }?.asString ?: return
        val report = runCatching {
            gson.fromJson(payload, DocumentStartReport::class.java)
        }.getOrNull() ?: return
        onReport(report)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        registered.clear()
        val s = session
        session = null
        s?.close()
    }
}

package com.tzmax.userscript.bridge

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.tzmax.userscript.matcher.ConnectPolicyMatcher
import com.tzmax.userscript.matcher.ConnectPolicyMode
import com.tzmax.userscript.model.UserScriptDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Host-side router for page-to-host UserScript bridge calls (delivered via CDP `Runtime.bindingCalled`
 * or WebView JS interfaces) and host-to-page async callbacks.
 *
 * Completely independent of CDP, OkHttp, Room, or Android APIs.
 */
class UserScriptBridgeDispatcher(
    private val pageChannel: PageCallbackChannel,
    private val valueStore: ScriptValueStore = InMemoryScriptValueStore(),
    private val httpClient: ScriptHttpClient = NoOpScriptHttpClient,
    private val actionHandler: ScriptHostActionHandler = NoOpScriptHostActionHandler,
    private val scriptLookup: (scriptId: String) -> UserScriptDocument? = { null },
    private val connectPolicyMode: ConnectPolicyMode = ConnectPolicyMode.ENFORCE_IF_DECLARED,
    private val dispatchFunctionName: String = UserScriptBridgeProtocol.DEFAULT_DISPATCH_FUNCTION,
    private val gson: Gson = Gson(),
    dispatcher: CoroutineDispatcher = Dispatchers.IO
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val inFlightXhrJobs = ConcurrentHashMap<String, Job>()

    /**
     * Handles a raw JSON payload received from the page bridge binding (`__usBridge`).
     * Non-blocking: dispatches work onto the internal coroutine scope.
     */
    fun onBridgeMessage(rawPayload: String) {
        val json = runCatching { JsonParser.parseString(rawPayload).asJsonObject }.getOrNull() ?: return
        val type = json.stringOrNull("type") ?: return

        when (type) {
            UserScriptBridgeProtocol.TYPE_REPORT -> handleReport(json)
            UserScriptBridgeProtocol.TYPE_STORAGE_SET -> handleStorageSet(json)
            UserScriptBridgeProtocol.TYPE_STORAGE_DELETE -> handleStorageDelete(json)
            UserScriptBridgeProtocol.TYPE_XHR_REQUEST -> handleXhrRequest(json)
            UserScriptBridgeProtocol.TYPE_XHR_ABORT -> handleXhrAbort(json)
            UserScriptBridgeProtocol.TYPE_CLIPBOARD_SET -> handleClipboardSet(json)
            UserScriptBridgeProtocol.TYPE_TAB_OPEN -> handleTabOpen(json)
            UserScriptBridgeProtocol.TYPE_NOTIFY -> handleNotify(json)
            UserScriptBridgeProtocol.TYPE_LOG -> handleLog(json)
            UserScriptBridgeProtocol.TYPE_MENU_REGISTER -> handleMenuRegister(json)
            UserScriptBridgeProtocol.TYPE_MENU_UNREGISTER -> handleMenuUnregister(json)
        }
    }

    /**
     * Invokes a menu command previously registered via `GM_registerMenuCommand`.
     */
    suspend fun invokeMenuCommand(commandId: String): Boolean {
        val msg = JsonObject().apply {
            addProperty("type", UserScriptBridgeProtocol.EVENT_MENU_INVOKE)
            addProperty("commandId", commandId)
        }
        return dispatchToPage(msg)
    }

    /**
     * Broadcasts a remote storage update to listeners registered via `GM_addValueChangeListener`.
     */
    suspend fun notifyRemoteStorageChange(
        scriptId: String,
        key: String,
        oldValueJson: String?,
        newValueJson: String?
    ): Boolean {
        val msg = JsonObject().apply {
            addProperty("type", UserScriptBridgeProtocol.EVENT_STORAGE_REMOTE)
            addProperty("scriptId", scriptId)
            addProperty("key", key)
            if (oldValueJson != null) addProperty("oldValueJson", oldValueJson)
            if (newValueJson != null) addProperty("newValueJson", newValueJson)
        }
        return dispatchToPage(msg)
    }

    private fun handleReport(json: JsonObject) {
        val report = ScriptExecutionReport(
            scriptId = json.stringOrNull("scriptId").orEmpty(),
            scriptName = json.stringOrNull("scriptName").orEmpty(),
            url = json.stringOrNull("url").orEmpty(),
            runAt = json.stringOrNull("runAt").orEmpty(),
            readyState = json.stringOrNull("readyState").orEmpty(),
            ok = json.booleanOrDefault("ok", false),
            output = json.stringOrNull("output").orEmpty(),
            durationMs = json.longOrDefault("durationMs", 0L)
        )
        scope.launch {
            runCatching { actionHandler.onReport(report) }
        }
    }

    private fun handleStorageSet(json: JsonObject) {
        val scriptId = json.stringOrNull("scriptId")?.takeIf { it.isNotEmpty() } ?: return
        val key = json.stringOrNull("key") ?: return
        val valueJson = json.stringOrNull("valueJson") ?: return
        scope.launch {
            runCatching { valueStore.set(scriptId, key, valueJson) }
        }
    }

    private fun handleStorageDelete(json: JsonObject) {
        val scriptId = json.stringOrNull("scriptId")?.takeIf { it.isNotEmpty() } ?: return
        val key = json.stringOrNull("key") ?: return
        scope.launch {
            runCatching { valueStore.delete(scriptId, key) }
        }
    }

    private fun handleXhrRequest(json: JsonObject) {
        val requestId = json.stringOrNull("requestId")?.takeIf { it.isNotEmpty() } ?: return
        val scriptId = json.stringOrNull("scriptId").orEmpty()
        val pageUrl = json.stringOrNull("pageUrl")
        val targetUrl = json.stringOrNull("url").orEmpty()

        val job = scope.launch {
            try {
                if (targetUrl.isBlank()) {
                    sendXhrResponse(
                        requestId,
                        GmHttpResponse(finalUrl = "", error = "GM_xmlhttpRequest requires a non-empty URL")
                    )
                    return@launch
                }

                val connectRules = scriptLookup(scriptId)?.parsed?.metadata?.connects.orEmpty()
                val allowed = ConnectPolicyMatcher.isAllowed(
                    connectRules = connectRules,
                    targetUrl = targetUrl,
                    pageUrl = pageUrl,
                    mode = connectPolicyMode
                )
                if (!allowed) {
                    sendXhrResponse(
                        requestId,
                        GmHttpResponse(
                            finalUrl = targetUrl,
                            error = "Blocked by @connect policy: $targetUrl"
                        )
                    )
                    return@launch
                }

                val headersMap = LinkedHashMap<String, String>()
                json.getAsJsonObject("headers")?.entrySet()?.forEach { (k, v) ->
                    if (v != null && !v.isJsonNull) {
                        headersMap[k] = if (v.isJsonPrimitive) v.asString else v.toString()
                    }
                }

                val request = GmHttpRequest(
                    method = json.stringOrNull("method")?.uppercase()?.ifBlank { "GET" } ?: "GET",
                    url = targetUrl,
                    headers = headersMap,
                    data = json.stringOrNull("data"),
                    dataBase64 = json.stringOrNull("dataBase64"),
                    timeoutMs = json.longOrDefault("timeout", 30_000L).coerceIn(1_000L, 120_000L),
                    responseType = json.stringOrNull("responseType"),
                    overrideMimeType = json.stringOrNull("overrideMimeType"),
                    anonymous = json.booleanOrDefault("anonymous", false)
                )

                val response = try {
                    httpClient.execute(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    GmHttpResponse(
                        finalUrl = targetUrl,
                        error = t.message ?: t.javaClass.simpleName
                    )
                }

                sendXhrResponse(requestId, response)
            } finally {
                inFlightXhrJobs.remove(requestId)
            }
        }
        inFlightXhrJobs[requestId] = job
    }

    private fun handleXhrAbort(json: JsonObject) {
        val requestId = json.stringOrNull("requestId") ?: return
        inFlightXhrJobs.remove(requestId)?.cancel()
    }

    private fun handleClipboardSet(json: JsonObject) {
        val scriptId = json.stringOrNull("scriptId").orEmpty()
        val data = json.stringOrNull("data") ?: return
        val mimeType = json.stringOrNull("mimeType")
        scope.launch {
            runCatching { actionHandler.onSetClipboard(scriptId, data, mimeType) }
        }
    }

    private fun handleTabOpen(json: JsonObject) {
        val scriptId = json.stringOrNull("scriptId").orEmpty()
        val url = json.stringOrNull("url")?.takeIf { it.isNotBlank() } ?: return
        val active = json.booleanOrDefault("active", true)
        scope.launch {
            runCatching { actionHandler.onOpenInTab(scriptId, url, active) }
        }
    }

    private fun handleNotify(json: JsonObject) {
        val scriptId = json.stringOrNull("scriptId").orEmpty()
        val text = json.stringOrNull("text").orEmpty()
        val title = json.stringOrNull("title")
        val image = json.stringOrNull("image")
        scope.launch {
            runCatching { actionHandler.onNotification(scriptId, title, text, image) }
        }
    }

    private fun handleLog(json: JsonObject) {
        val scriptId = json.stringOrNull("scriptId").orEmpty()
        val scriptName = json.stringOrNull("scriptName").orEmpty()
        val level = json.stringOrNull("level") ?: "info"
        val message = json.stringOrNull("message").orEmpty()
        scope.launch {
            runCatching { actionHandler.onLog(scriptId, scriptName, level, message) }
        }
    }

    private fun handleMenuRegister(json: JsonObject) {
        val scriptId = json.stringOrNull("scriptId").orEmpty()
        val commandId = json.stringOrNull("commandId") ?: return
        val caption = json.stringOrNull("caption").orEmpty()
        scope.launch {
            runCatching { actionHandler.onMenuCommandRegistered(scriptId, commandId, caption) }
        }
    }

    private fun handleMenuUnregister(json: JsonObject) {
        val scriptId = json.stringOrNull("scriptId").orEmpty()
        val commandId = json.stringOrNull("commandId") ?: return
        scope.launch {
            runCatching { actionHandler.onMenuCommandUnregistered(scriptId, commandId) }
        }
    }

    private suspend fun sendXhrResponse(requestId: String, response: GmHttpResponse) {
        val msg = JsonObject().apply {
            addProperty("type", UserScriptBridgeProtocol.EVENT_XHR_RESPONSE)
            addProperty("requestId", requestId)
            addProperty("status", response.status)
            addProperty("statusText", response.statusText)
            addProperty("responseHeaders", response.responseHeaders)
            addProperty("finalUrl", response.finalUrl)
            response.responseText?.let { addProperty("responseText", it) }
            response.responseBase64?.let { addProperty("responseBase64", it) }
            response.contentType?.let { addProperty("contentType", it) }
            response.error?.let { addProperty("error", it) }
            addProperty("timedOut", response.timedOut)
        }
        dispatchToPage(msg)
    }

    private suspend fun dispatchToPage(message: JsonObject): Boolean {
        val serialized = escapeJsLineSeparators(gson.toJson(message))
        val expr = "typeof window.$dispatchFunctionName === 'function' && window.$dispatchFunctionName($serialized);"
        return runCatching { pageChannel.evaluateInPage(expr) }.getOrDefault(false)
    }

    override fun close() {
        inFlightXhrJobs.values.forEach { it.cancel() }
        inFlightXhrJobs.clear()
        scope.cancel()
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val elem = get(key) ?: return null
        if (elem.isJsonNull) return null
        return if (elem.isJsonPrimitive) elem.asString else elem.toString()
    }

    private fun JsonObject.booleanOrDefault(key: String, default: Boolean): Boolean {
        val elem = get(key) ?: return default
        return runCatching { elem.asBoolean }.getOrDefault(default)
    }

    private fun JsonObject.longOrDefault(key: String, default: Long): Long {
        val elem = get(key) ?: return default
        return runCatching { elem.asLong }.getOrDefault(default)
    }

    private fun escapeJsLineSeparators(json: String): String {
        return json.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    }
}

package com.tzmax.userscript.bridge

import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent key-value storage SPI backing `GM_getValue`, `GM_setValue`, `GM_deleteValue`,
 * `GM_listValues`, and their `GM.*` Promise equivalents.
 * Values are serialized JSON strings so arbitrary JS primitives/objects round-trip losslessly.
 */
interface ScriptValueStore {
    suspend fun getAll(scriptId: String): Map<String, String>
    suspend fun get(scriptId: String, key: String): String?
    suspend fun set(scriptId: String, key: String, valueJson: String)
    suspend fun delete(scriptId: String, key: String)
    suspend fun listKeys(scriptId: String): List<String>
    suspend fun clear(scriptId: String)
}

/**
 * Thread-safe in-memory [ScriptValueStore] suitable for testing or ephemeral runtimes.
 */
class InMemoryScriptValueStore : ScriptValueStore {
    private val data = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()

    override suspend fun getAll(scriptId: String): Map<String, String> {
        return data[scriptId]?.toMap() ?: emptyMap()
    }

    override suspend fun get(scriptId: String, key: String): String? {
        return data[scriptId]?.get(key)
    }

    override suspend fun set(scriptId: String, key: String, valueJson: String) {
        data.computeIfAbsent(scriptId) { ConcurrentHashMap() }[key] = valueJson
    }

    override suspend fun delete(scriptId: String, key: String) {
        data[scriptId]?.remove(key)
    }

    override suspend fun listKeys(scriptId: String): List<String> {
        return data[scriptId]?.keys?.sorted() ?: emptyList()
    }

    override suspend fun clear(scriptId: String) {
        data.remove(scriptId)
    }
}

/**
 * Cross-origin HTTP request dispatched from `GM_xmlhttpRequest` / `GM.xmlHttpRequest`.
 */
data class GmHttpRequest(
    val method: String = "GET",
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val data: String? = null,
    val dataBase64: String? = null,
    val timeoutMs: Long = 30_000L,
    val responseType: String? = null,
    val overrideMimeType: String? = null,
    val anonymous: Boolean = false
)

/**
 * Host HTTP response returned back to `GM_xmlhttpRequest` callbacks inside the page.
 */
data class GmHttpResponse(
    val status: Int = 0,
    val statusText: String = "",
    val responseHeaders: String = "",
    val responseText: String? = null,
    val responseBase64: String? = null,
    val finalUrl: String = "",
    val contentType: String? = null,
    val error: String? = null,
    val timedOut: Boolean = false
)

/**
 * Host HTTP client SPI executing cross-origin requests on behalf of `GM_xmlhttpRequest`.
 */
interface ScriptHttpClient {
    suspend fun execute(request: GmHttpRequest): GmHttpResponse
}

object NoOpScriptHttpClient : ScriptHttpClient {
    override suspend fun execute(request: GmHttpRequest): GmHttpResponse {
        return GmHttpResponse(
            finalUrl = request.url,
            error = "Host ScriptHttpClient is not configured"
        )
    }
}

/**
 * Cached remote asset downloaded for `@require` or `@resource`.
 */
data class FetchedAsset(
    val url: String,
    val text: String? = null,
    val bytesBase64: String? = null,
    val mimeType: String? = null,
    val fetchedAt: Long = System.currentTimeMillis()
)

/**
 * Remote fetcher SPI for downloading `@require` and `@resource` URLs.
 */
interface ScriptResourceFetcher {
    suspend fun fetch(url: String, binary: Boolean = false): Result<FetchedAsset>
}

object NoOpScriptResourceFetcher : ScriptResourceFetcher {
    override suspend fun fetch(url: String, binary: Boolean): Result<FetchedAsset> {
        return Result.failure(UnsupportedOperationException("ScriptResourceFetcher is not configured"))
    }
}

/**
 * Persistent cache SPI for `@require` and `@resource` downloads.
 */
interface ScriptAssetCache {
    suspend fun get(url: String): FetchedAsset?
    suspend fun put(asset: FetchedAsset)
    suspend fun delete(url: String)
    suspend fun clearAll()
}

class InMemoryScriptAssetCache : ScriptAssetCache {
    private val map = ConcurrentHashMap<String, FetchedAsset>()

    override suspend fun get(url: String): FetchedAsset? = map[url]

    override suspend fun put(asset: FetchedAsset) {
        map[asset.url] = asset
    }

    override suspend fun delete(url: String) {
        map.remove(url)
    }

    override suspend fun clearAll() {
        map.clear()
    }
}

/**
 * Execution lifecycle report emitted by a compiled UserScript when it runs inside a page.
 */
data class ScriptExecutionReport(
    val scriptId: String = "",
    val scriptName: String = "",
    val url: String = "",
    val runAt: String = "",
    val readyState: String = "",
    val ok: Boolean = false,
    val output: String = "",
    val durationMs: Long = 0L
)

/**
 * Optional host callbacks for execution reports, clipboard, tabs, notifications, logs, and menu commands.
 */
interface ScriptHostActionHandler {
    suspend fun onReport(report: ScriptExecutionReport) {}
    suspend fun onOpenInTab(scriptId: String, url: String, active: Boolean) {}
    suspend fun onSetClipboard(scriptId: String, data: String, mimeType: String?) {}
    suspend fun onNotification(scriptId: String, title: String?, text: String, imageUrl: String?) {}
    suspend fun onLog(scriptId: String, scriptName: String, level: String, message: String) {}
    suspend fun onMenuCommandRegistered(scriptId: String, commandId: String, caption: String) {}
    suspend fun onMenuCommandUnregistered(scriptId: String, commandId: String) {}
}

object NoOpScriptHostActionHandler : ScriptHostActionHandler

/**
 * Minimal host-to-page channel used by [UserScriptBridgeDispatcher] to deliver async results
 * (such as `GM_xmlhttpRequest` responses or remote storage events) back to the target page.
 */
fun interface PageCallbackChannel {
    suspend fun evaluateInPage(expression: String): Boolean
}

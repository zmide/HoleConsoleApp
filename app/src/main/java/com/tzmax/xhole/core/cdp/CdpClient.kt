package com.tzmax.xhole.core.cdp

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

interface DevToolsClient {
    suspend fun fetchVersion(host: String, port: Int): Result<DevToolsVersionInfo>
    suspend fun fetchTargets(host: String, port: Int): Result<List<DevToolsTarget>>
    suspend fun evaluateScript(
        wsUrl: String,
        expression: String,
        timeoutMs: Long = 10_000L
    ): CdpEvalResult

    fun createPersistentSession(
        wsUrl: String,
        onEvent: (method: String, params: JsonObject) -> Unit,
        onDisconnected: (Throwable?) -> Unit
    ): CdpSession? = null
}

class OkHttpCdpClient(
    private val okHttpClient: OkHttpClient,
    private val gson: Gson = Gson(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowProvider: () -> Long = System::currentTimeMillis
) : DevToolsClient {

    /**
     * Shares the singleton connection pool and dispatcher with shorter per-call timeout
     * so frozen Android 15 background apps fail fast without blocking active endpoints.
     */
    private val fastHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(2_500, TimeUnit.MILLISECONDS)
        .readTimeout(2_500, TimeUnit.MILLISECONDS)
        .callTimeout(3_500, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun fetchVersion(host: String, port: Int): Result<DevToolsVersionInfo> =
        withContext(ioDispatcher) {
            runCatching {
                val request = Request.Builder()
                    .url("http://$host:$port/json/version")
                    .header("Host", "$host:$port")
                    .get()
                    .build()

                fastHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} ${response.message}")
                    }
                    val bodyStr = response.body?.string().orEmpty()
                    if (bodyStr.isBlank()) {
                        throw IOException("Empty /json/version response from $host:$port")
                    }
                    val parsed = gson.fromJson(bodyStr, DevToolsVersionInfo::class.java)
                        ?: DevToolsVersionInfo()
                    val normalizedWs = parsed.webSocketDebuggerUrl?.let {
                        normalizeWebSocketUrl(it, host, port)
                    }
                    parsed.copy(webSocketDebuggerUrl = normalizedWs)
                }
            }
        }

    override suspend fun fetchTargets(host: String, port: Int): Result<List<DevToolsTarget>> =
        withContext(ioDispatcher) {
            runCatching {
                val request = Request.Builder()
                    .url("http://$host:$port/json")
                    .header("Host", "$host:$port")
                    .get()
                    .build()

                fastHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} ${response.message}")
                    }
                    val bodyStr = response.body?.string().orEmpty()
                    if (bodyStr.isBlank()) {
                        throw IOException("Empty /json response from $host:$port")
                    }
                    val listType = object : TypeToken<List<DevToolsTarget>>() {}.type
                    val rawTargets = gson.fromJson<List<DevToolsTarget>>(bodyStr, listType)
                        ?: emptyList()
                    rawTargets.map { target ->
                        val normalizedWs = target.webSocketDebuggerUrl?.let { raw ->
                            normalizeWebSocketUrl(raw, host, port)
                        }
                        if (normalizedWs == target.webSocketDebuggerUrl) {
                            target
                        } else {
                            target.copy(webSocketDebuggerUrl = normalizedWs)
                        }
                    }
                }
            }
        }

    override fun createPersistentSession(
        wsUrl: String,
        onEvent: (method: String, params: JsonObject) -> Unit,
        onDisconnected: (Throwable?) -> Unit
    ): CdpSession {
        return CdpSession(
            okHttpClient = okHttpClient,
            gson = gson,
            wsUrl = wsUrl,
            onEvent = onEvent,
            onDisconnected = onDisconnected
        )
    }

    override suspend fun evaluateScript(
        wsUrl: String,
        expression: String,
        timeoutMs: Long
    ): CdpEvalResult {
        val startMs = nowProvider()
        val session = CdpSession(okHttpClient = okHttpClient, gson = gson, wsUrl = wsUrl)
        return try {
            session.connect(timeoutMs = minOf(timeoutMs, 5_000L))

            val enableResponse = session.sendCommand(
                method = "Runtime.enable",
                params = JsonObject(),
                timeoutMs = timeoutMs
            )
            extractProtocolError(enableResponse, nowProvider() - startMs)?.let { return it }

            val evaluateResponse = session.sendCommand(
                method = "Runtime.evaluate",
                params = RuntimeEvaluateParams(expression = expression),
                timeoutMs = timeoutMs
            )
            parseEvaluateResponse(evaluateResponse, nowProvider() - startMs)
        } catch (e: TimeoutCancellationException) {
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
        } finally {
            session.close()
        }
    }

    companion object {
        private const val MAX_PREVIEW_CHARS = 2000

        internal fun extractProtocolError(response: JsonObject, durationMs: Long): CdpEvalResult.ProtocolError? {
            val errorObj = response.getAsJsonObject("error") ?: return null
            val code = errorObj.get("code")?.takeIf { it.isJsonPrimitive }?.asInt
            val message = errorObj.get("message")?.takeIf { it.isJsonPrimitive }?.asString
                ?: errorObj.toString()
            return CdpEvalResult.ProtocolError(code = code, message = message, durationMs = durationMs)
        }

        internal fun parseEvaluateResponse(response: JsonObject, durationMs: Long): CdpEvalResult {
            extractProtocolError(response, durationMs)?.let { return it }

            val resultObj = response.getAsJsonObject("result")
                ?: return CdpEvalResult.Success(valuePreview = "undefined", valueType = "undefined", durationMs = durationMs)

            val exceptionDetails = resultObj.getAsJsonObject("exceptionDetails")
            if (exceptionDetails != null) {
                val text = exceptionDetails.get("text")?.asString ?: "JavaScript Exception"
                val exceptionObj = exceptionDetails.getAsJsonObject("exception")
                val desc = exceptionObj?.get("description")?.asString
                    ?: exceptionObj?.get("value")?.asString
                val line = exceptionDetails.get("lineNumber")?.asInt
                val col = exceptionDetails.get("columnNumber")?.asInt
                val location = if (line != null && col != null) " (line ${line + 1}, col ${col + 1})" else ""
                val summary = desc?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
                    ?: "$text$location"
                return CdpEvalResult.JsException(
                    summary = summary,
                    details = desc ?: exceptionDetails.toString(),
                    durationMs = durationMs
                )
            }

            val remoteObj = resultObj.getAsJsonObject("result")
            if (remoteObj == null) {
                return CdpEvalResult.Success(valuePreview = "ok", valueType = null, durationMs = durationMs)
            }

            val valueType = remoteObj.get("type")?.asString
            val preview = when {
                remoteObj.has("value") && !remoteObj.get("value").isJsonNull -> {
                    val elem = remoteObj.get("value")
                    if (elem.isJsonPrimitive) elem.asString else elem.toString()
                }
                remoteObj.has("description") && !remoteObj.get("description").isJsonNull -> {
                    remoteObj.get("description").asString
                }
                remoteObj.has("unserializableValue") && !remoteObj.get("unserializableValue").isJsonNull -> {
                    remoteObj.get("unserializableValue").asString
                }
                valueType == "undefined" -> "undefined"
                remoteObj.get("subtype")?.asString == "null" -> "null"
                else -> remoteObj.toString()
            }

            return CdpEvalResult.Success(
                valuePreview = preview.take(MAX_PREVIEW_CHARS),
                valueType = valueType,
                durationMs = durationMs
            )
        }

        fun normalizeWebSocketUrl(rawUrl: String, host: String, port: Int): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return trimmed
            if (trimmed.startsWith("/")) {
                return "ws://$host:$port$trimmed"
            }
            return runCatching {
                val uri = URI(trimmed)
                val scheme = uri.scheme?.lowercase()
                if (scheme != "ws" && scheme != "wss") {
                    return trimmed
                }
                val rawPath = uri.rawPath.orEmpty()
                val rawQuery = uri.rawQuery?.let { "?$it" }.orEmpty()
                if (uri.port == -1 || uri.host.equals("localhost", ignoreCase = true)) {
                    "$scheme://$host:$port$rawPath$rawQuery"
                } else {
                    trimmed
                }
            }.getOrDefault(trimmed)
        }
    }
}

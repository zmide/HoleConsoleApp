package com.tzmax.xhole.core.userscript

import com.tzmax.userscript.bridge.GmHttpRequest
import com.tzmax.userscript.bridge.GmHttpResponse
import com.tzmax.userscript.bridge.ScriptHttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.internal.http.HttpMethod
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * OkHttp-backed [ScriptHttpClient] executing cross-origin `GM_xmlhttpRequest` calls
 * from the host process (bypassing page CORS restrictions).
 */
class OkHttpScriptHttpClient(
    private val okHttpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES
) : ScriptHttpClient {

    override suspend fun execute(request: GmHttpRequest): GmHttpResponse = withContext(ioDispatcher) {
        val timeoutMs = request.timeoutMs.coerceIn(1_000L, 120_000L)
        val client = okHttpClient.newBuilder()
            .connectTimeout(minOf(timeoutMs, 15_000L), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()

        val method = request.method.uppercase().ifBlank { "GET" }
        val builder = try {
            Request.Builder().url(request.url)
        } catch (t: Throwable) {
            return@withContext GmHttpResponse(
                finalUrl = request.url,
                error = "Invalid URL: ${t.message}"
            )
        }

        var contentTypeHeader: String? = null
        for ((k, v) in request.headers) {
            if (request.anonymous && k.equals("cookie", ignoreCase = true)) continue
            if (k.equals("content-type", ignoreCase = true)) {
                contentTypeHeader = v
            }
            runCatching { builder.header(k, v) }
        }

        val body: RequestBody? = when {
            request.dataBase64 != null -> {
                val bytes = runCatching { Base64.getDecoder().decode(request.dataBase64) }
                    .getOrDefault(ByteArray(0))
                val mediaType = (contentTypeHeader ?: "application/octet-stream").toMediaTypeOrNull()
                bytes.toRequestBody(mediaType)
            }
            request.data != null -> {
                val mediaType = (contentTypeHeader ?: "text/plain; charset=utf-8").toMediaTypeOrNull()
                request.data!!.toRequestBody(mediaType)
            }
            HttpMethod.requiresRequestBody(method) -> ByteArray(0).toRequestBody(null)
            else -> null
        }

        val okRequest = try {
            builder.method(method, body).build()
        } catch (t: Throwable) {
            return@withContext GmHttpResponse(
                finalUrl = request.url,
                error = "Failed to build request: ${t.message}"
            )
        }

        try {
            client.newCall(okRequest).execute().use { response ->
                val rawBytes = readBoundedBytes(response.body?.byteStream(), maxResponseBytes)
                val headersText = buildString {
                    for (i in 0 until response.headers.size) {
                        append(response.headers.name(i))
                        append(": ")
                        append(response.headers.value(i))
                        append("\r\n")
                    }
                }
                val contentType = request.overrideMimeType?.takeIf { it.isNotBlank() }
                    ?: response.header("Content-Type")
                val wantBinary = request.responseType.equals("arraybuffer", ignoreCase = true) ||
                    request.responseType.equals("blob", ignoreCase = true)
                val text = if (!wantBinary) {
                    val charset = response.body?.contentType()?.charset(StandardCharsets.UTF_8)
                        ?: StandardCharsets.UTF_8
                    String(rawBytes, charset)
                } else {
                    null
                }
                val base64 = if (wantBinary) {
                    Base64.getEncoder().encodeToString(rawBytes)
                } else {
                    null
                }
                GmHttpResponse(
                    status = response.code,
                    statusText = response.message,
                    responseHeaders = headersText,
                    responseText = text,
                    responseBase64 = base64,
                    finalUrl = response.request.url.toString(),
                    contentType = contentType
                )
            }
        } catch (_: SocketTimeoutException) {
            GmHttpResponse(
                finalUrl = request.url,
                error = "Request timed out (${timeoutMs}ms)",
                timedOut = true
            )
        } catch (e: IOException) {
            GmHttpResponse(
                finalUrl = request.url,
                error = e.message ?: "Network IO error"
            )
        } catch (t: Throwable) {
            GmHttpResponse(
                finalUrl = request.url,
                error = t.message ?: t.javaClass.simpleName
            )
        }
    }

    private fun readBoundedBytes(input: java.io.InputStream?, limit: Int): ByteArray {
        if (input == null) return ByteArray(0)
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(chunk)
            if (read <= 0) break
            val allowed = minOf(read, limit - total)
            if (allowed > 0) {
                buffer.write(chunk, 0, allowed)
                total += allowed
            }
            if (total >= limit) break
        }
        return buffer.toByteArray()
    }

    companion object {
        private const val DEFAULT_MAX_RESPONSE_BYTES = 8 * 1024 * 1024
    }
}

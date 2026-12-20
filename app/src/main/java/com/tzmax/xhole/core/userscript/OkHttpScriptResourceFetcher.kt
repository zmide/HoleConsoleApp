package com.tzmax.xhole.core.userscript

import com.tzmax.userscript.bridge.FetchedAsset
import com.tzmax.userscript.bridge.ScriptResourceFetcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * OkHttp-backed [ScriptResourceFetcher] for downloading remote `@require`, `@resource`,
 * and remote `.user.js` import URLs.
 */
class OkHttpScriptResourceFetcher(
    private val okHttpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxAssetBytes: Int = DEFAULT_MAX_ASSET_BYTES,
    private val nowProvider: () -> Long = System::currentTimeMillis
) : ScriptResourceFetcher {

    private val client: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    override suspend fun fetch(url: String, binary: Boolean): Result<FetchedAsset> =
        withContext(ioDispatcher) {
            runCatching {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} ${response.message}")
                    }
                    val stream = response.body?.byteStream()
                        ?: throw IOException("Empty response body for $url")
                    val bytes = readBounded(stream, maxAssetBytes)
                    val mime = response.header("Content-Type")?.substringBefore(';')?.trim()
                    val charset = response.body?.contentType()?.charset(StandardCharsets.UTF_8)
                        ?: StandardCharsets.UTF_8
                    val text = if (!binary || isTextMime(mime)) String(bytes, charset) else null
                    val base64 = if (binary) Base64.getEncoder().encodeToString(bytes) else null
                    FetchedAsset(
                        url = url,
                        text = text,
                        bytesBase64 = base64,
                        mimeType = mime,
                        fetchedAt = nowProvider()
                    )
                }
            }
        }

    private fun isTextMime(mime: String?): Boolean {
        if (mime.isNullOrBlank()) return true
        val lower = mime.lowercase()
        return lower.startsWith("text/") ||
            lower.contains("javascript") ||
            lower.contains("json") ||
            lower.contains("xml") ||
            lower.contains("svg")
    }

    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            if (total + n > limit) {
                throw IOException("Asset exceeds maximum size limit ($limit bytes)")
            }
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    companion object {
        private const val DEFAULT_MAX_ASSET_BYTES = 5 * 1024 * 1024
    }
}

package com.tzmax.xhole.core.cdp

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coroutine-friendly Chrome DevTools Protocol WebSocket session.
 * Matches JSON-RPC responses by `id` and guarantees connection and waiter cleanup on close/error.
 */
class CdpSession(
    private val okHttpClient: OkHttpClient,
    private val gson: Gson,
    private val wsUrl: String
) : AutoCloseable {

    private val nextId = AtomicInteger(1)
    private val closed = AtomicBoolean(false)
    private val openDeferred = CompletableDeferred<Unit>()
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()

    @Volatile
    private var webSocket: WebSocket? = null

    suspend fun connect(timeoutMs: Long = 5_000L) {
        check(!closed.get()) { "CdpSession is already closed" }
        val request = Request.Builder().url(wsUrl).build()
        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                openDeferred.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingMessage(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
                failAllPending(IOException("WebSocket closing ($code): $reason"))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                failAllPending(IOException("WebSocket closed ($code): $reason"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val detail = response?.let { "HTTP ${it.code} ${it.message}" } ?: t.message
                val exception = IOException("WebSocket failure: $detail", t)
                if (!openDeferred.isCompleted) {
                    openDeferred.completeExceptionally(exception)
                }
                failAllPending(exception)
            }
        })

        try {
            withTimeout(timeoutMs) {
                openDeferred.await()
            }
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    suspend fun sendCommand(
        method: String,
        params: Any = JsonObject(),
        timeoutMs: Long = 10_000L
    ): JsonObject {
        check(!closed.get()) { "CdpSession is closed" }
        val ws = webSocket ?: throw IOException("WebSocket not connected")
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred

        val payload = gson.toJson(CdpCommand(id = id, method = method, params = params))
        if (!ws.send(payload)) {
            pending.remove(id)
            throw IOException("Failed to enqueue CDP command: $method")
        }

        return try {
            withTimeout(timeoutMs) {
                deferred.await()
            }
        } finally {
            pending.remove(id)
        }
    }

    private fun handleIncomingMessage(text: String) {
        val json = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: return
        val idElement = json.get("id") ?: return
        if (!idElement.isJsonPrimitive || !idElement.asJsonPrimitive.isNumber) return
        val responseId = runCatching { idElement.asInt }.getOrNull() ?: return
        pending.remove(responseId)?.complete(json)
    }

    private fun failAllPending(error: Throwable) {
        if (!openDeferred.isCompleted) {
            openDeferred.completeExceptionally(error)
        }
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            iterator.remove()
            entry.value.completeExceptionally(error)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val ws = webSocket
        webSocket = null
        ws?.close(NORMAL_CLOSURE_CODE, "completed")
        failAllPending(IOException("CdpSession closed"))
    }

    companion object {
        private const val NORMAL_CLOSURE_CODE = 1000
    }
}

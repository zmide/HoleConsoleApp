package com.tzmax.xhole.core.shizuku

import android.content.Context
import android.os.Process
import android.util.Log
import androidx.annotation.Keep
import com.google.gson.Gson
import com.tzmax.xhole.bridge.IDevToolsBridge
import java.io.File
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService running under shell (UID 2000) or root (UID 0).
 * Reads `/proc/net/unix` directly and hosts loopback TCP <-> LocalSocket forwards without external `adb`.
 */
@Keep
class DevToolsBridgeService : IDevToolsBridge.Stub {

    private val gson = Gson()
    private val forwarder = LocalSocketForwarder(AndroidLocalSocketConnector())

    @Keep
    constructor()

    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context)

    @Keep
    override fun destroy() {
        Log.i(TAG, "Destroying DevToolsBridgeService")
        runCatching { forwarder.shutdown() }
        exitProcess(0)
    }

    override fun getUid(): Int = Process.myUid()

    override fun listDevToolsSocketsJson(): String {
        val sockets = runCatching {
            val content = File(PROC_NET_UNIX_PATH).readText()
            ProcNetUnixParser.parse(content)
        }.onFailure { error ->
            Log.e(TAG, "Failed to read $PROC_NET_UNIX_PATH", error)
        }.getOrDefault(emptyList())
        return gson.toJson(sockets)
    }

    override fun startForwardJson(socketName: String?, preferredPort: Int): String {
        val targetSocket = socketName?.trim().orEmpty()
        if (targetSocket.isEmpty()) {
            return gson.toJson(
                ForwardResultPayload(
                    success = false,
                    errorMessage = "Socket 名称不能为空"
                )
            )
        }
        return try {
            val entry = forwarder.startForward(targetSocket, preferredPort)
            gson.toJson(
                ForwardResultPayload(
                    success = true,
                    localPort = entry.localPort,
                    socketName = entry.socketName
                )
            )
        } catch (t: Throwable) {
            Log.e(TAG, "startForwardJson failed for $targetSocket:$preferredPort", t)
            gson.toJson(
                ForwardResultPayload(
                    success = false,
                    socketName = targetSocket,
                    errorMessage = t.message ?: t.javaClass.simpleName
                )
            )
        }
    }

    override fun stopForward(localPort: Int): Boolean {
        return runCatching { forwarder.stopForward(localPort) }.getOrDefault(false)
    }

    override fun stopAllForwards() {
        runCatching { forwarder.stopAll() }
    }

    override fun getActiveForwardsJson(): String {
        val active = runCatching { forwarder.getActiveForwards() }.getOrDefault(emptyList())
        return gson.toJson(active)
    }

    companion object {
        private const val TAG = "DevToolsBridgeService"
        private const val PROC_NET_UNIX_PATH = "/proc/net/unix"
    }
}

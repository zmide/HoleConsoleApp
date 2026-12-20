package com.tzmax.xhole.core.userscript

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import com.tzmax.userscript.bridge.ScriptHostActionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android host implementation of [ScriptHostActionHandler] handling `GM_setClipboard`,
 * `GM_openInTab`, `GM_notification`, and `GM_log`.
 */
class AndroidScriptHostActionHandler(
    context: Context
) : ScriptHostActionHandler {

    private val appContext = context.applicationContext

    override suspend fun onSetClipboard(scriptId: String, data: String, mimeType: String?) {
        withContext(Dispatchers.Main) {
            runCatching {
                val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("UserScript", data))
            }.onFailure {
                Log.w(TAG, "Failed to write clipboard for $scriptId", it)
            }
        }
    }

    override suspend fun onOpenInTab(scriptId: String, url: String, active: Boolean) {
        val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return
        withContext(Dispatchers.Main) {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                appContext.startActivity(intent)
            }.onFailure {
                Log.w(TAG, "Failed to open tab URL $url", it)
            }
        }
    }

    override suspend fun onNotification(
        scriptId: String,
        title: String?,
        text: String,
        imageUrl: String?
    ) {
        val msg = buildString {
            if (!title.isNullOrBlank()) {
                append(title.trim())
                if (text.isNotBlank()) append(": ")
            }
            append(text.trim())
        }
        if (msg.isBlank()) return
        withContext(Dispatchers.Main) {
            runCatching {
                Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    override suspend fun onLog(scriptId: String, scriptName: String, level: String, message: String) {
        Log.i(TAG, "[$scriptName] $message")
    }

    companion object {
        private const val TAG = "UserScriptHost"
    }
}

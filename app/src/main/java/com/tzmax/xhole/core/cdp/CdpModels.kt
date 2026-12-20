package com.tzmax.xhole.core.cdp

import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

data class DevToolsVersionInfo(
    @SerializedName("Android-Package")
    val androidPackage: String? = null,
    @SerializedName("Browser")
    val browser: String? = null,
    @SerializedName("Protocol-Version")
    val protocolVersion: String? = null,
    val webSocketDebuggerUrl: String? = null
)

data class DocumentStartReport(
    val scriptId: String = "",
    val scriptName: String = "",
    val url: String = "",
    val runAt: String = "",
    val readyState: String = "",
    val ok: Boolean = false,
    val output: String = "",
    val durationMs: Long = 0L
)

data class DevToolsTarget(
    val id: String? = null,
    val title: String? = null,
    val type: String? = null,
    val url: String? = null,
    val description: String? = null,
    val devtoolsFrontendUrl: String? = null,
    val webSocketDebuggerUrl: String? = null
) {
    val safeId: String
        get() = id?.takeIf { it.isNotBlank() } ?: webSocketDebuggerUrl.orEmpty()

    val displayTitle: String
        get() = title?.takeIf { it.isNotBlank() } ?: url?.takeIf { it.isNotBlank() } ?: safeId

    val isAttachable: Boolean
        get() = !webSocketDebuggerUrl.isNullOrBlank() && !url.isNullOrBlank()

    val isPageTarget: Boolean
        get() = type.isNullOrBlank() ||
            type.equals("page", ignoreCase = true) ||
            type.equals("webview", ignoreCase = true)
}

data class CdpCommand(
    val id: Int,
    val method: String,
    val params: Any = JsonObject()
)

data class RuntimeEvaluateParams(
    val expression: String,
    val objectGroup: String = "console",
    val includeCommandLineAPI: Boolean = true,
    val silent: Boolean = false,
    val returnByValue: Boolean = false,
    val generatePreview: Boolean = true,
    val userGesture: Boolean = true,
    val awaitPromise: Boolean = false,
    val replMode: Boolean = true,
    val allowUnsafeEvalBlockedByCSP: Boolean = false
)

sealed class CdpEvalResult {
    abstract val durationMs: Long

    data class Success(
        val valuePreview: String,
        val valueType: String?,
        override val durationMs: Long
    ) : CdpEvalResult()

    data class JsException(
        val summary: String,
        val details: String?,
        override val durationMs: Long
    ) : CdpEvalResult()

    data class ProtocolError(
        val code: Int?,
        val message: String,
        override val durationMs: Long
    ) : CdpEvalResult()

    data class NetworkError(
        val message: String,
        override val durationMs: Long
    ) : CdpEvalResult()
}

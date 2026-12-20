package com.tzmax.xhole.core.cdp

import com.google.gson.JsonParser

data class WebViewMetadata(
    val attached: Boolean? = null,
    val empty: Boolean? = null,
    val visible: Boolean? = null,
    val width: Int? = null,
    val height: Int? = null
) {
    /**
     * Returns true only when Android WebView explicitly reports itself empty or invisible.
     * Standard Chrome tabs leave `description` blank (metadata == null) and are never skipped.
     */
    val isLikelyHiddenOrEmpty: Boolean
        get() = empty == true || visible == false
}

object WebViewDescriptionParser {
    fun parse(description: String?): WebViewMetadata? {
        val trimmed = description?.trim().orEmpty()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return null
        }
        return runCatching {
            val obj = JsonParser.parseString(trimmed).asJsonObject
            WebViewMetadata(
                attached = obj.get("attached")?.takeIf { it.isJsonPrimitive }?.asBoolean,
                empty = obj.get("empty")?.takeIf { it.isJsonPrimitive }?.asBoolean,
                visible = obj.get("visible")?.takeIf { it.isJsonPrimitive }?.asBoolean,
                width = obj.get("width")?.takeIf { it.isJsonPrimitive }?.asInt,
                height = obj.get("height")?.takeIf { it.isJsonPrimitive }?.asInt
            )
        }.getOrNull()
    }
}

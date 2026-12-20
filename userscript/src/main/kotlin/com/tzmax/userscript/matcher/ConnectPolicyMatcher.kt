package com.tzmax.userscript.matcher

import java.net.URI

/**
 * Policy controlling how `@connect` directives restrict `GM_xmlhttpRequest` destinations.
 */
enum class ConnectPolicyMode {
    /** If the script declares one or more `@connect` rules, enforce them; otherwise allow (Violentmonkey style). */
    ENFORCE_IF_DECLARED,

    /** Strictly require explicit `@connect` match or same-host (`self`). */
    STRICT,

    /** Allow all destinations (useful for unconstrained local debugging). */
    ALLOW_ALL
}

/**
 * Evaluates Tampermonkey-compatible `@connect` rules for `GM_xmlhttpRequest`.
 * Supports `*`, `self`, `localhost`, exact domain/IP, and parent-domain subdomain matching.
 */
object ConnectPolicyMatcher {

    fun isAllowed(
        connectRules: List<String>,
        targetUrl: String,
        pageUrl: String? = null,
        mode: ConnectPolicyMode = ConnectPolicyMode.ENFORCE_IF_DECLARED
    ): Boolean {
        val targetHost = extractHost(targetUrl) ?: return false

        if (mode == ConnectPolicyMode.ALLOW_ALL) return true

        val cleanRules = connectRules.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (cleanRules.isEmpty()) {
            return when (mode) {
                ConnectPolicyMode.ENFORCE_IF_DECLARED -> true
                ConnectPolicyMode.STRICT -> isSameHost(targetHost, extractHost(pageUrl))
                ConnectPolicyMode.ALLOW_ALL -> true
            }
        }

        val pageHost = extractHost(pageUrl)

        for (rule in cleanRules) {
            when (rule) {
                "*" -> return true
                "self" -> if (isSameHost(targetHost, pageHost)) return true
                "localhost" -> if (isLocalhost(targetHost)) return true
                else -> {
                    val normalizedRule = rule.removePrefix("*.")
                    if (targetHost == normalizedRule || targetHost.endsWith(".$normalizedRule")) {
                        return true
                    }
                }
            }
        }

        return false
    }

    internal fun extractHost(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val uri = URI(trimmed)
            uri.host?.trim()?.lowercase()?.removePrefix("[")?.removeSuffix("]")
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun isSameHost(targetHost: String, pageHost: String?): Boolean {
        if (pageHost.isNullOrEmpty()) return false
        return targetHost.equals(pageHost, ignoreCase = true)
    }

    private fun isLocalhost(host: String): Boolean {
        return host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".localhost")
    }
}

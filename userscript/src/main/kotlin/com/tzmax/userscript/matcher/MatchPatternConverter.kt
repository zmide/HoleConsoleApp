package com.tzmax.userscript.matcher

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Pattern dialect controlling how a URL rule is compiled and validated.
 */
enum class UserScriptPatternKind {
    /** Chrome / Tampermonkey `@match` & `@exclude-match` pattern (`scheme://host/path` or `<all_urls>`). */
    MATCH_PATTERN,

    /** Greasemonkey / Tampermonkey `@include` & `@exclude` glob, `.tld` magic TLD, or `/regex/flags`. */
    INCLUDE_GLOB,

    /** Legacy / flexible host wildcard rule (`<all_urls>`, `regex:<pattern>`, `/regex/flags`, or `*` wildcard). */
    LEGACY_WILDCARD
}

/**
 * JavaScript-compatible regular expression representation (guaranteed free of Java `\Q...\E`).
 */
data class JsRegexSpec(
    val source: String,
    val flags: String = "",
    val fullMatchOnly: Boolean = false
)

sealed interface UrlPatternValidation {
    data object Valid : UrlPatternValidation
    data class Invalid(val reason: String) : UrlPatternValidation
}

/**
 * Converts UserScript `@match`, `@include`, `@exclude`, `/regex/flags`, `.tld`, `<all_urls>`,
 * and legacy `regex:` / `*` wildcard patterns into both JVM [Pattern] and JS [JsRegexSpec].
 */
object MatchPatternConverter {

    const val ALL_URLS_TOKEN = "<all_urls>"
    const val LEGACY_REGEX_PREFIX = "regex:"

    private val SLASH_REGEX = Regex("""^/(.+)/([gimsuy]*)$""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val MATCH_SCHEME_REGEX = Regex("""^(\*|https?|ftp|file|ws|wss)://(.*)$""", RegexOption.IGNORE_CASE)
    private val MAGIC_TLD_REGEX = Regex("""\.tld(?=[/:*]|$)""", RegexOption.IGNORE_CASE)

    private const val TLD_EXPANSION_REGEX = """\.(?:[a-z]{2,63}(?:\.[a-z]{2,3})?)"""
    private const val ALL_URLS_USERSCRIPT_REGEX = """^(https?|wss?|file|ftp)://.*$"""
    private const val ALL_URLS_LEGACY_REGEX = """^(https?|wss?|file)://.*$"""

    fun toJsRegex(rule: String?, kind: UserScriptPatternKind): JsRegexSpec {
        val trimmed = rule?.trim().orEmpty()
        require(trimmed.isNotEmpty()) { "匹配规则不能为空" }

        return when (kind) {
            UserScriptPatternKind.MATCH_PATTERN -> convertMatchPattern(trimmed)
            UserScriptPatternKind.INCLUDE_GLOB -> convertIncludeGlob(trimmed)
            UserScriptPatternKind.LEGACY_WILDCARD -> convertLegacyWildcard(trimmed)
        }
    }

    fun compileJvmPattern(spec: JsRegexSpec): Pattern {
        var flags = Pattern.DOTALL
        if ('i' in spec.flags) flags = flags or Pattern.CASE_INSENSITIVE
        if ('m' in spec.flags) flags = flags or Pattern.MULTILINE
        return Pattern.compile(spec.source, flags)
    }

    fun validate(rule: String?, kind: UserScriptPatternKind): UrlPatternValidation {
        val trimmed = rule?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return UrlPatternValidation.Invalid("匹配规则不能为空")
        }
        return try {
            val spec = toJsRegex(trimmed, kind)
            compileJvmPattern(spec)
            UrlPatternValidation.Valid
        } catch (e: PatternSyntaxException) {
            UrlPatternValidation.Invalid("正则表达式语法错误: ${e.description ?: e.message}")
        } catch (e: IllegalArgumentException) {
            UrlPatternValidation.Invalid(e.message ?: "无效的匹配规则")
        }
    }

    /**
     * Parses a Chrome / Tampermonkey `@match` pattern:
     * `<scheme>://<host><path>` or `<all_urls>`.
     */
    private fun convertMatchPattern(trimmed: String): JsRegexSpec {
        if (trimmed.equals(ALL_URLS_TOKEN, ignoreCase = true)) {
            return JsRegexSpec(source = ALL_URLS_USERSCRIPT_REGEX, flags = "i", fullMatchOnly = true)
        }

        val schemeMatch = MATCH_SCHEME_REGEX.matchEntire(trimmed)
            ?: throw IllegalArgumentException("无效的 @match 规则，需为 <scheme>://<host>/<path> 或 <all_urls>: $trimmed")

        val rawScheme = schemeMatch.groupValues[1].lowercase()
        val remainder = schemeMatch.groupValues[2]

        val schemeRegex = when (rawScheme) {
            "*" -> "https?"
            else -> escapeJsRegexLiteral(rawScheme)
        }

        if (rawScheme == "file") {
            val pathRegex = wildcardToJsRegexFragment(remainder)
            return JsRegexSpec(source = "^file://$pathRegex$", flags = "i", fullMatchOnly = true)
        }

        val slashIndex = remainder.indexOf('/')
        val rawHost = if (slashIndex >= 0) remainder.substring(0, slashIndex) else remainder
        val rawPath = if (slashIndex >= 0) remainder.substring(slashIndex) else ""

        require(rawHost.isNotEmpty()) { "@match 规则缺少主机名: $trimmed" }

        val hostRegex = convertMatchHost(rawHost)
        val pathRegex = if (rawPath.isEmpty()) {
            "(?:/.*)?"
        } else {
            wildcardToJsRegexFragment(rawPath)
        }

        return JsRegexSpec(
            source = "^$schemeRegex://$hostRegex$pathRegex$",
            flags = "i",
            fullMatchOnly = true
        )
    }

    private fun convertMatchHost(rawHost: String): String {
        // IPv6 literal host: [::1] or [::1]:8080
        if (rawHost.startsWith("[")) {
            val closing = rawHost.indexOf(']')
            require(closing > 0) { "无效的 IPv6 主机名: $rawHost" }
            val ipv6 = rawHost.substring(0, closing + 1)
            val portPart = rawHost.substring(closing + 1)
            val portRegex = convertHostPort(portPart)
            return escapeJsRegexLiteral(ipv6) + portRegex
        }

        val colonIndex = rawHost.lastIndexOf(':')
        val hostOnly: String
        val portPart: String
        if (colonIndex >= 0) {
            hostOnly = rawHost.substring(0, colonIndex)
            portPart = rawHost.substring(colonIndex)
        } else {
            hostOnly = rawHost
            portPart = ""
        }

        val portRegex = convertHostPort(portPart)

        val hostRegex = when {
            hostOnly == "*" -> "[^/]+"
            hostOnly.startsWith("*.") -> {
                val baseDomain = hostOnly.substring(2)
                require(baseDomain.isNotEmpty()) { "无效的主机通配符: $rawHost" }
                val baseRegex = hostFragmentToJsRegex(baseDomain)
                "(?:[^/]+\\.)?$baseRegex"
            }
            else -> hostFragmentToJsRegex(hostOnly)
        }

        return "$hostRegex$portRegex"
    }

    private fun convertHostPort(portPart: String): String {
        if (portPart.isEmpty()) {
            return "(?::\\d+)?"
        }
        val portValue = portPart.removePrefix(":")
        return when {
            portValue == "*" -> "(?::\\d+)?"
            portValue.all { it.isDigit() } && portValue.isNotEmpty() -> ":$portValue"
            else -> throw IllegalArgumentException("无效的端口规则: $portPart")
        }
    }

    private fun hostFragmentToJsRegex(fragment: String): String {
        // Supports Tampermonkey host wildcards and .tld inside host
        val replaced = replaceMagicTldWithPlaceholder(fragment)
        val parts = replaced.split('*')
        val sb = StringBuilder(replaced.length + 16)
        parts.forEachIndexed { index, segment ->
            if (segment.isNotEmpty()) {
                sb.append(escapeWithTldPlaceholder(segment))
            }
            if (index < parts.lastIndex) {
                sb.append("[^/]*")
            }
        }
        return sb.toString()
    }

    /**
     * Parses a Greasemonkey / Tampermonkey `@include` or `@exclude` rule:
     * - `/regex/flags` (unanchored JS RegExp test)
     * - `<all_urls>`
     * - `*` / glob with optional `.tld` magic TLD
     */
    private fun convertIncludeGlob(trimmed: String): JsRegexSpec {
        if (trimmed.equals(ALL_URLS_TOKEN, ignoreCase = true)) {
            return JsRegexSpec(source = ALL_URLS_USERSCRIPT_REGEX, flags = "i", fullMatchOnly = true)
        }

        if (trimmed.startsWith(LEGACY_REGEX_PREFIX, ignoreCase = true)) {
            val raw = trimmed.substring(LEGACY_REGEX_PREFIX.length)
            require(raw.isNotEmpty()) { "regex: 后必须提供正则表达式内容" }
            Pattern.compile(raw)
            return JsRegexSpec(source = raw, flags = "", fullMatchOnly = true)
        }

        parseSlashRegex(trimmed)?.let { return it }

        val withTldPlaceholder = replaceMagicTldWithPlaceholder(trimmed)
        val body = wildcardWithTldToJsRegexFragment(withTldPlaceholder)
        return JsRegexSpec(source = "^$body$", flags = "i", fullMatchOnly = true)
    }

    /**
     * Parses legacy `HoleConsoleApp` rules while also accepting `/regex/flags` and `.tld`:
     * - `<all_urls>` -> `^(https?|wss?|file)://.*$`
     * - `regex:<pattern>` -> raw full-match regex
     * - `/regex/flags` -> UserScript unanchored regex
     * - default wildcard `*` -> `^...$` with all regex metacharacters escaped (no `\Q...\E`)
     */
    private fun convertLegacyWildcard(trimmed: String): JsRegexSpec {
        if (trimmed == ALL_URLS_TOKEN) {
            return JsRegexSpec(source = ALL_URLS_LEGACY_REGEX, flags = "i", fullMatchOnly = true)
        }

        if (trimmed.startsWith(LEGACY_REGEX_PREFIX, ignoreCase = true)) {
            val raw = trimmed.substring(LEGACY_REGEX_PREFIX.length)
            require(raw.isNotEmpty()) { "regex: 后必须提供正则表达式内容" }
            Pattern.compile(raw)
            return JsRegexSpec(source = raw, flags = "", fullMatchOnly = true)
        }

        parseSlashRegex(trimmed)?.let { return it }

        val body = wildcardToJsRegexFragment(trimmed)
        return JsRegexSpec(source = "^$body$", flags = "", fullMatchOnly = true)
    }

    private fun parseSlashRegex(trimmed: String): JsRegexSpec? {
        if (!trimmed.startsWith("/")) return null
        val m = SLASH_REGEX.matchEntire(trimmed) ?: return null
        val patternBody = m.groupValues[1]
        val flags = m.groupValues[2]
        // Validate syntax immediately
        Pattern.compile(patternBody)
        return JsRegexSpec(source = patternBody, flags = flags, fullMatchOnly = false)
    }

    private const val TLD_PLACEHOLDER = "\u0000__TLD__\u0000"

    private fun replaceMagicTldWithPlaceholder(rule: String): String {
        return MAGIC_TLD_REGEX.replace(rule, TLD_PLACEHOLDER)
    }

    private fun wildcardWithTldToJsRegexFragment(input: String): String {
        val parts = input.split('*')
        val sb = StringBuilder(input.length + 16)
        parts.forEachIndexed { index, segment ->
            if (segment.isNotEmpty()) {
                sb.append(escapeWithTldPlaceholder(segment))
            }
            if (index < parts.lastIndex) {
                sb.append(".*")
            }
        }
        return sb.toString()
    }

    private fun escapeWithTldPlaceholder(segment: String): String {
        if (!segment.contains(TLD_PLACEHOLDER)) {
            return escapeJsRegexLiteral(segment)
        }
        return segment.split(TLD_PLACEHOLDER).joinToString(TLD_EXPANSION_REGEX) { part ->
            escapeJsRegexLiteral(part)
        }
    }

    fun wildcardToJsRegexFragment(wildcardRule: String): String {
        val parts = wildcardRule.split('*')
        val sb = StringBuilder(wildcardRule.length + 16)
        parts.forEachIndexed { index, segment ->
            if (segment.isNotEmpty()) {
                sb.append(escapeJsRegexLiteral(segment))
            }
            if (index < parts.lastIndex) {
                sb.append(".*")
            }
        }
        return sb.toString()
    }

    fun escapeJsRegexLiteral(literal: String): String {
        val sb = StringBuilder(literal.length + 8)
        for (ch in literal) {
            if (ch in "\\^$.|?*+()[]{}/") {
                sb.append('\\')
            }
            sb.append(ch)
        }
        return sb.toString()
    }
}

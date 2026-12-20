package com.tzmax.xhole.core.matcher

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

sealed interface RuleValidationResult {
    data object Valid : RuleValidationResult
    data class Invalid(val reason: String) : RuleValidationResult
}

/**
 * Safe, predictable URL pattern matcher supporting:
 * 1. `<all_urls>` -> matches any http/https/ws/wss/file URL
 * 2. `regex:<pattern>` -> raw regular expression (full match)
 * 3. Default wildcard pattern -> `*` matches any sequence of characters (including leading `*`),
 *    while all regex metacharacters (`.`, `?`, `+`, `(`, `)`, `[`, `]`, etc.) are safely escaped.
 */
object UrlPatternMatcher {

    const val ALL_URLS_TOKEN = "<all_urls>"
    const val REGEX_PREFIX = "regex:"
    private const val MAX_CACHE_SIZE = 128

    private val allUrlsPattern: Pattern = Pattern.compile(
        "^(https?|wss?|file)://.*$",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )

    private val patternCache = object : LinkedHashMap<String, Pattern>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pattern>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
    }

    fun validate(rule: String?): RuleValidationResult {
        val trimmed = rule?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return RuleValidationResult.Invalid("匹配规则不能为空")
        }
        return try {
            compileOrThrow(trimmed)
            RuleValidationResult.Valid
        } catch (e: PatternSyntaxException) {
            RuleValidationResult.Invalid("正则表达式语法错误: ${e.description ?: e.message}")
        } catch (e: IllegalArgumentException) {
            RuleValidationResult.Invalid(e.message ?: "无效的匹配规则")
        }
    }

    fun matches(rule: String?, url: String?): Boolean {
        val trimmedRule = rule?.trim().orEmpty()
        val targetUrl = url?.trim().orEmpty()
        if (trimmedRule.isEmpty() || targetUrl.isEmpty()) {
            return false
        }
        val pattern = try {
            getOrCompile(trimmedRule)
        } catch (_: Exception) {
            return false
        }
        return pattern.matcher(targetUrl).matches()
    }

    private fun getOrCompile(trimmedRule: String): Pattern {
        synchronized(patternCache) {
            patternCache[trimmedRule]?.let { return it }
        }
        val compiled = compileOrThrow(trimmedRule)
        synchronized(patternCache) {
            patternCache[trimmedRule] = compiled
        }
        return compiled
    }

    private fun compileOrThrow(trimmedRule: String): Pattern {
        if (trimmedRule == ALL_URLS_TOKEN) {
            return allUrlsPattern
        }

        if (trimmedRule.startsWith(REGEX_PREFIX, ignoreCase = true)) {
            val rawRegex = trimmedRule.substring(REGEX_PREFIX.length)
            require(rawRegex.isNotEmpty()) { "regex: 后必须提供正则表达式内容" }
            return Pattern.compile(rawRegex, Pattern.DOTALL)
        }

        val regex = buildWildcardRegex(trimmedRule)
        return Pattern.compile(regex, Pattern.DOTALL)
    }

    internal fun buildWildcardRegex(wildcardRule: String): String {
        val parts = wildcardRule.split('*')
        val sb = StringBuilder(wildcardRule.length + 16)
        sb.append('^')
        parts.forEachIndexed { index, segment ->
            if (segment.isNotEmpty()) {
                sb.append(Pattern.quote(segment))
            }
            if (index < parts.lastIndex) {
                sb.append(".*")
            }
        }
        sb.append('$')
        return sb.toString()
    }

    /**
     * Converts a rule into a JavaScript-compatible RegExp source string (never emits Java `\Q...\E`).
     */
    fun toJsRegexSource(rule: String?): String? {
        val trimmed = rule?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed == ALL_URLS_TOKEN) {
            return "^(https?|wss?|file)://.*$"
        }
        if (trimmed.startsWith(REGEX_PREFIX, ignoreCase = true)) {
            val raw = trimmed.substring(REGEX_PREFIX.length)
            if (raw.isEmpty()) return null
            // Validate regex syntax before exporting
            return runCatching {
                Pattern.compile(raw)
                raw
            }.getOrNull()
        }
        val parts = trimmed.split('*')
        val sb = StringBuilder(trimmed.length + 16)
        sb.append('^')
        parts.forEachIndexed { index, segment ->
            if (segment.isNotEmpty()) {
                sb.append(escapeJsRegexLiteral(segment))
            }
            if (index < parts.lastIndex) {
                sb.append(".*")
            }
        }
        sb.append('$')
        return sb.toString()
    }

    private fun escapeJsRegexLiteral(literal: String): String {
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

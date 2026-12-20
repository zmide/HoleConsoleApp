package com.tzmax.userscript.matcher

import com.tzmax.userscript.model.UserScriptDocument
import com.tzmax.userscript.model.UserScriptMetadata
import java.util.regex.Pattern

/**
 * Compiled include/exclude JavaScript RegExp lists ready to embed into a page wrapper.
 */
data class CompiledJsMatchSpec(
    val includes: List<JsRegexSpec>,
    val excludes: List<JsRegexSpec>
)

/**
 * Detailed outcome of matching a URL against a script's include and exclude rules.
 */
data class ScriptMatchDetail(
    val matched: Boolean,
    val matchedRule: String? = null,
    val excludedByRule: String? = null
)

/**
 * High-performance cached URL matcher supporting full UserScript rules
 * (`@match`, `@include`, `@exclude`, `@exclude-match`) as well as legacy wildcard/regex rules.
 */
object UserScriptUrlMatcher {

    private const val MAX_CACHE_SIZE = 256

    private data class CacheKey(
        val rule: String,
        val kind: UserScriptPatternKind
    )

    private data class CompiledEntry(
        val spec: JsRegexSpec,
        val pattern: Pattern
    )

    private val cache = object : LinkedHashMap<CacheKey, CompiledEntry>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, CompiledEntry>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
    }

    fun validate(
        rule: String?,
        kind: UserScriptPatternKind = UserScriptPatternKind.LEGACY_WILDCARD
    ): UrlPatternValidation {
        return MatchPatternConverter.validate(rule, kind)
    }

    /**
     * Validates a multiline text containing one rule per non-blank line.
     */
    fun validateMultiline(
        rawRules: String?,
        kind: UserScriptPatternKind = UserScriptPatternKind.LEGACY_WILDCARD,
        allowEmpty: Boolean = false
    ): UrlPatternValidation {
        val lines = splitRules(rawRules)
        if (lines.isEmpty()) {
            return if (allowEmpty) UrlPatternValidation.Valid
            else UrlPatternValidation.Invalid("匹配规则不能为空")
        }
        for (line in lines) {
            val res = validate(line, kind)
            if (res is UrlPatternValidation.Invalid) {
                return UrlPatternValidation.Invalid("规则 \"$line\" 无效: ${res.reason}")
            }
        }
        return UrlPatternValidation.Valid
    }

    fun splitRules(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    fun matchesRule(
        rule: String?,
        url: String?,
        kind: UserScriptPatternKind = UserScriptPatternKind.LEGACY_WILDCARD
    ): Boolean {
        val trimmedRule = rule?.trim().orEmpty()
        val targetUrl = url?.trim().orEmpty()
        if (trimmedRule.isEmpty() || targetUrl.isEmpty()) return false

        val entry = getOrCompile(trimmedRule, kind) ?: return false
        val matcher = entry.pattern.matcher(targetUrl)
        return if (entry.spec.fullMatchOnly) matcher.matches() else matcher.find()
    }

    fun toJsRegexSpec(
        rule: String?,
        kind: UserScriptPatternKind = UserScriptPatternKind.LEGACY_WILDCARD
    ): JsRegexSpec? {
        val trimmedRule = rule?.trim().orEmpty()
        if (trimmedRule.isEmpty()) return null
        return getOrCompile(trimmedRule, kind)?.spec
    }

    /**
     * Evaluates whether [url] matches a [UserScriptDocument] (including any extra host-supplied rules).
     */
    fun matchesDocument(document: UserScriptDocument, url: String?): ScriptMatchDetail {
        return matchesMetadata(
            metadata = document.parsed.metadata,
            url = url,
            extraIncludes = document.extraIncludes,
            extraExcludes = document.extraExcludes
        )
    }

    /**
     * Evaluates whether [url] matches [metadata] plus optional extra include/exclude rules.
     * Include rules (`@match`, `@include`, `extraIncludes`) are OR'd;
     * Exclude rules (`@exclude-match`, `@exclude`, `extraExcludes`) take precedence over includes.
     */
    fun matchesMetadata(
        metadata: UserScriptMetadata,
        url: String?,
        extraIncludes: List<String> = emptyList(),
        extraExcludes: List<String> = emptyList()
    ): ScriptMatchDetail {
        val targetUrl = url?.trim().orEmpty()
        if (targetUrl.isEmpty()) return ScriptMatchDetail(matched = false)

        var matchedRule: String? = null

        for (rule in metadata.matches) {
            if (matchesRule(rule, targetUrl, UserScriptPatternKind.MATCH_PATTERN)) {
                matchedRule = "@match $rule"
                break
            }
        }
        if (matchedRule == null) {
            for (rule in metadata.includes) {
                if (matchesRule(rule, targetUrl, UserScriptPatternKind.INCLUDE_GLOB)) {
                    matchedRule = "@include $rule"
                    break
                }
            }
        }
        if (matchedRule == null) {
            for (rule in extraIncludes) {
                if (matchesFlexibleRule(rule, targetUrl)) {
                    matchedRule = rule
                    break
                }
            }
        }

        if (matchedRule == null) {
            return ScriptMatchDetail(matched = false)
        }

        for (rule in metadata.excludeMatches) {
            if (matchesRule(rule, targetUrl, UserScriptPatternKind.MATCH_PATTERN)) {
                return ScriptMatchDetail(
                    matched = false,
                    matchedRule = matchedRule,
                    excludedByRule = "@exclude-match $rule"
                )
            }
        }
        for (rule in metadata.excludes) {
            if (matchesRule(rule, targetUrl, UserScriptPatternKind.INCLUDE_GLOB)) {
                return ScriptMatchDetail(
                    matched = false,
                    matchedRule = matchedRule,
                    excludedByRule = "@exclude $rule"
                )
            }
        }
        for (rule in extraExcludes) {
            if (matchesFlexibleRule(rule, targetUrl)) {
                return ScriptMatchDetail(
                    matched = false,
                    matchedRule = matchedRule,
                    excludedByRule = rule
                )
            }
        }

        return ScriptMatchDetail(matched = true, matchedRule = matchedRule)
    }

    /**
     * Compiles all include and exclude rules for a [UserScriptDocument] plus optional
     * global exclude patterns into JavaScript-ready [JsRegexSpec] lists.
     */
    fun compileJsMatchSpec(
        document: UserScriptDocument,
        globalExcludeRules: List<String> = emptyList()
    ): CompiledJsMatchSpec {
        val meta = document.parsed.metadata
        val includes = LinkedHashSet<JsRegexSpec>()
        val excludes = LinkedHashSet<JsRegexSpec>()

        meta.matches.forEach { rule ->
            toJsRegexSpec(rule, UserScriptPatternKind.MATCH_PATTERN)?.let(includes::add)
        }
        meta.includes.forEach { rule ->
            toJsRegexSpec(rule, UserScriptPatternKind.INCLUDE_GLOB)?.let(includes::add)
        }
        document.extraIncludes.forEach { rule ->
            toFlexibleJsRegexSpec(rule)?.let(includes::add)
        }

        meta.excludeMatches.forEach { rule ->
            toJsRegexSpec(rule, UserScriptPatternKind.MATCH_PATTERN)?.let(excludes::add)
        }
        meta.excludes.forEach { rule ->
            toJsRegexSpec(rule, UserScriptPatternKind.INCLUDE_GLOB)?.let(excludes::add)
        }
        document.extraExcludes.forEach { rule ->
            toFlexibleJsRegexSpec(rule)?.let(excludes::add)
        }
        globalExcludeRules.forEach { rule ->
            toFlexibleJsRegexSpec(rule)?.let(excludes::add)
        }

        return CompiledJsMatchSpec(
            includes = includes.toList(),
            excludes = excludes.toList()
        )
    }

    /**
     * Evaluates a host-level rule that may be a Chrome `@match` rule with subdomain wildcard,
     * Greasemonkey `/regex/flags`, `.tld`, `regex:`, `<all_urls>`, or legacy `*` wildcard.
     */
    fun matchesFlexibleRule(rule: String?, url: String?): Boolean {
        val kind = detectFlexibleKind(rule)
        return matchesRule(rule, url, kind)
    }

    fun toFlexibleJsRegexSpec(rule: String?): JsRegexSpec? {
        val kind = detectFlexibleKind(rule)
        return toJsRegexSpec(rule, kind)
    }

    fun validateFlexible(rule: String?): UrlPatternValidation {
        val kind = detectFlexibleKind(rule)
        return validate(rule, kind)
    }

    fun validateFlexibleMultiline(rawRules: String?, allowEmpty: Boolean = false): UrlPatternValidation {
        val lines = splitRules(rawRules)
        if (lines.isEmpty()) {
            return if (allowEmpty) UrlPatternValidation.Valid
            else UrlPatternValidation.Invalid("匹配规则不能为空")
        }
        for (line in lines) {
            val res = validateFlexible(line)
            if (res is UrlPatternValidation.Invalid) {
                return UrlPatternValidation.Invalid("规则 \"$line\" 无效: ${res.reason}")
            }
        }
        return UrlPatternValidation.Valid
    }

    fun detectFlexibleKind(rule: String?): UserScriptPatternKind {
        val trimmed = rule?.trim().orEmpty()
        if (trimmed.isEmpty()) return UserScriptPatternKind.LEGACY_WILDCARD
        if (trimmed == MatchPatternConverter.ALL_URLS_TOKEN) return UserScriptPatternKind.LEGACY_WILDCARD
        if (trimmed.startsWith(MatchPatternConverter.LEGACY_REGEX_PREFIX, ignoreCase = true)) {
            return UserScriptPatternKind.LEGACY_WILDCARD
        }
        if (trimmed.startsWith("/") && trimmed.lastIndexOf('/') > 0) {
            return UserScriptPatternKind.INCLUDE_GLOB
        }
        // Standard match pattern with subdomain wildcard like `https://*.example.com/*`
        if (trimmed.contains("://*.")) {
            return UserScriptPatternKind.MATCH_PATTERN
        }
        // Greasemonkey magic TLD like `https://www.google.tld/*`
        if (trimmed.contains(".tld", ignoreCase = true)) {
            return UserScriptPatternKind.INCLUDE_GLOB
        }
        return UserScriptPatternKind.LEGACY_WILDCARD
    }

    private fun getOrCompile(trimmedRule: String, kind: UserScriptPatternKind): CompiledEntry? {
        val key = CacheKey(trimmedRule, kind)
        synchronized(cache) {
            cache[key]?.let { return it }
        }
        val entry = runCatching {
            val spec = MatchPatternConverter.toJsRegex(trimmedRule, kind)
            val pattern = MatchPatternConverter.compileJvmPattern(spec)
            CompiledEntry(spec, pattern)
        }.getOrNull() ?: return null

        synchronized(cache) {
            cache[key] = entry
        }
        return entry
    }
}

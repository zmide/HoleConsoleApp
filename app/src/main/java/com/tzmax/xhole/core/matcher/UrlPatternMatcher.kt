package com.tzmax.xhole.core.matcher

import com.tzmax.userscript.matcher.MatchPatternConverter
import com.tzmax.userscript.matcher.UrlPatternValidation
import com.tzmax.userscript.matcher.UserScriptPatternKind
import com.tzmax.userscript.matcher.UserScriptUrlMatcher

sealed interface RuleValidationResult {
    data object Valid : RuleValidationResult
    data class Invalid(val reason: String) : RuleValidationResult
}

/**
 * Compatibility facade delegating URL pattern matching and JS RegExp export
 * to the standalone `:userscript` library.
 */
object UrlPatternMatcher {

    const val ALL_URLS_TOKEN = MatchPatternConverter.ALL_URLS_TOKEN
    const val REGEX_PREFIX = MatchPatternConverter.LEGACY_REGEX_PREFIX

    fun validate(rule: String?): RuleValidationResult {
        return when (val res = UserScriptUrlMatcher.validate(rule, UserScriptPatternKind.LEGACY_WILDCARD)) {
            UrlPatternValidation.Valid -> RuleValidationResult.Valid
            is UrlPatternValidation.Invalid -> RuleValidationResult.Invalid(res.reason)
        }
    }

    fun validateMultiline(rawRules: String?, allowEmpty: Boolean = false): RuleValidationResult {
        return when (val res = UserScriptUrlMatcher.validateFlexibleMultiline(rawRules, allowEmpty)) {
            UrlPatternValidation.Valid -> RuleValidationResult.Valid
            is UrlPatternValidation.Invalid -> RuleValidationResult.Invalid(res.reason)
        }
    }

    fun matches(rule: String?, url: String?): Boolean {
        return UserScriptUrlMatcher.matchesFlexibleRule(rule, url)
    }

    fun toJsRegexSource(rule: String?): String? {
        return UserScriptUrlMatcher.toFlexibleJsRegexSpec(rule)?.source
    }
}

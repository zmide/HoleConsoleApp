package com.tzmax.xhole.core.matcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPatternMatcherTest {

    @Test
    fun wildcard_leadingAndTrailingStars_matchCorrectly() {
        assertTrue(UrlPatternMatcher.matches("*://example.com/*", "https://example.com/a/b"))
        assertTrue(UrlPatternMatcher.matches("*://example.com/*", "http://example.com/"))
        assertTrue(UrlPatternMatcher.matches("*.baidu.com/*", "https://www.baidu.com/s?wd=test"))
        assertFalse(UrlPatternMatcher.matches("*://example.com/*", "https://other.com/a"))
    }

    @Test
    fun wildcard_escapesRegexMetacharactersSafely() {
        val rule = "https://a.b.com/search?q=1+2&tag=*"
        assertTrue(UrlPatternMatcher.matches(rule, "https://a.b.com/search?q=1+2&tag=android"))
        // Dot must match literal '.', not any character
        assertFalse(UrlPatternMatcher.matches(rule, "https://aXb.com/search?q=1+2&tag=android"))
        // Question mark must be literal '?'
        assertFalse(UrlPatternMatcher.matches(rule, "https://a.b.com/searcq=1+2&tag=android"))
    }

    @Test
    fun allUrlsToken_matchesSupportedSchemesOnly() {
        assertTrue(UrlPatternMatcher.matches("<all_urls>", "https://example.com"))
        assertTrue(UrlPatternMatcher.matches("<all_urls>", "http://127.0.0.1:8080/test"))
        assertTrue(UrlPatternMatcher.matches("<all_urls>", "file:///android_asset/index.html"))
        assertTrue(UrlPatternMatcher.matches("<all_urls>", "wss://echo.websocket.org"))
        assertFalse(UrlPatternMatcher.matches("<all_urls>", "about:blank"))
    }

    @Test
    fun regexPrefix_supportsFullRegexAndValidation() {
        val rule = "regex:^https://(m|www)\\.example\\.com/item/\\d+$"
        assertTrue(UrlPatternMatcher.validate(rule) is RuleValidationResult.Valid)
        assertTrue(UrlPatternMatcher.matches(rule, "https://m.example.com/item/42"))
        assertTrue(UrlPatternMatcher.matches(rule, "https://www.example.com/item/999"))
        assertFalse(UrlPatternMatcher.matches(rule, "https://www.example.com/item/abc"))

        assertTrue(UrlPatternMatcher.validate("regex:[unclosed") is RuleValidationResult.Invalid)
        assertTrue(UrlPatternMatcher.validate("regex:") is RuleValidationResult.Invalid)
        assertFalse(UrlPatternMatcher.matches("regex:[unclosed", "https://example.com"))
    }

    @Test
    fun nullAndBlankInputs_neverCrashAndReturnFalse() {
        assertTrue(UrlPatternMatcher.validate(null) is RuleValidationResult.Invalid)
        assertTrue(UrlPatternMatcher.validate("   ") is RuleValidationResult.Invalid)
        assertFalse(UrlPatternMatcher.matches(null, "https://example.com"))
        assertFalse(UrlPatternMatcher.matches("*", null))
        assertFalse(UrlPatternMatcher.matches("  ", "https://example.com"))
        assertFalse(UrlPatternMatcher.matches("*", ""))
    }
}

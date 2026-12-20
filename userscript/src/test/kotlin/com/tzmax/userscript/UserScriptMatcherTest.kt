package com.tzmax.userscript

import com.tzmax.userscript.matcher.ConnectPolicyMatcher
import com.tzmax.userscript.matcher.ConnectPolicyMode
import com.tzmax.userscript.matcher.MatchPatternConverter
import com.tzmax.userscript.matcher.UrlPatternValidation
import com.tzmax.userscript.matcher.UserScriptPatternKind
import com.tzmax.userscript.matcher.UserScriptUrlMatcher
import com.tzmax.userscript.model.UserScriptMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserScriptMatcherTest {

    @Test
    fun matchPattern_supportsChromeAndTampermonkeySpecs() {
        // *.example.com matches apex + any subdomain + optional port, NOT evil-example.com
        val rule = "https://*.example.com/*"
        assertTrue(UserScriptUrlMatcher.matchesRule(rule, "https://example.com/", UserScriptPatternKind.MATCH_PATTERN))
        assertTrue(UserScriptUrlMatcher.matchesRule(rule, "https://www.example.com/a/b", UserScriptPatternKind.MATCH_PATTERN))
        assertTrue(UserScriptUrlMatcher.matchesRule(rule, "https://a.b.example.com:8443/x", UserScriptPatternKind.MATCH_PATTERN))
        assertFalse(UserScriptUrlMatcher.matchesRule(rule, "https://evil-example.com/", UserScriptPatternKind.MATCH_PATTERN))
        assertFalse(UserScriptUrlMatcher.matchesRule(rule, "http://example.com/", UserScriptPatternKind.MATCH_PATTERN))

        // *://*/* matches http and https only
        assertTrue(UserScriptUrlMatcher.matchesRule("*://*/*", "http://foo.bar/baz", UserScriptPatternKind.MATCH_PATTERN))
        assertTrue(UserScriptUrlMatcher.matchesRule("*://*/*", "https://foo.bar/baz", UserScriptPatternKind.MATCH_PATTERN))
        assertFalse(UserScriptUrlMatcher.matchesRule("*://*/*", "file:///tmp/a.html", UserScriptPatternKind.MATCH_PATTERN))

        // <all_urls> matches file/ftp/http/https/ws/wss
        assertTrue(UserScriptUrlMatcher.matchesRule("<all_urls>", "file:///tmp/test.html", UserScriptPatternKind.MATCH_PATTERN))
        assertFalse(UserScriptUrlMatcher.matchesRule("<all_urls>", "about:blank", UserScriptPatternKind.MATCH_PATTERN))

        // Explicit port & IPv6
        assertTrue(UserScriptUrlMatcher.matchesRule("http://localhost:3000/app/*", "http://localhost:3000/app/home", UserScriptPatternKind.MATCH_PATTERN))
        assertFalse(UserScriptUrlMatcher.matchesRule("http://localhost:3000/app/*", "http://localhost:8080/app/home", UserScriptPatternKind.MATCH_PATTERN))
        assertTrue(UserScriptUrlMatcher.matchesRule("http://[::1]:8080/*", "http://[::1]:8080/test", UserScriptPatternKind.MATCH_PATTERN))

        // Invalid @match syntax rejected
        assertTrue(UserScriptUrlMatcher.validate("not-a-pattern", UserScriptPatternKind.MATCH_PATTERN) is UrlPatternValidation.Invalid)
    }

    @Test
    fun includeGlob_supportsSlashRegexAndMagicTldAndNoJavaQuoteTokens() {
        // Greasemonkey /regex/flags (unanchored substring match)
        val regexRule = "/example\\.com\\/items\\/\\d+/i"
        assertTrue(UserScriptUrlMatcher.matchesRule(regexRule, "https://www.EXAMPLE.com/items/42?ref=1", UserScriptPatternKind.INCLUDE_GLOB))
        assertFalse(UserScriptUrlMatcher.matchesRule(regexRule, "https://www.example.com/items/abc", UserScriptPatternKind.INCLUDE_GLOB))

        // Magic .tld
        val tldRule = "https://www.google.tld/search*"
        assertTrue(UserScriptUrlMatcher.matchesRule(tldRule, "https://www.google.com/search?q=kotlin", UserScriptPatternKind.INCLUDE_GLOB))
        assertTrue(UserScriptUrlMatcher.matchesRule(tldRule, "https://www.google.co.jp/search?q=kotlin", UserScriptPatternKind.INCLUDE_GLOB))
        assertTrue(UserScriptUrlMatcher.matchesRule(tldRule, "https://www.google.com.cn/search?q=kotlin", UserScriptPatternKind.INCLUDE_GLOB))
        assertFalse(UserScriptUrlMatcher.matchesRule(tldRule, "https://www.google.com/maps", UserScriptPatternKind.INCLUDE_GLOB))

        // Never emits Java \Q...\E
        val jsSpec = MatchPatternConverter.toJsRegex("https://a.b.com/p?x=1&y=*", UserScriptPatternKind.LEGACY_WILDCARD)
        assertFalse(jsSpec.source.contains("\\Q"))
        assertFalse(jsSpec.source.contains("\\E"))
        assertTrue(jsSpec.source.contains("\\."))
        assertTrue(jsSpec.source.contains("\\?"))
    }

    @Test
    fun matchesMetadata_appliesExcludesOverIncludes() {
        val meta = UserScriptMetadata(
            matches = listOf("https://*.shop.com/*"),
            excludeMatches = listOf("https://pay.shop.com/*"),
            excludes = listOf("*/logout*")
        )

        val home = UserScriptUrlMatcher.matchesMetadata(meta, "https://www.shop.com/home")
        assertTrue(home.matched)
        assertEquals("@match https://*.shop.com/*", home.matchedRule)

        val pay = UserScriptUrlMatcher.matchesMetadata(meta, "https://pay.shop.com/checkout")
        assertFalse(pay.matched)
        assertNotNull(pay.excludedByRule)

        val logout = UserScriptUrlMatcher.matchesMetadata(meta, "https://www.shop.com/user/logout?next=/")
        assertFalse(logout.matched)
        assertEquals("@exclude */logout*", logout.excludedByRule)
    }

    @Test
    fun connectPolicyMatcher_enforcesWildcardSelfLocalhostAndSubdomains() {
        // ENFORCE_IF_DECLARED allows when empty
        assertTrue(ConnectPolicyMatcher.isAllowed(emptyList(), "https://api.other.com/v1", "https://app.com/"))

        // STRICT requires same-host when empty
        assertTrue(ConnectPolicyMatcher.isAllowed(emptyList(), "https://app.com/api", "https://app.com/page", ConnectPolicyMode.STRICT))
        assertFalse(ConnectPolicyMatcher.isAllowed(emptyList(), "https://evil.com/api", "https://app.com/page", ConnectPolicyMode.STRICT))

        // Declared rules enforced
        val rules = listOf("self", "localhost", "example.com")
        assertTrue(ConnectPolicyMatcher.isAllowed(rules, "https://mysite.org/api", "https://mysite.org/home"))
        assertTrue(ConnectPolicyMatcher.isAllowed(rules, "http://127.0.0.1:8080/data", "https://mysite.org/home"))
        assertTrue(ConnectPolicyMatcher.isAllowed(rules, "https://api.example.com/v2", "https://mysite.org/home"))
        assertTrue(ConnectPolicyMatcher.isAllowed(rules, "https://example.com/v2", "https://mysite.org/home"))
        assertFalse(ConnectPolicyMatcher.isAllowed(rules, "https://notexample.com/v2", "https://mysite.org/home"))
        assertFalse(ConnectPolicyMatcher.isAllowed(rules, "https://other.io/v2", "https://mysite.org/home"))

        // Wildcard *
        assertTrue(ConnectPolicyMatcher.isAllowed(listOf("*"), "https://anything.dev/x", "https://mysite.org/"))
    }
}

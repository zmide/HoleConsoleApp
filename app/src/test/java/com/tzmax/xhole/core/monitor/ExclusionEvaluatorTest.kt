package com.tzmax.xhole.core.monitor

import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.cdp.WebViewDescriptionParser
import com.tzmax.xhole.data.db.ExclusionRuleEntity
import com.tzmax.xhole.data.db.ExclusionRuleType
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.repository.AppFilterMode
import com.tzmax.xhole.data.repository.MonitorPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExclusionEvaluatorTest {

    @Test
    fun webViewDescriptionParser_detectsInvisibleAndEmptyMetadata() {
        val visibleMeta = WebViewDescriptionParser.parse(
            """{"attached":true,"empty":false,"visible":true,"width":1080,"height":1920}"""
        )
        assertFalse(visibleMeta!!.isLikelyHiddenOrEmpty)
        assertEquals(1080, visibleMeta.width)

        val hiddenMeta = WebViewDescriptionParser.parse(
            """{"attached":true,"empty":false,"visible":false}"""
        )
        assertTrue(hiddenMeta!!.isLikelyHiddenOrEmpty)

        val emptyMeta = WebViewDescriptionParser.parse(
            """{"attached":false,"empty":true,"visible":true}"""
        )
        assertTrue(emptyMeta!!.isLikelyHiddenOrEmpty)

        // Chrome tabs leave description empty -> null metadata, must NOT be treated as hidden
        assertNull(WebViewDescriptionParser.parse(""))
        assertNull(WebViewDescriptionParser.parse("plain text"))
    }

    @Test
    fun evaluateEndpoint_supportsBlacklistWhitelistAndSocketExclusions() {
        val rules = listOf(
            ExclusionRuleEntity(ruleType = ExclusionRuleType.APP_PACKAGE.name, pattern = "com.bank.*"),
            ExclusionRuleEntity(ruleType = ExclusionRuleType.SOCKET_NAME.name, pattern = "chrome_devtools_remote")
        )

        val blacklistPolicy = MonitorPolicy(appFilterMode = AppFilterMode.BLACKLIST)
        assertFalse(
            ExclusionEvaluator.evaluateEndpoint("com.bank.app", "webview_devtools_remote_1", false, blacklistPolicy, rules).allowed
        )
        assertFalse(
            ExclusionEvaluator.evaluateEndpoint("com.android.chrome", "chrome_devtools_remote", false, blacklistPolicy, rules).allowed
        )
        assertTrue(
            ExclusionEvaluator.evaluateEndpoint("com.example.shop", "webview_devtools_remote_2", false, blacklistPolicy, rules).allowed
        )

        val whitelistRules = listOf(
            ExclusionRuleEntity(ruleType = ExclusionRuleType.APP_PACKAGE.name, pattern = "com.example.shop")
        )
        val whitelistPolicy = MonitorPolicy(appFilterMode = AppFilterMode.WHITELIST)
        assertTrue(
            ExclusionEvaluator.evaluateEndpoint("com.example.shop", "webview_devtools_remote_2", false, whitelistPolicy, whitelistRules).allowed
        )
        assertFalse(
            ExclusionEvaluator.evaluateEndpoint("com.other.app", "webview_devtools_remote_3", false, whitelistPolicy, whitelistRules).allowed
        )
        // Custom port stays allowed in whitelist mode
        assertTrue(
            ExclusionEvaluator.evaluateEndpoint(null, null, true, whitelistPolicy, whitelistRules).allowed
        )
    }

    @Test
    fun evaluateTargetAndScript_respectsVisibilityUrlExclusionsAndAppScope() {
        val policy = MonitorPolicy(skipInvisibleWebViews = true, includeNonPageTargets = false)
        val rules = listOf(
            ExclusionRuleEntity(ruleType = ExclusionRuleType.TARGET_URL.name, pattern = "*://*/pay/*")
        )

        val visibleTarget = DevToolsTarget(
            id = "1",
            type = "page",
            url = "https://shop.example.com/home",
            description = """{"visible":true,"empty":false}""",
            webSocketDebuggerUrl = "ws://127.0.0.1:9222/devtools/page/1"
        )
        val hiddenTarget = visibleTarget.copy(description = """{"visible":false,"empty":false}""")
        val payTarget = visibleTarget.copy(url = "https://shop.example.com/pay/checkout")

        assertTrue(ExclusionEvaluator.evaluateTarget(visibleTarget, policy, rules).allowed)
        assertFalse(ExclusionEvaluator.evaluateTarget(hiddenTarget, policy, rules).allowed)
        assertFalse(ExclusionEvaluator.evaluateTarget(payTarget, policy, rules).allowed)

        val scopedScript = ScriptEntity(
            name = "Shop Helper",
            urlRule = "https://shop.example.com/*",
            excludeUrlRule = "*://shop.example.com/login*",
            targetPackages = "com.example.shop, com.android.chrome",
            scriptContent = "1+1"
        )
        assertTrue(
            ExclusionEvaluator.evaluateScript(scopedScript, "com.example.shop", "https://shop.example.com/home").allowed
        )
        assertFalse(
            ExclusionEvaluator.evaluateScript(scopedScript, "com.other.app", "https://shop.example.com/home").allowed
        )
        assertFalse(
            ExclusionEvaluator.evaluateScript(scopedScript, "com.example.shop", "https://shop.example.com/login?a=1").allowed
        )
    }
}

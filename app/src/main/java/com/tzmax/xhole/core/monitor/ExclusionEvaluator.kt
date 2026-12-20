package com.tzmax.xhole.core.monitor

import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.cdp.WebViewDescriptionParser
import com.tzmax.xhole.core.matcher.UrlPatternMatcher
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
import com.tzmax.xhole.data.db.ExclusionRuleEntity
import com.tzmax.xhole.data.db.ExclusionRuleType
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.repository.AppFilterMode
import com.tzmax.xhole.data.repository.MonitorPolicy

data class FilterDecision(
    val allowed: Boolean,
    val reason: String? = null
)

/**
 * Pure 3-tier filtering engine:
 * 1. Endpoint/App/Socket filter (BLACKLIST or WHITELIST for apps + SOCKET_NAME exclusions)
 * 2. Target/WebView filter (page type, Android WebView visible/empty metadata, TARGET_URL exclusions)
 * 3. Script applicability filter (enabled, targetPackages, include urlRule, per-script excludeUrlRule)
 */
object ExclusionEvaluator {

    fun evaluateEndpoint(
        packageName: String?,
        socketName: String?,
        isCustomPort: Boolean,
        policy: MonitorPolicy,
        rules: List<ExclusionRuleEntity>
    ): FilterDecision {
        val enabledRules = rules.filter { it.enabled }

        if (!socketName.isNullOrBlank()) {
            val matchedSocketRule = enabledRules.firstOrNull { rule ->
                rule.type == ExclusionRuleType.SOCKET_NAME &&
                    matchesPatternOrExact(rule.pattern, socketName)
            }
            if (matchedSocketRule != null) {
                return FilterDecision(false, "已排除 Socket: ${matchedSocketRule.pattern}")
            }
        }

        val appRules = enabledRules.filter { it.type == ExclusionRuleType.APP_PACKAGE }
        val cleanPkg = packageName?.trim()?.takeIf { it.isNotEmpty() }

        when (policy.appFilterMode) {
            AppFilterMode.BLACKLIST -> {
                if (cleanPkg != null) {
                    val matched = appRules.firstOrNull { matchesPatternOrExact(it.pattern, cleanPkg) }
                    if (matched != null) {
                        return FilterDecision(false, "已排除应用: $cleanPkg")
                    }
                }
            }
            AppFilterMode.WHITELIST -> {
                // Custom debug ports remain accessible even in whitelist mode unless explicitly blocked by app package
                if (!isCustomPort) {
                    if (cleanPkg == null) {
                        return FilterDecision(false, "白名单模式跳过未知包名进程")
                    }
                    val matched = appRules.any { matchesPatternOrExact(it.pattern, cleanPkg) }
                    if (!matched) {
                        return FilterDecision(false, "应用不在白名单中: $cleanPkg")
                    }
                }
            }
        }

        return FilterDecision(true)
    }

    fun evaluateTarget(
        target: DevToolsTarget,
        policy: MonitorPolicy,
        rules: List<ExclusionRuleEntity>
    ): FilterDecision {
        if (!policy.includeNonPageTargets && !target.isPageTarget) {
            return FilterDecision(false, "跳过非页面目标 (${target.type})")
        }

        if (policy.skipInvisibleWebViews) {
            val meta = WebViewDescriptionParser.parse(target.description)
            if (meta?.isLikelyHiddenOrEmpty == true) {
                return FilterDecision(false, "跳过不可见或空白 WebView")
            }
        }

        val url = target.url.orEmpty()
        if (url.isNotBlank()) {
            val matchedUrlRule = rules.firstOrNull { rule ->
                rule.enabled &&
                    rule.type == ExclusionRuleType.TARGET_URL &&
                    UrlPatternMatcher.matches(rule.pattern, url)
            }
            if (matchedUrlRule != null) {
                return FilterDecision(false, "URL 命中排除规则: ${matchedUrlRule.pattern}")
            }
        }

        return FilterDecision(true)
    }

    fun evaluateScript(
        script: ScriptEntity,
        packageName: String?,
        targetUrl: String
    ): FilterDecision {
        if (!script.enabled) {
            return FilterDecision(false, "脚本已停用")
        }

        val scopedPackages = script.targetPackageList
        if (scopedPackages.isNotEmpty()) {
            val cleanPkg = packageName?.trim().orEmpty()
            if (cleanPkg.isEmpty() || scopedPackages.none { matchesPatternOrExact(it, cleanPkg) }) {
                return FilterDecision(false, "不在脚本指定的应用范围内")
            }
        }

        val matchDetail = AppUserScriptAdapter.matchesScript(script, targetUrl)
        if (!matchDetail.matched) {
            return if (matchDetail.excludedByRule != null) {
                FilterDecision(false, "URL 命中脚本排除规则 (${matchDetail.excludedByRule})")
            } else {
                FilterDecision(false, "URL 未命中脚本规则")
            }
        }

        return FilterDecision(true)
    }

    private fun matchesPatternOrExact(pattern: String, value: String): Boolean {
        val cleanPattern = pattern.trim()
        if (cleanPattern.equals(value, ignoreCase = true)) return true
        return UrlPatternMatcher.matches(cleanPattern, value)
    }
}

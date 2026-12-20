package com.tzmax.xhole.core.cdp

import com.google.gson.Gson
import com.tzmax.xhole.core.matcher.UrlPatternMatcher
import com.tzmax.xhole.data.db.ScriptEntity

/**
 * Generates self-contained `document_start` JavaScript wrappers for
 * `Page.addScriptToEvaluateOnNewDocument` with:
 * - Zero-race include & exclude RegExp guards evaluated at document load time
 * - Error boundary reporting both normal outputs and uncaught JS exceptions back via `Runtime.addBinding`
 */
object DocumentStartScriptBuilder {

    const val REPORT_BINDING_NAME = "__holeReport"

    private val gson = Gson()

    fun build(
        script: ScriptEntity,
        globalExcludeUrlRules: List<String> = emptyList()
    ): String? {
        val includeRegex = UrlPatternMatcher.toJsRegexSource(script.urlRule) ?: return null

        val excludeRegexes = buildList {
            script.excludeUrlRule?.let { UrlPatternMatcher.toJsRegexSource(it)?.let(::add) }
            globalExcludeUrlRules.forEach { rule ->
                UrlPatternMatcher.toJsRegexSource(rule)?.let(::add)
            }
        }.distinct()

        val sidJson = gson.toJson(script.id)
        val snameJson = gson.toJson(script.name)
        val incJson = gson.toJson(includeRegex)
        val exclJson = gson.toJson(excludeRegexes)

        return """
            (() => {
              const __sid = $sidJson;
              const __sname = $snameJson;
              const __url = String(location.href || "");
              try {
                const __inc = new RegExp($incJson, "i");
                if (!__inc.test(__url)) return;
                const __excls = $exclJson;
                for (let __i = 0; __i < __excls.length; __i++) {
                  if (new RegExp(__excls[__i], "i").test(__url)) return;
                }
              } catch (_) {
                return;
              }
              const __t0 = Date.now();
              const __report = (ok, output) => {
                try {
                  if (typeof window.$REPORT_BINDING_NAME === "function") {
                    window.$REPORT_BINDING_NAME(JSON.stringify({
                      scriptId: __sid,
                      scriptName: __sname,
                      url: __url,
                      readyState: String(document.readyState || ""),
                      ok: ok,
                      output: output,
                      durationMs: Math.max(0, Date.now() - __t0)
                    }));
                  }
                } catch (_) {}
              };
              try {
                const __ret = (function() {
                  ${script.scriptContent}
                })();
                __report(true, __ret === undefined ? "undefined" : String(__ret));
              } catch (__err) {
                const __msg = (__err && (__err.stack || __err.message))
                  ? String(__err.stack || __err.message)
                  : String(__err);
                __report(false, __msg);
              }
            })();
        """.trimIndent()
    }
}

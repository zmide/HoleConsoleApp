package com.tzmax.xhole.core.cdp

import com.tzmax.userscript.bridge.UserScriptBridgeProtocol
import com.tzmax.userscript.model.ResolvedScriptAssets
import com.tzmax.userscript.runtime.CompileOptions
import com.tzmax.userscript.runtime.ExecutionMode
import com.tzmax.userscript.runtime.UserScriptRuntimeCompiler
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
import com.tzmax.xhole.data.db.ScriptEntity

/**
 * Thin `:app` wrapper delegating `Page.addScriptToEvaluateOnNewDocument` script generation
 * to `:userscript`'s [UserScriptRuntimeCompiler].
 */
object DocumentStartScriptBuilder {

    const val REPORT_BINDING_NAME = "__holeReport"

    fun build(
        script: ScriptEntity,
        globalExcludeUrlRules: List<String> = emptyList(),
        assets: ResolvedScriptAssets = ResolvedScriptAssets(),
        bridgeBindingName: String = UserScriptBridgeProtocol.DEFAULT_BINDING_NAME
    ): String? {
        val document = AppUserScriptAdapter.toDocument(script)
        return UserScriptRuntimeCompiler.compile(
            document = document,
            assets = assets,
            options = CompileOptions(
                executionMode = ExecutionMode.NEW_DOCUMENT,
                globalExcludeRules = globalExcludeUrlRules,
                bridgeBindingName = bridgeBindingName,
                legacyReportBindingName = REPORT_BINDING_NAME,
                enforceUrlGuards = true
            )
        )
    }
}

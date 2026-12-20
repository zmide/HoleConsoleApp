package com.tzmax.userscript

import com.tzmax.userscript.bridge.InMemoryScriptAssetCache
import com.tzmax.userscript.bridge.InMemoryScriptValueStore
import com.tzmax.userscript.bridge.NoOpScriptHostActionHandler
import com.tzmax.userscript.bridge.NoOpScriptHttpClient
import com.tzmax.userscript.bridge.NoOpScriptResourceFetcher
import com.tzmax.userscript.bridge.PageCallbackChannel
import com.tzmax.userscript.bridge.ScriptAssetCache
import com.tzmax.userscript.bridge.ScriptHostActionHandler
import com.tzmax.userscript.bridge.ScriptHttpClient
import com.tzmax.userscript.bridge.ScriptResourceFetcher
import com.tzmax.userscript.bridge.ScriptValueStore
import com.tzmax.userscript.bridge.UserScriptAssetResolver
import com.tzmax.userscript.bridge.UserScriptBridgeDispatcher
import com.tzmax.userscript.bridge.UserScriptBridgeProtocol
import com.tzmax.userscript.matcher.ConnectPolicyMode
import com.tzmax.userscript.matcher.ScriptMatchDetail
import com.tzmax.userscript.matcher.UserScriptUrlMatcher
import com.tzmax.userscript.model.ParsedUserScript
import com.tzmax.userscript.model.ResolvedScriptAssets
import com.tzmax.userscript.model.UserScriptDocument
import com.tzmax.userscript.parser.UserScriptParser
import com.tzmax.userscript.runtime.CompileOptions
import com.tzmax.userscript.runtime.ExecutionMode
import com.tzmax.userscript.runtime.UserScriptRuntimeCompiler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * High-level facade bundling UserScript parsing, URL matching, asset/storage hydration,
 * JavaScript runtime compilation, and per-page bridge creation.
 */
class UserScriptEngine(
    val valueStore: ScriptValueStore = InMemoryScriptValueStore(),
    val httpClient: ScriptHttpClient = NoOpScriptHttpClient,
    val resourceFetcher: ScriptResourceFetcher = NoOpScriptResourceFetcher,
    val assetCache: ScriptAssetCache = InMemoryScriptAssetCache(),
    val actionHandler: ScriptHostActionHandler = NoOpScriptHostActionHandler,
    val connectPolicyMode: ConnectPolicyMode = ConnectPolicyMode.ENFORCE_IF_DECLARED,
    val bindingName: String = UserScriptBridgeProtocol.DEFAULT_BINDING_NAME,
    val legacyReportBindingName: String? = null,
    val scriptHandlerName: String = "HoleUserScript",
    val scriptHandlerVersion: String = "0.1.0",
    cacheTtlMs: Long = UserScriptAssetResolver.DEFAULT_CACHE_TTL_MS,
    nowProvider: () -> Long = System::currentTimeMillis
) {
    val assetResolver: UserScriptAssetResolver = UserScriptAssetResolver(
        valueStore = valueStore,
        resourceFetcher = resourceFetcher,
        assetCache = assetCache,
        cacheTtlMs = cacheTtlMs,
        nowProvider = nowProvider
    )

    fun parse(rawSource: String): ParsedUserScript = UserScriptParser.parse(rawSource)

    fun match(document: UserScriptDocument, url: String?): ScriptMatchDetail {
        return UserScriptUrlMatcher.matchesDocument(document, url)
    }

    suspend fun resolveAssets(
        document: UserScriptDocument,
        forceRefresh: Boolean = false
    ): ResolvedScriptAssets {
        return assetResolver.resolve(document, forceRefreshAssets = forceRefresh)
    }

    suspend fun compileForNewDocument(
        document: UserScriptDocument,
        globalExcludeRules: List<String> = emptyList(),
        preResolvedAssets: ResolvedScriptAssets? = null
    ): Pair<String?, ResolvedScriptAssets> {
        val assets = preResolvedAssets ?: resolveAssets(document)
        val compiled = UserScriptRuntimeCompiler.compile(
            document = document,
            assets = assets,
            options = CompileOptions(
                executionMode = ExecutionMode.NEW_DOCUMENT,
                globalExcludeRules = globalExcludeRules,
                bridgeBindingName = bindingName,
                legacyReportBindingName = legacyReportBindingName,
                scriptHandlerName = scriptHandlerName,
                scriptHandlerVersion = scriptHandlerVersion,
                enforceUrlGuards = true
            )
        )
        return compiled to assets
    }

    suspend fun compileForImmediateEval(
        document: UserScriptDocument,
        preResolvedAssets: ResolvedScriptAssets? = null
    ): Pair<String, ResolvedScriptAssets> {
        val assets = preResolvedAssets ?: if (document.isUserScript || document.parsed.usesAssets) {
            resolveAssets(document)
        } else {
            ResolvedScriptAssets()
        }
        val compiled = UserScriptRuntimeCompiler.compile(
            document = document,
            assets = assets,
            options = CompileOptions(
                executionMode = ExecutionMode.IMMEDIATE_EVAL,
                bridgeBindingName = bindingName,
                legacyReportBindingName = legacyReportBindingName,
                scriptHandlerName = scriptHandlerName,
                scriptHandlerVersion = scriptHandlerVersion,
                enforceUrlGuards = false,
                skipPlainScriptWrapper = true
            )
        ) ?: document.parsed.body
        return compiled to assets
    }

    fun createBridgeDispatcher(
        pageChannel: PageCallbackChannel,
        scriptLookup: (scriptId: String) -> UserScriptDocument?,
        actionHandlerOverride: ScriptHostActionHandler? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.IO
    ): UserScriptBridgeDispatcher {
        return UserScriptBridgeDispatcher(
            pageChannel = pageChannel,
            valueStore = valueStore,
            httpClient = httpClient,
            actionHandler = actionHandlerOverride ?: actionHandler,
            scriptLookup = scriptLookup,
            connectPolicyMode = connectPolicyMode,
            dispatcher = dispatcher
        )
    }
}

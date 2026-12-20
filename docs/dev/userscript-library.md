# Standalone `:userscript` Library

`:userscript` is Hole Console’s **zero-Android, pure Kotlin/JVM** UserScript compatibility engine. You can embed it directly into any Chrome DevTools Protocol (CDP) host, Android WebView host, Electron/CEF bridge, or desktop browser tool.

## Core Capabilities

- **Metadata parsing (`UserScriptParser`)**: Parses `// ==UserScript== ... // ==/UserScript==` headers, localized `@name:<locale>` / `@description:<locale>`, and implicit `@grant` grants, while gracefully handling plain JS snippets without metadata headers.
- **URL & `@connect` policy matching (`UserScriptUrlMatcher` / `ConnectPolicyMatcher`)**: Supports Chrome `@match`, Greasemonkey `@include` wildcards and `.tld`, and `/regex/flags`, with JS-safe `JsRegexSpec` export (never emitting Java-only `\Q...\E` escapes).
- **JavaScript runtime compiler (`UserScriptRuntimeCompiler`)**:
  - `NEW_DOCUMENT` mode: Generates zero-race injection scripts with built-in `@noframes`, URL guards, and `@run-at` scheduling.
  - `IMMEDIATE_EVAL` mode: Emits plain scripts directly to preserve REPL return values while wrapping UserScripts in a full sandbox.
  - Inlines `@require` dependencies, preloads `@resource` assets and persisted storage snapshots, and exposes `GM_*` / `GM.*` APIs.
- **Host SPI & two-way bridge (`UserScriptBridgeDispatcher`)**: Clean interfaces separate storage, HTTP requests, resource fetching, caching, and host actions from the core engine.

## Building & Adding the Dependency

The module’s Maven coordinates are `com.tzmax.userscript:userscript:0.1.0` (each GitHub Release also attaches `userscript-<version>.jar` and its sources JAR).

Publish to your local Maven repository from source:

```bash
./gradlew :userscript:test
./gradlew :userscript:publishToMavenLocal
```

Add the dependency in your Gradle build:

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation("com.tzmax.userscript:userscript:0.1.0")
}
```

## Quick Integration Example

```kotlin
import com.tzmax.userscript.UserScriptEngine
import com.tzmax.userscript.bridge.PageCallbackChannel
import com.tzmax.userscript.model.UserScriptDocument

// 1. Initialize the engine (plug in your own storage, HTTP client, and host action handlers as needed)
val engine = UserScriptEngine(
    scriptHandlerName = "MyHost",
    scriptHandlerVersion = "1.0.0"
)

// 2. Parse raw source into a UserScriptDocument
val rawSource = """
    // ==UserScript==
    // @name        Hello Demo
    // @match       https://example.com/*
    // @run-at      document-start
    // @grant       GM_addStyle
    // ==/UserScript==
    GM_addStyle('body { border-top: 4px solid #1e6bf1 !important; }');
""".trimIndent()

val parsed = engine.parse(rawSource)
val doc = UserScriptDocument(id = "demo-1", parsed = parsed)

// 3. Evaluate URL matching
val matchResult = engine.match(doc, "https://example.com/home")
println("Matched: ${matchResult.matched}, rule=${matchResult.matchedRule}")

// 4. Compile for CDP Page.addScriptToEvaluateOnNewDocument
val (compiledJs, assets) = engine.compileForNewDocument(doc)

// 5. Create a two-way bridge dispatcher for the page session
val dispatcher = engine.createBridgeDispatcher(
    pageChannel = PageCallbackChannel { jsExpr ->
        // Deliver callbacks back to the page via CDP Runtime.evaluate or WebView.evaluateJavascript
        true
    },
    scriptLookup = { id -> if (id == doc.id) doc else null }
)

// Forward payloads received from Runtime.bindingCalled (__usBridge):
// dispatcher.onBridgeMessage(rawJsonPayload)
```

## Host SPI Reference

| Interface | Purpose |
| --- | --- |
| `ScriptValueStore` | Persists `GM_getValue` / `GM_setValue` / `GM_deleteValue` / `GM_listValues` data (defaults to `InMemoryScriptValueStore`). |
| `ScriptHttpClient` | Performs cross-origin `GM_xmlhttpRequest` calls. |
| `ScriptResourceFetcher` | Downloads remote `@require` and `@resource` files. |
| `ScriptAssetCache` | Caches downloaded `@require` / `@resource` payloads (defaults to `InMemoryScriptAssetCache`). |
| `ScriptHostActionHandler` | Handles `GM_setClipboard`, `GM_openInTab`, `GM_notification`, `GM_log`, menu commands, and execution reporting. |
| `PageCallbackChannel` | Abstraction for sending async JS callbacks back into the page context. |

For the full list of supported UserScript directives and `GM_*` semantics, see [Compatibility & GM APIs](/userscript/compatibility).

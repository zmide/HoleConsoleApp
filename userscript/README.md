# `:userscript` — Standalone Kotlin/JVM UserScript Engine

Framework-agnostic, zero-Android-dependency JavaScript UserScript compatibility engine for CDP (Chrome DevTools Protocol), WebView, or custom JS hosts.

## Capabilities

- **Metadata Parser (`com.tzmax.userscript.parser.UserScriptParser`)**
  - Standard `// ==UserScript== ... // ==/UserScript==` headers (`@name`, `@name:<locale>`, `@namespace`, `@version`, `@description`, `@author`, `@homepageURL`/`@website`, `@icon`, `@match`, `@include`, `@exclude`, `@exclude-match`, `@run-at`, `@grant`, `@require`, `@resource`, `@connect`, `@noframes`, `@unwrap`, `@updateURL`, `@downloadURL`, `@supportURL`, `@tag`)
  - Implicit `@grant` detection when `@grant` is omitted (Tampermonkey-compatible)
  - Graceful fallback for plain JS snippets without metadata blocks
- **URL & Policy Matching (`com.tzmax.userscript.matcher`)**
  - Chrome/Tampermonkey `@match` & `@exclude-match` (including `*.example.com` apex + subdomain matching, `:port`, `:*`, `file://`, `<all_urls>`)
  - Greasemonkey `@include` & `@exclude` globs, `.tld` magic TLD expansion, and `/regex/flags`
  - Legacy `regex:<pattern>` and `*` wildcard compatibility
  - JS-safe `JsRegexSpec` export (never emits Java `\Q...\E`)
  - `@connect` policy enforcement (`*`, `self`, `localhost`, exact & subdomain matching)
- **JS Runtime Compiler (`com.tzmax.userscript.runtime.UserScriptRuntimeCompiler`)**
  - Zero-race `NEW_DOCUMENT` wrapper (`@noframes`, include/exclude RegExp guards, `@run-at` scheduling for `document-start`, `document-body`, `document-end`, `document-idle`)
  - `IMMEDIATE_EVAL` mode preserving REPL return values for plain scripts while sandboxing UserScripts
  - `@require` inlining and `@resource` hydration (`GM_getResourceText` / `GM_getResourceURL`)
  - Full `GM_*` and `GM.*` APIs: `GM_info`, `unsafeWindow`, `GM_addStyle`, `GM_addElement`, `GM_getValue`, `GM_setValue`, `GM_deleteValue`, `GM_listValues`, `GM_addValueChangeListener`, `GM_removeValueChangeListener`, `GM_xmlhttpRequest`, `GM_log`, `GM_openInTab`, `GM_setClipboard`, `GM_registerMenuCommand`, `GM_unregisterMenuCommand`, `GM_notification`
- **Host SPI & Bridge (`com.tzmax.userscript.bridge`)**
  - Clean interfaces (`ScriptValueStore`, `ScriptHttpClient`, `ScriptResourceFetcher`, `ScriptAssetCache`, `ScriptHostActionHandler`, `PageCallbackChannel`)
  - Bidirectional `UserScriptBridgeDispatcher` handling persistent storage sync, cross-origin `GM_xmlhttpRequest` (with `abort` & `@connect` checks), and host actions

## Publishing / Reuse

Configured with `java-library` + `maven-publish` (`com.tzmax.userscript:userscript:0.1.0`):

```bash
./gradlew :userscript:test
./gradlew :userscript:publishToMavenLocal
```

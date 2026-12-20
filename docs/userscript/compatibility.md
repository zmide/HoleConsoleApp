# Compatibility & GM APIs

Hole Console’s built-in UserScript runtime is powered by the standalone `:userscript` engine module, designed for compatibility with the Tampermonkey / Violentmonkey / Greasemonkey ecosystem.

## Supported Metadata Headers (`// ==UserScript==`)

| Directive | Description |
| --- | --- |
| `@name` / `@name:<locale>` | Script display name, with automatic locale resolution based on device language (e.g. `@name:zh-CN`). |
| `@namespace` | Script namespace identifier. |
| `@version` | Script version string. |
| `@description` / `@description:<locale>` | Script description, supporting localized variants. |
| `@author` | Author name. |
| `@homepageURL` / `@homepage` / `@website` | Homepage URL (tapping the author name in the script list opens it directly). |
| `@icon` / `@iconURL` / `@defaulticon` | Script icon URL. |
| `@match` / `@exclude-match` | Chrome / Tampermonkey match and exclude patterns. |
| `@include` / `@exclude` | Greasemonkey-style wildcards, magic `.tld` matching, and `/regex/flags` patterns. |
| `@run-at` | Injection lifecycle: `document-start`, `document-body`, `document-end`, `document-idle`. |
| `@grant` | Permission declarations. If `@grant` is omitted completely, the engine automatically scans for implicit `GM_*` / `GM.*` / `unsafeWindow` usage following Tampermonkey conventions. |
| `@require` | External JS library URLs, fetched and cached in Room and inlined into the sandbox on injection. |
| `@resource` | External text or binary assets (`@resource <name> <url>`) exposed via `GM_getResourceText` / `GM_getResourceURL`. |
| `@connect` | Hostname allowlist for `GM_xmlhttpRequest` (supports `*`, `self`, `localhost`, exact domains, and subdomains). |
| `@noframes` | Runs only in the top-level window (`window.top === window.self`), skipping iframes. |
| `@unwrap` | Unwraps the script body directly without a wrapper function. |
| `@updateURL` / `@downloadURL` / `@supportURL` / `@tag` | Extended metadata tags parsed and preserved. |

## URL Match Rule Syntax

Both the editor’s **URL match / exclude rules** and header `@match` / `@include` / `@exclude` directives support:

| Rule Type | Example | Notes |
| --- | --- | --- |
| Match all pages | `<all_urls>` or `*` | Matches any `http`, `https`, or `file` URL. |
| Chrome `@match` | `https://*.example.com/*` | `*.example.com` matches both the apex domain `example.com` and any subdomain; supports explicit ports or `:*`. |
| Wildcard `@include` | `*://*.github.com/zmide/*` | `*` matches any character sequence. |
| Magic `.tld` | `https://www.google.tld/search*` | Expands automatically to common country and generic top-level domains. |
| JS RegExp | `/^https:\/\/example\.com\/item\/\d+$/i` | Supports standard RegExp flags such as `i`. |
| Legacy regex prefix | `regex:^https://example\.com/.*` | Backward-compatible with legacy Hole Console rules. |

## Injection Lifecycle (`@run-at`) Mechanics

| Timing | Underlying CDP Mechanism | When It Runs |
| --- | --- | --- |
| `document-start` | Persistent session + `Page.addScriptToEvaluateOnNewDocument` | Before the document and page scripts execute, with zero race condition. |
| `document-body` | Persistent session + `Page.addScriptToEvaluateOnNewDocument` | Immediately once `document.body` becomes available. |
| `document-end` | Persistent session + `Page.addScriptToEvaluateOnNewDocument` | On `DOMContentLoaded`. |
| `document-idle` | Monitor polling + `Runtime.evaluate` (or persistent bridged session) | After page load, deduplicated by `(endpoint, target, url, script, updatedAt)`. |

::: tip Zero-race page guards & automatic updates
Scripts registered via `Page.addScriptToEvaluateOnNewDocument` embed a zero-race URL and frame guard inside the page. Whenever you edit a script, refresh its `@require/@resource` cache, or update global URL exclusions, the monitor automatically removes old registrations and installs the latest version.
:::

## `GM_*` & `GM.*` API Matrix

The runtime provides both classic `GM_*` sync/callback APIs and modern Promise-based `GM.*` APIs:

| API (`GM_*` / `GM.*`) | Host Implementation & Behavior |
| --- | --- |
| `GM_info` / `GM.info` | Returns full script metadata, script handler info (`HoleConsole`), and `scriptMetaStr`. |
| `unsafeWindow` | References the page’s real `window` object. |
| `GM_addStyle` / `GM.addStyle` | Appends a `<style>` element to the page and returns the created node. |
| `GM_addElement` / `GM.addElement` | Creates and mounts a DOM element (`(tag, attrs)` or `(parent, tag, attrs)`). |
| `GM_getValue` / `GM.getValue` | Reads script-isolated key/value data from a preloaded snapshot backed by Android Room. |
| `GM_setValue` / `GM.setValue` | Updates the local mirror immediately and syncs asynchronously to Android Room. |
| `GM_deleteValue` / `GM.deleteValue` | Deletes a key and syncs the removal to host storage. |
| `GM_listValues` / `GM.listValues` | Returns all stored keys for the current script. |
| `GM_addValueChangeListener` / `GM_removeValueChangeListener` (and `GM.*`) | Listens for both in-page and cross-tab broadcasted storage changes. |
| `GM_getResourceText` / `GM.getResourceText` | Returns the pre-cached text content of a `@resource`. |
| `GM_getResourceURL` / `GM.getResourceUrl` | Returns a pre-cached Data URL for a `@resource`. |
| `GM_xmlhttpRequest` / `GM.xmlHttpRequest` | Executes real cross-origin HTTP requests via Android host OkHttp with `headers`, `data`, `timeout`, `responseType`, `abort()`, and `@connect` policy enforcement. |
| `GM_setClipboard` / `GM.setClipboard` | Writes text to the Android system clipboard via `ClipboardManager`. |
| `GM_openInTab` / `GM.openInTab` | Opens `http`/`https` links in the system browser via Android `ACTION_VIEW` Intent. |
| `GM_notification` / `GM.notification` | Displays the notification title and message as an Android Toast. |
| `GM_log` / `GM.log` | Logs simultaneously to the page console and Android Logcat (Tag: `UserScriptHost`). |
| `GM_registerMenuCommand` / `GM_unregisterMenuCommand` (and `GM.*`) | Supports menu command registration/unregistration and reverse callback dispatch over the bridge protocol. |

### `@connect` Security Policy

When a script declares at least one `@connect` directive, the host `UserScriptBridgeDispatcher` validates every `GM_xmlhttpRequest` target hostname against the allowlist (supporting `*`, exact domains, subdomains, `self`, and `localhost`). Disallowed requests are rejected and routed to `onerror`.

Want to embed this engine in your own JVM, desktop, or Android project? See [Using the `:userscript` Library](/dev/userscript-library).

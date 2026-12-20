# Overview & How It Works

**Hole Console** is a free, open-source Android app for running **userscripts (`.user.js`)** and debugging **Chrome or in-app WebView pages** right on your phone. You get a desktop-like Tampermonkey workflow, one-tap debugging snippets, and clear local logs—without root and without plugging into a laptop.

## What You Can Do With It

- **Run userscripts on mobile web pages**: Import `.user.js` scripts to tweak page styles, hide clutter, save preferences locally, or fetch cross-origin data.
- **Debug pages on the go—no laptop needed**: Inject mobile debug panels like Eruda or vConsole into Chrome or a debuggable app’s WebView in one tap, or run quick JavaScript checks and inspect their return values.
- **Monitor multiple apps and custom ports at once**: Watch local browsers, debuggable Android apps, and even remote LAN Chrome DevTools ports side by side.
- **Keep sensitive apps completely untouched**: Use app blacklists/whitelists and global URL exclusions (like payment or banking pages) so scripts only run where you want them.

## How It Works

In short, **Hole Console talks to the same Chrome DevTools Protocol (CDP) that desktop Chrome Remote Debugging uses—except everything runs locally on your phone.**

On Android, Chrome, Chromium-based browsers that allow debugging, and apps that call `WebView.setWebContentsDebuggingEnabled(true)` expose a local debug socket named `*_devtools_remote*` (an Abstract Unix Domain Socket).

Hole Console turns that into a smooth, automated 5-step pipeline on your device:

1. **Automatic discovery**:
   - Using built-in **Wireless Debugging ADB (`adbd`)** (no root on Android 11+) or **Shizuku**, Hole Console reads `/proc/net/unix` to discover every `*_devtools_remote*` socket and match it to its app package name.
   - You can also add any local or LAN `host:port` custom DevTools endpoint manually.
2. **Local port forwarding**:
   - Each discovered Unix socket is forwarded to a local loopback port (`127.0.0.1:<random-port>`) directly inside the app—no external binaries or PC required.
3. **Concurrent monitoring & 3-layer filtering**:
   - Every app endpoint and custom port runs in its own coroutine, polling open tabs via CDP (`/json/list`, `/json/version`) and passing them through three filters: **App/Endpoint → Target/WebView → Per-Script Rules**.
4. **Smart compilation & dual-mode injection**:
   - **`document-idle` scripts & plain JS snippets**: Deduplicated per `(endpointId, targetId, url, scriptId, updatedAt)` and executed via `Runtime.evaluate`, preserving return-value previews for plain snippets.
   - **Early-lifecycle scripts (`document-start` / `document-body` / `document-end`) & bridged userscripts**: Maintain a persistent CDP WebSocket session, register zero-race scripts before page code runs via `Page.addScriptToEvaluateOnNewDocument`, and establish a two-way bridge via `Runtime.addBinding` for `GM_*Value`, `GM_xmlhttpRequest`, `GM_setClipboard`, and more.
5. **Local execution logs**:
   - Every automatic and manual run—along with its status, return value, JS error stack, and duration—is saved to an on-device Room database so you can inspect and copy it anytime.

## System Requirements

| Requirement | Details |
| --- | --- |
| **Android version** | Android 7.0 (API 24) or higher (targeted up to Android 15 / API 35) |
| **No-root Wireless ADB** | Android 11 (API 30) or higher, with **Wireless debugging** enabled in Developer options |
| **Shizuku (optional)** | Great for rooted devices (UID 0)—connects immediately with no pairing step |
| **Debuggable target** | Target browsers or apps must expose DevTools debugging (e.g., Chrome, debug builds, or apps enabling WebView debugging), or be added via a custom port |

::: tip Good to know
Hole Console respects Android’s security model. It can only connect to browsers and WebViews that expose debugging; it cannot bypass system restrictions to inject into regular store apps that disable WebView debugging.
:::

Ready to try it? Head over to the [Quick Start](/guide/getting-started) or read [Connecting Your Phone](/guide/connection).

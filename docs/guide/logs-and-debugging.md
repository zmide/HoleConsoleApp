# Logs & Troubleshooting

Hole Console saves a local record of every automatic and manual script run so you can quickly confirm rule matches, inspect return values, or track down JavaScript and connection errors.

## Reading & Filtering Logs

Open the **Logs** (`日志`) tab at the bottom and use the top filter chips to narrow down recent activity:

- **All** (`全部`): Shows recent execution records (the local Room database keeps up to **500** entries automatically; the list shows the latest 300).
- **Success** (`成功`): The script ran cleanly. Plain JS snippets also record their expression return value here.
- **JS Error** (`JS 异常`): An uncaught JavaScript error occurred in the page’s V8 context, including the message, line/column info, or stack trace.
- **Network / Protocol Error** (`通信错误`): Covers CDP protocol errors (`PROTOCOL_ERROR`) and connection/WebSocket failures (`NETWORK_ERROR`).

Tap any entry to open **Execution Details** (`执行详情`):
- Status, script name, millisecond-precision timestamp, and execution time (`ms`)
- Page title and full URL
- Output preview or full error trace
- One-tap **Copy** (`复制`) to share or debug further

Tap **Clear Logs** (`清空日志`) in the top-right corner whenever you want a fresh slate.

## How Manual Injection Behaves

When you tap **Inject** (`注入`) beside a page on the **Monitor** (`监控`) tab:
- **Plain JS snippets** (no `// ==UserScript==` header and no `GM_*` permissions): Executed directly via `Runtime.evaluate` in the page context, preserving DevTools Console-style **return-value previews**—handy for checking `document.cookie`, `window.__STATE__`, or DOM queries.
- **Userscripts**: Automatically run with the full sandbox, `GM_*` / `GM.*` APIs, and cached `@require` / `@resource` assets. If the script uses host-bridged APIs (like `GM_getValue` or `GM_xmlhttpRequest`), Hole Console also sets up a persistent bridge session automatically.

## Troubleshooting Checklist

### 1. My target app doesn’t appear in the live list

Check these 4 things in order:
1. Confirm the channel status at the top shows **ADB Connected** (`ADB 已连接`) or **Shizuku Connected** (`Shizuku 已连接`).
2. Make sure **Auto-discover all debuggable apps & WebViews** (`自动发现本机全部可调试应用与 WebView`) is on and you tapped **Start Auto-Monitor** (`启动全自动监控`).
3. Make sure a web page is actually open inside the target app (many apps don’t create a `webview_devtools_remote_<pid>` socket until a WebView is opened).
4. Confirm the target app supports debugging (Chrome, a debug build, or an app that calls `WebView.setWebContentsDebuggingEnabled(true)`). Standard release apps without WebView debugging enabled cannot be discovered.

### 2. I see the page, but my script isn’t running automatically

Check these 5 things:
1. Make sure the script’s **Enable auto-inject** (`启用自动注入`) switch is turned on.
2. Open the script editor and tap **Match Test** (`匹配测试`) with the exact page URL from the list to confirm whether it matches or hits an exclude rule.
3. Check whether **Target app packages** (`限定生效应用包名`) is restricting the script, or whether the app/URL is blocked by your global [Exclusion Rules & Blacklist / Whitelist](/guide/monitor-and-filters).
4. If the script runs at `document-start`, `document-body`, or `document-end`, it takes effect on the **next reload or navigation**. Refresh the page—or tap **Inject** (`注入`) to trigger it immediately on an already-open tab.
5. If the same URL was already injected without editing the script, deduplication skips duplicate runs; tap **Reset Deduplication** (`重置去重`) to run it again.

### 3. Logs show a `JS Error`

- Tap the log item to read the exact message and line number.
- If a `GM_*` function reports `is not defined`, check that the script header declares the matching `@grant` tag and has a valid `// ==UserScript==` block (see [Compatibility & GM APIs](/userscript/compatibility)).
- If `GM_xmlhttpRequest` fails with a policy rejection, make sure the destination hostname is allowed by a `@connect` rule in the script header.

Still stuck? Check the [FAQ](/faq) for more quick fixes.

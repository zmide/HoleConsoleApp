# Auto-Monitor & Filters

Hole Console’s monitoring engine isolates **every discovered app and custom port in its own concurrent coroutine**. Even if Android 15 freezes a background app, it won’t stall scanning or script injection for your active browser or other open targets.

## Monitor Settings

In the **Auto-Monitor & Injection Strategy** (`全自动监控与注入策略`) section of the **Monitor** (`监控`) tab, you can adjust three toggles:

| Setting | What It Does |
| --- | --- |
| **Auto-discover all debuggable apps & WebViews** (`自动发现本机全部可调试应用与 WebView`) | Scans and forwards all local `*_devtools_remote*` endpoints via Wireless ADB or Shizuku. Turn this off if you only want to monitor manually added custom ports. |
| **Skip invisible or blank placeholder WebViews** (`跳过不可见或空白占位 WebView`) | Reads Android WebView CDP `description` metadata to skip detached, hidden, or zero-sized placeholder WebViews—reducing noise and wasted runs. |
| **Include non-page targets (iframe / service_worker)** (`包含非页面目标`) | By default, only top-level `type == "page"` targets are injected. Enable this if you specifically need to target iframes or Service Workers. |

### Main Controls

- **Start Auto-Monitor / Stop Monitor** (`启动全自动监控` / `停止监控`): Starts or stops the Android foreground service (`MonitorForegroundService`). While running, the persistent notification shows live counts of endpoints, pages, successes, and failures.
- **Reset Deduplication** (`重置去重`): Clears the current session’s deduplication cache so `document-idle` scripts can run again on pages that were already injected earlier.

## Live Endpoint Card Actions

Once monitoring starts, **Live Apps & WebViews** (`实时发现的应用与 WebView`) lists every active endpoint and its open tabs:

- **Exclude / Unexclude App** (`屏蔽应用` / `取消屏蔽`): Block or re-enable an entire app in one tap right from its card—takes effect immediately.
- **Manual Inject** (`注入`): Tap beside any open page to pick any script (including scripts with auto-inject turned off) and run it once on the spot.

## Three-Layer Safety Filters

To make sure scripts never run where they shouldn’t, Hole Console checks every target through three layers in order:

```text
Layer 1: Endpoint / App / Socket filter (Blacklist, Whitelist & Socket exclusions)
   ↓
Layer 2: Target / WebView filter (Page type, Visibility & Global URL exclusions)
   ↓
Layer 3: Per-script conditions (Enabled toggle, Target package filter, URL match & exclude rules)
```

### Layer 1: Exclusion Rules & Blacklist / Whitelist

Tap **Exclusion Rules (N)** (`排除规则 (N)`) on the Monitor tab to manage app-level and global URL protection:

1. **Choose Blacklist or Whitelist mode**:
   - **Blacklist (Exclude apps)** (`黑名单（排除应用）`, default): Monitors all discovered debuggable apps except the ones you block.
   - **Whitelist (Only inject selected apps)** (`白名单（仅注入应用）`): Strictly limits automatic injection to apps you explicitly pick (auto-discovered processes with unknown package names are skipped; custom debug ports you added manually remain active).
2. **Pick from installed apps**:
   - Tap **Pick from Installed Apps** (`从本机应用选择`) to multi-select apps visually. Apps built with `debuggable=true` are labeled `[Debug]` and sorted to the top for quick selection.
3. **Add URL, Socket, or package pattern rules** (supports `*` wildcards and `regex:`):
   - **WebView URL exclusions**: For example `*://*/pay/*` or `https://accounts.example.com/*`. Matching pages are blocked for **every** script—including `document-start` scripts via an in-page guard.
   - **Socket name exclusions**: For example `chrome_devtools_remote` or `webview_devtools_remote_*`, skipping an entire socket directly.
   - **Manual package patterns**: Exact package names or wildcards like `com.example.*`.

### Layer 3: Per-Script Scope

Inside **Edit Script** (`编辑脚本`), each script can also define its own boundaries:
- **Enable auto-inject** (`启用自动注入`): Turn off to keep the script manual-only.
- **Target app packages** (`限定生效应用包名`): Tap **Select Apps** (`选择应用`) or enter comma-separated package names; leave blank to apply to all allowed apps.
- **URL match & exclude rules**: Work together with `@match`, `@include`, `@exclude`, and `@exclude-match` headers inside the script.

Want to verify what ran or diagnose why a script didn’t fire? Continue to [Logs & Troubleshooting](/guide/logs-and-debugging).

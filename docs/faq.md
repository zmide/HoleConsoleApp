# Frequently Asked Questions (FAQ)

Quick, plain-language answers to the most common questions about setting up and using Hole Console.

## Connection & Discovery

### 1. Do I need root to use Hole Console?

**No.** On Android 11 and newer, Hole Console uses built-in **Wireless Debugging ADB** to discover and connect to Chrome and debuggable apps directly on your phone—no root and no computer required.

If your phone is already rooted, you can optionally connect via **Shizuku (UID 0)** to skip wireless pairing altogether. See [Connecting Your Phone](/guide/connection) for step-by-step instructions.

### 2. Why don’t some of my apps show up after I start monitoring?

For security, Android only exposes WebView debugging for apps that explicitly allow it:
- Chrome and Chromium-based browsers with DevTools enabled;
- Development/testing builds compiled with `debuggable=true`;
- Apps that explicitly call `WebView.setWebContentsDebuggingEnabled(true)`.

Standard Play Store release apps with debugging disabled do not create a `webview_devtools_remote_<pid>` socket, so no compliant DevTools client can see them. Also, some apps only create their debugging socket **after** you open a web page inside the app.

### 3. Why recommend Wireless Debugging ADB instead of Shizuku on non-rooted phones?

On non-rooted Android 11–15 phones, Shizuku runs in the `shell` domain (UID 2000 / `u:r:shell:s0`). Because of Android SELinux policies, `shell` may be able to read `/proc/net/unix`, but is typically blocked from calling `connectto` on an app’s `localabstract` socket.

Hole Console’s built-in Wireless ADB client runs through `u:r:adbd:s0`, which can open `localabstract:<socket>` streams reliably without root.

### 4. The pairing code resets every time I switch apps—how do I pair?

Many Android skins immediately cancel the Wireless Debugging pairing session if you leave the **Pair device with pairing code** dialog.

**Fix**: Open Android settings and Hole Console side by side using **Split Screen** or a **Floating Window** so both dialogs stay visible while you type the 6-digit code.

### 5. Do I need to pair again after rebooting or switching Wi-Fi?

**No.** Hole Console saves the ADB key pair locally after your first pairing. Once you turn Wireless debugging back on, simply tap **Auto-connect ADB** (`自动连接 ADB`) and it will find the new port automatically.

---

## Running Scripts & Safety

### 6. Why didn’t my `document-start` script run on a tab that was already open?

`document-start`, `document-body`, and `document-end` scripts register via CDP’s `Page.addScriptToEvaluateOnNewDocument` so they can execute before page code loads. Because of that, they trigger on the **next reload or navigation**.

If you want to run a script immediately on a page that’s already open, tap **Inject** (`注入`) beside that page on the **Monitor** tab.

### 7. How do I re-run a script after editing it—or without editing it?

- **After editing and saving**: The script’s `updatedAt` timestamp changes, so the monitor automatically refreshes its deduplication key and injects/re-registers the updated version.
- **Without editing**: Tap **Reset Deduplication** (`重置去重`) on the **Monitor** tab to let `document-idle` scripts run again on the next poll.

### 8. A remote `@require` or `@resource` file updated—how do I clear its cache?

In the **Scripts** (`脚本`) tab, **long-press** the script and choose **Refresh `@require` / `@resource` cache** (`刷新 @require/@resource 缓存`). Hole Console will download a fresh copy right away.

### 9. How do I keep scripts off banking, payment, or login pages?

You have two layers of protection (see [Auto-Monitor & Filters](/guide/monitor-and-filters)):
- **Global shield**: Tap **Exclusion Rules** (`排除规则`) on the **Monitor** tab to add global URL exclusions (like `*://*/pay/*`), blacklist banking/wallet apps, or switch to **Whitelist mode** so scripts only touch the exact apps you pick.
- **Per-script scope**: Add **Exclude URL rules** (or `@exclude` / `@exclude-match`) inside the script, and optionally lock the script to specific **Target app packages**.

### 10. Does Hole Console upload my scripts or browsing activity to any server?

**Never.** Discovery, matching, storage, and logs run 100% locally on your device. Hole Console only touches the network when you explicitly import a script from a URL, or when a script you installed downloads `@require`/`@resource` assets or calls `GM_xmlhttpRequest`.

---

## Background Stability & Developers

### 11. Will Android kill the monitor while I’m browsing in Chrome?

While active, Hole Console runs an Android foreground service (`MonitorForegroundService`) with a persistent status notification. On phones with aggressive battery optimization, set Hole Console to **Unrestricted battery / Allow background activity** in Android app settings for rock-solid background monitoring.

### 12. Can I reuse the userscript engine in my own project?

Yes! The parser, URL matcher, and JavaScript runtime compiler live in a standalone, zero-Android Kotlin/JVM module. See [Using the `:userscript` Library](/dev/userscript-library) to integrate it into your own CDP, WebView, or desktop project.

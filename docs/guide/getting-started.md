# Quick Start

Follow these 5 simple steps to go from **downloading the APK → pairing Wireless Debugging → importing a script → automatic injection** in about 3–5 minutes.

::: info App interface language note
The Android app’s on-screen buttons currently appear in Simplified Chinese. To make navigation effortless, this guide shows the English meaning alongside the exact button label in parentheses—for example, **Monitor** (`监控`).
:::

## Step 1: Download & Install Hole Console

1. Open [GitHub Releases](https://github.com/zmide/HoleConsoleApp/releases) and download the latest `.apk` file onto your Android phone.
2. Install and open **Hole Console**.
3. On Android 13+, allow **Notifications** when prompted. This lets the background monitor show live counts of discovered endpoints, open pages, and script runs in your notification shade.

## Step 2: Connect Your Phone (No-Root Wireless Debugging)

If you’re on **Android 11 or newer without root**, built-in Wireless Debugging is the easiest way to start:

1. Open your phone’s **Settings → About phone** and tap **Build number** several times to unlock **Developer options**.
2. Go to **Settings → Developer options** and turn on **Wireless debugging** (most phones require Wi-Fi to be connected).
3. Switch to Hole Console’s **Monitor** (`监控`) tab and tap **Wireless Pair** (`无线配对`):
   - Tap **Open Developer Options** (`打开开发者选项`) in the dialog if you want a quick shortcut.
   - **Pro tip**: Use Android **split-screen** or a **floating window** so both Wireless Debugging and Hole Console stay visible at the same time (some phones immediately refresh the pairing code if you leave the pairing screen).
   - In Wireless debugging, tap **Pair device with pairing code**. Hole Console automatically detects the pairing port over mDNS (or you can type it in).
   - Enter the **6-digit pairing code** and tap **Pair** (`配对`).
4. Once paired, Hole Console connects automatically and the status badge turns to **ADB Connected** (`ADB 已连接`).

::: tip You only need to pair once
Hole Console saves your local ADB key pair on the device. Next time you turn Wireless debugging back on or switch Wi-Fi, just tap **Auto-connect ADB** (`自动连接 ADB`)—no pairing code needed.
:::

Have a rooted phone with Shizuku, or want to connect to a custom DevTools port (such as desktop Chrome)? See [Connecting Your Phone](/guide/connection).

## Step 3: Add Your First Script

Open the **Scripts** (`脚本`) tab at the bottom. You can either import an existing userscript or create a quick test snippet:

### Option A: Import a Userscript (`.user.js`)

Tap **Import .user.js** (`导入 .user.js`) in the top-right corner and choose any of the three sources:
- **Local file**: Pick a `.user.js` or `.js` file saved on your phone.
- **Remote URL**: Paste a direct link from GreasyFork or GitHub Raw to download and install automatically.
- **Paste code**: Paste the raw script source directly into the box.

Hole Console automatically reads `// ==UserScript==` headers—name, author, homepage, `@match`/`@include`/`@exclude` rules, and `@run-at` timing—so you don’t have to fill them out by hand.

### Option B: Create a Quick Test Script

Tap the **+** button at the bottom right:
1. Give it a **Name** (`脚本名称`), such as `Hello Injection`.
2. Enter a **URL Match Rule** (`URL 匹配规则`), such as `https://example.com/*` (or `*` to test on any site).
3. Keep **Run Timing** (`注入时机`) on `idle`.
4. Paste this short test snippet into the code box:

```javascript
console.log('[Hole Console] Injected into:', location.href);
document.title = '[Injected] ' + document.title;
'OK: ' + location.href;
```

5. Tap **Match Test** (`匹配测试`) and enter `https://example.com/` to confirm your rule matches, then tap **Save** (`保存`).

## Step 4: Start Auto-Monitor

1. Go back to the **Monitor** (`监控`) tab and make sure **Auto-discover all debuggable apps & WebViews** (`自动发现本机全部可调试应用与 WebView`) is turned on.
2. Tap **Start Auto-Monitor** (`启动全自动监控`).
3. Open Chrome (or a debuggable app) and visit `https://example.com/`.
4. Switch back to Hole Console: you’ll see the discovered app and page under **Live Apps & WebViews** (`实时发现的应用与 WebView`). You can also tap **Inject** (`注入`) beside any page to run a script manually on demand.

## Step 5: Check Your Execution Logs

Switch to the **Logs** (`日志`) tab at the bottom:
- Filter runs with **All / Success / JS Error / Network Error** (`全部 / 成功 / JS 异常 / 通信错误`).
- Tap any log item to inspect the script name, exact timestamp, duration (`ms`), target URL, return value or full error stack, and **Copy** (`复制`) it in one tap.

---

Where to go next:
- [Auto-Monitor & Filters](/guide/monitor-and-filters) — exclude banking apps and payment URLs
- [Import & Write Userscripts](/userscript/guide) — organize groups, refresh cached libraries, and try ready-made examples
- [FAQ](/faq) — quick solutions if an app doesn’t appear or pairing resets

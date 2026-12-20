<div align="center">

[English](README.md) | [简体中文](README.zh-CN.md)

# Hole Console

**Run userscripts (`.user.js`) and debug Chrome & in-app WebView pages right on your Android phone—free & open source.**

No Root · No Laptop · Wireless Auto-Discovery · Tampermonkey-Style Userscripts

[![CI](https://github.com/zmide/HoleConsoleApp/actions/workflows/ci.yml/badge.svg)](https://github.com/zmide/HoleConsoleApp/actions/workflows/ci.yml)
[![Deploy Docs](https://github.com/zmide/HoleConsoleApp/actions/workflows/docs.yml/badge.svg)](https://zmide.github.io/HoleConsoleApp/)
[![Release](https://img.shields.io/github/v/release/zmide/HoleConsoleApp?include_prereleases&label=Release)](https://github.com/zmide/HoleConsoleApp/releases)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)

[Website & Docs](https://zmide.github.io/HoleConsoleApp/) · [3-Minute Quick Start](https://zmide.github.io/HoleConsoleApp/guide/getting-started) · [Download APK](https://github.com/zmide/HoleConsoleApp/releases) · [FAQ](https://zmide.github.io/HoleConsoleApp/faq)

</div>

---

## What Is Hole Console?

**Hole Console** lets you run **userscripts (`.user.js`)** and quick JavaScript debugging snippets on Chrome and debuggable Android app WebViews directly from your phone:

- **No root, no USB cable**: Uses Android 11+ **Wireless Debugging** to automatically find and connect to Chrome and debuggable apps on your phone. Already rooted? Shizuku Root works with zero pairing, and you can also connect to custom local or Wi-Fi DevTools ports.
- **Ready for everyday userscripts**: Import `.user.js` scripts from a local file, a GreasyFork/GitHub link, or pasted code—with built-in support for custom styles, saved preferences, cross-origin requests, and cached external libraries.
- **Automatic or one-tap execution**: Inject scripts automatically before or after a page loads, or tap once to run a snippet on demand (like opening an Eruda mobile DevTools panel).
- **Private & under your control**: Protect banking or payment apps with one-tap blacklists/whitelists and URL exclusions. Everything runs 100% locally on your device, with clean execution logs for every run.

---

## 3-Step Quick Start

1. **Install the APK**: Download the latest APK from [GitHub Releases](https://github.com/zmide/HoleConsoleApp/releases) (supports Android 7.0+; no-root Wireless Debugging requires Android 11+).
2. **Connect Wireless Debugging**: Enable **Wireless debugging** in Android **Developer options**, pair once inside Hole Console’s **Monitor** tab, and tap **Auto-connect ADB** anytime after that.
3. **Import a script & start monitoring**: Import a `.user.js` file or create a quick snippet in the **Scripts** tab, switch back to **Monitor**, and tap **Start Auto-Monitor**—then browse normally.

For step-by-step instructions, read the [Quick Start Guide](https://zmide.github.io/HoleConsoleApp/guide/getting-started).

---

## Documentation

- [Quick Start](https://zmide.github.io/HoleConsoleApp/guide/getting-started) — Install, pair once, and run your first script
- [Connecting Your Phone](https://zmide.github.io/HoleConsoleApp/guide/connection) — No-root Wireless ADB, Shizuku Root, and custom ports
- [Auto-Monitor & Filters](https://zmide.github.io/HoleConsoleApp/guide/monitor-and-filters) — Blacklist/whitelist apps and skip payment URLs
- [Compatibility & GM APIs](https://zmide.github.io/HoleConsoleApp/userscript/compatibility) — Supported metadata headers, match syntax, and `GM_*` APIs
- [FAQ](https://zmide.github.io/HoleConsoleApp/faq) — Missing apps, pairing tips, background stability, and more

---

## Developers & Local Build

The repository contains two Gradle modules and a VitePress documentation site:

- `app/` — Android client app (Kotlin Coroutines + Room + OkHttp + `libadb-android` + Shizuku)
- `userscript/` — Standalone zero-Android Kotlin/JVM UserScript engine (see [userscript/README.md](userscript/README.md) and the [integration guide](https://zmide.github.io/HoleConsoleApp/dev/userscript-library))
- `docs/` — VitePress website & bilingual documentation

```bash
# Run unit tests
./gradlew :userscript:test :app:testDebugUnitTest

# Build Debug APK
./gradlew :app:assembleDebug

# Preview the docs site locally
pnpm --dir docs install && pnpm --dir docs run dev
```

For CI workflows, signed releases, and GitHub Pages deployment, see the [CI/CD & Release Guide](https://zmide.github.io/HoleConsoleApp/dev/ci-and-release).

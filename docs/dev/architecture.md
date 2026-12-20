# Architecture & Local Build

Hole Console uses a clean **two-module Gradle architecture**, completely decoupling the Android app from the framework-agnostic UserScript engine.

## Project Layout

```text
HoleConsoleApp/
├── app/                     # Android client app (com.tzmax.xhole)
│   └── src/main/java/com/tzmax/xhole/
│       ├── core/
│       │   ├── bridge/      # Wireless Debugging ADB (libadb-android), channel coordinator, installed app query
│       │   ├── shizuku/     # Shizuku UserService (AIDL), /proc/net/unix parser, LocalSocket forwarder
│       │   ├── cdp/         # OkHttp CDP client, persistent target sessions, WebView description parser
│       │   ├── monitor/     # Concurrent multi-endpoint monitor engine, 3-layer exclusion evaluator
│       │   ├── matcher/     # URL rule validation & matching wrapper
│       │   └── userscript/  # Android host SPI implementations (Room store/cache, OkHttp, clipboard/Intent)
│       ├── data/            # Room database (Script / Log / CustomEndpoint / Exclusion / Storage / Cache)
│       ├── service/         # Foreground monitor service (MonitorForegroundService)
│       └── ui/              # Monitor / Scripts / Editor / Exclusions / Logs screens
├── userscript/              # Standalone Kotlin/JVM UserScript engine (com.tzmax.userscript:userscript)
│   └── src/main/kotlin/com/tzmax/userscript/
│       ├── model/           # Metadata, run-at lifecycle, permission models
│       ├── parser/          # ==UserScript== metadata parser
│       ├── matcher/         # @match / @include / @exclude / @connect matching & JS RegExp export
│       ├── runtime/         # Zero-race JS sandbox & GM_* / GM.* runtime compiler
│       └── bridge/          # Host SPI interfaces, asset cache resolver, two-way bridge dispatcher
├── docs/                    # VitePress documentation site
└── .github/workflows/       # CI tests, Release packaging, GitHub Pages docs deployment
```

## Tech Stack

- **Language & Build**: Kotlin 2.0.21, Gradle 8.9, AGP 8.7.3, KSP, JDK 17
- **Concurrency**: Kotlin Coroutines + `StateFlow` / `SharedFlow`
- **Persistence**: AndroidX Room (with schema export and legacy script migration)
- **Networking & Protocol**: OkHttp 4 (HTTP + WebSocket CDP), Gson
- **Device Discovery Channels**: `libadb-android` (TLS/SPAKE2 Wireless ADB + mDNS), Shizuku API / Provider (AIDL UserService)
- **UI**: Material Components, ViewBinding, Android 15 Edge-to-Edge support

## Local Development Prerequisites

- **JDK 17** (Temurin 17 or Android Studio’s bundled JBR 17 recommended)
- **Android SDK** (`compileSdk = 35`, `minSdk = 24`)
- **Node.js 22+ & pnpm 10+** (only needed to build or preview the docs site)

## Common Build & Test Commands

### Run All Unit Tests

```bash
./gradlew :userscript:test :app:testDebugUnitTest
```

### Build Debug / Release APKs

```bash
# Build Debug APK (outputs to app/build/outputs/apk/debug/)
./gradlew :app:assembleDebug

# Build Release APK (pass signing properties via environment variables or -P flags to sign)
./gradlew :app:assembleRelease
```

### Build & Publish `:userscript` to Maven Local

```bash
./gradlew :userscript:jar :userscript:sourcesJar
./gradlew :userscript:publishToMavenLocal
```

### Preview the Documentation Site Locally

```bash
pnpm --dir docs install
pnpm --dir docs run dev
```

Build production static assets:

```bash
pnpm --dir docs run build
```

Next steps for contributors:
- [Standalone `:userscript` Library](/dev/userscript-library)
- [CI/CD & Release Guide](/dev/ci-and-release)

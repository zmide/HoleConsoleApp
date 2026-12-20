# 项目架构与本地构建

Hole Console 采用清晰的**双模块 Gradle 工程结构**，将 Android 宿主应用与框架无关的 UserScript 引擎完全解耦。

## 模块划分

```text
HoleConsoleApp/
├── app/                     # Android 客户端应用 (com.tzmax.xhole)
│   └── src/main/java/com/tzmax/xhole/
│       ├── core/
│       │   ├── bridge/      # 无线调试 ADB (libadb-android)、通道协调器、已安装应用查询
│       │   ├── shizuku/     # Shizuku UserService (AIDL)、/proc/net/unix 解析、LocalSocket 转发器
│       │   ├── cdp/         # OkHttp CDP 客户端、持久化目标会话、WebView 描述解析
│       │   ├── monitor/     # 多端并发监控引擎、三层排除规则判定器
│       │   ├── matcher/     # URL 规则校验与匹配封装
│       │   └── userscript/  # Android 宿主 SPI 实现 (Room 存储/缓存、OkHttp、剪贴板/Intent)
│       ├── data/            # Room 数据库 (Script / Log / CustomEndpoint / Exclusion / Storage / Cache)
│       ├── service/         # 前台监控服务 (MonitorForegroundService)
│       └── ui/              # 监控 / 脚本 / 编辑器 / 排除规则 / 日志界面
├── userscript/              # 独立 Kotlin/JVM UserScript 引擎 (com.tzmax.userscript:userscript)
│   └── src/main/kotlin/com/tzmax/userscript/
│       ├── model/           # 元数据、运行周期、权限模型
│       ├── parser/          # ==UserScript== 解析器
│       ├── matcher/         # @match / @include / @exclude / @connect 匹配与 JS RegExp 导出
│       ├── runtime/         # 零竞态 JS 沙箱与 GM_* / GM.* 运行时编译器
│       └── bridge/          # 宿主 SPI 接口、资源缓存解析器、双向桥接分发器
├── docs/                    # VitePress 文档站源码
└── .github/workflows/       # CI 测试、Release 发布、GitHub Pages 文档部署工作流
```

## 技术栈概览

- **语言与构建**：Kotlin 2.0.21、Gradle 8.9、AGP 8.7.3、KSP、JDK 17
- **异步架构**：Kotlin Coroutines + `StateFlow` / `SharedFlow`
- **数据存储**：AndroidX Room（含 Schema 导出与旧版脚本迁移器）
- **网络与协议**：OkHttp 4（HTTP + WebSocket CDP）、Gson
- **设备调试通道**：`libadb-android`（TLS/SPAKE2 无线调试 + mDNS）、Shizuku API / Provider（AIDL UserService）
- **界面**：Material Components、ViewBinding、Android 15 Edge-to-Edge 适配

## 本地开发环境要求

- **JDK 17**（推荐使用 Temurin 17 或 Android Studio 自带 JBR 17）
- **Android SDK**（`compileSdk = 35`，`minSdk = 24`）
- **Node.js 22+ & pnpm 10+**（仅构建或预览文档站时需要）

## 常用构建与测试命令

### 运行全部单元测试

```bash
./gradlew :userscript:test :app:testDebugUnitTest
```

### 编译 Debug / Release APK

```bash
# 编译 Debug APK（输出至 app/build/outputs/apk/debug/）
./gradlew :app:assembleDebug

# 编译 Release APK（若需签名，请通过环境变量或 -P 参数传入签名配置）
./gradlew :app:assembleRelease
```

### 构建并发布 `:userscript` 到本地 Maven

```bash
./gradlew :userscript:jar :userscript:sourcesJar
./gradlew :userscript:publishToMavenLocal
```

### 本地预览文档站

```bash
pnpm --dir docs install
pnpm --dir docs run dev
```

构建生产静态产物：

```bash
pnpm --dir docs run build
```

进一步了解独立引擎集成和自动化发版流程：
- [独立使用 `:userscript` 库](/zh/dev/userscript-library)
- [CI/CD 与版本发布指南](/zh/dev/ci-and-release)

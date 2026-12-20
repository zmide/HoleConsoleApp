# 独立使用 `:userscript` 库

`:userscript` 是从 Hole Console 中抽离出来的**零 Android 依赖、纯 Kotlin/JVM** UserScript 兼容引擎，可用于任意 CDP（Chrome DevTools Protocol）、WebView、Electron/CEF 或桌面浏览器宿主。

## 核心能力

- **元数据解析（`UserScriptParser`）**：完整解析 `// ==UserScript== ... // ==/UserScript==` 头、本地化 `@name:<locale>` / `@description:<locale>`、隐式 `@grant` 扫描，并优雅兼容无元数据头的普通 JS 脚本。
- **URL 与 `@connect` 策略匹配（`UserScriptUrlMatcher` / `ConnectPolicyMatcher`）**：兼容 Chrome `@match`、Greasemonkey `@include` 通配符与 `.tld`、`/regex/flags`，并提供 JS 安全的 `JsRegexSpec` 导出（绝不输出 Java 专属 `\Q...\E`）。
- **JS 运行时编译器（`UserScriptRuntimeCompiler`）**：
  - `NEW_DOCUMENT` 模式：生成带 `@noframes`、URL 守卫与 `@run-at` 调度的零竞态注入脚本。
  - `IMMEDIATE_EVAL` 模式：普通脚本直出以保留 REPL 返回值，UserScript 自动注入完整沙箱。
  - 内联 `@require`、预热 `@resource` 与持久化存储快照，提供完整 `GM_*` / `GM.*` API。
- **宿主 SPI 与双向桥接（`UserScriptBridgeDispatcher`）**：通过干净的接口隔离宿主存储、HTTP 客户端、资源拉取与系统动作。

## 构建与引入

当前模块 Maven 坐标为 `com.tzmax.userscript:userscript:0.1.0`（在 Release 产物中亦会附带 `userscript-<version>.jar` 与源码包）。

从源码发布到本地 Maven 仓库：

```bash
./gradlew :userscript:test
./gradlew :userscript:publishToMavenLocal
```

在你的 Gradle 项目中引入：

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation("com.tzmax.userscript:userscript:0.1.0")
}
```

## 快速代码集成示例

```kotlin
import com.tzmax.userscript.UserScriptEngine
import com.tzmax.userscript.bridge.PageCallbackChannel
import com.tzmax.userscript.model.UserScriptDocument

// 1. 初始化引擎（按需注入你自己的存储、HTTP 客户端和宿主动作实现）
val engine = UserScriptEngine(
    scriptHandlerName = "MyHost",
    scriptHandlerVersion = "1.0.0"
)

// 2. 解析并构造脚本文档
val rawSource = """
    // ==UserScript==
    // @name        Hello Demo
    // @match       https://example.com/*
    // @run-at      document-start
    // @grant       GM_addStyle
    // ==/UserScript==
    GM_addStyle('body { border-top: 4px solid #1e6bf1 !important; }');
""".trimIndent()

val parsed = engine.parse(rawSource)
val doc = UserScriptDocument(id = "demo-1", parsed = parsed)

// 3. 测试 URL 匹配
val matchResult = engine.match(doc, "https://example.com/home")
println("Matched: ${matchResult.matched}, rule=${matchResult.matchedRule}")

// 4. 编译可用于 CDP Page.addScriptToEvaluateOnNewDocument 的注入脚本
val (compiledJs, assets) = engine.compileForNewDocument(doc)

// 5. 为页面会话创建双向桥接分发器
val dispatcher = engine.createBridgeDispatcher(
    pageChannel = PageCallbackChannel { jsExpr ->
        // 通过 CDP Runtime.evaluate 或 WebView.evaluateJavascript 回调页面
        true
    },
    scriptLookup = { id -> if (id == doc.id) doc else null }
)

// 当页面通过 Runtime.bindingCalled 上报 __usBridge 载荷时：
// dispatcher.onBridgeMessage(rawJsonPayload)
```

## 宿主 SPI 接口清单

| 接口 | 用途 |
| --- | --- |
| `ScriptValueStore` | 持久化 `GM_getValue` / `GM_setValue` / `GM_deleteValue` / `GM_listValues` 数据（默认提供内存实现 `InMemoryScriptValueStore`）。 |
| `ScriptHttpClient` | 执行 `GM_xmlhttpRequest` 跨源 HTTP 请求。 |
| `ScriptResourceFetcher` | 下载 `@require` 与 `@resource` 远程资源。 |
| `ScriptAssetCache` | 缓存已下载的 `@require` / `@resource` 内容（默认提供内存实现 `InMemoryScriptAssetCache`）。 |
| `ScriptHostActionHandler` | 处理 `GM_setClipboard`、`GM_openInTab`、`GM_notification`、`GM_log`、菜单注册与执行结果上报。 |
| `PageCallbackChannel` | 宿主向页面执行异步回调 JS 的通道抽象。 |

更多支持的 UserScript 指令与 `GM_*` 行为细节见 [规范与 GM API 兼容列表](/zh/userscript/compatibility)。

# UserScript 规范与 GM API 兼容列表

Hole Console 内置的 UserScript 运行时由独立的 `:userscript` 引擎模块驱动，面向 Tampermonkey / Violentmonkey / Greasemonkey 常见脚本生态设计。

## 支持的元数据头（`// ==UserScript==`）

| 指令 | 说明 |
| --- | --- |
| `@name` / `@name:<locale>` | 脚本名称，支持按系统语言自动解析本地化名称（如 `@name:zh-CN`）。 |
| `@namespace` | 脚本命名空间。 |
| `@version` | 脚本版本号。 |
| `@description` / `@description:<locale>` | 脚本描述，支持本地化。 |
| `@author` | 作者名称。 |
| `@homepageURL` / `@homepage` / `@website` | 脚本/作者主页链接（点击列表中的作者名可直接打开）。 |
| `@icon` / `@iconURL` / `@defaulticon` | 脚本图标地址。 |
| `@match` / `@exclude-match` | Chrome / Tampermonkey 规范匹配与排除规则。 |
| `@include` / `@exclude` | Greasemonkey 风格通配符、`.tld` 魔术顶级域及 `/regex/flags` 规则。 |
| `@run-at` | 注入时机：`document-start`、`document-body`、`document-end`、`document-idle`。 |
| `@grant` | 权限声明；若完全省略 `@grant`，引擎会按 Tampermonkey 惯例自动扫描隐式用到的 `GM_*` / `GM.*` / `unsafeWindow`。 |
| `@require` | 外部依赖脚本 URL，自动拉取并缓存至 Room，注入时内联到沙箱中。 |
| `@resource` | 外部文本或二进制资源声明（`@resource <name> <url>`），供 `GM_getResourceText` / `GM_getResourceURL` 使用。 |
| `@connect` | 允许 `GM_xmlhttpRequest` 访问的域名白名单（支持 `*`、`self`、`localhost`、精确域名与子域名）。 |
| `@noframes` | 仅在顶层窗口（`window.top === window.self`）执行，跳过 iframe。 |
| `@unwrap` | 直接展开脚本体。 |
| `@updateURL` / `@downloadURL` / `@supportURL` / `@tag` | 扩展元信息解析与保留。 |

## URL 匹配规则语法

在编辑器的「URL 匹配规则 / 排除 URL 规则」与脚本头的 `@match` / `@include` / `@exclude` 中，支持以下格式：

| 规则类型 | 示例 | 说明 |
| --- | --- | --- |
| 匹配全部网页 | `<all_urls>` 或 `*` | 匹配任意 `http` / `https`（及 `file`）页面。 |
| Chrome `@match` | `https://*.example.com/*` | `*.example.com` 同时匹配根域 `example.com` 与任意子域；支持指定端口或 `:*`。 |
| 通配符 `@include` | `*://*.github.com/zmide/*` | `*` 匹配任意字符序列。 |
| 魔术 `.tld` | `https://www.google.tld/search*` | 自动扩展匹配常见国家/通用顶级域。 |
| JS 正则 | `/^https:\/\/example\.com\/item\/\d+$/i` | 支持正则标志位（如 `i`）。 |
| 传统正则前缀 | `regex:^https://example\.com/.*` | 兼容旧版 Hole Console 规则格式。 |

## 注入时机（`@run-at`）机制说明

| 时机 | 底层 CDP 机制 | 触发阶段 |
| --- | --- | --- |
| `document-start` | 持久化会话 + `Page.addScriptToEvaluateOnNewDocument` | 页面文档与页面脚本执行之前，零竞态。 |
| `document-body` | 持久化会话 + `Page.addScriptToEvaluateOnNewDocument` | 等待 `document.body` 出现后立即执行。 |
| `document-end` | 持久化会话 + `Page.addScriptToEvaluateOnNewDocument` | `DOMContentLoaded` 触发时执行。 |
| `document-idle` | 默认监控轮询 + `Runtime.evaluate`（或持久化桥接会话） | 页面加载完成后按 `(endpoint, target, url, script, updatedAt)` 去重执行。 |

::: tip 页面守卫与同步更新
采用 `Page.addScriptToEvaluateOnNewDocument` 注册的脚本会在页面内嵌零竞态 URL/Frame 守卫；当你修改脚本内容、刷新 `@require/@resource` 缓存或调整全局 URL 排除规则时，监控引擎会自动移除旧注册并重新下发最新版本。
:::

## `GM_*` 与 `GM.*` API 兼容表

引擎同时提供传统 `GM_*` 同步/回调风格与现代 `GM.*` Promise 风格 API：

| API（`GM_*` / `GM.*`） | 宿主实现与行为说明 |
| --- | --- |
| `GM_info` / `GM.info` | 返回完整脚本元数据、脚本处理器信息（`HoleConsole`）与 `scriptMetaStr`。 |
| `unsafeWindow` | 指向页面真实 `window` 对象。 |
| `GM_addStyle` / `GM.addStyle` | 向页面插入 `<style>` 元素并返回该节点。 |
| `GM_addElement` / `GM.addElement` | 创建并挂载指定 DOM 元素（支持 `tag, attrs` 或 `parent, tag, attrs`）。 |
| `GM_getValue` / `GM.getValue` | 从预热快照与 Room 持久化存储中读取脚本隔离键值。 |
| `GM_setValue` / `GM.setValue` | 写入本地镜像并异步同步到 Android Room 数据库。 |
| `GM_deleteValue` / `GM.deleteValue` | 删除指定键并同步到宿主存储。 |
| `GM_listValues` / `GM.listValues` | 返回当前脚本已存储的所有键名列表。 |
| `GM_addValueChangeListener` / `GM_removeValueChangeListener`（及 `GM.*`） | 监听本页及远程广播的存储值变更事件。 |
| `GM_getResourceText` / `GM.getResourceText` | 读取预缓存的 `@resource` 文本内容。 |
| `GM_getResourceURL` / `GM.getResourceUrl` | 返回预缓存的 `@resource` Data URL。 |
| `GM_xmlhttpRequest` / `GM.xmlHttpRequest` | 通过 Android 宿主 OkHttp 发起真正的跨源 HTTP 请求，支持 `headers`、`data`、`timeout`、`responseType`、`abort()` 与 `@connect` 策略校验。 |
| `GM_setClipboard` / `GM.setClipboard` | 调用 Android `ClipboardManager` 写入系统剪贴板。 |
| `GM_openInTab` / `GM.openInTab` | 通过 Android `ACTION_VIEW` Intent 在系统浏览器中打开 `http/https` 链接。 |
| `GM_notification` / `GM.notification` | 在 Android 端以 Toast 展示脚本通知标题与内容。 |
| `GM_log` / `GM.log` | 同时输出到页面控制台与 Android Logcat（Tag: `UserScriptHost`）。 |
| `GM_registerMenuCommand` / `GM_unregisterMenuCommand`（及 `GM.*`） | 在桥接协议层完成菜单命令注册/注销与反向回调通道支持。 |

### `@connect` 安全策略

当脚本声明了至少一条 `@connect` 规则时，宿主 `UserScriptBridgeDispatcher` 会严格校验每次 `GM_xmlhttpRequest` 的目标主机名是否命中声明规则（支持 `*`、精确域名、子域名、`self` 同源与 `localhost`）；若未命中，请求会被拦截并触发 `onerror` 回调。

想把这套引擎直接集成到自己的 JVM / 桌面 / Android 项目？查看 [独立使用 `:userscript` 库](/zh/dev/userscript-library)。

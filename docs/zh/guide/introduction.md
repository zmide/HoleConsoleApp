# 项目简介与原理

**Hole Console** 是一款专为 Android 手机设计的**油猴脚本（`.user.js`）运行与网页调试工具**。它能帮你直接连接手机上的 Chrome 浏览器和可调试 App 里的网页，不用连电脑、也不用 Root，就能像电脑端 Tampermonkey 一样自动运行脚本、随手注入调试工具、查看清晰的执行日志。

## 你能用它做什么？

- **在手机浏览器和 App 网页里跑油猴脚本**：导入现成的 `.user.js` 脚本，自动修改网页样式、隐藏干扰元素、记住本地配置或发起跨域请求。
- **不带电脑也能调试手机网页**：随时向 Chrome 或混合 App 的 WebView 页面一键注入 Eruda、vConsole 等调试面板，或者随手执行一段 JavaScript 看返回值。
- **同时盯住多个 App 和自定义端口**：不管是手机本地打开的多个可调试应用，还是局域网里的远程调试端口，都能同时自动监控。
- **只在你允许的地方生效**：用黑白名单一键屏蔽敏感 App、排除支付或登录网址，安心用不误伤。

## 它是怎么工作的？

用一句话概括：**Hole Console 借用了 Android 系统本来就为开发者提供的网页调试接口（Chrome DevTools Protocol，简称 CDP）**。

在 Android 上，支持调试的 Chrome、部分 Chromium 内核浏览器，以及开启了 `WebView.setWebContentsDebuggingEnabled(true)` 的应用，会在系统内部提供一个名为 `*_devtools_remote*` 的本地调试接口（抽象 Unix 域套接字）。

Hole Console 把整个过程打包成了 5 个自动化步骤，全部在你的手机本地完成：

1. **自动发现可调试页面**：
   - 优先通过内置的 **无线调试 ADB（`adbd`）**（Android 11+ 免 Root）或 **Shizuku** 扫描 `/proc/net/unix`，自动找出本机所有 `*_devtools_remote*` 接口和对应的应用包名。
   - 同时支持手动添加任意本机或局域网的 `host:port` 自定义调试端口。
2. **本地端口转发**：
   - 把这些内部调试接口自动转发到手机本机的回环地址（`127.0.0.1:<随机端口>`），不需要额外安装命令行工具。
3. **多端并发监控与三层过滤**：
   - 为每个应用或端口分配独立协程，互不卡顿；发现网页后依次通过「应用/端点过滤 -> 页面过滤 -> 脚本规则过滤」三道检查。
4. **智能编译与双模式注入**：
   - **页面加载后运行的脚本（`document-idle`）与普通代码片段**：自动去重（按端点、页面、网址、脚本与更新时间）后直接执行，普通代码还能保留返回值预览。
   - **页面加载前就需要生效的脚本（`document-start` / `document-body` / `document-end`）或使用宿主能力的油猴脚本**：建立持久连接，在页面自身脚本运行前提前注册（`Page.addScriptToEvaluateOnNewDocument`），并通过双向通信桥（`Runtime.addBinding`）支撑 `GM_*Value`、`GM_xmlhttpRequest`、`GM_setClipboard` 等能力。
5. **本地日志记录**：
   - 每次自动或手动执行的结果、返回值、报错堆栈与耗时都会存进本机 Room 数据库，随时在「日志」页筛选和复制。

## 系统与环境要求

| 项目 | 说明 |
| --- | --- |
| **Android 系统版本** | Android 7.0（API 24）及以上（已适配至 Android 15 / API 35） |
| **免 Root 无线调试通道** | Android 11（API 30）及以上，需要在手机「开发者选项」中开启「无线调试」 |
| **Shizuku 通道（可选）** | 适合已 Root（UID 0）的设备，免去无线配对步骤 |
| **目标应用前提** | 浏览器或 App 本身需要允许网页调试（如 Chrome、开发/测试包，或显式开启 WebView 调试的应用），或者通过自定义端口接入 |

::: tip 温馨提示
Hole Console 严格遵守 Android 系统的安全边界，只能连接系统允许调试的浏览器和 WebView，无法绕过系统限制去注入未开启调试的普通商店版 App。
:::

准备好试试了吗？继续阅读 [3 分钟快速上手](/zh/guide/getting-started) 或查看 [连接手机方式](/zh/guide/connection)。

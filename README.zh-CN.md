<div align="center">

[English](README.md) | [简体中文](README.zh-CN.md)

# Hole Console

**在 Android 手机上运行油猴脚本（`.user.js`）、随时调试网页与 App 的免费开源工具**

免 Root · 不用连电脑 · 无线自动发现浏览器与 WebView · 完整油猴支持

[![CI](https://github.com/zmide/HoleConsoleApp/actions/workflows/ci.yml/badge.svg)](https://github.com/zmide/HoleConsoleApp/actions/workflows/ci.yml)
[![Deploy Docs](https://github.com/zmide/HoleConsoleApp/actions/workflows/docs.yml/badge.svg)](https://zmide.github.io/HoleConsoleApp/zh/)
[![Release](https://img.shields.io/github/v/release/zmide/HoleConsoleApp?include_prereleases&label=Release)](https://github.com/zmide/HoleConsoleApp/releases)
[![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)

[项目官网与文档](https://zmide.github.io/HoleConsoleApp/zh/) · [3 分钟上手](https://zmide.github.io/HoleConsoleApp/zh/guide/getting-started) · [下载 APK](https://github.com/zmide/HoleConsoleApp/releases) · [常见问题](https://zmide.github.io/HoleConsoleApp/zh/faq)

</div>

---

## 这是什么？

**Hole Console** 让你直接在 Android 手机上给 Chrome 浏览器和可调试 App 里的网页运行 **油猴脚本（`.user.js`）** 或自定义调试代码：

- **不用 Root，也不用连电脑**：用系统自带的「无线调试」（Android 11+）就能自动发现并连接本机可调试的浏览器与 App 网页；已 Root 设备也支持 Shizuku 免配对直连，还能手动添加本机或局域网自定义调试端口。
- **直接用现成油猴脚本**：支持本地 `.user.js` 文件、GreasyFork / GitHub 链接或粘贴代码一键导入；开箱支持修改样式、本地保存设置、跨域请求和外部依赖缓存。
- **打开网页自动生效**：支持页面加载前/后自动注入，也可以随时点一下手动执行单段 JS（比如一键弹出 Eruda 手机端调试面板）。
- **本地运行，范围完全可控**：支持 App 黑白名单、一键屏蔽敏感应用、排除支付等指定网址；所有数据与执行日志 100% 留在你的手机本地。

---

## 三步上手

1. **下载安装**：前往 [GitHub Releases](https://github.com/zmide/HoleConsoleApp/releases) 下载最新 APK 并安装（支持 Android 7.0+，免 Root 无线调试需 Android 11+）。
2. **连接无线调试**：在手机「开发者选项」中打开 **无线调试**，回到 Hole Console **「监控」** 页完成一次配对；以后每次只需点击 **「自动连接 ADB」**。
3. **导入脚本并开始**：在 **「脚本」** 页导入 `.user.js` 或新建脚本，切回 **「监控」** 页点击 **「启动全自动监控」**，之后照常浏览网页即可自动生效。

详细步骤请查看 [快速上手指南](https://zmide.github.io/HoleConsoleApp/zh/guide/getting-started)。

---

## 常用文档

- [快速上手](https://zmide.github.io/HoleConsoleApp/zh/guide/getting-started) — 安装、首次无线配对到跑通第一条脚本
- [连接手机方式](https://zmide.github.io/HoleConsoleApp/zh/guide/connection) — 免 Root 无线调试、Shizuku 与自定义端口
- [自动监控与过滤规则](https://zmide.github.io/HoleConsoleApp/zh/guide/monitor-and-filters) — 应用黑白名单与排除敏感网页
- [规范与 GM API 兼容列表](https://zmide.github.io/HoleConsoleApp/zh/userscript/compatibility) — 支持的元数据、匹配语法与 `GM_*` 接口
- [常见问题 (FAQ)](https://zmide.github.io/HoleConsoleApp/zh/faq) — 找不到 App、配对失效、后台保活等解答

---

## 开发者与本地构建

项目拆分为两个 Gradle 模块和一个文档站目录：

- `app/` — Android 客户端（Kotlin 协程 + Room + OkHttp + `libadb-android` + Shizuku）
- `userscript/` — 零 Android 依赖的纯 Kotlin/JVM UserScript 引擎（见 [userscript/README.md](userscript/README.md) 与 [独立集成文档](https://zmide.github.io/HoleConsoleApp/zh/dev/userscript-library)）
- `docs/` — VitePress 双语项目官网与文档站

```bash
# 运行单元测试
./gradlew :userscript:test :app:testDebugUnitTest

# 编译 Debug APK
./gradlew :app:assembleDebug

# 本地预览官网与文档站
pnpm --dir docs install && pnpm --dir docs run dev
```

CI 构建、签名发版与 GitHub Pages 部署说明见 [CI/CD 与版本发布指南](https://zmide.github.io/HoleConsoleApp/zh/dev/ci-and-release)。

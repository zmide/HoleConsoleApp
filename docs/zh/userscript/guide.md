# 编写与导入脚本

Hole Console 同时支持**随手写的普通 JavaScript 代码**和标准的 **油猴脚本（UserScript，`.user.js`）**。不管你是直接安装现成脚本，还是自己写一段调试小工具，都能快速上手。

## 导入油猴脚本的 3 种方式

切到底部 **「脚本」** 标签页，点击右上角 **「导入 .user.js」**：

1. **从本地文件导入（`.user.js` / `.js`）**：从手机文件管理器选中脚本文件，自动识别脚本信息并保存。
2. **从远程 URL 安装（GreasyFork / Raw）**：粘贴脚本直链（如 `https://greasyfork.org/scripts/.../code/script.user.js` 或 GitHub Raw 链接），应用会自动下载、解析并保存。
3. **粘贴 UserScript 源码导入**：把复制好的脚本源码直接贴进弹窗，一键解析保存。

::: tip 在编辑器里粘贴也会自动识别
新建脚本时，只要把包含 `// ==UserScript== ... // ==/UserScript==` 头部的代码直接粘贴进代码框，编辑器就会自动帮你填好脚本名称、URL 匹配/排除规则与 `@run-at` 运行时机。之后改动了头部信息，也可以随时点 **「识别 UserScript 头」** 重新同步。
:::

## 管理与整理脚本

- **按分组筛选**：可以给脚本分类（比如 `默认分组`、`调试工具`），在列表顶部点一下分组标签就能快速筛出同类脚本。
- **一键启停自动注入**：每条脚本右侧都有独立开关，关掉后不会自动触发，但依然可以在「监控」页随时点击 **「注入」** 手动执行一次。
- **长按更多操作**：在脚本列表中长按任意一条脚本，可以使用：
  - **编辑脚本**
  - **复制脚本**
  - **刷新 `@require` / `@resource` 缓存**（当脚本引用了外部依赖库或资源时显示）
  - **清空 GM 存储数据**（当脚本使用过 `GM_setValue` 保存本地数据时显示）
  - **删除脚本**

## 编辑器各项设置说明

打开 **「编辑脚本」** 页面，各项配置的作用如下：

| 配置项 | 说明 |
| --- | --- |
| **脚本名称** | 显示在脚本列表和执行日志里的名称。 |
| **脚本分组** | 下拉选择已有分组，或直接输入新分组名称。 |
| **启用自动注入** | 控制开启全自动监控时，是否自动匹配并运行这条脚本。 |
| **注入时机 (`@run-at`)** | 可选 `idle`（`document-idle`）、`start`（`document-start`）、`body`（`document-body`）、`end`（`document-end`）。 |
| **URL 匹配规则** | 每行写一条，支持 `@match`、`*` 通配符、`<all_urls>`、`/regex/flags` 或 `regex:`，输入时会实时校验语法。 |
| **排除 URL 规则** | 选填，每行一条；命中排除规则的网页绝不会执行此脚本。 |
| **限定生效应用包名** | 留空表示对所有允许的应用都生效；点 **「选择应用」** 可把脚本限定在指定浏览器或 App 中运行。 |
| **匹配测试** | 随便填一个网址，立刻告诉你规则是否命中、具体命中了哪一条匹配或排除规则。 |

## 两个拿来就能用的示例

### 示例 1：普通 JS 调试片段（一键弹出 Eruda 调试面板）

不需要写 `// ==UserScript==` 头，适合平时关掉自动注入、需要调试时在「监控」页点一下 **「注入」** 手动运行，返回值还会直接显示在日志里：

```javascript
(() => {
  if (window.__erudaLoaded) return 'eruda already loaded';
  const s = document.createElement('script');
  s.src = 'https://cdn.jsdelivr.net/npm/eruda';
  s.onload = () => {
    window.eruda.init();
    window.__erudaLoaded = true;
  };
  document.head.appendChild(s);
  return 'loading eruda...';
})();
```

### 示例 2：标准油猴脚本（改样式 + 本地保存计数 + 跨域请求）

```javascript
// ==UserScript==
// @name         示例增强脚本
// @namespace    https://github.com/zmide/HoleConsoleApp
// @version      1.0.0
// @description  演示 GM_addStyle、GM_getValue/GM_setValue 与 GM_xmlhttpRequest
// @author       HoleConsole
// @match        https://*.example.com/*
// @exclude      https://*.example.com/login*
// @run-at       document-end
// @grant        GM_addStyle
// @grant        GM_getValue
// @grant        GM_setValue
// @grant        GM_xmlhttpRequest
// @grant        GM_notification
// @connect      httpbin.org
// ==/UserScript==

(function () {
  'use strict';

  // 1. 注入自定义 CSS
  GM_addStyle(`
    body::after {
      content: "Hole Console Active";
      position: fixed;
      right: 12px;
      bottom: 12px;
      padding: 4px 10px;
      font-size: 12px;
      color: #fff;
      background: #1e6bf1;
      border-radius: 6px;
      z-index: 999999;
    }
  `);

  // 2. 跨页面持久化存储（由手机本地 Room 数据库保存）
  const visits = Number(GM_getValue('visit_count', 0)) + 1;
  GM_setValue('visit_count', visits);
  console.log('[示例增强脚本] 访问次数:', visits);

  // 3. 通过宿主 OkHttp 发起跨域请求（受 @connect 规则校验）
  GM_xmlhttpRequest({
    method: 'GET',
    url: 'https://httpbin.org/get',
    onload(resp) {
      console.log('跨域响应状态:', resp.status);
      GM_notification({
        title: 'Hole Console',
        text: `已访问 ${visits} 次，状态码 ${resp.status}`
      });
    },
    onerror(err) {
      console.error('跨域请求失败:', err);
    }
  });
})();
```

想了解所有支持的元数据标签、匹配语法和 `GM_*` 能力，请继续查看 [规范与 GM API 兼容列表](/zh/userscript/compatibility)。

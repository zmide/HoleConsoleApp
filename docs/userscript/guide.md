# Import & Write Scripts

Hole Console handles both **plain JavaScript debugging snippets** and full **UserScripts (`.user.js`)** side by side—whether you’re installing a favorite script from GreasyFork or typing a 5-line inspection helper on the go.

## Three Ways to Import a Userscript

Go to the **Scripts** (`脚本`) tab and tap **Import .user.js** (`导入 .user.js`) in the top-right corner:

1. **From a local file (`.user.js` / `.js`)**: Pick a script file from your phone’s storage; metadata is parsed and saved automatically.
2. **From a remote URL (GreasyFork / Raw)**: Paste a direct download link (such as `https://greasyfork.org/scripts/.../code/script.user.js` or a GitHub Raw URL) to fetch, parse, and save in one tap.
3. **Paste source code**: Paste the full userscript text directly into the import dialog.

::: tip Auto-detection inside the editor
If you create a blank script and paste code containing a `// ==UserScript== ... // ==/UserScript==` block, the editor automatically populates the script name, URL match/exclude rules, and `@run-at` timing. After editing header tags later, tap **Parse UserScript Header** (`识别 UserScript 头`) anytime to re-sync.
:::

## Organizing & Managing Scripts

- **Group filtering**: Assign scripts to groups (e.g., `Default` / `Debug Tools`) and filter them quickly using the chips at the top of the list.
- **Quick auto-inject toggle**: Toggle any script on or off with its right-hand switch. Paused scripts won’t auto-run, yet you can still run them anytime via manual **Inject** (`注入`) on the **Monitor** tab.
- **Long-press menu**: Long-press any script in the list to:
  - **Edit script** (`编辑脚本`)
  - **Duplicate script** (`复制脚本`)
  - **Refresh `@require` / `@resource` cache** (`刷新 @require/@resource 缓存`, shown when the script declares external dependencies)
  - **Clear GM storage data** (`清空 GM 存储数据`, shown when the script has saved `GM_setValue` data)
  - **Delete script** (`删除脚本`)

## Script Editor Fields

| Field | Description |
| --- | --- |
| **Script name** (`脚本名称`) | Friendly display name shown in the script list and execution logs. |
| **Script group** (`脚本分组`) | Pick an existing group or type a new group name. |
| **Enable auto-inject** (`启用自动注入`) | Controls whether Auto-Monitor matches and runs this script automatically. |
| **Run timing (`@run-at`)** (`注入时机`) | Supports `idle` (`document-idle`), `start` (`document-start`), `body` (`document-body`), and `end` (`document-end`). |
| **URL match rules** (`URL 匹配规则`) | One rule per line. Supports `@match`, `*` wildcards, `<all_urls>`, `/regex/flags`, and `regex:` with live syntax validation. |
| **Exclude URL rules** (`排除 URL 规则`) | Optional, one rule per line. Matching pages are always skipped. |
| **Target app packages** (`限定生效应用包名`) | Leave empty to run across all allowed apps, or tap **Select Apps** (`选择应用`) to restrict the script to specific browsers or apps. |
| **Match test** (`匹配测试`) | Enter any sample URL to immediately see whether the script matches and which match/exclude rule triggered. |

## Ready-to-Use Examples

### Example 1: Plain JS Snippet (One-Tap Eruda Mobile DevTools)

No `// ==UserScript==` header needed. Great to keep auto-inject turned off and trigger manually via **Inject** (`注入`) whenever you need a mobile console—return values appear right in the logs:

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

### Example 2: Full Userscript (Custom CSS + Local Storage + Cross-Origin Request)

```javascript
// ==UserScript==
// @name         Demo Page Enhancer
// @namespace    https://github.com/zmide/HoleConsoleApp
// @version      1.0.0
// @description  Demonstrates GM_addStyle, GM_getValue/GM_setValue, and GM_xmlhttpRequest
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

  // 1. Inject custom CSS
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

  // 2. Persistent storage across pages (backed by Android Room)
  const visits = Number(GM_getValue('visit_count', 0)) + 1;
  GM_setValue('visit_count', visits);
  console.log('[Demo Page Enhancer] Visits:', visits);

  // 3. Cross-origin request via host OkHttp (validated against @connect)
  GM_xmlhttpRequest({
    method: 'GET',
    url: 'https://httpbin.org/get',
    onload(resp) {
      console.log('Cross-origin status:', resp.status);
      GM_notification({
        title: 'Hole Console',
        text: `Visit #${visits} · HTTP ${resp.status}`
      });
    },
    onerror(err) {
      console.error('Request failed:', err);
    }
  });
})();
```

See the full list of supported headers, match syntax, and `GM_*` APIs in [Compatibility & GM APIs](/userscript/compatibility).

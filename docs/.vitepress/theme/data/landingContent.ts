import type { LandingCopy } from './landingTypes'

export const landingContent: Record<'en' | 'zh', LandingCopy> = {
  en: {
    hero: {
      badge: 'Android 7–15 · Free & Open Source',
      titleLine1Prefix: 'Run userscripts on ',
      titleHighlight: 'Android.',
      titleLine2: 'Debug any web page—no laptop.',
      subtitle:
        'Use Android’s built-in Wireless Debugging to run .user.js scripts and inspect Chrome or in-app WebView pages right on your phone. No root. No USB cable.',
      primaryCta: 'Download APK',
      secondaryCta: '3-Minute Guide',
      githubCta: 'GitHub',
      footnote: 'Free · Open source · No root needed · Runs 100% locally on your device'
    },

    preview: {
      appName: 'Hole Console',
      connectedPill: 'Wireless ADB Ready',
      bannerTitle: 'Auto-Monitor Active',
      bannerSubPrefix: 'Found ',
      bannerSubMid: ' apps · ',
      bannerSubSuffix: ' runs today',
      runningBadge: 'Live',
      injectHint: 'Tap Run to try a one-click script injection',
      injectButton: 'Run',
      injectedToastPrefix: 'Injected into ',
      injectedToastSuffix: '',
      scriptsHint: 'Toggle scripts on or off at any time',
      scriptOnSuffix: ' turned on',
      scriptOffSuffix: ' paused',
      logsHint: 'Every automatic and manual run is recorded locally',
      tabs: {
        monitor: 'Monitor',
        scripts: 'Scripts',
        logs: 'Logs'
      },
      apps: [
        {
          name: 'Chrome',
          url: 'https://news.ycombinator.com/',
          tag: 'Browser'
        },
        {
          name: 'ShopApp (Debug)',
          url: 'https://m.shop.example/cart',
          tag: 'WebView'
        }
      ],
      initialScripts: [
        {
          id: 'clean-reader',
          name: 'Clean Reader Mode',
          desc: 'Hides sticky banners and annoying popups',
          tag: 'Auto',
          enabled: true
        },
        {
          id: 'eruda-console',
          name: 'Eruda DevTools',
          desc: 'Opens an on-screen console & network panel',
          tag: 'Debug',
          enabled: true
        },
        {
          id: 'night-css',
          name: 'Soft Dark Theme',
          desc: 'Applies dark styles to bright mobile sites',
          tag: 'Style',
          enabled: false
        }
      ],
      initialLogs: [
        {
          id: 'log-1',
          ok: true,
          statusLabel: 'OK',
          script: 'Clean Reader Mode',
          page: 'Chrome',
          time: '2m ago · 9ms'
        },
        {
          id: 'log-2',
          ok: true,
          statusLabel: 'OK',
          script: 'Eruda DevTools',
          page: 'ShopApp (Debug)',
          time: '5m ago · 14ms'
        }
      ]
    },

    stats: [
      { value: 'Android 7–15', label: 'Broad device support' },
      { value: 'No Root', label: 'Built-in Wireless ADB' },
      { value: '100% Local', label: 'Nothing leaves your phone' },
      { value: 'GM_* APIs', label: 'Ready for .user.js scripts' },
      { value: 'Open Source', label: 'Free & inspectable on GitHub' }
    ],

    interlude: {
      painLines: [
        'Desktop DevTools needs a laptop and a USB cable.',
        'Mobile browsers lock out your favorite userscripts.',
        'Inspecting an app’s WebView on the go shouldn’t be this hard.'
      ],
      punchline: 'There’s a better way.'
    },

    showcases: {
      discovery: {
        badge: 'Wireless Auto-Discovery',
        title: 'Find open pages automatically—no root, no cable',
        description:
          'Pair once with Android 11+ Wireless Debugging and Hole Console automatically discovers Chrome and debuggable apps on your phone. Already rooted or testing over Wi-Fi? Shizuku Root and custom ports work too.',
        bullets: [
          'Built-in Wireless ADB pairing—no PC or extra command-line tools',
          'Auto-discovers Chrome and debuggable in-app WebView tabs in real time',
          'Also supports Shizuku Root (no pairing) and custom local or LAN ports'
        ],
        diagramCenter: 'Hole Console',
        diagramCenterSub: 'On-Device Discovery Hub',
        nodes: [
          {
            title: 'Wireless Debugging',
            sub: 'Android 11+ · No root needed',
            active: true
          },
          {
            title: 'Shizuku Root',
            sub: 'Instant connect on rooted phones'
          },
          {
            title: 'Custom Debug Ports',
            sub: 'Connect any local or Wi-Fi DevTools port'
          }
        ]
      },

      scripts: {
        badge: 'Effortless Userscripts',
        title: 'Import .user.js scripts in seconds',
        description:
          'Bring the scripts you already love from GreasyFork or write a quick debugging snippet on the spot. Hole Console reads script headers automatically and runs common Tampermonkey features out of the box.',
        bullets: [
          'Import from a local file, a GreasyFork/GitHub link, or pasted code',
          'Automatically reads @match rules, run timing, and external libraries',
          'Supports custom CSS, saved preferences, cross-site requests, and alerts'
        ],
        cardTitle: 'Import a Script',
        cardSubtitle: 'Pick whichever way is fastest for you',
        importTabs: [
          {
            id: 'file',
            label: 'Local File',
            sampleLabel: 'Selected file',
            sampleValue: 'clean-reader.user.js',
            hint: 'Choose any .user.js or .js file from your phone—title and site rules fill in automatically.'
          },
          {
            id: 'url',
            label: 'From URL',
            sampleLabel: 'Direct link',
            sampleValue: 'https://greasyfork.org/scripts/.../code/script.user.js',
            hint: 'Paste a GreasyFork or GitHub Raw URL to fetch, parse, and save in one tap.'
          },
          {
            id: 'paste',
            label: 'Paste Code',
            sampleLabel: 'Quick snippet',
            sampleValue: '// ==UserScript==  @name Clean Reader Mode ...',
            hint: 'Drop in full userscripts or plain JavaScript snippets—test URL matching before saving.'
          }
        ]
      },

      control: {
        badge: 'Stay in Control',
        title: 'Choose where scripts run, and see every result',
        description:
          'Keep banking, payment, and personal apps completely untouched. Use simple blacklist or whitelist rules, and check clean local logs whenever you want to verify what ran or why a script threw an error.',
        bullets: [
          'One-tap app blacklist or whitelist—plus URL rules to skip payment pages',
          'Runs quietly in the background and skips hidden, blank WebViews',
          'Clear local logs show return values, timing, and full error details'
        ],
        cardTitle: 'App & Page Shield',
        modeBlacklist: 'Blacklist',
        modeWhitelist: 'Whitelist',
        shieldRows: [
          {
            id: 'shield-bank',
            app: 'Banking & Wallet Apps',
            rule: 'Excluded app · Never injected',
            blocked: true
          },
          {
            id: 'shield-pay',
            app: 'Checkout & Payment Pages',
            rule: '*://*/pay/* · Global URL rule',
            blocked: true
          },
          {
            id: 'shield-chrome',
            app: 'Chrome & Debug Apps',
            rule: 'Allowed · Auto-inject ready',
            blocked: false
          }
        ],
        blockedLabel: 'Protected',
        allowedLabel: 'Active',
        logTitle: 'Recent Runs'
      }
    },

    gallery: {
      badge: 'Real App Screens',
      title: 'Built for one-handed phone debugging',
      subtitle:
        'Actual Android screenshots captured directly from Hole Console—automatically matching your light or dark theme.',
      zoomHint: 'Click any screen to enlarge',
      closeLabel: 'Close',
      screens: [
        {
          id: 'monitor-top',
          shortTab: 'Connect',
          title: 'Wireless Bridge & Monitor',
          caption: 'One-tap Wireless ADB or Shizuku connect, auto-discovery toggle, and exclusion rules.'
        },
        {
          id: 'monitor-live',
          shortTab: 'Live Apps',
          title: 'Live Discovered Pages',
          caption: 'See every Chrome tab and app WebView in real time, with one-tap inject or app mute.'
        },
        {
          id: 'editor',
          shortTab: 'Editor',
          title: 'Userscript Editor',
          caption: 'Auto-detects // ==UserScript== headers, @run-at timing, app scopes, and URL tester.'
        },
        {
          id: 'logs',
          shortTab: 'Logs',
          title: 'Execution Logs',
          caption: 'Millisecond run history with return previews, JS errors, and one-tap copy.'
        }
      ]
    },

    examples: {
      badge: 'See It in Action',
      title: 'Standard userscripts & one-tap debug tools',
      description:
        'Whether you want a persistent .user.js enhancement or a quick Eruda DevTools overlay inside an app WebView, it takes just a few lines.',
      copyLabel: 'Copy',
      copiedLabel: 'Copied',
      devLinkLabel: 'Building your own tool? Explore the standalone Kotlin :userscript engine →',
      items: [
        {
          id: 'userscript',
          label: 'Userscript (.user.js)',
          filename: 'clean-reader.user.js',
          summary: 'Adds custom styles and remembers visit counts locally on your phone.',
          lines: [
            [{ text: '// ==UserScript==', kind: 'meta' }],
            [
              { text: '// @name        ', kind: 'meta' },
              { text: 'Clean Reader Mode', kind: 'string' }
            ],
            [
              { text: '// @match       ', kind: 'meta' },
              { text: 'https://*.example.com/*', kind: 'string' }
            ],
            [
              { text: '// @run-at      ', kind: 'meta' },
              { text: 'document-end', kind: 'string' }
            ],
            [
              { text: '// @grant       ', kind: 'meta' },
              { text: 'GM_addStyle', kind: 'fn' }
            ],
            [
              { text: '// @grant       ', kind: 'meta' },
              { text: 'GM_getValue', kind: 'fn' }
            ],
            [
              { text: '// @grant       ', kind: 'meta' },
              { text: 'GM_setValue', kind: 'fn' }
            ],
            [{ text: '// ==/UserScript==', kind: 'meta' }],
            [{ text: '' }],
            [{ text: '// Hide sticky top banners automatically', kind: 'comment' }],
            [
              { text: 'GM_addStyle', kind: 'fn' },
              { text: '(' },
              { text: "'.sticky-banner, .app-promo { display: none !important; }'", kind: 'string' },
              { text: ');' }
            ],
            [{ text: '' }],
            [{ text: '// Save a simple local counter across visits', kind: 'comment' }],
            [
              { text: 'const ', kind: 'keyword' },
              { text: 'visits = ' },
              { text: 'Number', kind: 'fn' },
              { text: '(' },
              { text: 'GM_getValue', kind: 'fn' },
              { text: '(' },
              { text: "'visits'", kind: 'string' },
              { text: ', ' },
              { text: '0', kind: 'number' },
              { text: ')) + ' },
              { text: '1', kind: 'number' },
              { text: ';' }
            ],
            [
              { text: 'GM_setValue', kind: 'fn' },
              { text: '(' },
              { text: "'visits'", kind: 'string' },
              { text: ', visits);' }
            ],
            [
              { text: 'console.', kind: 'keyword' },
              { text: 'log', kind: 'fn' },
              { text: '(' },
              { text: "'[Hole Console] Cleaned page · visit #'", kind: 'string' },
              { text: ', visits);' }
            ]
          ]
        },
        {
          id: 'eruda',
          label: 'One-Tap Eruda',
          filename: 'open-eruda.js',
          summary: 'Plain JS snippet—tap Run on any page to open a full mobile DevTools console.',
          lines: [
            [{ text: '// Load Eruda mobile DevTools on the current page', kind: 'comment' }],
            [
              { text: '(() => {' }
            ],
            [
              { text: '  ' },
              { text: 'if ', kind: 'keyword' },
              { text: '(window.__erudaReady) ' },
              { text: 'return ', kind: 'keyword' },
              { text: "'Eruda is already open'", kind: 'string' },
              { text: ';' }
            ],
            [{ text: '' }],
            [
              { text: '  ' },
              { text: 'const ', kind: 'keyword' },
              { text: 'script = document.' },
              { text: 'createElement', kind: 'fn' },
              { text: '(' },
              { text: "'script'", kind: 'string' },
              { text: ');' }
            ],
            [
              { text: '  script.src = ' },
              { text: "'https://cdn.jsdelivr.net/npm/eruda'", kind: 'string' },
              { text: ';' }
            ],
            [
              { text: '  script.onload = () => {' }
            ],
            [
              { text: '    window.eruda.' },
              { text: 'init', kind: 'fn' },
              { text: '();' }
            ],
            [
              { text: '    window.__erudaReady = ' },
              { text: 'true', kind: 'keyword' },
              { text: ';' }
            ],
            [{ text: '  };' }],
            [
              { text: '  document.head.' },
              { text: 'appendChild', kind: 'fn' },
              { text: '(script);' }
            ],
            [
              { text: '  ' },
              { text: 'return ', kind: 'keyword' },
              { text: "'Loading Eruda...'", kind: 'string' },
              { text: ';' }
            ],
            [{ text: '})();' }]
          ]
        }
      ]
    },

    faq: {
      badge: 'Common Questions',
      title: 'Quick answers before you start',
      subtitle: 'Plain-language answers to the five questions people ask most.',
      items: [
        {
          id: 'faq-root',
          question: 'Do I need root to use Hole Console?',
          answer:
            'No. On Android 11 and newer, Hole Console uses Android’s built-in Wireless Debugging to discover and connect to browsers and debuggable apps directly on your phone—no root and no computer required. If your phone is rooted, you can also connect via Shizuku without pairing.'
        },
        {
          id: 'faq-missing-apps',
          question: 'Why don’t some of my apps show up in the list?',
          answer:
            'For security, Android only exposes WebView debugging for Chrome/Chromium browsers, debug builds, or apps that explicitly enable WebView debugging. Regular Play Store apps with debugging turned off cannot be inspected by any standard DevTools tool. Also, some apps only appear after you actually open a web page inside them.'
        },
        {
          id: 'faq-re-pair',
          question: 'Do I have to enter the Wireless Debugging pairing code every time?',
          answer:
            'No—you only pair once. Hole Console saves the pairing key on your phone. Next time you turn Wireless Debugging back on or switch Wi-Fi, just tap Auto-connect ADB and it reconnects automatically.'
        },
        {
          id: 'faq-banking',
          question: 'Will my scripts accidentally run on banking or payment pages?',
          answer:
            'You stay completely in control. You can exclude banking apps in one tap, switch to Whitelist mode so scripts only touch apps you pick, and add global URL exclusions like *://*/pay/* that block every script from running on payment pages.'
        },
        {
          id: 'faq-privacy',
          question: 'Does Hole Console send my scripts or browsing data to any server?',
          answer:
            'Never. Everything—discovery, script matching, storage, and execution logs—runs 100% locally on your phone. Network access is only used when you explicitly import a script from a URL or when one of your own scripts fetches a remote resource or makes a GM_xmlhttpRequest call.'
        }
      ]
    },

    docs: {
      badge: 'Documentation',
      title: 'Guides to get you going',
      items: [
        {
          num: '01',
          title: '3-Minute Quick Start',
          desc: 'Install the APK, pair Wireless Debugging once, and run your first script.',
          path: '/guide/getting-started'
        },
        {
          num: '02',
          title: 'Connection Methods',
          desc: 'Choose between No-Root Wireless ADB, Shizuku Root, or custom DevTools ports.',
          path: '/guide/connection'
        },
        {
          num: '03',
          title: 'Userscript Compatibility',
          desc: 'See supported metadata tags, URL matching rules, and GM_* APIs.',
          path: '/userscript/compatibility'
        },
        {
          num: '04',
          title: 'Frequently Asked Questions',
          desc: 'Fixes for missing apps, pairing tips, background monitoring, and more.',
          path: '/faq'
        }
      ]
    },

    finale: {
      title: 'Ready to try Hole Console?',
      subtitle: 'Download the latest APK and start running userscripts or debugging mobile pages in minutes.',
      primaryCta: 'Download Latest APK',
      secondaryCta: 'Read Quick Start',
      meta: 'Android 7.0+ (Wireless ADB on Android 11+) · Open Source on GitHub'
    }
  },

  zh: {
    hero: {
      badge: 'Android 7–15 · 免费开源',
      titleLine1Prefix: '在手机上运行',
      titleHighlight: '油猴脚本',
      titleLine2: '随时调试网页与 App',
      subtitle:
        '通过系统自带的「无线调试」，直接在手机上为 Chrome 和可调试 App 里的网页运行 .user.js 脚本或注入调试工具——不用 Root，也不用连电脑。',
      primaryCta: '下载最新 APK',
      secondaryCta: '3 分钟上手',
      githubCta: 'GitHub',
      footnote: '完全免费 · 代码开源 · 免 Root 使用 · 数据 100% 留在本地'
    },

    preview: {
      appName: 'Hole Console',
      connectedPill: '无线调试已连接',
      bannerTitle: '全自动监控运行中',
      bannerSubPrefix: '已发现 ',
      bannerSubMid: ' 个应用 · 今日注入 ',
      bannerSubSuffix: ' 次',
      runningBadge: '运行中',
      injectHint: '点一下「注入」，体验手动执行脚本',
      injectButton: '注入',
      injectedToastPrefix: '已向 ',
      injectedToastSuffix: ' 注入脚本',
      scriptsHint: '随时通过开关启用或暂停任意脚本',
      scriptOnSuffix: ' 已开启',
      scriptOffSuffix: ' 已暂停',
      logsHint: '每次自动或手动执行都会保留清晰记录',
      tabs: {
        monitor: '监控',
        scripts: '脚本',
        logs: '日志'
      },
      apps: [
        {
          name: 'Chrome 浏览器',
          url: 'https://github.com/trending',
          tag: '浏览器'
        },
        {
          name: '商城 App（调试版）',
          url: 'https://m.shop.example/cart',
          tag: 'WebView'
        }
      ],
      initialScripts: [
        {
          id: 'clean-reader',
          name: '清爽阅读模式',
          desc: '自动隐藏悬浮横幅与遮挡弹窗',
          tag: '自动',
          enabled: true
        },
        {
          id: 'eruda-console',
          name: 'Eruda 调试面板',
          desc: '在页面弹出手机端控制台与抓包面板',
          tag: '调试',
          enabled: true
        },
        {
          id: 'night-css',
          name: '夜间护眼深色',
          desc: '为浅色网页自动注入柔和深色样式',
          tag: '样式',
          enabled: false
        }
      ],
      initialLogs: [
        {
          id: 'log-1',
          ok: true,
          statusLabel: '成功',
          script: '清爽阅读模式',
          page: 'Chrome 浏览器',
          time: '2 分钟前 · 9ms'
        },
        {
          id: 'log-2',
          ok: true,
          statusLabel: '成功',
          script: 'Eruda 调试面板',
          page: '商城 App（调试版）',
          time: '5 分钟前 · 14ms'
        }
      ]
    },

    stats: [
      { value: 'Android 7–15', label: '广泛兼容主流机型' },
      { value: '免 Root', label: '内置无线调试直连' },
      { value: '100% 本地', label: '数据全程不上传云端' },
      { value: '油猴兼容', label: '支持常见 GM_* 能力' },
      { value: '免费开源', label: 'GitHub 公开源码' }
    ],

    interlude: {
      painLines: [
        '想看手机网页的控制台，总得翻出电脑和数据线。',
        '想在手机浏览器里用油猴脚本，却处处受限。',
        '随时随地调试一个 App 里的网页，本不该这么麻烦。'
      ],
      punchline: '现在，一部手机就够了。'
    },

    showcases: {
      discovery: {
        badge: '无线自动发现',
        title: '自动找到打开的网页——免 Root，也不用插线',
        description:
          '在 Android 11 及以上系统完成一次「无线调试」配对，就能自动发现手机上的 Chrome 和可调试 App 页面；已 Root 设备也支持 Shizuku 免配对直连，还能手动接入自定义调试端口。',
        bullets: [
          '内置无线调试配对，不需要电脑或额外安装工具',
          '自动发现 Chrome 浏览器与可调试 App 里的 WebView 页面',
          '同时支持 Shizuku Root 直连，以及本机或局域网自定义调试端口'
        ],
        diagramCenter: 'Hole Console',
        diagramCenterSub: '本机自动发现中心',
        nodes: [
          {
            title: '无线调试 ADB',
            sub: 'Android 11+ · 免 Root 首选',
            active: true
          },
          {
            title: 'Shizuku Root',
            sub: 'Root 设备免配对直接发现'
          },
          {
            title: '自定义调试端口',
            sub: '接入本机或局域网任意 DevTools 端口'
          }
        ]
      },

      scripts: {
        badge: '轻松管理脚本',
        title: '几秒钟导入 .user.js 油猴脚本',
        description:
          '直接导入你常用的 GreasyFork 脚本，或随手写一段调试代码。名称、适用网址和注入时机都会自动识别，常见油猴能力开箱即用。',
        bullets: [
          '支持本地文件、GreasyFork / GitHub 链接或粘贴源码三种导入方式',
          '自动解析脚本名称、匹配网址、运行阶段与外部依赖库',
          '开箱支持改样式、本地保存设置、跨域请求与系统通知'
        ],
        cardTitle: '导入油猴脚本',
        cardSubtitle: '选择你最顺手的方式，一键解析保存',
        importTabs: [
          {
            id: 'file',
            label: '本地文件',
            sampleLabel: '已选文件',
            sampleValue: 'clean-reader.user.js',
            hint: '从手机选择 .user.js 或 .js 文件，脚本名称、匹配网址与运行时间会自动填好。'
          },
          {
            id: 'url',
            label: '链接安装',
            sampleLabel: '脚本直链',
            sampleValue: 'https://greasyfork.org/scripts/.../code/script.user.js',
            hint: '粘贴 GreasyFork 或 GitHub Raw 链接，自动下载、解析并保存。'
          },
          {
            id: 'paste',
            label: '粘贴代码',
            sampleLabel: '快速片段',
            sampleValue: '// ==UserScript==  @name 清爽阅读模式 ...',
            hint: '直接粘贴完整油猴脚本或普通 JS 片段，保存前还能一键测试网址是否命中。'
          }
        ]
      },

      control: {
        badge: '可控又安心',
        title: '只注入你想生效的页面，每次执行都有记录',
        description:
          '把银行、支付和日常私人 App 牢牢隔离开。用黑白名单和网址排除规则管好生效范围，再配合清晰的本地执行日志，脚本跑没跑、为什么报错一目了然。',
        bullets: [
          '支持应用黑白名单，一键屏蔽指定 App，并可排除支付类网址',
          '后台安静运行，自动跳过隐藏或空白占位 WebView，减少打扰',
          '本地日志记录每次执行的返回值、耗时与完整报错信息'
        ],
        cardTitle: '应用与网页防护',
        modeBlacklist: '黑名单模式',
        modeWhitelist: '白名单模式',
        shieldRows: [
          {
            id: 'shield-bank',
            app: '银行与支付类 App',
            rule: '应用黑名单 · 永不注入',
            blocked: true
          },
          {
            id: 'shield-pay',
            app: '付款与收银台网页',
            rule: '*://*/pay/* · 全局网址排除',
            blocked: true
          },
          {
            id: 'shield-chrome',
            app: 'Chrome 与调试版 App',
            rule: '允许运行 · 自动匹配脚本',
            blocked: false
          }
        ],
        blockedLabel: '已保护',
        allowedLabel: '生效中',
        logTitle: '最近执行记录'
      }
    },

    gallery: {
      badge: '真实应用截图',
      title: '顺手的原生 Android 界面',
      subtitle: '直接截取自 Hole Console 真机运行画面，并随网页深浅色主题自动同步展示。',
      zoomHint: '点击任意屏幕查看大图',
      closeLabel: '关闭',
      screens: [
        {
          id: 'monitor-top',
          shortTab: '连接监控',
          title: '通道连接与全局策略',
          caption: '无线 ADB / Shizuku 自动连接、全自动发现开关与排除规则入口。'
        },
        {
          id: 'monitor-live',
          shortTab: '实时页面',
          title: '实时发现的应用与网页',
          caption: '列出所有可调试 Chrome 标签与 App WebView，支持一键注入或屏蔽应用。'
        },
        {
          id: 'editor',
          shortTab: '编辑器',
          title: '油猴脚本编辑器',
          caption: '自动识别 ==UserScript== 头信息、选择注入时机、限定应用与实时匹配测试。'
        },
        {
          id: 'logs',
          shortTab: '执行日志',
          title: '毫秒级运行日志',
          caption: '按成功 / JS 异常 / 通信错误筛选每次执行结果、返回值与耗时。'
        }
      ]
    },

    examples: {
      badge: '脚本示例',
      title: '标准油猴脚本与随手调试，两不误',
      description:
        '无论是长期生效的 .user.js 网页增强脚本，还是点一下就弹出手机端调试面板的小工具，几行代码就能跑起来。',
      copyLabel: '复制',
      copiedLabel: '已复制',
      devLinkLabel: '想在自己的项目中复用油猴引擎？查看独立 Kotlin :userscript 库 →',
      items: [
        {
          id: 'userscript',
          label: '油猴脚本 (.user.js)',
          filename: 'clean-reader.user.js',
          summary: '自动隐藏干扰元素，并在本地记住页面访问次数。',
          lines: [
            [{ text: '// ==UserScript==', kind: 'meta' }],
            [
              { text: '// @name        ', kind: 'meta' },
              { text: '清爽阅读模式', kind: 'string' }
            ],
            [
              { text: '// @match       ', kind: 'meta' },
              { text: 'https://*.example.com/*', kind: 'string' }
            ],
            [
              { text: '// @run-at      ', kind: 'meta' },
              { text: 'document-end', kind: 'string' }
            ],
            [
              { text: '// @grant       ', kind: 'meta' },
              { text: 'GM_addStyle', kind: 'fn' }
            ],
            [
              { text: '// @grant       ', kind: 'meta' },
              { text: 'GM_getValue', kind: 'fn' }
            ],
            [
              { text: '// @grant       ', kind: 'meta' },
              { text: 'GM_setValue', kind: 'fn' }
            ],
            [{ text: '// ==/UserScript==', kind: 'meta' }],
            [{ text: '' }],
            [{ text: '// 自动隐藏顶部悬浮广告与推广条', kind: 'comment' }],
            [
              { text: 'GM_addStyle', kind: 'fn' },
              { text: '(' },
              { text: "'.sticky-banner, .app-promo { display: none !important; }'", kind: 'string' },
              { text: ');' }
            ],
            [{ text: '' }],
            [{ text: '// 在手机本地记录当前页面的访问次数', kind: 'comment' }],
            [
              { text: 'const ', kind: 'keyword' },
              { text: 'visits = ' },
              { text: 'Number', kind: 'fn' },
              { text: '(' },
              { text: 'GM_getValue', kind: 'fn' },
              { text: '(' },
              { text: "'visits'", kind: 'string' },
              { text: ', ' },
              { text: '0', kind: 'number' },
              { text: ')) + ' },
              { text: '1', kind: 'number' },
              { text: ';' }
            ],
            [
              { text: 'GM_setValue', kind: 'fn' },
              { text: '(' },
              { text: "'visits'", kind: 'string' },
              { text: ', visits);' }
            ],
            [
              { text: 'console.', kind: 'keyword' },
              { text: 'log', kind: 'fn' },
              { text: '(' },
              { text: "'[Hole Console] 已净化页面，第几次访问：'", kind: 'string' },
              { text: ', visits);' }
            ]
          ]
        },
        {
          id: 'eruda',
          label: '一键弹出 Eruda',
          filename: 'open-eruda.js',
          summary: '普通 JS 片段——在任意页面点一下「注入」，立刻呼出手机端控制台。',
          lines: [
            [{ text: '// 为当前页面加载 Eruda 手机端调试面板', kind: 'comment' }],
            [
              { text: '(() => {' }
            ],
            [
              { text: '  ' },
              { text: 'if ', kind: 'keyword' },
              { text: '(window.__erudaReady) ' },
              { text: 'return ', kind: 'keyword' },
              { text: "'Eruda 已经打开了'", kind: 'string' },
              { text: ';' }
            ],
            [{ text: '' }],
            [
              { text: '  ' },
              { text: 'const ', kind: 'keyword' },
              { text: 'script = document.' },
              { text: 'createElement', kind: 'fn' },
              { text: '(' },
              { text: "'script'", kind: 'string' },
              { text: ');' }
            ],
            [
              { text: '  script.src = ' },
              { text: "'https://cdn.jsdelivr.net/npm/eruda'", kind: 'string' },
              { text: ';' }
            ],
            [
              { text: '  script.onload = () => {' }
            ],
            [
              { text: '    window.eruda.' },
              { text: 'init', kind: 'fn' },
              { text: '();' }
            ],
            [
              { text: '    window.__erudaReady = ' },
              { text: 'true', kind: 'keyword' },
              { text: ';' }
            ],
            [{ text: '  };' }],
            [
              { text: '  document.head.' },
              { text: 'appendChild', kind: 'fn' },
              { text: '(script);' }
            ],
            [
              { text: '  ' },
              { text: 'return ', kind: 'keyword' },
              { text: "'正在加载 Eruda...'", kind: 'string' },
              { text: ';' }
            ],
            [{ text: '})();' }]
          ]
        }
      ]
    },

    faq: {
      badge: '常见问题',
      title: '上手前，大家最常问的 5 件事',
      subtitle: '用大白话解答你最关心的权限、安全与使用细节。',
      items: [
        {
          id: 'faq-root',
          question: '使用 Hole Console 需要 Root 手机吗？',
          answer:
            '不需要。在 Android 11 及以上系统，Hole Console 直接使用手机自带的「无线调试」功能发现并连接浏览器与可调试 App，全程不用 Root，也不用连电脑。如果你的手机已经 Root，也可以用 Shizuku 免配对直接连。'
        },
        {
          id: 'faq-missing-apps',
          question: '为什么列表里看不到某些日常 App？',
          answer:
            '出于系统安全限制，Android 只允许调试 Chrome 等支持调试的浏览器、开发/测试版 App，以及主动开启了网页调试功能的 App。普通应用商店下载且未开启调试的 App 无法被扫描到。另外，部分 App 需要先在里面打开一个网页后才会出现在列表中。'
        },
        {
          id: 'faq-re-pair',
          question: '以后每次用无线调试，都要重新输入配对码吗？',
          answer:
            '不用，配对只需要做一次。Hole Console 会在本机保存配对密钥；下次重新开启「无线调试」或切换 Wi-Fi 后，直接点一下「自动连接 ADB」就能自动重连。'
        },
        {
          id: 'faq-banking',
          question: '脚本会不会误注入到银行、支付或登录页面？',
          answer:
            '不会失控，范围完全由你决定。你可以在卡片上一键屏蔽敏感 App，或者直接切换到「白名单模式」只允许指定应用生效；还可以添加像 *://*/pay/* 这样的全局网址排除规则，把付款和登录页彻底保护起来。'
        },
        {
          id: 'faq-privacy',
          question: 'Hole Console 会把我的脚本或浏览记录上传到服务器吗？',
          answer:
            '不会。页面发现、脚本匹配、数据存储和执行日志全部在你的手机本地完成，没有任何云端收集。应用只会在你主动通过链接导入脚本，或你自己的脚本请求外部资源、发起 GM_xmlhttpRequest 时访问网络。'
        }
      ]
    },

    docs: {
      badge: '使用文档',
      title: '按需查阅，几分钟全掌握',
      items: [
        {
          num: '01',
          title: '3 分钟快速上手',
          desc: '从下载安装、首次无线配对到跑通第一条脚本，一步步带你完成。',
          path: '/guide/getting-started'
        },
        {
          num: '02',
          title: '连接手机方式',
          desc: '了解免 Root 无线调试、Shizuku Root 与自定义端口三种连法。',
          path: '/guide/connection'
        },
        {
          num: '03',
          title: '油猴脚本兼容列表',
          desc: '查看支持的脚本元数据、网址匹配规则与全部 GM_* 接口。',
          path: '/userscript/compatibility'
        },
        {
          num: '04',
          title: '常见问题 (FAQ)',
          desc: '找不到应用、配对码失效、后台防杀等实用排查解答。',
          path: '/faq'
        }
      ]
    },

    finale: {
      title: '准备好试试 Hole Console 了吗？',
      subtitle: '下载最新 APK，几分钟后就能在手机上自由运行油猴脚本、随时调试网页。',
      primaryCta: '下载最新 APK',
      secondaryCta: '查看快速上手',
      meta: '支持 Android 7.0+（免 Root 无线调试需 Android 11+） · GitHub 免费开源'
    }
  }
}

import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vitepress'

const tileUiScssPath = fileURLToPath(
  new URL('../node_modules/@tile-ui/styles/scss', import.meta.url)
)

function normalizeBase(raw?: string): string {
  if (!raw || raw === '/') return '/'
  const withLeading = raw.startsWith('/') ? raw : `/${raw}`
  return withLeading.endsWith('/') ? withLeading : `${withLeading}/`
}

const base = normalizeBase(process.env.DOCS_BASE ?? '/HoleConsoleApp/')

export default defineConfig({
  title: 'Hole Console',
  description: 'Run userscripts and debug Android Chrome & WebView pages right on your phone—no root, no laptop.',
  base,
  appearance: 'dark',
  cleanUrls: true,
  lastUpdated: true,

  vite: {
    css: {
      preprocessorOptions: {
        scss: {
          api: 'modern-compiler',
          loadPaths: [tileUiScssPath]
        }
      }
    },
    ssr: {
      noExternal: ['@tile-ui/vue', '@tile-ui/styles', '@tile-ui/core']
    }
  },

  head: [
    ['link', { rel: 'icon', type: 'image/svg+xml', href: `${base}logo.svg` }],
    ['meta', { name: 'theme-color', content: '#09090B' }],
    ['meta', { name: 'og:type', content: 'website' }],
    ['meta', { name: 'og:title', content: 'Hole Console — Android WebView Debugger & Userscript Runner' }],
    [
      'meta',
      {
        name: 'og:description',
        content: 'Run .user.js scripts and debug mobile web pages directly on Android. No root. No USB cable.'
      }
    ]
  ],

  locales: {
    root: {
      label: 'English',
      lang: 'en-US',
      title: 'Hole Console',
      description: 'Run userscripts and debug Android Chrome & WebView pages right on your phone—no root, no laptop.',
      themeConfig: {
        nav: [
          { text: 'Guide', link: '/guide/getting-started', activeMatch: '^/guide/' },
          { text: 'Userscripts', link: '/userscript/guide', activeMatch: '^/userscript/' },
          { text: 'Developers', link: '/dev/architecture', activeMatch: '^/dev/' },
          { text: 'FAQ', link: '/faq' },
          { text: 'Download', link: 'https://github.com/zmide/HoleConsoleApp/releases' }
        ],
        sidebar: {
          '/guide/': [
            {
              text: 'Getting Started',
              items: [
                { text: 'Overview & How It Works', link: '/guide/introduction' },
                { text: 'Quick Start', link: '/guide/getting-started' },
                { text: 'Connecting Your Phone', link: '/guide/connection' },
                { text: 'Auto-Monitor & Filters', link: '/guide/monitor-and-filters' },
                { text: 'Logs & Troubleshooting', link: '/guide/logs-and-debugging' }
              ]
            },
            {
              text: 'Next Steps',
              items: [
                { text: 'Import & Write Userscripts', link: '/userscript/guide' },
                { text: 'FAQ', link: '/faq' }
              ]
            }
          ],
          '/userscript/': [
            {
              text: 'Userscripts',
              items: [
                { text: 'Import & Write Scripts', link: '/userscript/guide' },
                { text: 'Compatibility & GM APIs', link: '/userscript/compatibility' }
              ]
            },
            {
              text: 'Standalone Engine',
              items: [
                { text: 'Using the :userscript Library', link: '/dev/userscript-library' }
              ]
            }
          ],
          '/dev/': [
            {
              text: 'Developers',
              items: [
                { text: 'Architecture & Local Build', link: '/dev/architecture' },
                { text: 'Standalone :userscript Library', link: '/dev/userscript-library' },
                { text: 'CI/CD & Release Guide', link: '/dev/ci-and-release' }
              ]
            }
          ]
        },
        editLink: {
          pattern: 'https://github.com/zmide/HoleConsoleApp/edit/next/docs/:path',
          text: 'Edit this page on GitHub'
        },
        footer: {
          message: 'Open-source Android DevTools & Userscript companion.',
          copyright: 'Copyright © 2026 zmide'
        },
        outline: {
          level: [2, 3],
          label: 'On this page'
        },
        docFooter: {
          prev: 'Previous',
          next: 'Next'
        },
        lastUpdated: {
          text: 'Updated at'
        }
      }
    },

    zh: {
      label: '简体中文',
      lang: 'zh-CN',
      link: '/zh/',
      title: 'Hole Console',
      description: '在 Android 手机上直接运行油猴脚本、调试网页与 App 内嵌页面——免 Root，也不用连电脑。',
      themeConfig: {
        nav: [
          { text: '使用指南', link: '/zh/guide/getting-started', activeMatch: '^/zh/guide/' },
          { text: '油猴脚本', link: '/zh/userscript/guide', activeMatch: '^/zh/userscript/' },
          { text: '开发者', link: '/zh/dev/architecture', activeMatch: '^/zh/dev/' },
          { text: '常见问题', link: '/zh/faq' },
          { text: '下载', link: 'https://github.com/zmide/HoleConsoleApp/releases' }
        ],
        sidebar: {
          '/zh/guide/': [
            {
              text: '使用指南',
              items: [
                { text: '项目简介与原理', link: '/zh/guide/introduction' },
                { text: '快速上手', link: '/zh/guide/getting-started' },
                { text: '连接手机方式', link: '/zh/guide/connection' },
                { text: '自动监控与过滤规则', link: '/zh/guide/monitor-and-filters' },
                { text: '执行日志与排错', link: '/zh/guide/logs-and-debugging' }
              ]
            },
            {
              text: '延伸阅读',
              items: [
                { text: '编写与导入油猴脚本', link: '/zh/userscript/guide' },
                { text: '常见问题 (FAQ)', link: '/zh/faq' }
              ]
            }
          ],
          '/zh/userscript/': [
            {
              text: '脚本与油猴兼容',
              items: [
                { text: '编写与导入脚本', link: '/zh/userscript/guide' },
                { text: '规范与 GM API 兼容列表', link: '/zh/userscript/compatibility' }
              ]
            },
            {
              text: '独立引擎库',
              items: [
                { text: '独立使用 :userscript 库', link: '/zh/dev/userscript-library' }
              ]
            }
          ],
          '/zh/dev/': [
            {
              text: '开发与发布',
              items: [
                { text: '项目架构与本地构建', link: '/zh/dev/architecture' },
                { text: '独立使用 :userscript 库', link: '/zh/dev/userscript-library' },
                { text: 'CI/CD 与版本发布指南', link: '/zh/dev/ci-and-release' }
              ]
            }
          ]
        },
        editLink: {
          pattern: 'https://github.com/zmide/HoleConsoleApp/edit/next/docs/:path',
          text: '在 GitHub 上编辑此页'
        },
        footer: {
          message: '开源 Android 端网页调试与油猴脚本工具',
          copyright: 'Copyright © 2026 zmide'
        },
        outline: {
          level: [2, 3],
          label: '页面导航'
        },
        docFooter: {
          prev: '上一页',
          next: '下一页'
        },
        lastUpdated: {
          text: '最后更新于'
        },
        returnToTopLabel: '回到顶部',
        sidebarMenuLabel: '菜单',
        darkModeSwitchLabel: '主题',
        lightModeSwitchTitle: '切换到浅色模式',
        darkModeSwitchTitle: '切换到深色模式'
      }
    }
  },

  themeConfig: {
    logo: '/logo.svg',
    siteTitle: 'Hole Console',

    socialLinks: [
      { icon: 'github', link: 'https://github.com/zmide/HoleConsoleApp' }
    ],

    search: {
      provider: 'local',
      options: {
        locales: {
          zh: {
            translations: {
              button: {
                buttonText: '搜索文档',
                buttonAriaLabel: '搜索文档'
              },
              modal: {
                noResultsText: '未找到相关内容',
                resetButtonTitle: '清除查询条件',
                footer: {
                  selectText: '选择',
                  navigateText: '切换',
                  closeText: '关闭'
                }
              }
            }
          }
        }
      }
    }
  }
})

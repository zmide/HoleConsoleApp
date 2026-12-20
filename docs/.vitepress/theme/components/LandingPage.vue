<script setup lang="ts">
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { useData, withBase } from 'vitepress'
import {
  Accordion,
  AccordionContent,
  AccordionItem,
  AccordionTrigger,
  Badge,
  Button,
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
  Separator,
  Switch,
  Tabs,
  TabsContent,
  TabsList,
  TabsTrigger
} from '@tile-ui/vue'
import { landingContent } from '../data/landingContent'
import type {
  LandingDemoLog,
  LandingDemoScript,
  LandingGalleryScreen
} from '../data/landingTypes'

const { lang, isDark } = useData()

const isZh = computed(() => lang.value.toLowerCase().startsWith('zh'))
const copy = computed(() => (isZh.value ? landingContent.zh : landingContent.en))

function localeLink(path: string): string {
  const clean = path.startsWith('/') ? path : `/${path}`
  const localized = isZh.value ? `/zh${clean}` : clean
  return withBase(localized)
}

function screenshotSrc(id: LandingGalleryScreen['id']): string {
  const themeSuffix = isDark.value ? 'dark' : 'light'
  return withBase(`/screenshots/${id}-${themeSuffix}.png`)
}

const illustrations = {
  wireless: withBase('/illustrations/wireless-tunnel.jpg'),
  userscript: withBase('/illustrations/userscript-plug.jpg'),
  shield: withBase('/illustrations/shield-guard.jpg')
}

const releasesUrl = 'https://github.com/zmide/HoleConsoleApp/releases'
const githubUrl = 'https://github.com/zmide/HoleConsoleApp'

// Hero interactive device state
const activePreviewTab = ref('monitor')
const injectedCount = ref(12)
const demoToast = ref<string | null>(null)
let toastTimer: ReturnType<typeof setTimeout> | null = null

const demoScripts = ref<LandingDemoScript[]>([])
const demoLogs = ref<LandingDemoLog[]>([])
const shieldRows = ref<Array<{ id: string; app: string; rule: string; blocked: boolean }>>([])
const filterMode = ref<'blacklist' | 'whitelist'>('blacklist')
const activeImportTab = ref('file')
const activeGalleryTab = ref<LandingGalleryScreen['id']>('monitor-top')
const activeExampleTab = ref<'userscript' | 'eruda'>('userscript')
const copiedCode = ref(false)
const zoomedScreen = ref<LandingGalleryScreen | null>(null)

function syncLocalizedDemoState() {
  demoScripts.value = copy.value.preview.initialScripts.map((s) => ({ ...s }))
  demoLogs.value = copy.value.preview.initialLogs.map((l) => ({ ...l }))
  shieldRows.value = copy.value.showcases.control.shieldRows.map((r) => ({ ...r }))
  activeImportTab.value = copy.value.showcases.scripts.importTabs[0]?.id ?? 'file'
}

watch(isZh, syncLocalizedDemoState, { immediate: true })

function handleKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && zoomedScreen.value) {
    zoomedScreen.value = null
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown)
})

function showToast(msg: string) {
  demoToast.value = msg
  if (toastTimer) clearTimeout(toastTimer)
  toastTimer = setTimeout(() => {
    demoToast.value = null
  }, 2000)
}

function triggerDemoInject(appName: string) {
  injectedCount.value += 1
  const ms = 8 + (injectedCount.value % 7)
  const firstScript = demoScripts.value[1]?.name ?? demoScripts.value[0]?.name ?? 'Eruda'
  demoLogs.value.unshift({
    id: `log-${Date.now()}`,
    ok: true,
    statusLabel: isZh.value ? '成功' : 'OK',
    script: firstScript,
    page: appName,
    time: isZh.value ? `刚刚 · ${ms}ms` : `Just now · ${ms}ms`
  })
  if (demoLogs.value.length > 4) {
    demoLogs.value.pop()
  }
  showToast(`${copy.value.preview.injectedToastPrefix}${appName}${copy.value.preview.injectedToastSuffix}`)
}

function onToggleDemoScript(id: string, checked: boolean) {
  const target = demoScripts.value.find((s) => s.id === id)
  if (!target) return
  target.enabled = checked
  showToast(
    `${target.name}${checked ? copy.value.preview.scriptOnSuffix : copy.value.preview.scriptOffSuffix}`
  )
}

function onToggleShield(id: string, checked: boolean) {
  const row = shieldRows.value.find((r) => r.id === id)
  if (row) row.blocked = checked
}

const currentExample = computed(
  () => copy.value.examples.items.find((i) => i.id === activeExampleTab.value) ?? copy.value.examples.items[0]
)

async function copyCurrentCode() {
  const text = currentExample.value.lines.map((line) => line.map((t) => t.text).join('')).join('\n')
  try {
    await navigator.clipboard.writeText(text)
    copiedCode.value = true
    setTimeout(() => {
      copiedCode.value = false
    }, 1600)
  } catch {
    copiedCode.value = false
  }
}
</script>

<template>
  <div class="hc-site">
    <!-- 1. HERO -->
    <section class="hc-hero">
      <div class="hc-aperture-bg" aria-hidden="true">
        <svg viewBox="0 0 640 640" fill="none" class="hc-aperture-svg">
          <circle cx="320" cy="320" r="288" stroke="currentColor" stroke-opacity="0.12" stroke-dasharray="4 10" />
          <circle cx="320" cy="320" r="222" stroke="currentColor" stroke-opacity="0.16" />
          <circle cx="320" cy="320" r="158" stroke="currentColor" stroke-opacity="0.2" stroke-dasharray="2 8" />
          <circle cx="320" cy="320" r="98" stroke="var(--hc-acid)" stroke-opacity="0.34" stroke-width="1.5" />
        </svg>
      </div>

      <div class="hc-wrap hc-hero-grid">
        <div class="hc-hero-left">
          <div class="hc-eyebrow-wrap">
            <Badge variant="outline" class="hc-hero-badge">
              <span class="hc-live-dot"></span>
              <span>{{ copy.hero.badge }}</span>
            </Badge>
          </div>

          <h1 class="hc-hero-title">
            {{ copy.hero.titleLine1Prefix }}<span class="hc-hl"><span class="hc-hl-text">{{ copy.hero.titleHighlight }}</span></span><br />
            {{ copy.hero.titleLine2 }}
          </h1>

          <p class="hc-hero-subtitle">
            {{ copy.hero.subtitle }}
          </p>

          <div class="hc-hero-actions">
            <a :href="releasesUrl" target="_blank" rel="noreferrer" class="hc-link-reset hc-cta-primary-wrap">
              <Button size="lg" class="hc-primary-btn">
                <svg class="hc-btn-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2">
                  <path d="M12 3v13m0 0l-5-5m5 5l5-5M4 20h16" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
                <span>{{ copy.hero.primaryCta }}</span>
              </Button>
            </a>

            <a :href="localeLink('/guide/getting-started')" class="hc-link-reset hc-cta-secondary-wrap">
              <Button variant="outline" size="lg" class="hc-outline-btn">
                <span>{{ copy.hero.secondaryCta }}</span>
              </Button>
            </a>

            <a :href="githubUrl" target="_blank" rel="noreferrer" class="hc-link-reset">
              <Button variant="ghost" size="lg" class="hc-ghost-btn">
                <span>{{ copy.hero.githubCta }}</span>
              </Button>
            </a>
          </div>

          <p class="hc-hero-footnote">{{ copy.hero.footnote }}</p>
        </div>

        <!-- Interactive TileUI Live Device Showcase -->
        <div class="hc-hero-right">
          <div class="hc-device-shell">
            <span class="hc-tick hc-tick-tl" aria-hidden="true">+</span>
            <span class="hc-tick hc-tick-tr" aria-hidden="true">+</span>
            <span class="hc-tick hc-tick-bl" aria-hidden="true">+</span>
            <span class="hc-tick hc-tick-br" aria-hidden="true">+</span>

            <Card class="hc-device-card">
              <CardHeader class="hc-dev-header">
                <div class="hc-dev-head-row">
                  <CardTitle class="hc-dev-title">{{ copy.preview.appName }}</CardTitle>
                  <Badge variant="outline" class="hc-connected-badge">
                    <span class="hc-live-dot"></span>
                    <span>{{ copy.preview.connectedPill }}</span>
                  </Badge>
                </div>
              </CardHeader>

              <CardContent class="hc-dev-content">
                <transition name="hc-toast">
                  <div v-if="demoToast" class="hc-toast">{{ demoToast }}</div>
                </transition>

                <Tabs v-model="activePreviewTab" default-value="monitor" class="hc-dev-tabs">
                  <TabsList class="hc-dev-tabs-list">
                    <TabsTrigger value="monitor">{{ copy.preview.tabs.monitor }}</TabsTrigger>
                    <TabsTrigger value="scripts">{{ copy.preview.tabs.scripts }}</TabsTrigger>
                    <TabsTrigger value="logs">{{ copy.preview.tabs.logs }}</TabsTrigger>
                  </TabsList>

                  <!-- Monitor Tab -->
                  <TabsContent value="monitor">
                    <div class="hc-tab-pane">
                      <div class="hc-status-strip">
                        <div>
                          <div class="hc-strip-title">{{ copy.preview.bannerTitle }}</div>
                          <div class="hc-strip-sub">
                            {{ copy.preview.bannerSubPrefix }}2{{ copy.preview.bannerSubMid }}{{ injectedCount }}{{ copy.preview.bannerSubSuffix }}
                          </div>
                        </div>
                        <Badge class="hc-acid-badge">{{ copy.preview.runningBadge }}</Badge>
                      </div>

                      <div class="hc-mini-hint">{{ copy.preview.injectHint }}</div>

                      <div
                        v-for="app in copy.preview.apps"
                        :key="app.name"
                        class="hc-app-row"
                      >
                        <div class="hc-app-meta">
                          <div class="hc-app-name-line">
                            <strong>{{ app.name }}</strong>
                            <Badge variant="secondary" class="hc-mini-tag">{{ app.tag }}</Badge>
                          </div>
                          <span class="hc-app-url">{{ app.url }}</span>
                        </div>
                        <Button
                          size="sm"
                          variant="outline"
                          class="hc-inject-btn"
                          @click="triggerDemoInject(app.name)"
                        >
                          {{ copy.preview.injectButton }}
                        </Button>
                      </div>
                    </div>
                  </TabsContent>

                  <!-- Scripts Tab -->
                  <TabsContent value="scripts">
                    <div class="hc-tab-pane">
                      <div class="hc-mini-hint">{{ copy.preview.scriptsHint }}</div>

                      <div v-for="script in demoScripts" :key="script.id" class="hc-script-row">
                        <div class="hc-script-meta">
                          <div class="hc-app-name-line">
                            <strong>{{ script.name }}</strong>
                            <Badge variant="secondary" class="hc-mini-tag">{{ script.tag }}</Badge>
                          </div>
                          <span class="hc-app-url">{{ script.desc }}</span>
                        </div>
                        <Switch
                          :model-value="script.enabled"
                          size="default"
                          @update:model-value="(v: boolean) => onToggleDemoScript(script.id, v)"
                        />
                      </div>
                    </div>
                  </TabsContent>

                  <!-- Logs Tab -->
                  <TabsContent value="logs">
                    <div class="hc-tab-pane">
                      <div class="hc-mini-hint">{{ copy.preview.logsHint }}</div>

                      <div v-for="log in demoLogs" :key="log.id" class="hc-log-row">
                        <div class="hc-log-top">
                          <Badge :variant="log.ok ? 'default' : 'destructive'" class="hc-log-badge">
                            {{ log.statusLabel }}
                          </Badge>
                          <strong>{{ log.script }}</strong>
                        </div>
                        <div class="hc-log-sub">{{ log.page }} · {{ log.time }}</div>
                      </div>
                    </div>
                  </TabsContent>
                </Tabs>
              </CardContent>
            </Card>
          </div>
        </div>
      </div>
    </section>

    <!-- 2. QUIET STATS BAR -->
    <section class="hc-stats-band">
      <div class="hc-wrap">
        <div class="hc-stats-grid">
          <div v-for="stat in copy.stats" :key="stat.label" class="hc-stat-item">
            <div class="hc-stat-val">{{ stat.value }}</div>
            <div class="hc-stat-label">{{ stat.label }}</div>
          </div>
        </div>
      </div>
    </section>

    <!-- 3. EDITORIAL PAIN-POINT INTERLUDE -->
    <section class="hc-interlude">
      <div class="hc-wrap hc-interlude-inner">
        <p class="hc-pain-copy">
          <template v-for="(line, i) in copy.interlude.painLines" :key="i">
            <span>{{ line }}</span>
            <br v-if="i < copy.interlude.painLines.length - 1" />
          </template>
        </p>
        <p class="hc-punchline">{{ copy.interlude.punchline }}</p>
      </div>
    </section>

    <!-- 4. THREE ALTERNATING Z-PATTERN STORY SHOWCASES (Illustrations + Interactive TileUI Controls) -->
    <section class="hc-stories">
      <div class="hc-wrap hc-stories-stack">
        <!-- Story 1: Wireless Discovery -->
        <div class="hc-story-row">
          <div class="hc-story-copy">
            <Badge variant="outline" class="hc-section-badge">{{ copy.showcases.discovery.badge }}</Badge>
            <h2 class="hc-story-title">{{ copy.showcases.discovery.title }}</h2>
            <p class="hc-story-desc">{{ copy.showcases.discovery.description }}</p>
            <ul class="hc-bullet-list">
              <li v-for="b in copy.showcases.discovery.bullets" :key="b">
                <span class="hc-bullet-dot"></span>
                <span>{{ b }}</span>
              </li>
            </ul>
          </div>

          <div class="hc-story-visual">
            <Card class="hc-visual-card hc-art-card">
              <div class="hc-art-frame">
                <img
                  :src="illustrations.wireless"
                  :alt="copy.showcases.discovery.title"
                  class="hc-art-img"
                  loading="lazy"
                />
              </div>
              <CardContent class="hc-art-footer">
                <div class="hc-hub-nodes">
                  <div
                    v-for="node in copy.showcases.discovery.nodes"
                    :key="node.title"
                    class="hc-hub-node"
                    :class="{ 'is-active': node.active }"
                  >
                    <strong>{{ node.title }}</strong>
                    <span>{{ node.sub }}</span>
                  </div>
                </div>
              </CardContent>
            </Card>
          </div>
        </div>

        <Separator />

        <!-- Story 2: Effortless Userscripts -->
        <div class="hc-story-row hc-story-reverse">
          <div class="hc-story-visual">
            <Card class="hc-visual-card hc-art-card">
              <div class="hc-art-frame">
                <img
                  :src="illustrations.userscript"
                  :alt="copy.showcases.scripts.title"
                  class="hc-art-img"
                  loading="lazy"
                />
              </div>
              <CardContent class="hc-art-footer">
                <Tabs v-model="activeImportTab" class="hc-import-tabs">
                  <TabsList class="hc-import-list">
                    <TabsTrigger
                      v-for="tab in copy.showcases.scripts.importTabs"
                      :key="tab.id"
                      :value="tab.id"
                    >
                      {{ tab.label }}
                    </TabsTrigger>
                  </TabsList>

                  <TabsContent
                    v-for="tab in copy.showcases.scripts.importTabs"
                    :key="tab.id"
                    :value="tab.id"
                  >
                    <div class="hc-import-pane">
                      <div class="hc-import-box">
                        <span class="hc-import-k">{{ tab.sampleLabel }}</span>
                        <code class="hc-import-v">{{ tab.sampleValue }}</code>
                      </div>
                      <p class="hc-import-hint">{{ tab.hint }}</p>
                    </div>
                  </TabsContent>
                </Tabs>
              </CardContent>
            </Card>
          </div>

          <div class="hc-story-copy">
            <Badge variant="outline" class="hc-section-badge">{{ copy.showcases.scripts.badge }}</Badge>
            <h2 class="hc-story-title">{{ copy.showcases.scripts.title }}</h2>
            <p class="hc-story-desc">{{ copy.showcases.scripts.description }}</p>
            <ul class="hc-bullet-list">
              <li v-for="b in copy.showcases.scripts.bullets" :key="b">
                <span class="hc-bullet-dot"></span>
                <span>{{ b }}</span>
              </li>
            </ul>
          </div>
        </div>

        <Separator />

        <!-- Story 3: Privacy Shield & Filters -->
        <div class="hc-story-row">
          <div class="hc-story-copy">
            <Badge variant="outline" class="hc-section-badge">{{ copy.showcases.control.badge }}</Badge>
            <h2 class="hc-story-title">{{ copy.showcases.control.title }}</h2>
            <p class="hc-story-desc">{{ copy.showcases.control.description }}</p>
            <ul class="hc-bullet-list">
              <li v-for="b in copy.showcases.control.bullets" :key="b">
                <span class="hc-bullet-dot"></span>
                <span>{{ b }}</span>
              </li>
            </ul>
          </div>

          <div class="hc-story-visual">
            <Card class="hc-visual-card hc-art-card">
              <div class="hc-art-frame">
                <img
                  :src="illustrations.shield"
                  :alt="copy.showcases.control.title"
                  class="hc-art-img"
                  loading="lazy"
                />
              </div>
              <CardHeader class="hc-art-ctrl-header">
                <div class="hc-ctrl-head">
                  <CardTitle class="hc-vc-title">{{ copy.showcases.control.cardTitle }}</CardTitle>
                  <div class="hc-mode-pills">
                    <Button
                      size="xs"
                      :variant="filterMode === 'blacklist' ? 'default' : 'ghost'"
                      @click="filterMode = 'blacklist'"
                    >
                      {{ copy.showcases.control.modeBlacklist }}
                    </Button>
                    <Button
                      size="xs"
                      :variant="filterMode === 'whitelist' ? 'default' : 'ghost'"
                      @click="filterMode = 'whitelist'"
                    >
                      {{ copy.showcases.control.modeWhitelist }}
                    </Button>
                  </div>
                </div>
              </CardHeader>
              <CardContent class="hc-art-footer hc-art-footer-tight">
                <div class="hc-shield-list">
                  <div v-for="row in shieldRows" :key="row.id" class="hc-shield-row">
                    <div class="hc-shield-meta">
                      <strong>{{ row.app }}</strong>
                      <span>{{ row.rule }}</span>
                    </div>
                    <div class="hc-shield-right">
                      <Badge
                        :variant="row.blocked ? 'secondary' : 'outline'"
                        class="hc-shield-badge"
                      >
                        {{ row.blocked ? copy.showcases.control.blockedLabel : copy.showcases.control.allowedLabel }}
                      </Badge>
                      <Switch
                        :model-value="row.blocked"
                        size="sm"
                        @update:model-value="(v: boolean) => onToggleShield(row.id, v)"
                      />
                    </div>
                  </div>
                </div>
              </CardContent>
            </Card>
          </div>
        </div>
      </div>
    </section>

    <!-- 5. REAL ANDROID APP SCREENSHOTS GALLERY -->
    <section class="hc-section hc-gallery-section">
      <div class="hc-wrap">
        <div class="hc-gallery-head">
          <Badge variant="outline" class="hc-section-badge">{{ copy.gallery.badge }}</Badge>
          <h2 class="hc-section-title">{{ copy.gallery.title }}</h2>
          <p class="hc-section-desc hc-gallery-sub">{{ copy.gallery.subtitle }}</p>
          <span class="hc-zoom-hint">{{ copy.gallery.zoomHint }}</span>
        </div>

        <!-- Desktop & Tablet: 4-Up / 2x2 Framed Real Phone Showcase -->
        <div class="hc-gallery-grid">
          <button
            v-for="screen in copy.gallery.screens"
            :key="screen.id"
            type="button"
            class="hc-shot-card"
            @click="zoomedScreen = screen"
          >
            <div class="hc-phone-bezel">
              <img
                :src="screenshotSrc(screen.id)"
                :alt="screen.title"
                class="hc-shot-img"
                loading="lazy"
              />
            </div>
            <div class="hc-shot-meta">
              <strong>{{ screen.title }}</strong>
              <span>{{ screen.caption }}</span>
            </div>
          </button>
        </div>

        <!-- Mobile: Thumb-friendly TileUI Tab Switcher for Single Large Phone Frame -->
        <div class="hc-gallery-mobile">
          <Tabs v-model="activeGalleryTab" default-value="monitor-top">
            <TabsList class="hc-gallery-tabs-list">
              <TabsTrigger
                v-for="screen in copy.gallery.screens"
                :key="screen.id"
                :value="screen.id"
              >
                {{ screen.shortTab }}
              </TabsTrigger>
            </TabsList>

            <TabsContent
              v-for="screen in copy.gallery.screens"
              :key="screen.id"
              :value="screen.id"
            >
              <div class="hc-mobile-shot-wrap">
                <button
                  type="button"
                  class="hc-phone-bezel hc-phone-bezel-mobile"
                  @click="zoomedScreen = screen"
                >
                  <img
                    :src="screenshotSrc(screen.id)"
                    :alt="screen.title"
                    class="hc-shot-img"
                  />
                </button>
                <div class="hc-shot-meta hc-shot-meta-center">
                  <strong>{{ screen.title }}</strong>
                  <span>{{ screen.caption }}</span>
                </div>
              </div>
            </TabsContent>
          </Tabs>
        </div>
      </div>

      <!-- Lightbox Modal for Enlarged Real Screenshot -->
      <transition name="hc-toast">
        <div
          v-if="zoomedScreen"
          class="hc-lightbox"
          role="dialog"
          aria-modal="true"
          @click.self="zoomedScreen = null"
        >
          <div class="hc-lightbox-inner">
            <div class="hc-lightbox-bar">
              <div>
                <strong>{{ zoomedScreen.title }}</strong>
                <span>{{ zoomedScreen.caption }}</span>
              </div>
              <Button variant="outline" size="sm" @click="zoomedScreen = null">
                {{ copy.gallery.closeLabel }}
              </Button>
            </div>
            <div class="hc-lightbox-frame">
              <img
                :src="screenshotSrc(zoomedScreen.id)"
                :alt="zoomedScreen.title"
                class="hc-lightbox-img"
              />
            </div>
          </div>
        </div>
      </transition>
    </section>

    <!-- 6. SHORT INTERACTIVE CODE EXAMPLES -->
    <section class="hc-section hc-section-alt">
      <div class="hc-wrap hc-example-grid">
        <div class="hc-example-left">
          <Badge variant="outline" class="hc-section-badge">{{ copy.examples.badge }}</Badge>
          <h2 class="hc-section-title">{{ copy.examples.title }}</h2>
          <p class="hc-section-desc">{{ copy.examples.description }}</p>

          <a :href="localeLink('/dev/userscript-library')" class="hc-dev-link">
            {{ copy.examples.devLinkLabel }}
          </a>
        </div>

        <div class="hc-example-right">
          <Tabs v-model="activeExampleTab" default-value="userscript">
            <div class="hc-code-toolbar">
              <TabsList class="hc-example-tabs-list">
                <TabsTrigger
                  v-for="item in copy.examples.items"
                  :key="item.id"
                  :value="item.id"
                >
                  {{ item.label }}
                </TabsTrigger>
              </TabsList>

              <Button variant="outline" size="sm" @click="copyCurrentCode">
                {{ copiedCode ? copy.examples.copiedLabel : copy.examples.copyLabel }}
              </Button>
            </div>

            <TabsContent
              v-for="item in copy.examples.items"
              :key="item.id"
              :value="item.id"
            >
              <div class="hc-code-surface">
                <div class="hc-code-filebar">{{ item.filename }}</div>
                <div class="hc-code-scroll">
                  <div class="hc-code-lines">
                    <div v-for="(line, idx) in item.lines" :key="idx" class="hc-code-line">
                      <span class="hc-line-no">{{ String(idx + 1).padStart(2, '0') }}</span>
                      <span class="hc-line-text">
                        <template v-if="line.length === 1 && line[0].text === ''">&nbsp;</template>
                        <template v-else>
                          <span
                            v-for="(tok, tIdx) in line"
                            :key="tIdx"
                            :class="tok.kind ? `tok-${tok.kind}` : ''"
                          >{{ tok.text }}</span>
                        </template>
                      </span>
                    </div>
                  </div>
                </div>
                <div class="hc-code-summary">{{ item.summary }}</div>
              </div>
            </TabsContent>
          </Tabs>
        </div>
      </div>
    </section>

    <!-- 7. FAQ ACCORDION -->
    <section class="hc-section">
      <div class="hc-wrap hc-faq-wrap">
        <div class="hc-faq-head">
          <Badge variant="outline" class="hc-section-badge">{{ copy.faq.badge }}</Badge>
          <h2 class="hc-section-title">{{ copy.faq.title }}</h2>
          <p class="hc-section-desc">{{ copy.faq.subtitle }}</p>
        </div>

        <Accordion type="single" collapsible :default-value="copy.faq.items[0]?.id" class="hc-accordion">
          <AccordionItem
            v-for="item in copy.faq.items"
            :key="item.id"
            :value="item.id"
          >
            <AccordionTrigger class="hc-acc-trigger">
              {{ item.question }}
            </AccordionTrigger>
            <AccordionContent class="hc-acc-content">
              {{ item.answer }}
            </AccordionContent>
          </AccordionItem>
        </Accordion>
      </div>
    </section>

    <!-- 8. QUICK DOCS DIRECTORY + FINALE CTA -->
    <section class="hc-section hc-section-bottom">
      <div class="hc-wrap">
        <div class="hc-docs-head">
          <Badge variant="outline" class="hc-section-badge">{{ copy.docs.badge }}</Badge>
          <h2 class="hc-section-title">{{ copy.docs.title }}</h2>
        </div>

        <div class="hc-doc-list">
          <a
            v-for="doc in copy.docs.items"
            :key="doc.num"
            :href="localeLink(doc.path)"
            class="hc-doc-row"
          >
            <span class="hc-doc-num">{{ doc.num }}</span>
            <span class="hc-doc-title">{{ doc.title }}</span>
            <span class="hc-doc-desc">{{ doc.desc }}</span>
            <span class="hc-doc-arrow">→</span>
          </a>
        </div>

        <div class="hc-finale">
          <div class="hc-finale-rings" aria-hidden="true">
            <svg viewBox="0 0 380 380" fill="none">
              <circle cx="190" cy="190" r="170" stroke="#C8FF2E" stroke-opacity="0.18" stroke-dasharray="4 8" />
              <circle cx="190" cy="190" r="118" stroke="#FFFFFF" stroke-opacity="0.14" />
              <circle cx="190" cy="190" r="68" stroke="#C8FF2E" stroke-opacity="0.42" stroke-width="1.5" />
            </svg>
          </div>

          <div class="hc-finale-body">
            <h2>{{ copy.finale.title }}</h2>
            <p>{{ copy.finale.subtitle }}</p>
            <div class="hc-finale-actions">
              <a :href="releasesUrl" target="_blank" rel="noreferrer" class="hc-link-reset">
                <Button size="lg" class="hc-finale-primary">{{ copy.finale.primaryCta }}</Button>
              </a>
              <a :href="localeLink('/guide/getting-started')" class="hc-link-reset">
                <Button variant="outline" size="lg" class="hc-finale-outline">
                  {{ copy.finale.secondaryCta }}
                </Button>
              </a>
            </div>
            <div class="hc-finale-meta">{{ copy.finale.meta }}</div>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.hc-site {
  position: relative;
  overflow-x: clip;
  width: 100%;
  background: var(--hc-bg);
  color: var(--hc-ink);
}

.hc-wrap {
  max-width: 1140px;
  margin: 0 auto;
  padding: 0 24px;
  position: relative;
  z-index: 2;
}

.hc-link-reset {
  text-decoration: none !important;
  display: inline-flex;
}

.hc-live-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--hc-acid-text);
  box-shadow: 0 0 8px rgba(200, 255, 46, 0.6);
  flex-shrink: 0;
}

/* 1. HERO */
.hc-hero {
  position: relative;
  padding: 80px 0 88px;
}

.hc-aperture-bg {
  position: absolute;
  top: -70px;
  right: max(-90px, calc(50% - 720px));
  width: 640px;
  height: 640px;
  pointer-events: none;
  color: var(--hc-ink);
  z-index: 1;
}

.hc-aperture-svg {
  width: 100%;
  height: 100%;
  animation: hc-spin 72s linear infinite;
}

@keyframes hc-spin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}

@media (prefers-reduced-motion: reduce) {
  .hc-aperture-svg { animation: none; }
}

.hc-hero-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(0, 0.92fr);
  gap: 56px;
  align-items: center;
}

.hc-hero-left,
.hc-hero-right {
  min-width: 0;
  max-width: 100%;
}

.hc-eyebrow-wrap {
  margin-bottom: 24px;
}

.hc-hero-badge {
  gap: 8px;
  padding: 5px 12px !important;
  font-size: 12.5px !important;
  font-weight: 500 !important;
  background: var(--hc-surface) !important;
  border-color: var(--hc-rule) !important;
  color: var(--hc-ink-2) !important;
}

.hc-hero-title {
  margin: 0 0 22px;
  font-size: clamp(2.05rem, 3.85vw, 3.2rem);
  font-weight: 800;
  line-height: 1.15;
  letter-spacing: -0.03em;
  color: var(--hc-ink);
}

.hc-hl {
  position: relative;
  display: inline-block;
  z-index: 1;
}

.hc-hl::after {
  content: '';
  position: absolute;
  left: -2px;
  right: -2px;
  bottom: 0.06em;
  height: var(--hc-highlight-bar-h);
  background: var(--hc-acid);
  opacity: var(--hc-highlight-bar-opacity);
  z-index: -1;
}

.hc-hl-text {
  color: var(--hc-highlight-fg);
}

.hc-hero-subtitle {
  margin: 0 0 32px;
  font-size: 17px;
  line-height: 1.72;
  color: var(--hc-ink-2);
  max-width: 520px;
}

.hc-hero-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}

.hc-primary-btn {
  font-weight: 700 !important;
}

.hc-outline-btn {
  font-weight: 600 !important;
}

.hc-ghost-btn {
  color: var(--hc-ink-2) !important;
  font-family: var(--vp-font-family-mono) !important;
}

.hc-btn-icon {
  width: 16px;
  height: 16px;
}

.hc-hero-footnote {
  margin: 0;
  font-size: 13px;
  color: var(--hc-ink-3);
}

/* Hero Device Preview */
.hc-device-shell {
  position: relative;
  max-width: 440px;
  margin-left: auto;
}

.hc-tick {
  position: absolute;
  font-family: var(--vp-font-family-mono);
  font-size: 13px;
  line-height: 1;
  color: var(--hc-acid-text);
  user-select: none;
  z-index: 4;
}

.hc-tick-tl { top: -8px; left: -6px; }
.hc-tick-tr { top: -8px; right: -6px; }
.hc-tick-bl { bottom: -7px; left: -6px; }
.hc-tick-br { bottom: -7px; right: -6px; }

.hc-device-card {
  box-shadow:
    0 0 80px -28px rgba(200, 255, 46, 0.22),
    0 28px 60px -22px rgba(0, 0, 0, 0.45);
}

.hc-dev-header {
  padding-bottom: 12px !important;
}

.hc-dev-head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.hc-dev-title {
  font-size: 15.5px !important;
  font-weight: 700 !important;
}

.hc-connected-badge {
  gap: 6px;
  font-size: 11.5px !important;
  color: var(--hc-acid-text) !important;
  border-color: var(--hc-rule) !important;
  background: var(--hc-acid-bg) !important;
}

.hc-dev-content {
  position: relative;
  padding: 4px 24px 24px !important;
}

.hc-toast {
  position: absolute;
  left: 20px;
  right: 20px;
  bottom: 14px;
  z-index: 10;
  padding: 8px 12px;
  border-radius: 6px;
  background: var(--primary);
  color: var(--primary-foreground);
  font-size: 12.5px;
  font-weight: 700;
  text-align: center;
  box-shadow: 0 10px 24px rgba(0, 0, 0, 0.28);
}

.hc-dev-tabs-list {
  width: 100% !important;
  display: grid !important;
  grid-template-columns: repeat(3, 1fr);
}

.hc-tab-pane {
  margin-top: 14px;
  min-height: 244px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.hc-status-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 14px;
  border-radius: 8px;
  background: var(--hc-surface-2);
  border: 1px solid var(--hc-rule);
  border-left: 3px solid var(--hc-acid-text);
}

.hc-strip-title {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--hc-ink);
}

.hc-strip-sub {
  font-size: 12px;
  color: var(--hc-ink-2);
  margin-top: 2px;
}

.hc-acid-badge {
  flex-shrink: 0;
  font-size: 11px !important;
}

.hc-mini-hint {
  font-size: 12px;
  color: var(--hc-ink-3);
}

.hc-app-row,
.hc-script-row,
.hc-log-row {
  padding: 11px 13px;
  border-radius: 8px;
  background: var(--hc-bg);
  border: 1px solid var(--hc-rule);
}

.hc-app-row,
.hc-script-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.hc-app-meta,
.hc-script-meta {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.hc-app-name-line {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}

.hc-app-name-line strong {
  font-size: 13.5px;
  color: var(--hc-ink);
}

.hc-mini-tag {
  font-size: 10.5px !important;
  padding: 2px 7px !important;
}

.hc-app-url {
  font-size: 12px;
  color: var(--hc-ink-3);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.hc-inject-btn {
  flex-shrink: 0;
}

.hc-log-top {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.hc-log-top strong {
  font-size: 13px;
  color: var(--hc-ink);
}

.hc-log-badge {
  font-size: 10.5px !important;
  padding: 2px 7px !important;
}

.hc-log-sub {
  font-size: 12px;
  color: var(--hc-ink-3);
}

/* 2. STATS BAND */
.hc-stats-band {
  border-top: 1px solid var(--hc-rule);
  border-bottom: 1px solid var(--hc-rule);
  padding: 40px 0;
}

.hc-stats-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 24px;
  text-align: center;
}

.hc-stat-val {
  font-size: clamp(1.35rem, 2.1vw, 1.85rem);
  font-weight: 800;
  line-height: 1.2;
  letter-spacing: -0.025em;
  white-space: nowrap;
  color: var(--hc-ink);
  margin-bottom: 6px;
}

.hc-stat-label {
  font-size: 13px;
  color: var(--hc-ink-3);
}

/* 3. PAIN-POINT INTERLUDE */
.hc-interlude {
  padding: 104px 0;
  border-bottom: 1px solid var(--hc-rule);
}

.hc-interlude-inner {
  max-width: 780px;
  text-align: center;
}

.hc-pain-copy {
  margin: 0 0 26px;
  font-size: clamp(1.2rem, 2.3vw, 1.72rem);
  font-weight: 500;
  line-height: 1.6;
  color: var(--hc-ink-3);
}

.hc-punchline {
  margin: 0;
  font-size: clamp(1.4rem, 2.6vw, 1.95rem);
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--hc-acid-text);
}

/* 4. ALTERNATING Z-PATTERN STORIES WITH ILLUSTRATIONS */
.hc-stories {
  padding: 96px 0;
  border-bottom: 1px solid var(--hc-rule);
}

.hc-stories-stack {
  display: flex;
  flex-direction: column;
  gap: 72px;
}

.hc-story-row {
  display: grid;
  grid-template-columns: minmax(0, 0.88fr) minmax(0, 1.12fr);
  gap: 56px;
  align-items: center;
}

.hc-story-copy,
.hc-story-visual {
  min-width: 0;
}

.hc-section-badge {
  margin-bottom: 16px;
  font-size: 12px !important;
  color: var(--hc-acid-text) !important;
  background: var(--hc-acid-bg) !important;
  border-color: transparent !important;
}

.hc-story-title {
  margin: 0 0 14px;
  font-size: clamp(1.65rem, 2.9vw, 2.2rem);
  font-weight: 800;
  line-height: 1.22;
  letter-spacing: -0.025em;
  color: var(--hc-ink);
}

.hc-story-desc {
  margin: 0 0 22px;
  font-size: 16px;
  line-height: 1.72;
  color: var(--hc-ink-2);
}

.hc-bullet-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.hc-bullet-list li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  font-size: 14.5px;
  line-height: 1.55;
  color: var(--hc-ink-2);
}

.hc-bullet-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--hc-acid-text);
  flex-shrink: 0;
  margin-top: 8px;
}

.hc-visual-card {
  width: 100%;
}

.hc-art-card {
  gap: 0 !important;
}

.hc-art-frame {
  position: relative;
  width: 100%;
  aspect-ratio: 16 / 10;
  background: #111115;
  overflow: hidden;
  border-bottom: 1px solid var(--hc-rule);
}

.hc-art-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.hc-art-footer {
  padding: 20px 22px 22px !important;
}

.hc-art-ctrl-header {
  padding: 18px 22px 12px !important;
}

.hc-art-footer-tight {
  padding: 0 22px 22px !important;
}

.hc-vc-title {
  font-size: 15.5px !important;
  font-weight: 700 !important;
}

.hc-hub-nodes {
  width: 100%;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.hc-hub-node {
  padding: 12px 10px;
  border-radius: 8px;
  background: var(--hc-bg);
  border: 1px solid var(--hc-rule);
  text-align: center;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.hc-hub-node.is-active {
  border-color: var(--hc-acid-text);
  background: var(--hc-acid-bg);
}

.hc-hub-node strong {
  font-size: 13px;
  color: var(--hc-ink);
}

.hc-hub-node span {
  font-size: 11px;
  line-height: 1.4;
  color: var(--hc-ink-2);
}

.hc-import-list {
  width: 100% !important;
  display: grid !important;
  grid-template-columns: repeat(3, 1fr);
}

.hc-import-pane {
  margin-top: 14px;
}

.hc-import-box {
  padding: 12px 14px;
  border-radius: 8px;
  background: var(--hc-bg);
  border: 1px solid var(--hc-rule);
  display: flex;
  flex-direction: column;
  gap: 5px;
  margin-bottom: 10px;
}

.hc-import-k {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--hc-ink-3);
}

.hc-import-v {
  font-family: var(--vp-font-family-mono);
  font-size: 12.5px;
  color: var(--hc-acid-text);
  overflow-wrap: anywhere;
}

.hc-import-hint {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--hc-ink-2);
}

.hc-ctrl-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.hc-mode-pills {
  display: inline-flex;
  gap: 4px;
}

.hc-shield-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.hc-shield-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--hc-bg);
  border: 1px solid var(--hc-rule);
}

.hc-shield-meta {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.hc-shield-meta strong {
  font-size: 13px;
  color: var(--hc-ink);
}

.hc-shield-meta span {
  font-family: var(--vp-font-family-mono);
  font-size: 11px;
  color: var(--hc-ink-3);
  overflow-wrap: anywhere;
}

.hc-shield-right {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.hc-shield-badge {
  font-size: 10.5px !important;
}

/* 5. REAL ANDROID APP SCREENSHOTS GALLERY */
.hc-gallery-section {
  background: var(--hc-surface-2);
}

.hc-gallery-head {
  text-align: center;
  max-width: 680px;
  margin: 0 auto 48px;
}

.hc-gallery-sub {
  margin-bottom: 10px !important;
}

.hc-zoom-hint {
  display: inline-block;
  font-family: var(--vp-font-family-mono);
  font-size: 12px;
  color: var(--hc-ink-3);
}

.hc-gallery-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 24px;
  align-items: start;
}

.hc-shot-card {
  text-align: left;
  background: transparent;
  border: none;
  padding: 0;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 16px;
  transition: transform 0.22s cubic-bezier(0.22, 1, 0.36, 1);
}

.hc-shot-card:hover {
  transform: translateY(-6px);
}

.hc-phone-bezel {
  position: relative;
  width: 100%;
  border-radius: 26px;
  padding: 8px;
  background: #141418;
  border: 1px solid var(--hc-rule);
  box-shadow: 0 22px 48px -20px rgba(0, 0, 0, 0.45);
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
  overflow: hidden;
}

.hc-shot-card:hover .hc-phone-bezel {
  border-color: var(--hc-acid-text);
  box-shadow:
    0 0 0 1px var(--hc-acid-bg),
    0 26px 54px -18px rgba(0, 0, 0, 0.55);
}

.hc-shot-img {
  width: 100%;
  height: auto;
  display: block;
  border-radius: 19px;
  aspect-ratio: 9 / 20;
  object-fit: cover;
  object-position: top center;
}

.hc-shot-meta {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 0 4px;
}

.hc-shot-meta strong {
  font-size: 15px;
  font-weight: 700;
  color: var(--hc-ink);
}

.hc-shot-meta span {
  font-size: 13px;
  line-height: 1.55;
  color: var(--hc-ink-2);
}

.hc-gallery-mobile {
  display: none;
}

.hc-gallery-tabs-list {
  width: 100% !important;
  display: grid !important;
  grid-template-columns: repeat(4, 1fr);
}

.hc-mobile-shot-wrap {
  margin-top: 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 18px;
}

.hc-phone-bezel-mobile {
  max-width: 286px;
  cursor: pointer;
}

.hc-shot-meta-center {
  text-align: center;
  max-width: 340px;
}

/* Lightbox Modal */
.hc-lightbox {
  position: fixed;
  inset: 0;
  z-index: 200;
  background: rgba(9, 9, 11, 0.84);
  backdrop-filter: blur(10px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
}

.hc-lightbox-inner {
  width: 100%;
  max-width: 440px;
  max-height: 92vh;
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 18px;
  border-radius: 16px;
  background: var(--hc-surface);
  border: 1px solid var(--hc-rule);
  box-shadow: 0 30px 80px rgba(0, 0, 0, 0.65);
}

.hc-lightbox-bar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.hc-lightbox-bar strong {
  display: block;
  font-size: 15px;
  color: var(--hc-ink);
}

.hc-lightbox-bar span {
  display: block;
  font-size: 12.5px;
  color: var(--hc-ink-2);
  margin-top: 2px;
}

.hc-lightbox-frame {
  overflow-y: auto;
  border-radius: 16px;
  border: 1px solid var(--hc-rule);
  background: #09090b;
}

.hc-lightbox-img {
  width: 100%;
  height: auto;
  display: block;
}

/* 6. CODE EXAMPLES */
.hc-section {
  padding: 88px 0;
  border-bottom: 1px solid var(--hc-rule);
}

.hc-section-alt {
  background: var(--hc-bg);
}

.hc-section-bottom {
  border-bottom: none;
  padding-bottom: 76px;
}

.hc-section-title {
  margin: 0 0 12px;
  font-size: clamp(1.65rem, 3vw, 2.25rem);
  font-weight: 800;
  line-height: 1.2;
  letter-spacing: -0.025em;
  color: var(--hc-ink);
}

.hc-section-desc {
  margin: 0 0 24px;
  font-size: 16px;
  line-height: 1.7;
  color: var(--hc-ink-2);
}

.hc-example-grid {
  display: grid;
  grid-template-columns: minmax(0, 0.8fr) minmax(0, 1.2fr);
  gap: 48px;
  align-items: start;
}

.hc-example-left,
.hc-example-right {
  min-width: 0;
}

.hc-dev-link {
  display: inline-block;
  font-size: 13.5px;
  color: var(--hc-ink-3);
  text-decoration: none;
  border-bottom: 1px solid var(--hc-rule);
  padding-bottom: 2px;
}

.hc-dev-link:hover {
  color: var(--hc-acid-text);
  border-color: var(--hc-acid-text);
}

.hc-code-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.hc-code-surface {
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid #27272a;
  background: #0d0d11;
  color: #fafafa;
}

.hc-code-filebar {
  padding: 10px 16px;
  font-family: var(--vp-font-family-mono);
  font-size: 12px;
  color: #a1a1aa;
  background: #0a0a0d;
  border-bottom: 1px solid #222228;
}

.hc-code-scroll {
  overflow-x: auto;
}

.hc-code-lines {
  padding: 16px 0;
  font-family: var(--vp-font-family-mono);
  font-size: 13px;
  line-height: 1.72;
  min-width: max-content;
}

.hc-code-line {
  display: flex;
  padding: 0 18px;
}

.hc-line-no {
  width: 32px;
  flex-shrink: 0;
  color: #52525b;
  user-select: none;
}

.hc-line-text {
  color: #e4e4e7;
  white-space: pre;
}

.tok-comment { color: #71717a; }
.tok-meta { color: #c8ff2e; }
.tok-keyword { color: #fb923c; }
.tok-string { color: #67e8f9; }
.tok-fn { color: #fde047; }
.tok-number { color: #c4b5fd; }

.hc-code-summary {
  padding: 12px 16px;
  font-size: 13px;
  color: #a1a1aa;
  background: #0a0a0d;
  border-top: 1px solid #222228;
}

/* 7. FAQ ACCORDION */
.hc-faq-wrap {
  max-width: 820px;
}

.hc-faq-head {
  text-align: center;
  margin-bottom: 36px;
}

.hc-accordion {
  border-top: 1px solid var(--hc-rule);
}

.hc-acc-trigger {
  font-size: 16px !important;
  font-weight: 600 !important;
  padding: 20px 4px !important;
  color: var(--hc-ink) !important;
}

.hc-acc-content {
  font-size: 15px !important;
  line-height: 1.72 !important;
  color: var(--hc-ink-2) !important;
  padding-inline: 4px;
}

/* 8. DOCS DIRECTORY + FINALE */
.hc-docs-head {
  margin-bottom: 28px;
}

.hc-doc-list {
  border-top: 1px solid var(--hc-rule);
  margin-bottom: 56px;
}

.hc-doc-row {
  display: grid;
  grid-template-columns: 42px 220px minmax(0, 1fr) 28px;
  align-items: center;
  gap: 16px;
  padding: 18px 12px;
  border-bottom: 1px solid var(--hc-rule);
  text-decoration: none;
  color: inherit;
  transition: background-color 0.15s ease, padding-left 0.15s ease;
}

.hc-doc-row:hover {
  background: var(--hc-surface);
  padding-left: 18px;
}

.hc-doc-num {
  font-family: var(--vp-font-family-mono);
  font-size: 12px;
  font-weight: 700;
  color: var(--hc-acid-text);
}

.hc-doc-title {
  font-size: 15.5px;
  font-weight: 700;
  color: var(--hc-ink);
}

.hc-doc-desc {
  font-size: 14.5px;
  color: var(--hc-ink-2);
}

.hc-doc-arrow {
  font-family: var(--vp-font-family-mono);
  font-size: 16px;
  color: var(--hc-ink-3);
  text-align: right;
  transition: transform 0.15s ease, color 0.15s ease;
}

.hc-doc-row:hover .hc-doc-arrow {
  transform: translateX(4px);
  color: var(--hc-acid-text);
}

/* Finale */
.hc-finale {
  position: relative;
  overflow: hidden;
  border-radius: 16px;
  background: #09090b;
  color: #fafafa;
  border: 1px solid #27272a;
  padding: 56px 48px;
}

.hc-finale-rings {
  position: absolute;
  right: -50px;
  top: 50%;
  transform: translateY(-50%);
  width: 380px;
  height: 380px;
  pointer-events: none;
}

.hc-finale-body {
  position: relative;
  z-index: 2;
  max-width: 560px;
}

.hc-finale h2 {
  margin: 0 0 12px;
  font-size: clamp(1.75rem, 3.2vw, 2.5rem);
  font-weight: 800;
  line-height: 1.18;
  color: #fafafa;
}

.hc-finale p {
  margin: 0 0 26px;
  font-size: 15.5px;
  line-height: 1.7;
  color: #a1a1aa;
}

.hc-finale-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 18px;
}

.hc-finale-primary {
  background: #c8ff2e !important;
  color: #09090b !important;
  font-weight: 700 !important;
}

.hc-finale-outline {
  background: transparent !important;
  color: #fafafa !important;
  border-color: #3f3f46 !important;
}

.hc-finale-meta {
  font-family: var(--vp-font-family-mono);
  font-size: 12px;
  color: #71717a;
}

/* Transitions */
.hc-toast-enter-active,
.hc-toast-leave-active {
  transition: opacity 0.18s ease, transform 0.18s ease;
}

.hc-toast-enter-from,
.hc-toast-leave-to {
  opacity: 0;
  transform: translateY(5px);
}

/* Tablet (<= 1024px) */
@media (max-width: 1024px) {
  .hc-hero-grid,
  .hc-story-row,
  .hc-example-grid {
    grid-template-columns: minmax(0, 1fr);
    gap: 36px;
  }

  .hc-story-reverse .hc-story-visual {
    order: 2;
  }

  .hc-story-reverse .hc-story-copy {
    order: 1;
  }

  .hc-device-shell {
    margin: 0 auto;
  }

  .hc-gallery-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 28px;
    max-width: 660px;
    margin: 0 auto;
  }

  .hc-doc-row {
    grid-template-columns: 38px minmax(0, 1fr) 24px;
  }

  .hc-doc-desc {
    display: none;
  }
}

/* Mobile (<= 640px) */
@media (max-width: 640px) {
  .hc-wrap {
    padding: 0 16px;
  }

  .hc-hero {
    padding: 36px 0 48px;
  }

  .hc-hero-title {
    font-size: 1.9rem;
    margin-bottom: 16px;
  }

  .hc-hero-subtitle {
    font-size: 15px;
    margin-bottom: 24px;
  }

  .hc-hero-actions {
    gap: 10px;
  }

  .hc-cta-primary-wrap,
  .hc-cta-secondary-wrap {
    flex: 1 1 auto;
  }

  .hc-cta-primary-wrap :deep(button),
  .hc-cta-secondary-wrap :deep(button) {
    width: 100%;
  }

  .hc-ghost-btn {
    padding-inline: 2px !important;
    height: 32px !important;
  }

  .hc-gallery-tabs-list :deep([role='tab']) {
    padding: 0 0.35rem !important;
    font-size: 12px !important;
  }

  .hc-dev-header {
    padding: 16px 16px 10px !important;
  }

  .hc-dev-content {
    padding: 4px 16px 18px !important;
  }

  .hc-stats-band {
    padding: 28px 0;
  }

  .hc-stats-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 20px 12px;
  }

  .hc-stat-item:last-child:nth-child(odd) {
    grid-column: 1 / -1;
  }

  .hc-interlude {
    padding: 56px 0;
  }

  .hc-stories,
  .hc-section {
    padding: 56px 0;
  }

  .hc-stories-stack {
    gap: 48px;
  }

  .hc-art-footer {
    padding: 16px !important;
  }

  .hc-art-ctrl-header {
    padding: 16px 16px 10px !important;
  }

  .hc-art-footer-tight {
    padding: 0 16px 16px !important;
  }

  .hc-hub-nodes {
    grid-template-columns: minmax(0, 1fr);
  }

  .hc-shield-row {
    flex-wrap: wrap;
    gap: 8px;
  }

  .hc-shield-right {
    margin-left: auto;
  }

  /* Switch gallery to clean single-phone TileUI Tabs on mobile */
  .hc-gallery-grid {
    display: none;
  }

  .hc-gallery-mobile {
    display: block;
  }

  .hc-gallery-head {
    margin-bottom: 28px;
  }

  .hc-code-toolbar {
    flex-direction: column;
    align-items: stretch;
  }

  .hc-example-tabs-list {
    width: 100% !important;
    display: grid !important;
    grid-template-columns: repeat(2, 1fr);
  }

  .hc-code-lines {
    font-size: 12px;
  }

  .hc-acc-trigger {
    font-size: 15px !important;
    padding: 16px 2px !important;
  }

  .hc-tick {
    display: none;
  }

  .hc-finale {
    padding: 32px 20px;
  }

  .hc-finale-actions {
    flex-direction: column;
  }

  .hc-finale-actions .hc-link-reset,
  .hc-finale-actions :deep(button) {
    width: 100%;
  }

  .hc-finale-rings {
    opacity: 0.28;
  }
}
</style>

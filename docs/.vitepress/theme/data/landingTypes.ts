export interface CodeToken {
  text: string
  kind?: 'comment' | 'meta' | 'keyword' | 'string' | 'fn' | 'number'
}

export interface LandingDemoScript {
  id: string
  name: string
  desc: string
  tag: string
  enabled: boolean
}

export interface LandingDemoLog {
  id: string
  ok: boolean
  statusLabel: string
  script: string
  page: string
  time: string
}

export interface LandingExampleTab {
  id: 'userscript' | 'eruda'
  label: string
  filename: string
  summary: string
  lines: CodeToken[][]
}

export interface LandingFaqItem {
  id: string
  question: string
  answer: string
}

export interface LandingDocItem {
  num: string
  title: string
  desc: string
  path: string
}

export interface LandingGalleryScreen {
  id: 'monitor-top' | 'monitor-live' | 'editor' | 'logs'
  shortTab: string
  title: string
  caption: string
}

export interface LandingCopy {
  hero: {
    badge: string
    titleLine1Prefix: string
    titleHighlight: string
    titleLine2: string
    subtitle: string
    primaryCta: string
    secondaryCta: string
    githubCta: string
    footnote: string
  }
  preview: {
    appName: string
    connectedPill: string
    bannerTitle: string
    bannerSubPrefix: string
    bannerSubMid: string
    bannerSubSuffix: string
    runningBadge: string
    injectHint: string
    injectButton: string
    injectedToastPrefix: string
    injectedToastSuffix: string
    scriptsHint: string
    scriptOnSuffix: string
    scriptOffSuffix: string
    logsHint: string
    tabs: {
      monitor: string
      scripts: string
      logs: string
    }
    apps: Array<{
      name: string
      url: string
      tag: string
    }>
    initialScripts: LandingDemoScript[]
    initialLogs: LandingDemoLog[]
  }
  stats: Array<{
    value: string
    label: string
  }>
  interlude: {
    painLines: string[]
    punchline: string
  }
  showcases: {
    discovery: {
      badge: string
      title: string
      description: string
      bullets: string[]
      diagramCenter: string
      diagramCenterSub: string
      nodes: Array<{
        title: string
        sub: string
        active?: boolean
      }>
    }
    scripts: {
      badge: string
      title: string
      description: string
      bullets: string[]
      cardTitle: string
      cardSubtitle: string
      importTabs: Array<{
        id: string
        label: string
        sampleLabel: string
        sampleValue: string
        hint: string
      }>
    }
    control: {
      badge: string
      title: string
      description: string
      bullets: string[]
      cardTitle: string
      modeBlacklist: string
      modeWhitelist: string
      shieldRows: Array<{
        id: string
        app: string
        rule: string
        blocked: boolean
      }>
      blockedLabel: string
      allowedLabel: string
      logTitle: string
    }
  }
  gallery: {
    badge: string
    title: string
    subtitle: string
    zoomHint: string
    closeLabel: string
    screens: LandingGalleryScreen[]
  }
  examples: {
    badge: string
    title: string
    description: string
    copyLabel: string
    copiedLabel: string
    devLinkLabel: string
    items: LandingExampleTab[]
  }
  faq: {
    badge: string
    title: string
    subtitle: string
    items: LandingFaqItem[]
  }
  docs: {
    badge: string
    title: string
    items: LandingDocItem[]
  }
  finale: {
    title: string
    subtitle: string
    primaryCta: string
    secondaryCta: string
    meta: string
  }
}

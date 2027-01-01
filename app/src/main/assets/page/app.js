import { createGroupEditor } from './group-editor.js'
import { setupUpdates } from './update.js'
(() => {
  const $ = (selector) => document.querySelector(selector)
  const sessionTag = $('meta[name="pc-session"]')
  let bridgeToken = ''
  try { bridgeToken = window.NovaSystem?.getSessionToken?.() || '' } catch {}
  const sessionToken = sessionTag?.content || bridgeToken
  if (!/^[a-f0-9]{48}$/.test(sessionToken || '')) {
    $('#banner-text').textContent = '客户端启动异常，请退出并重新打开应用。'
    $('#banner').classList.remove('hidden')
    $('#pill-text').textContent = '等待重新加载'
    return
  }
  sessionTag.remove()

  const ui = {
    snap: null,
    tab: 'overview',
    busy: 0,
    refreshing: false,
    testAll: false,
    batch: null,
    reloading: false,
    routeSig: '',
    routeDraft: Object.create(null),
    openProfile: null,
    profileText: Object.create(null),
    selectedGroup: null,
    testing: new Set(),
    delays: new Map(),
    rates: { up: [], down: [] },
    previousTraffic: null,
    paused: false,
    powerBusy: false,
    savingAppearance: false,
    refreshAgain: false,
    refreshTimer: 0,
    startupChecks: 0,
    logs: null,
    logsAt: 0,
    dismissedError: null,
    confirmDelete: null,
    confirmTimer: 0,
    toastTimer: 0,
  }

  // ── tiny DOM helper (text only: names from subscriptions are untrusted) ──
  function el(tag, props, ...children) {
    const node = document.createElement(tag)
    if (props) {
      for (const [key, value] of Object.entries(props)) {
        if (value === null || value === undefined || value === false) continue
        if (key === 'class') node.className = value
        else if (key === 'text') node.textContent = value
        else if (key === 'disabled') node.disabled = Boolean(value)
        else if (key === 'checked') node.checked = Boolean(value)
        else if (key === 'value') node.value = value
        else if (key === 'onclick') node.addEventListener('click', value)
        else if (key === 'onchange') node.addEventListener('change', value)
        else node.setAttribute(key, value === true ? '' : String(value))
      }
    }
    for (const child of children.flat(Infinity)) {
      if (child === null || child === undefined || child === false) continue
      node.append(child instanceof Node ? child : document.createTextNode(String(child)))
    }
    return node
  }

  const symbols = {
    close: 'M6 6l12 12M18 6 6 18',
    info: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0ZM12 11v6m0-10v.3',
    plus: 'M12 5v14M5 12h14',
    download: 'M12 3v12m-5-5 5 5 5-5M4 15v4a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-4',
    pencil: 'm15 5 4 4M4 16 17 3a2 2 0 0 1 3 3L7 19l-4 1Z',
    dashboard: 'M4 3h5q1 0 1 1v6H3V4q0-1 1-1Zm10 0h6q1 0 1 1v6h-7ZM3 14h7v7H4q-1 0-1-1Zm11 0h7v6q0 1-1 1h-6Z',
    file: 'M13 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9Zm0 0v6h7M8 13h8M8 17h5',
    globe: 'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0ZM2 12h20M12 2q-8 10 0 20 8-10 0-20Z',
    route: 'M3 6h3c5 0 6 12 11 12h4m-3-3 3 3-3 3M3 18h3q2 0 4-3m4-6q2-3 4-3h3m-3-3 3 3-3 3',
    log: 'M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2ZM7 8h10M7 12h10M7 16h6',
    monitor: 'M4 4h16a2 2 0 0 1 2 2v10H2V6a2 2 0 0 1 2-2Zm8 12v4m-4 0h8',
    sun: 'M17 12a5 5 0 1 1-10 0 5 5 0 1 1 10 0ZM12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5',
    moon: 'M20.8 13.5A9 9 0 0 1 10.5 3.2 9 9 0 1 0 20.8 13.5Z',
    check: 'm5 12 4 4L19 6',
    refresh: 'M21 4v6h-6M3 20v-6h6M21 10a9.2 9.2 0 0 0-16.8-3M3 14a9.2 9.2 0 0 0 16.8 3',
    alert: 'M11 4a1.2 1.2 0 0 1 2 0l9 15q.5 1-1 1H3q-1.5 0-1-1ZM12 9v4m0 3v.2',
    down: 'm6 9 6 6 6-6', right: 'm9 5 7 7-7 7',
    clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM12 7v5l3 2',
    power: 'M12 2v10M7 5a9 9 0 1 0 10 0',
    upArrow: 'M12 21V3m-7 7 7-7 7 7', downArrow: 'M12 3v18m7-7-7 7-7-7',
    rules: 'M4 4h16v16H4Zm4 4h.1M12 8h4m-8 4h.1M12 12h4m-8 4h.1M12 16h4',
    direct: 'M4 17 18 3M8 3h10v10M6 21h14',
    bolt: 'm14 2-11 12h8l-1 8 11-13h-8Z',
    cpu: 'M5 5h14v14H5ZM9 9h6v6H9ZM9 2v3m6-3v3M9 19v3m6-3v3M2 9h3m-3 6h3m14-6h3m-3 6h3',
    more: 'M5 12h.3m6.5 0h.3m6.5 0h.3',
    activity: 'M2 12h5l3-8 4 16 3-8h5',
    branch: 'M6 8v8m0-4h6a6 6 0 0 0 6-6M9 5a3 3 0 1 1-6 0 3 3 0 1 1 6 0Zm0 14a3 3 0 1 1-6 0 3 3 0 1 1 6 0ZM21 5a3 3 0 1 1-6 0 3 3 0 1 1 6 0Z',
    layers: 'm2 7 10-5 10 5-10 5ZM2 12l10 5 10-5M2 17l10 5 10-5',
    link: 'm10 14 4-4m-6 1-3 3a4 4 0 0 0 6 6l3-3m2-4 3-3a4 4 0 0 0-6-6l-3 3',
    search: 'M17 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0Zm-2 5 6 6',
    speed: 'M3 18a10 10 0 1 1 18 0M12 14l5-6M12 14h.1',
  }
  function vector(tag, props) {
    const element = document.createElementNS('http://www.w3.org/2000/svg', tag)
    for (const [key, value] of Object.entries(props)) element.setAttribute(key, value)
    return element
  }
  function icon(name) {
    const glyph = vector('svg', { viewBox: '0 0 24 24', class: 'icon', 'aria-hidden': 'true' })
    glyph.append(vector('path', { d: symbols[name] || symbols.globe }))
    return glyph
  }
  for (const marker of document.querySelectorAll('[data-icon]')) marker.append(icon(marker.dataset.icon))

  const groupLabels = { Selector: '手动选择', URLTest: '自动测速', Fallback: '故障转移', LoadBalance: '负载均衡', Relay: '链式代理' }
  const builtins = { DIRECT: '直连', REJECT: '拒绝连接', GLOBAL: '全局选择', PASS: '跳过' }
  const prettyName = name => Object.hasOwn(builtins, name) ? builtins[name] : name
  const withoutFlag = name => String(name || '').replace(/[\u{1F1E6}-\u{1F1FF}]{2}/u, '').trim() || name
  const countries = [
    ['US', /美国|洛杉矶|纽约|西雅图|硅谷|圣何塞|达拉斯|芝加哥|美西|美东/],
    ['HK', /香港|港岛/], ['JP', /日本|东京|大阪/], ['SG', /新加坡|狮城/],
    ['TW', /台湾|臺灣|台北/], ['GB', /英国|伦敦/], ['DE', /德国|法兰克福/],
    ['FR', /法国|巴黎/], ['KR', /韩国|首尔/], ['CA', /加拿大|多伦多/],
    ['AU', /澳大利亚|悉尼|墨尔本/], ['NL', /荷兰/], ['IN', /印度(?!尼西亚)|孟买/],
    ['BR', /巴西/], ['AE', /阿联酋|迪拜/], ['SE', /瑞典/], ['MX', /墨西哥/],
    ['ZA', /南非/], ['CN', /中国大陆|北京|上海|广州/],
  ]
  function nodeIdentity(name, type) {
    const label = String(name || '')
    const flag = label.match(/[\u{1F1E6}-\u{1F1FF}]{2}/u)?.[0]
    const code = flag
      ? [...flag].map(letter => String.fromCharCode(letter.codePointAt(0) - 0x1F1E6 + 65)).join('')
      : countries.find(([id, match]) => match.test(label) || new RegExp('^' + id + '(?=[^A-Za-z]|$)', 'i').test(label))?.[0]
    const group = Object.hasOwn(groupLabels, type)
    const badge = code && !group
      ? el('span', { class: 'avatar flag', 'data-country': code, 'aria-hidden': 'true' }, code)
      : el('span', { class: 'avatar', 'aria-hidden': 'true' }, icon(group ? 'layers' : label === 'DIRECT' ? 'direct' : 'globe'))
    const text = prettyName(flag && !group ? withoutFlag(label) : label)
    return { badge, text }
  }
  function stampDuration(ms) {
    if (!Number.isFinite(ms) || ms <= 0) return '00:00:00'
    const seconds = Math.floor(ms / 1000)
    return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
      .map(part => String(part).padStart(2, '0')).join(':')
  }
  function bytes(value) {
    if (!Number.isFinite(value) || value < 0) return ['—', '']
    const units = ['B', 'KB', 'MB', 'GB', 'TB']
    const index = Math.min(units.length - 1, Math.floor(Math.log2(Math.max(value, 1)) / 10))
    const scaled = value / 1024 ** index
    return [String(Number(scaled.toFixed(index === 0 || scaled >= 100 ? 0 : 1))), units[index]]
  }
  const volume = value => bytes(value).join(' ').trim()
  const shortHost = url => {
    try { return new URL(url).hostname } catch { return '' }
  }

  const themeLabels = { system: '跟随系统', light: '浅色', dark: '深色' }
  function toHexColor(value, fallback) {
    const text = String(value || '').trim()
    const rgb = text.match(/^rgba?\(\s*([\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)/i)
    if (rgb) {
      return '#' + rgb.slice(1, 4)
        .map(part => Math.max(0, Math.min(255, Math.round(Number(part)))).toString(16).padStart(2, '0')).join('')
    }
    const srgb = text.match(/^color\(\s*srgb\s+([\d.]+)\s+([\d.]+)\s+([\d.]+)/i)
    if (srgb) {
      return '#' + srgb.slice(1, 4)
        .map(part => Math.max(0, Math.min(255, Math.round(Number(part) * 255))).toString(16).padStart(2, '0')).join('')
    }
    return fallback
  }
  function syncSystemBars() {
    const dark = document.documentElement.dataset.theme === 'dark'
    const body = getComputedStyle(document.body)
    const navNode = $('#tabs')
    const navBackground = navNode ? getComputedStyle(navNode).backgroundColor : body.backgroundColor
    const status = toHexColor(body.backgroundColor, dark ? '#101223' : '#f6f7fc')
    const nav = toHexColor(navBackground, dark ? '#1c2036' : '#ffffff')
    const meta = document.querySelector('meta[name="theme-color"]')
    if (meta) meta.setAttribute('content', status)
    try { window.NovaSystem?.setBars(status, nav, dark) } catch {}
  }
  function applyAppearance(preference) {
    const { theme, accent } = preference
    const actual = theme === 'system' ? (systemDark.matches ? 'dark' : 'light') : theme
    document.documentElement.dataset.theme = actual
    document.documentElement.dataset.accent = accent
    $('#theme-label').textContent = themeLabels[theme]
    $('#theme-icon').replaceChildren(icon({ system: 'monitor', light: 'sun', dark: 'moon' }[theme]))
    for (const button of document.querySelectorAll('#appearance-panel button[data-theme], #appearance-panel button[data-accent]')) {
      const chosen = button.dataset.theme === theme || button.dataset.accent === accent
      button.setAttribute('aria-pressed', String(chosen))
      button.classList.toggle('on', chosen)
    }
    ui.appearance = preference
    syncSystemBars()
  }
  const systemDark = window.matchMedia('(prefers-color-scheme: dark)')
  applyAppearance({ theme: 'system', accent: 'nova' })
  systemDark.addEventListener('change', () => applyAppearance(ui.appearance))
  function showThemes(open) {
    $('#btn-appearance').setAttribute('aria-expanded', String(open))
    $('#appearance-panel').classList.toggle('hidden', !open)
    $('#appearance-backdrop')?.classList.toggle('hidden', !open)
    document.body.classList.toggle('sheet-open', open)
  }
  function closeThemes() {
    showThemes(false)
    $('#btn-appearance').focus()
  }
  $('#btn-appearance').addEventListener('click', () => showThemes($('#appearance-panel').classList.contains('hidden')))
  document.addEventListener('click', event => {
    if (!event.target.closest('#appearance') && !event.target.closest('#appearance-panel')) showThemes(false)
  })
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && !$('#appearance-panel').classList.contains('hidden')) {
      closeThemes()
    }
  })
  $('#appearance-backdrop')?.addEventListener('click', closeThemes)
  for (const closer of document.querySelectorAll('[data-close-appearance]')) closer.addEventListener('click', closeThemes)
  $('#appearance-panel').addEventListener('click', async event => {
    const button = event.target.closest('button')
    if (!button || ui.savingAppearance || (!button.dataset.theme && !button.dataset.accent)) return
    const next = { ...ui.appearance, ...button.dataset }
    const previous = ui.appearance
    applyAppearance(next)
    ui.savingAppearance = true
    try {
      await cmd('appearance.update', next)
      if (ui.snap) ui.snap.status.appearance = next
    } catch (error) {
      if (!String(error?.message).includes('未知操作')) applyAppearance(previous)
      toast('主题未能保存，请重启应用后再试', true)
    } finally {
      ui.savingAppearance = false
    }
  })

  function fmtTime(ts) {
    if (!ts) return '—'
    const d = new Date(Number(ts))
    if (Number.isNaN(d.getTime())) return '—'
    const pad = (n) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
  }

  function toast(message, isError) {
    const node = $('#toast')
    if (!node) return
    node.textContent = String(message)
    node.className = 'toast' + (isError ? ' err' : '')
    clearTimeout(ui.toastTimer)
    ui.toastTimer = setTimeout(() => { node.className = 'toast hidden' }, isError ? 4800 : 2400)
  }

  // ── API ─────────────────────────────────────────────────────────────────
  function apiUrl(path) {
    const href = location.href.replace(/[?#].*$/, '')
    const base = href.endsWith('/') ? href : href.replace(/[^/]*$/, '')
    return base + path
  }

  function reloadForToken() {
    if (ui.reloading) return
    ui.reloading = true
    // sessionStorage throws in an opaque-origin sandbox, so the loop guard
    // travels in the URL hash instead (kept across location.reload()).
    let last = 0
    try {
      const match = /(?:^|[#&])pcReload=(\d+)/.exec(location.hash || '')
      if (match) last = Number(match[1]) || 0
    } catch {}
    if (Date.now() - last < 10000) {
      toast('页面令牌校验失败，请关闭本页后重新打开', true)
      ui.reloading = false
      return
    }
    try { location.hash = 'pcReload=' + Date.now() } catch {}
    setTimeout(() => location.reload(), 300)
  }

  async function api(path, body, accessKey) {
    let response
    try {
      response = await fetch(apiUrl(path), {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json', 'X-PC-Token': sessionToken,
          ...(accessKey ? { 'X-PC-Key': encodeURIComponent(accessKey) } : {}),
        },
        body: JSON.stringify(body ?? {}),
        cache: 'no-store',
      })
    } catch (error) {
      throw new Error('无法连接本地服务：' + (error?.message || error))
    }
    let data = null
    try { data = await response.json() } catch {}
    if (response.status === 403) {
      reloadForToken()
      throw new Error(data?.error?.message || '页面令牌已失效，正在重新加载…')
    }
    if (!response.ok) throw new Error(data?.error?.message || `HTTP ${response.status}`)
    return data
  }

  async function cmd(action, args) {
    ui.busy += 1
    try {
      const result = await api('api/cmd', { action, args: args || {} })
      if (!result || result.ok !== true) throw new Error(result?.error?.message || '操作失败')
      return result.value
    } finally {
      ui.busy -= 1
    }
  }

  async function run(fn, okMessage, button, busyText) {
    let label = null
    if (button) {
      button.disabled = true
      if (busyText) { label = button.textContent; button.textContent = busyText }
    }
    try {
      const value = await fn()
      if (okMessage) toast(okMessage)
      return value
    } catch (error) {
      toast(String(error?.message || error), true)
      return undefined
    } finally {
      if (button) {
        button.disabled = false
        if (label !== null) button.textContent = label
      }
      try { await refresh() } catch {}
    }
  }

  // ── state refresh ───────────────────────────────────────────────────────
  function scheduleRefresh() {
    clearTimeout(ui.refreshTimer)
    if (ui.locked || document.visibilityState === 'hidden') return
    const starting = ui.snap?.status?.starting && !ui.snap.status.running
    if (!starting) ui.startupChecks = 0
    const interval = starting && ui.startupChecks < 4 ? 100 * 2 ** ui.startupChecks++ : 2000
    ui.refreshTimer = setTimeout(() => {
      if ((ui.busy > 0 && !ui.powerBusy) || ui.testAll) scheduleRefresh()
      else refresh()
    }, interval)
  }

  async function refresh(accessKey = '') {
    if (ui.locked && !accessKey) return
    if (ui.refreshing) {
      ui.refreshAgain = true
      return
    }
    ui.refreshing = true
    try {
      const result = await api('api/state', {}, accessKey)
      if (!result?.ok || !result.value) throw new Error('无效状态')
      const snapshot = result.value
      if (ui.snap?.status?.mode !== snapshot.status.mode) ui.selectedGroup = null
      if (ui.snap?.status?.activeProfileId !== snapshot.status.activeProfileId || !snapshot.status.running
          || snapshot.status.uptimeMs < (ui.snap?.status?.uptimeMs || 0)) {
        ui.selectedGroup = null
        ui.delays.clear()
        if (ui.batch) ui.batch.cancelled = true
        ui.batch = null
        ui.routeDraft = Object.create(null)
        ui.routeSig = ''
      }
      if (snapshot.status.appearance && !ui.savingAppearance &&
          (snapshot.status.appearance.theme !== ui.appearance.theme || snapshot.status.appearance.accent !== ui.appearance.accent)) {
        applyAppearance(snapshot.status.appearance)
      }
      sampleTraffic(snapshot)
      ui.snap = snapshot
      render()
      if (ui.tab === 'logs') fetchLogs()
    } catch (error) {
      if (!ui.snap && !ui.locked) {
        $('#banner-text').textContent = String(error?.message || '暂时无法连接代理中心')
        $('#banner').classList.remove('hidden')
      }
      const pill = $('#pill')
      if (pill) {
        pill.className = 'pill bad'
        $('#pill-text').textContent = '服务未响应'
      }
    } finally {
      ui.refreshing = false
      if (ui.refreshAgain) { ui.refreshAgain = false; refresh() }
      else scheduleRefresh()
    }
  }

  // ── render: header & banner ─────────────────────────────────────────────
  function renderHeader() {
    const s = ui.snap.status
    const pill = $('#pill')
    const text = $('#pill-text')
    if (s.running) { pill.className = 'pill ok'; text.textContent = '运行中' }
    else if (s.starting) { pill.className = 'pill warn'; text.textContent = '启动中…' }
    else { pill.className = 'pill'; text.textContent = '已停止' }
  }

  function syncBanner() {
    const banner = $('#banner')
    const err = ui.snap?.status?.lastError || ''
    if (!err) {
      ui.dismissedError = null
      banner.classList.add('hidden')
      return
    }
    if (ui.dismissedError === err) { banner.classList.add('hidden'); return }
    $('#banner-text').textContent = '最近错误：' + err
    banner.classList.remove('hidden')
  }

  // ── render: overview ────────────────────────────────────────────────────
  const MODE_LABEL = { rule: '规则', global: '全局', direct: '直连' }
  function sampleTraffic(snapshot) {
    const stats = snapshot.traffic
    const previous = ui.previousTraffic
    const now = snapshot.status
    if (!now.running || !stats || now.uptimeMs < (previous?.uptimeMs || 0)
        || stats.uploadTotal < previous?.uploadTotal || stats.downloadTotal < previous?.downloadTotal) {
      ui.rates = { up: [], down: [] }
      ui.previousTraffic = null
    }
    if (!now.running || !stats) return
    if (ui.previousTraffic) {
      const elapsed = (stats.sampledAt - previous.sampledAt) / 1000
      if (elapsed <= 0.3) return
      if (elapsed > 10) ui.rates = { up: [], down: [] }
      else {
        for (const [id, key] of [['up', 'uploadTotal'], ['down', 'downloadTotal']]) {
          ui.rates[id].push((stats[key] - previous[key]) / elapsed)
          if (ui.rates[id].length > 30) ui.rates[id].shift()
        }
      }
    }
    ui.previousTraffic = { ...stats, uptimeMs: now.uptimeMs }
  }

  function drawRate(id, total) {
    const values = ui.rates[id]
    const peak = Math.max(0, ...values)
    const [speed, unit] = bytes(values.at(-1))
    $('#' + id + '-speed').textContent = speed
    $('#' + id + '-unit').textContent = unit ? unit + '/s' : ''
    $('#' + id + '-peak').textContent = values.length ? '峰值 ' + volume(peak) + '/s' : ''
    $('#' + id + '-total').textContent = volume(total)
    const graph = $('#' + id + '-chart')
    if (values.length < 2) {
      graph.replaceChildren()
      return
    }
    const points = values.map((value, index) => ({
      left: index * 320 / (values.length - 1),
      top: 56 - value / Math.max(peak, 1) * 47,
    }))
    let line = 'M0 ' + points[0].top
    for (let index = 1; index < points.length; index++) {
      const before = points[index - 1]
      const current = points[index]
      const middle = (before.left + current.left) / 2
      line += ' C' + middle + ' ' + before.top + ' ' + middle + ' ' + current.top + ' ' + current.left + ' ' + current.top
    }
    const fill = vector('linearGradient', { id: 'fill-' + id, x1: '0%', x2: '0%', y1: '0%', y2: '100%' })
    fill.append(vector('stop', { offset: '0%', 'stop-color': 'currentColor', 'stop-opacity': 0.23 }),
      vector('stop', { offset: '100%', 'stop-color': 'currentColor', 'stop-opacity': 0.015 }))
    const defs = vector('defs', {})
    defs.append(fill)
    graph.replaceChildren(defs, vector('path', { d: line + ' L320 58 H0 Z', fill: 'url(#fill-' + id + ')' }),
      vector('path', { d: line, stroke: 'currentColor', fill: 'none', 'stroke-width': 2, 'vector-effect': 'non-scaling-stroke' }))
  }

  function currentGroup() {
    const proxies = ui.snap.proxies
    const groups = proxies.groups || []
    const primary = groups.find(group => group.name === proxies.primaryGroup)
    return primary || groups.find(group => group.type === 'Selector') || groups[0]
  }

  function openNodes(group) {
    ui.selectedGroup = group?.name || null
    $('#node-search').value = ''
    setTab('nodes')
  }

  function renderHero(status, proxies) {
    const group = currentGroup()
    const fallback = group?.nodes?.find(node => node.name === group.now)
    const current = status.running ? proxies.current || (status.mode === 'direct' ? { name: 'DIRECT' } : fallback) : null
    const auto = current?.type === 'LoadBalance' || current?.type === 'Relay'
    const hasProfile = Boolean(status.activeProfileId || status.activeProfileName)
    const idle = status.starting ? '核心启动中…' : hasProfile ? '核心已停止' : '添加配置开始使用'
    const emptyCustom = current?.name === 'REJECT' && status.customGroups?.some(item => item.name === current.path?.at(-1))
    const name = emptyCustom ? '组内暂无匹配节点' : current?.name || (auto ? groupLabels[current.type] : status.running ? '暂未选中节点' : idle)
    const identity = nodeIdentity(name, current?.type)
    $('#active-avatar').replaceChildren(identity.badge)
    $('#active-name').textContent = identity.text
    $('#active-name').title = name
    const delay = current?.name ? measuredDelay(current) : null
    $('#active-delay').replaceChildren(...(Number.isFinite(delay) ? [latency(delay)] : []))
    $('#node-heading').textContent = status.mode === 'rule' ? '当前节点 · 默认策略' : '当前节点 · ' + MODE_LABEL[status.mode] + '模式'
    const chain = current?.path?.map(prettyName).join('  ›  ') || ''
    const detail = emptyCustom ? '该组已暂停出站，请编辑或切换策略组' : status.mode === 'direct' ? '所有请求直接连接'
      : proxies.error ? '无法读取节点，请检查核心状态'
      : auto ? '按连接选择出口' : current?.name === 'DIRECT' ? '默认出口直连'
      : current?.name ? (current.type || '代理') : '等待策略组选出有效节点'
    $('#active-chain').textContent = status.running ? [chain, detail].filter(Boolean).join('  ·  ')
      : status.starting ? '正在准备 mihomo 核心' : hasProfile ? status.activeProfileName : '导入订阅链接或本地 YAML 配置'
    $('#active-chain').title = $('#active-chain').textContent
    $('#ov-uptime').textContent = stampDuration(status.running ? status.uptimeMs : 0)
    $('#btn-start').classList.toggle('hidden', status.running)
    $('#btn-start').disabled = Boolean(status.starting || ui.powerBusy)
    $('#btn-start').title = hasProfile ? '启动核心' : '先添加配置'
    $('#btn-stop').classList.toggle('hidden', !status.running)
    $('#btn-stop').disabled = Boolean(ui.powerBusy)
    $('#btn-restart').classList.toggle('hidden', !status.running)
    $('#btn-restart').disabled = Boolean(ui.powerBusy)
    $('.hero').classList.toggle('idle', !status.running)
    const intent = !status.running ? '管理配置' : status.mode === 'direct' || group?.type !== 'Selector' ? '查看节点' : '切换节点'
    $('#hero-link').textContent = intent
    $('#active-proxy').setAttribute('aria-label', intent + ' · ' + name)
  }

  function renderGroupsSummary(groups, current) {
    const container = $('#ov-groups')
    $('#group-count').textContent = String(groups.length)
    const signature = JSON.stringify([groups.map(group => [group.name, group.type, group.now]), current?.path])
    if (ui.groupSig === signature) return
    ui.groupSig = signature
    if (!groups.length) {
      container.replaceChildren(emptyState('layers', '暂无策略组', ui.snap.status.running ? '当前配置未提供可用分组' : '启动核心后显示分组'))
      return
    }
    container.replaceChildren(...groups.map(group => {
      const emptyCustom = group.now === 'REJECT' && ui.snap.status.customGroups?.some(item=>item.name === group.name)
      const identity = nodeIdentity(group.now)
      const active = current?.path?.includes(group.name)
      return el('button', { type: 'button', class: 'strategy' + (active ? ' active' : ''), onclick: () => openNodes(group),
        title: group.name + ' · ' + (group.now || '暂无有效节点') },
        el('span', { class: 'medallion' }, icon(group.type === 'Selector' ? 'route' : group.type === 'Fallback' ? 'branch' : 'bolt')),
        el('span', { class: 'grow' }, el('b', null, prettyName(group.name)),
          el('small', null, emptyCustom ? '暂无匹配节点' : group.now ? identity.text : group.type === 'LoadBalance' ? '按连接选择' : '暂未选中节点')), icon('right'))
    }))
  }

  function renderOutlets(traffic, running) {
    const total = traffic?.total
    $('#connection-count').textContent = total ?? '—'
    $('#tcp-count').textContent = traffic?.tcp ?? '—'
    $('#udp-count').textContent = traffic?.udp ?? '—'
    $('#live-mark').classList.toggle('on', Boolean(traffic))
    for (const network of ['tcp', 'udp']) {
      $('#' + network + '-ratio').style.width = (total ? traffic[network] / total * 100 : 0) + '%'
    }
    const box = $('#outlet-table')
    const signature = JSON.stringify([running, traffic?.rows])
    if (ui.connectionSig === signature) return
    ui.connectionSig = signature
    if (!traffic?.rows?.length) {
      const message = !running ? '核心未运行' : traffic ? '暂无活跃连接' : '连接统计暂不可用'
      box.replaceChildren(emptyState('activity', message, running ? '这里会显示经过 mihomo 的活跃连接' : '启动后可查看各出口的连接和流量'))
      return
    }
    const table = el('table', {},
      el('thead', null, el('tr', null, ['出站节点', '策略组', '连接', '上传', '下载'].map(title => el('th', { scope: 'col' }, title)))),
      el('tbody', null, traffic.rows.map(row => {
        const identity = nodeIdentity(row.node)
        return el('tr', null, el('td', { title: row.node }, el('div', { class: 'destination' }, identity.badge, el('span', null, identity.text))),
          el('td', { title: row.group }, prettyName(row.group)), el('td', null, row.count),
          el('td', null, volume(row.upload)), el('td', null, volume(row.download)))
      })))
    box.replaceChildren(table)
  }

  function emptyState(symbol, title, caption) {
    return el('div', { class: 'empty' }, icon(symbol), el('b', null, title), caption ? el('span', null, caption) : null)
  }

  function planVolume(value) {
    if (!Number.isFinite(value)) return '—'
    if (value > 0 && value < 1024 ** 3) return volume(value)
    return Number((value / 1024 ** 3).toFixed(1)) + ' GB'
  }

  function showQuota(profile, notices) {
    const quota = profile?.quota || {}
    const days = quota.expiresAt ? Math.ceil((quota.expiresAt - Date.now()) / 86400000) : null
    const expiry = $('#ov-expiry')
    expiry.classList.toggle('hidden', days === null)
    expiry.textContent = days === null ? '' : days <= 0 ? '已到期' : '剩余 ' + days + ' 天'
    expiry.classList.toggle('expired', days !== null && days <= 7)
    expiry.title = quota.expiresAt ? '到期时间 ' + new Date(quota.expiresAt).toLocaleString('zh-CN') : ''
    const known = Number.isFinite(quota.percent) && quota.total > 0 && Number.isFinite(quota.used)
    const editable = !quota.reportedTotal && (Number.isFinite(quota.remaining) || Number.isFinite(quota.used) || quota.manualTotal)
    const label = known ? quota.percent + '% 已用'
      : Number.isFinite(quota.remaining) ? '剩余 ' + planVolume(quota.remaining)
      : Number.isFinite(quota.used) ? '已用 ' + planVolume(quota.used)
      : quota.total ? '总量 ' + planVolume(quota.total)
      : notices?.[0] || (profile ? (profile.type === 'url' ? '订阅未提供用量' : '本地配置') : '导入订阅或 YAML')
    $('#plan-refresh').classList.toggle('hidden', profile?.type !== 'url')
    $('#ov-plan').textContent = label
    $('#ov-plan').title = [known ? '剩余 ' + planVolume(quota.remaining) : '', ...(notices || [])].filter(Boolean).join('\n') || label
    $('#plan-size').textContent = known ? planVolume(quota.used) + ' / ' + planVolume(quota.total) : ''
    $('#plan-edit').classList.toggle('hidden', !editable)
    $('#plan-edit').textContent = quota.manualTotal ? '修改' : '设置总量'
    const meter = $('#plan-meter')
    meter.classList.toggle('hidden', !known)
    meter.dataset.alert = String(known && quota.percent >= 90)
    if (known) {
      meter.setAttribute('aria-valuenow', String(quota.percent))
      meter.setAttribute('aria-valuetext', label + '，' + $('#plan-size').textContent)
      const fill = $('#plan-fill')
      fill.style.width = Math.min(100, quota.used / quota.total * 100) + '%'
      fill.classList.toggle('hidden', quota.used === 0)
    } else {
      meter.removeAttribute('aria-valuenow')
      meter.removeAttribute('aria-valuetext')
    }
  }

  function renderOverview() {
    const { status, proxies = {}, traffic, profiles } = ui.snap
    const groups = proxies.groups || []
    const profile = profiles.profiles.find(item => item.id === profiles.activeId)
    renderHero(status, proxies)
    drawRate('up', traffic?.uploadTotal)
    drawRate('down', traffic?.downloadTotal)
    const version = status.coreVersion ? 'mihomo v' + String(status.coreVersion).replace(/^v+/i, '') : 'mihomo'
    const versionMatch = /^(mihomo)(\s+)(.+)$/.exec(version)
    $('#ov-version').replaceChildren(...(versionMatch
      ? [document.createTextNode(versionMatch[1] + versionMatch[2]), el('span', { class: 'version-token' }, versionMatch[3])]
      : [document.createTextNode(version)]))
    $('#ov-platform').textContent = [status.platform === 'android' ? 'Android' : status.platform, status.arch].filter(Boolean).join(' · ') || '—'
    $('#ov-profile').textContent = status.activeProfileName || '添加配置'
    $('#ov-profile').title = status.activeProfileName || '前往配置'
    $('#ov-profile-stats').textContent = profile
      ? (proxies.nodeCount ?? profile.proxyCount) + ' 个节点 · ' + (groups.length || profile.groupCount) + ' 个策略组'
      : '尚未选择配置'
    const notices = proxies.notices?.length ? proxies.notices : profile?.notices
    showQuota(profile, notices)
    $('#ov-mixed').textContent = status.mixedPort || '—'
    $('#ov-controller').textContent = status.controllerPort || '—'
    const share = status.network?.lan
    $('#share-headline').textContent = share ? share.address : '仅本机'
    $('#share-summary').textContent = share ? '端口 ' + share.port + ' · 免密连接' : '未向其他设备开放'
    const pairs = [
      ['软件版本', status.pluginVersion || '—'], ['核心版本', version],
      ['平台', [status.platform === 'android' ? 'Android' : status.platform, status.arch].filter(Boolean).join(' ')], ['运行时长', stampDuration(status.uptimeMs)],
      ['混合端口', status.mixedPort ? '127.0.0.1:' + status.mixedPort : '—'],
      ['控制端口', status.controllerPort ? '127.0.0.1:' + status.controllerPort : '—'],
      ['VPN 接管', status.network?.tun ? '已接管' : '未接管'], ['数据目录', status.dataDir || '—'],
    ]
    $('#ov-facts').replaceChildren(...pairs.flatMap(([key, value]) => [el('dt', null, key), el('dd', null, value)]))
    for (const button of document.querySelectorAll('#mode-seg button')) {
      const selected = button.dataset.mode === status.mode
      button.classList.toggle('on', selected)
      button.setAttribute('aria-pressed', String(selected))
    }
    $('#takeover-status').textContent = status.network?.proxy ? '端口 ' + status.mixedPort : '未接管'
    renderOutlets(traffic, status.running)
    renderGroupsSummary(groups, proxies.current)
  }

  function renderProfiles() {
    const data = ui.snap.profiles
    const notices = ui.snap.proxies?.notices || []
    const signature = JSON.stringify([data, notices, ui.snap.proxies?.nodeCount, ui.openProfile, ui.confirmDelete,
      ui.openProfile && ui.profileText[ui.openProfile] !== undefined])
    if (ui.profileSig === signature) return
    ui.profileSig = signature
    $('#profile-count').textContent = data.profiles.length + ' 个'
    const list = $('#profile-list')
    if (!data.profiles.length) {
      list.replaceChildren(emptyState('file', '还没有配置', '通过订阅链接或 YAML 导入第一份配置'))
      return
    }
    const rows = data.profiles.map(profile => {
      const active = profile.id === data.activeId
      const metadata = [
        profile.type === 'url' ? shortHost(profile.url) || '在线订阅' : '本地 YAML',
        (active ? ui.snap.proxies?.nodeCount ?? profile.proxyCount : profile.proxyCount) + ' 个节点',
        profile.groupCount + ' 个分组',
        '更新于 ' + fmtTime(profile.updatedAt),
      ]
      const actions = el('div', { class: 'actions' })
      if (!active) actions.append(el('button', {
        class: 'btn small primary', type: 'button',
        onclick: event => run(() => cmd('profiles.activate', { id: profile.id }), '已启用「' + profile.name + '」', event.currentTarget),
      }, '启用'))
      if (profile.type === 'url') actions.append(el('button', {
        class: 'btn small', type: 'button',
        onclick: event => run(async () => {
          await cmd('profiles.update', { id: profile.id })
          delete ui.profileText[profile.id]
          ui.openProfile = null
        }, '已更新「' + profile.name + '」', event.currentTarget, '更新中…'),
      }, '更新订阅'))
      actions.append(el('button', {
        class: 'btn small', type: 'button', onclick: () => toggleProfileView(profile.id),
      }, ui.openProfile === profile.id ? '收起' : '查看'))
      actions.append(el('button', {
        class: 'btn small danger', type: 'button', title: '删除这个配置',
        onclick: () => removeProfile(profile),
      }, ui.confirmDelete === profile.id ? '确认删除？' : '删除'))
      const body = el('div', { class: 'grow' },
        el('div', { class: 'name' }, profile.name, active ? el('span', { class: 'chip ok' }, '当前使用') : null),
        el('div', { class: 'meta' }, metadata.join(' · ')))
      const details = active && notices.length ? notices : profile.notices
      if (details?.length) body.append(el('div', { class: 'notices' }, details.map(note => el('span', { class: 'chip' }, note))))
      const row = el('div', { class: 'item' + (active ? ' current' : '') },
        el('span', { class: 'medallion' }, icon(profile.type === 'url' ? 'link' : 'file')), body, actions)
      if (ui.openProfile === profile.id) {
        const text = ui.profileText[profile.id]
        row.append(el('pre', { class: 'yaml-view' }, text === undefined ? '加载中…' : text))
      }
      return row
    })
    list.replaceChildren(...rows)
  }

  async function toggleProfileView(id) {
    if (ui.openProfile === id) {
      delete ui.profileText[id]
      ui.openProfile = null
      render()
      return
    }
    if (ui.openProfile) delete ui.profileText[ui.openProfile]
    ui.openProfile = id
    render()
    if (ui.profileText[id] === undefined) {
      try {
        const value = await cmd('profiles.read', { id })
        if (ui.openProfile === id) ui.profileText[id] = value.content || ''
      } catch (error) {
        ui.profileText[id] = '读取失败：' + String(error?.message || error)
      }
      if (ui.openProfile === id) render()
    }
  }

  function removeProfile(profile) {
    // window.confirm() is silently blocked in a sandboxed frame without
    // allow-modals, so the second click is the confirmation.
    if (ui.confirmDelete !== profile.id) {
      ui.confirmDelete = profile.id
      clearTimeout(ui.confirmTimer)
      ui.confirmTimer = setTimeout(() => {
        if (ui.confirmDelete === profile.id) { ui.confirmDelete = null; render() }
      }, 5000)
      render()
      return
    }
    clearTimeout(ui.confirmTimer)
    ui.confirmDelete = null
    if (ui.openProfile === profile.id) ui.openProfile = null
    delete ui.profileText[profile.id]
    run(() => cmd('profiles.delete', { id: profile.id }), '已删除')
  }

  // ── render: nodes ───────────────────────────────────────────────────────
  function latency(delay) {
    const quality = delay === 0 ? 'timeout' : !delay ? '' : delay < 150 ? 'fast' : delay < 400 ? 'mid' : 'slow'
    return el('span', { class: 'delay ' + quality }, delay > 0
      ? el('span', { class: 'meter', 'aria-hidden': 'true' }, el('i'), el('i'), el('i'), el('i')) : null,
    delay === 0 ? '超时' : delay ? delay + ' ms' : '未测速')
  }

  function measuredDelay(node) {
    const measured = ui.delays.get(node.name)
    if (measured && Date.now() - measured.at < 30000) return measured.delay
    if (measured) ui.delays.delete(node.name)
    return node.delay
  }

  async function testOne(name) {
    if (ui.testing.has(name) || ui.testAll) return
    ui.testing.add(name)
    renderNodes()
    try {
      const result = await cmd('proxies.test', { name })
      ui.delays.set(name, { delay: result.delay || 0, at: Date.now() })
      toast(name + (result.delay ? ' · ' + result.delay + ' ms' : ' · 超时或无响应'))
    } catch (error) {
      ui.delays.set(name, { delay: 0, at: Date.now() })
      toast(String(error?.message || error), true)
    } finally {
      ui.testing.delete(name)
      renderNodes()
      await refresh()
    }
  }

  function displayedGroup() {
    const groups = ui.snap?.proxies?.groups || []
    const primary = currentGroup()
    return groups.find(option => option.name === ui.selectedGroup)
      || (primary?.type === 'Selector' ? primary : groups.find(option => option.type === 'Selector') || primary)
  }
  const skippedTypes = new Set(['Direct','Reject','RejectDrop','Pass','Compatible','Dns'])
  const skippedNames = new Set(['DIRECT','REJECT','REJECT-DROP','PASS','COMPATIBLE','GLOBAL','DNS'])
  const canMeasure = node => !Object.hasOwn(groupLabels,node.type) && !skippedTypes.has(node.type) && !skippedNames.has(node.name)
  function measureNames(group) {
    return [...new Set((group?.nodes || []).filter(canMeasure).map(node=>node.name))]
  }
  function showProgress(group) {
    const batch = ui.batch
    const running = ui.testAll
    const show = batch && (running || batch.group === group?.name)
    $('#test-progress').classList.toggle('hidden', !show)
    if (!show) return
    const done = batch.success + batch.failed
    const phase = running ? (batch.cancelled ? '正在停止' : '正在测速') : batch.cancelled ? '已停止' : '测速完成'
    $('#test-title').textContent = batch.group + ' · ' + phase
    $('#test-count').textContent = done + ' / ' + batch.total + ' 已完成'
    $('#test-running').textContent = '测速中 ' + ui.testing.size
    $('#test-success').textContent = '成功 ' + batch.success
    $('#test-failed').textContent = '超时或失败 ' + batch.failed
    $('#test-dismiss').textContent = running ? '停止' : '收起'
    $('#test-dismiss').disabled = Boolean(running && batch.cancelled)
    $('#test-meter').max = batch.total
    $('#test-meter').value = done
  }
  $('#test-dismiss').addEventListener('click',()=>{
    if (!ui.batch) return
    if (ui.testAll) ui.batch.cancelled = true
    else ui.batch = null
    renderNodes()
  })
  async function testAll() {
    if (!ui.snap?.status.running || ui.testAll || ui.testing.size) return
    const group = displayedGroup()
    const names = measureNames(group)
    if (!names.length) return
    const profileId = ui.snap.status.activeProfileId
    const batch = {group:group.name,total:names.length,success:0,failed:0,waiting:new Set(names),cancelled:false}
    ui.batch = batch
    ui.testAll = true
    let cursor = 0
    let frame = 0
    const redraw = () => {
      if (!frame) frame = requestAnimationFrame(()=>{frame = 0; renderNodes()})
    }
    const worker = async () => {
      while (cursor < names.length && !batch.cancelled && ui.batch === batch) {
        const name = names[cursor++]
        batch.waiting.delete(name)
        ui.testing.add(name)
        redraw()
        let delay = 0
        try {
          const result = await cmd('proxies.test',{name,profileId,timeout:5000})
          if (Number.isFinite(result.delay) && result.delay > 0) delay = result.delay
        } catch {} finally {ui.testing.delete(name)}
        if (ui.batch !== batch) return
        if (delay) batch.success++
        else batch.failed++
        ui.delays.set(name,{delay,at:Date.now()})
        redraw()
      }
    }
    try {
      await Promise.all(Array.from({length:Math.min(4,names.length)},worker))
    } finally {
      if (frame) cancelAnimationFrame(frame)
      ui.testAll = false
      batch.waiting.clear()
      renderNodes()
      await refresh()
    }
  }

  function chooseGroup(name) {
    ui.selectedGroup = name
    $('#node-search').value = ''
    renderNodes()
  }

  async function chooseNode(group, name) {
    if (ui.selecting || group.type !== 'Selector' || group.now === name) return
    ui.selecting = name
    renderNodes()
    try {
      await cmd('proxies.select', { group: group.name, name })
      toast('已为「' + group.name + '」选择 ' + prettyName(name))
    } catch (error) {
      toast(String(error?.message || error), true)
    } finally {
      ui.selecting = null
      await refresh()
      renderNodes()
    }
  }

  const groupEditor = createGroupEditor({
    $, el, icon, cmd, toast, nodeIdentity, snapshot: () => ui.snap,
    changed: async name => {
      ui.tabSig = ui.nodeSig = ''
      await refresh()
      chooseGroup(name || currentGroup()?.name)
    },
  })

  function renderNodes() {
    if (!ui.snap || ui.tab !== 'nodes') return
    const { status, proxies } = ui.snap
    const groups = proxies.groups || []
    const primary = currentGroup()
    const group = displayedGroup()
    const custom = status.customGroups?.find(item => item.name === group?.name)
    groupEditor.update(group, custom, primary, chooseNode, ui.selecting)
    const testAllButton = $('#btn-test-all')
    const testCount = measureNames(group).length
    testAllButton.disabled = !status.running || ui.testAll || ui.testing.size > 0 || testCount === 0
    testAllButton.title = testCount ? '测试「' + group.name + '」的 ' + testCount + ' 个节点，跳过子策略组和直连项' : '此组没有可测速的节点'
    $('#btn-test-all span').textContent = ui.testAll ? '测速中…' : '本组测速'
    if (ui.testAll) {
      $('#group-edit').disabled = true
      $('#group-new').disabled = true
    } else $('#group-edit').disabled = false
    showProgress(group)
    const tabs = $('#group-tabs')
    const box = $('#groups')
    const info = $('#nodes-hint')
    $('#node-search').disabled = !status.running || !group
    $('#node-sort').disabled = !status.running || !group
    if (!status.running || !group) {
      ui.nodeSig = ''
      ui.tabSig = ''
      tabs.replaceChildren()
      $('#group-heading').textContent = ''
      info.textContent = ''
      const message = status.running ? '没有可用的策略组' : status.starting ? '核心启动中' : '核心未运行'
      const empty = emptyState('globe', message, proxies.error || (status.running ? '请检查配置中的策略组' : '启动核心后即可切换节点'))
      if (!status.running) empty.append(el('button', { type: 'button', class: 'btn soft', 'data-go': status.activeProfileId ? 'overview' : 'profiles' }, status.activeProfileId ? '前往概览' : '添加配置'))
      box.replaceChildren(empty)
      return
    }
    const customNames = new Set(status.customGroups?.map(item=>item.name))
    const countMembers = entry => customNames.has(entry.name) ? entry.nodes.filter(node=>node.name !== 'REJECT').length : entry.nodes.length
    const tabSig = JSON.stringify([group.name, groups.map(option => [option.name, option.type, countMembers(option)]), [...customNames]])
    if (tabSig !== ui.tabSig) {
      ui.tabSig = tabSig
      tabs.replaceChildren(...groups.map(option => el('button', {
        type: 'button', class: option === group ? 'on' : '', 'aria-pressed': String(option === group),
        onclick: () => chooseGroup(option.name), title: option.name + ' · ' + groupLabels[option.type],
      }, customNames.has(option.name) ? icon('bolt') : null, prettyName(option.name), el('span', null, countMembers(option)))))
      const activeTab = tabs.querySelector('.on')
      if (activeTab) tabs.scrollLeft = Math.max(0, activeTab.offsetLeft - tabs.offsetLeft - 16)
    }
    const query = $('#node-search').value.trim().toLowerCase()
    const order = $('#node-sort').value
    const selectable = group.type === 'Selector'
    const nodes = group.nodes.filter(node => (!custom || node.name !== 'REJECT') && [node.name, node.type, prettyName(node.name), groupLabels[node.type]]
      .filter(Boolean).join(' ').toLowerCase().includes(query))
    for (const [name, result] of ui.delays) {
      if (Date.now() - result.at >= 30000) ui.delays.delete(name)
    }
    if (order === 'delay') nodes.sort((first, second) => (measuredDelay(first) || Infinity) - (measuredDelay(second) || Infinity))
    else if (order === 'name') nodes.sort((first, second) => first.name.localeCompare(second.name, 'zh-CN', { numeric: true }))
    $('#group-heading').textContent = (groupLabels[group.type] || group.type) + ' · ' + nodes.length + ' 项'
    const state = group.now ? '当前选择 ' + prettyName(withoutFlag(group.now)) : '暂无固定节点'
    info.textContent = (custom && !countMembers(group) ? '组内暂无可用节点' : selectable ? state : '核心自动管理 · ' + state) + (status.mode === 'direct' ? ' · 直连模式下不使用代理' : '')
    const signature = JSON.stringify([group.name, group.now, group.type, nodes, groups.map(option => option.now), order, query, ui.testAll, ui.selecting, [...ui.testing], [...ui.delays]])
    if (ui.nodeSig === signature) return
    ui.nodeSig = signature
    if (!nodes.length) {
      box.replaceChildren(emptyState('search', query ? '没有匹配的节点' : '该组没有可用节点', query ? '试试其他名称或协议' : custom ? '已暂停该组出站，请编辑策略组或更新订阅' : '订阅信息已从节点列表中移除'))
      return
    }
    const grid = el('div', { class: 'nodes' })
    for (const node of nodes) {
      const selected = group.now === node.name
      const identity = nodeIdentity(node.name, node.type)
      const isGroup = Object.hasOwn(groupLabels, node.type)
      const linkedGroup = isGroup && groups.find(option => option.name === node.name)
      const kind = linkedGroup ? (linkedGroup.now ? '当前 · ' + prettyName(withoutFlag(linkedGroup.now)) : '由核心管理') : node.type || '代理节点'
      const subtitle = ui.selecting === node.name ? '切换中…' : kind
      const main = el('button', {
        type: 'button', class: 'node-main', disabled: !selectable || selected || Boolean(ui.selecting),
        title: node.name + ' · ' + (selectable ? selected ? '当前选择' : '切换到此节点' : '此组由 mihomo 自动选择'),
        'aria-pressed': String(selected), onclick: () => chooseNode(group, node.name),
      },
      el('span', { class: 'node-head' }, identity.badge, el('b', { class: 'node-name' }, identity.text)),
      el('span', { class: 'node-label' },
        el('small', null, selected ? icon('check') : null, subtitle)))
      const item = el('div', { class: 'node' + (selected ? ' on' : '') }, main)
      if (linkedGroup) {
        item.append(el('button', { type: 'button', class: 'node-test', title: '查看策略组', 'aria-label': '查看策略组 ' + node.name, onclick: () => chooseGroup(node.name) }, icon('right')))
      } else if (canMeasure(node)) {
        item.append(el('button', { type: 'button', class: 'node-test', title: '测试延迟', 'aria-label': '测试延迟 ' + node.name,
          disabled: ui.testing.has(node.name) || ui.testAll, onclick: () => testOne(node.name) },
        ui.testing.has(node.name) ? el('span',{class:'delay testing'},'测速中') :
          ui.batch?.waiting.has(node.name) ? el('span',{class:'delay'},'待测速') : latency(measuredDelay(node))))
      }
      grid.append(item)
    }
    box.replaceChildren(grid)
  }

  const selectedProfile = () => ui.snap?.profiles?.profiles.find(profile => profile.id === ui.snap.profiles.activeId)
  const quotaDialog = $('#quota-dialog')
  const networkDialog = $('#network-dialog')
  const networkPrompts = {
    proxy: {
      title: '开启系统代理？', icon: 'monitor', label: '本机代理', action: '开启系统代理',
      description: '使用 Windows 系统代理的应用将通过 Clash Nova 连接。关闭开关或退出软件后，会恢复之前的代理设置。',
      note: '请先关闭其他客户端的系统代理，避免设置互相覆盖。',
    },
    tun: {
      title: '开启 TUN 虚拟网卡？', icon: 'layers', label: '虚拟网卡', action: '开启 TUN',
      description: '通过虚拟网卡接管网络流量，包括不支持系统代理的应用。切换时，部分连接可能短暂中断。',
      note: '请先关闭其他 TUN 客户端。下一步需要在 Windows 中确认管理员权限。',
    },
    share: {
      title: '开启局域网共享？', icon: 'branch', label: '共享地址', action: '开启共享',
      description: '其他设备可通过下面的地址连接 HTTP 或 SOCKS5 代理，无需用户名和密码。',
      note: '能访问这个地址的设备都可以使用你的流量。请仅在可信的局域网中开启。',
    },
  }

  for (const modal of document.querySelectorAll('.nova-dialog')) {
    for (const close of modal.querySelectorAll('.dialog-dismiss, .dialog-cancel')) {
      close.addEventListener('click', () => modal.close('cancel'))
    }
    modal.addEventListener('click', event => {
      if (event.target !== modal || modal.getAttribute('aria-busy') === 'true') return
      const bounds = modal.getBoundingClientRect()
      if (event.clientX < bounds.left || event.clientX > bounds.right || event.clientY < bounds.top || event.clientY > bounds.bottom) modal.close('cancel')
    })
  }

  setupUpdates({$, el, cmd})

  function askNetwork(kind, endpoint) {
    if (!Object.hasOwn(networkPrompts, kind) || document.querySelector('dialog[open]')) return false
    const prompt = networkPrompts[kind]
    networkDialog.dataset.kind = kind
    networkDialog.returnValue = 'cancel'
    $('#confirm-icon').replaceChildren(icon(prompt.icon))
    $('#confirm-title').textContent = prompt.title
    $('#confirm-description').textContent = prompt.description
    $('#confirm-label').textContent = prompt.label
    $('#confirm-endpoint').textContent = kind === 'tun' ? 'ClashNova · gVisor' : endpoint
    $('#confirm-note').textContent = prompt.note
    $('#confirm-enable').textContent = prompt.action
    return new Promise(resolve => {
      networkDialog.addEventListener('close', () => resolve(networkDialog.returnValue === 'approved'), {once:true})
      networkDialog.showModal()
    })
  }
  $('#confirm-enable').addEventListener('click', () => networkDialog.close('approved'))
  window.novaPrompt?.listen(askNetwork, () => {
    if (networkDialog.open) networkDialog.close('cancel')
  })

  $('#plan-refresh').addEventListener('click', event => {
    const profile = selectedProfile()
    if (profile?.type !== 'url') return
    const button = event.currentTarget
    button.classList.add('spinning')
    run(async () => {
      await cmd('profiles.update', {id:profile.id})
      delete ui.profileText[profile.id]
      if (ui.openProfile === profile.id) ui.openProfile = null
    }, '订阅已更新', button).finally(() => button.classList.remove('spinning'))
  })
  $('#plan-edit').addEventListener('click', () => {
    const profile = selectedProfile()
    if (!profile) return
    quotaDialog.dataset.profile = profile.id
    $('#quota-gb').value = profile.quota?.manualTotal ? profile.quota.manualTotal / 1024 ** 3 : ''
    $('#quota-caption').textContent = '「' + profile.name + '」未提供总量，请填写实际套餐额度。清空可移除手动设置。'
    $('#quota-error').classList.add('hidden')
    quotaDialog.showModal()
  })
  $('#quota-save').addEventListener('click', async event => {
    const button = event.currentTarget
    const input = $('#quota-gb')
    const totalGB = input.value ? Number(input.value) : null
    button.disabled = true
    try {
      if (!input.validity.valid) throw new Error('请输入有效的套餐总量')
      await cmd('profiles.quota', {id:quotaDialog.dataset.profile, totalGB})
      quotaDialog.close()
      await refresh()
    } catch (error) {
      $('#quota-error').textContent = error.message
      $('#quota-error').classList.remove('hidden')
    } finally {
      button.disabled = false
    }
  })
  $('#quota-gb').addEventListener('keydown', event => {
    if (event.key === 'Enter') $('#quota-save').click()
  })

  function renderNetwork() {
    const {status} = ui.snap
    const network = status.network || { addresses: [] }
    const devices = network.addresses || []
    const waiting = Boolean(ui.networkBusy || status.starting)
    const ready = status.running && !waiting
    const hasProfile = Boolean(status.activeProfileId || status.activeProfileName)
    const tunAllowed = hasProfile && !waiting
    const ports = $('#net-port')
    const mapping = {
      proxy: ['#net-proxy', '#chk-takeover'],
      tun: ['#net-tun', '#quick-tun'],
      lan: ['#net-share'],
    }
    for (const [name, selectors] of Object.entries(mapping)) {
      for (const selector of selectors) {
        const control = $(selector)
        control.checked = Boolean(network[name])
        control.disabled = name === 'tun'
          ? !tunAllowed
          : !ready || (name === 'lan' && !devices.length && !network.lan)
        if (name === 'tun') {
          control.title = waiting ? '正在处理…'
            : !hasProfile ? '请先在「配置」添加并启用配置'
            : network.tun ? '点击关闭 VPN 接管并停止核心'
            : '点击开启 VPN 接管并启动核心'
        }
      }
    }
    $('#chk-autostart').checked = Boolean(status.autoStart)
    $('#network-status').textContent = waiting ? '处理中…' : status.running ? '核心已运行' : '核心未运行'
    $('#network-status').classList.toggle('ok', ready)
    $('#network-note').textContent = network.tun
      ? 'VPN 已开启，流量正在经 Clash Nova 转发。关闭开关或点通知栏「断开 VPN」即可停止。'
      : waiting ? '正在启动核心并等待系统 VPN 授权…'
      : hasProfile ? '点击「VPN 接管」开关即可启动核心并接管流量，首次开启会弹出系统授权确认。'
      : '先在「配置」导入并启用订阅，再点击「VPN 接管」开关启动。'
    $('#tun-label').textContent = waiting ? (network.tun ? '正在断开…' : '正在启动…')
      : network.tun ? 'VPN 已接管' : hasProfile ? '点击开启' : '未接管'
    $('#net-address').textContent = status.running ? '127.0.0.1:' + status.mixedPort : '未启动'
    $('#tun-detail').textContent = network.tun ? 'ClashNova · 已启用' : '未启用'
    if (!ports.value || (ports.disabled && document.activeElement !== ports)) ports.value = status.requestedPort || 17890
    ports.disabled = Boolean(status.running || waiting)
    $('#save-port').disabled = ports.disabled
    const adapters = $('#net-adapter')
    const signature = JSON.stringify(devices)
    if (signature !== ui.adapterSig) {
      ui.adapterSig = signature
      const old = adapters.value
      adapters.replaceChildren(...devices.map(item => el('option', { value:item.address }, item.name + ' · ' + item.address)))
      if (!devices.length) adapters.append(el('option', { value:'' }, '未找到可用的局域网网卡'))
      if (devices.some(item => item.address === old)) adapters.value = old
    }
    if (network.lan) adapters.value = network.lan.address
    adapters.disabled = waiting || !devices.length || Boolean(network.lan)
    $('#net-lan-address').textContent = network.lan ? network.lan.address + ':' + network.lan.port : '未开启'
    $('#share-access').classList.toggle('hidden', !network.lan)
    $('#copy-lan').disabled = !network.lan
  }

  async function setFeature(control, kind, title) {
    const enabled = control.checked
    control.checked = !enabled
    if (ui.networkBusy) return
    ui.networkBusy = true
    renderNetwork()
    try {
      await cmd('desktop.' + kind, { enabled, address: $('#net-adapter').value })
      toast(title + (enabled ? '已开启' : '已关闭'))
    } catch (error) {
      if (error.message !== '操作已取消') toast(error.message, true)
    } finally {
      ui.networkBusy = false
      await refresh()
      renderNetwork()
    }
  }

  for (const [selector, kind, title] of [
    ['#chk-takeover','proxy','系统代理'], ['#net-proxy','proxy','系统代理'],
    ['#net-tun','tun','VPN 接管'], ['#quick-tun','tun','VPN 接管'], ['#net-share','share','局域网共享'],
  ]) $(selector).addEventListener('change', event => setFeature(event.currentTarget,kind,title))

  $('#save-port').addEventListener('click', event => {
    run(() => cmd('desktop.port', {port:Number($('#net-port').value)}), '已保存首选端口',event.currentTarget)
  })
  $('#copy-lan').addEventListener('click', event => {
    run(() => cmd('desktop.copy'), '共享地址已复制',event.currentTarget)
  })

  function renderLogs() {
    const query = $('#log-search').value.trim().toLowerCase()
    const level = $('#log-level').value
    const lines = ui.logs ?? ui.snap?.status?.logs ?? []
    const content = $('#log-pre')
    const signature = JSON.stringify([query, level, lines])
    if (signature !== ui.logSig) {
      const nearEnd = content.scrollHeight - content.scrollTop - content.clientHeight < 48
      const scroll = content.scrollTop
      const fragment = document.createDocumentFragment()
      let count = 0
      for (const line of lines) {
        const kind = /\b(error|fatal|panic|failed)\b/i.test(line) ? 'error' : /\b(warn|warning)\b/i.test(line) ? 'warn' : 'info'
        if ((level !== 'all' && kind !== level) || !line.toLowerCase().includes(query)) continue
        count++
        fragment.append(el('div', { class: 'log-line ' + kind }, el('span', { class: 'log-level' }, kind.toUpperCase()),
          el('span', { class: 'log-body' }, line)))
      }
      if (!count) fragment.append(emptyState('log', lines.length ? '没有匹配的日志' : '暂无日志'))
      content.replaceChildren(fragment)
      content.scrollTop = nearEnd ? content.scrollHeight : scroll
      ui.logSig = signature
      ui.logCount = count
    }
    $('#logs-hint').textContent = (ui.logCount || 0) + ' / ' + lines.length + ' 行 · ' +
      (ui.paused ? '已暂停' : '实时更新') + (ui.logsAt ? ' · ' + new Date(ui.logsAt).toLocaleTimeString() : '')
  }

  async function fetchLogs(manual = false) {
    if (ui.fetchingLogs || (ui.paused && !manual)) return
    ui.fetchingLogs = true
    try {
      const result = await api('api/cmd', { action: 'logs', args: { count: 300 } })
      if (result?.ok && (!ui.paused || manual)) {
        ui.logs = result.value.logs || []
        ui.logsAt = Date.now()
        renderLogs()
      }
    } catch (error) {
      if (manual) toast(String(error?.message || error), true)
    } finally {
      ui.fetchingLogs = false
    }
  }

  function render() {
    if (!ui.snap) return
    renderHeader()
    syncBanner()
    renderNetwork()
    if (ui.tab === 'overview') renderOverview()
    else if (ui.tab === 'profiles') renderProfiles()
    else if (ui.tab === 'nodes') renderNodes()
    else if (ui.tab === 'logs') renderLogs()
  }

  function setTab(name) {
    if (ui.openProfile && name !== 'profiles') {
      ui.openProfile = null
      ui.profileText = Object.create(null)
      ui.profileSig = ''
      $('#profile-list .yaml-view')?.remove()
    }
    ui.tab = name
    for (const button of document.querySelectorAll('#tabs .tab')) {
      const selected = button.dataset.tab === name
      button.classList.toggle('active', selected)
      if (selected) button.setAttribute('aria-current', 'page')
      else button.removeAttribute('aria-current')
    }
    for (const panel of document.querySelectorAll('.panel')) panel.classList.toggle('hidden', panel.id !== 'tab-' + name)
    window.scrollTo(0, 0)
    render()
    if (name === 'logs') fetchLogs()
  }

  // ── wiring ──────────────────────────────────────────────────────────────
  $('#tabs').addEventListener('click', (event) => {
    const button = event.target.closest('button[data-tab]')
    if (button) setTab(button.dataset.tab)
  })
  $('#btn-refresh').addEventListener('click', async event => {
    const button = event.currentTarget
    button.classList.add('spinning')
    await refresh()
    setTimeout(() => button.classList.remove('spinning'), 500)
  })
  document.addEventListener('click', event => {
    const link = event.target.closest('button[data-go]')
    if (link) setTab(link.dataset.go)
  })
  $('#btn-details').addEventListener('click', event => {
    const hidden = $('#core-details').classList.toggle('hidden')
    event.currentTarget.setAttribute('aria-expanded', String(!hidden))
    if (!hidden) $('#core-details').scrollIntoView({ block: 'nearest' })
  })
  function followCurrent() {
    if (!ui.snap?.status.running) return setTab('profiles')
    openNodes(currentGroup())
  }
  $('#active-proxy').addEventListener('click', followCurrent)
  $('#hero-link').addEventListener('click', followCurrent)
  for (const [selector, event, handler] of [
    ['#node-search', 'input', renderNodes], ['#node-sort', 'change', renderNodes],
    ['#log-search', 'input', renderLogs], ['#log-level', 'change', renderLogs],
  ]) $(selector).addEventListener(event, () => { if (ui.snap) handler() })
  $('#banner-close').addEventListener('click', () => {
    ui.dismissedError = ui.snap?.status?.lastError || null
    syncBanner()
  })

  for (const [operation, message] of [['start', '核心已启动'], ['restart', '核心已重启'], ['stop', '核心已停止，已退出代理模式']]) {
    $('#btn-' + operation).addEventListener('click', async event => {
      if (ui.powerBusy || !ui.snap) return
      if (operation === 'start' && !ui.snap.status.activeProfileId) return setTab('profiles')
      ui.powerBusy = true
      $('.hero').classList.add('pending')
      try {
        await run(() => cmd('core.' + operation), message, event.currentTarget)
      } finally {
        ui.powerBusy = false
        $('.hero').classList.remove('pending')
        render()
      }
    })
  }

  $('#mode-seg').addEventListener('click', (event) => {
    const button = event.target.closest('button[data-mode]')
    if (!button) return
    const mode = button.dataset.mode
    run(() => cmd('settings.update', { mode }), `代理模式已切换为「${MODE_LABEL[mode] || mode}」`)
  })
  $('#chk-autostart').addEventListener('change', (event) => {
    const on = event.target.checked
    run(() => cmd('settings.update', { autoStart: on }), on ? '已开启自动连接' : '已关闭自动连接')
  })

  function bindProfileButton(group, onClick) {
    const button = group.querySelector('button')
    button.addEventListener('click', () => onClick(button))
    group.addEventListener('keydown', (event) => {
      if (event.key !== 'Enter' || event.isComposing || event.repeat || !event.target.matches('input')) return
      event.preventDefault()
      button.click()
    })
  }

  bindProfileButton($('#form-url'), (button) => {
    const name = $('#inp-url-name').value.trim()
    const input = $('#inp-url')
    const url = input.value.trim()
    if (!url) return toast('请先填写订阅链接', true)
    if (!input.validity.valid || !/^https?:\/\//i.test(url)) return toast('请输入有效的 HTTP 或 HTTPS 订阅链接', true)
    run(async () => {
      await cmd('profiles.add', { name, url })
      input.value = ''
      $('#inp-url-name').value = ''
    }, '订阅已添加并设为当前配置', button, '下载中…')
  })
  bindProfileButton($('#form-yaml'), (button) => {
    const name = $('#inp-yaml-name').value.trim()
    const content = $('#inp-yaml').value
    if (!content.trim()) { toast('请先粘贴 YAML 配置内容', true); return }
    run(async () => {
      await cmd('profiles.add', { name, content })
      $('#inp-yaml').value = ''
      $('#inp-yaml-name').value = ''
    }, '已保存并设为当前配置', button, '保存中…')
  })

  $('#btn-test-all').addEventListener('click', () => testAll())
  $('#btn-logs-refresh').addEventListener('click', (event) => {
    const button = event.currentTarget
    button.disabled = true
    fetchLogs(true).finally(() => { button.disabled = false })
  })

  $('#btn-log-pause').addEventListener('click', event => {
    ui.paused = !ui.paused
    event.currentTarget.textContent = ui.paused ? '继续更新' : '暂停更新'
    event.currentTarget.setAttribute('aria-pressed', String(ui.paused))
    if (!ui.paused) fetchLogs()
    else if (!ui.logs) ui.logs = ui.snap?.status?.logs || []
    renderLogs()
  })
  $('#btn-log-bottom').addEventListener('click', () => {
    const content = $('#log-pre')
    content.scrollTop = content.scrollHeight
  })

  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') refresh()
    else clearTimeout(ui.refreshTimer)
  })

  window.novaHandleBack = () => {
    const modal = document.querySelector('dialog[open]')
    if (modal) {
      if (modal.getAttribute('aria-busy') === 'true') return true
      modal.close('cancel')
      return true
    }
    if (!$('#appearance-panel').classList.contains('hidden')) {
      closeThemes()
      return true
    }
    if (ui.tab !== 'overview') {
      setTab('overview')
      return true
    }
    return false
  }

  refresh()
})()

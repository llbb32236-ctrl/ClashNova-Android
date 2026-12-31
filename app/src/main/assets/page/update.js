const active = new Set(['checking', 'downloading', 'installing'])
const mib = bytes => (bytes / 1024 / 1024).toFixed(1) + ' MB'

export function setupUpdates({$, el, cmd}) {
  const dialog = $('#update-dialog')
  const header = $('#btn-update')
  const primary = $('#update-action')
  const secondary = $('#update-secondary')
  const notes = $('#update-notes')
  let state = {phase: 'idle'}
  let waiting = false
  let timer
  let noteKey = ''

  function render() {
    const {phase, latest, current, total, received, error} = state
    const percent = total ? Math.floor(received / total * 100) : 0
    const labels = {
      idle: ['检查软件更新', '点击检查，从 GitHub 获取最新版本与 APK 安装包。', '检查更新', '关闭'],
      checking: ['正在检查更新…', '正在读取 GitHub 上的最新版本信息。', '检查中…', '取消'],
      current: ['已是最新版本', '你正在使用 Clash Nova Android，目前无需更新。', '完成', '重新检查'],
      available: ['发现新版本', 'Android APK · ' + mib(total || 0) + (latest ? ' · 版本 v' + latest : ''), '下载更新', '稍后再说'],
      downloading: ['正在下载更新', '正在下载 APK 安装包，完成后会自动校验 SHA-256。', '下载中…', '取消下载'],
      ready: ['更新已就绪', '确认后会先断开 VPN 并打开系统安装器，升级会保留订阅和策略组。', '安装更新', '稍后'],
      permission: ['需要安装权限', '请允许 Clash Nova 安装未知应用；授权后返回本页继续安装。', '继续安装', '稍后'],
      installing: ['正在准备安装…', '正在校验更新包并打开系统安装器。', '正在准备…', '关闭'],
      installer: ['等待系统安装', '已打开系统安装器，请按提示完成更新。若取消安装，可返回后重新安装。', '重新安装', '稍后'],
      error: ['未能更新', error || '请检查网络设置后重试。', '重新检查', '关闭'],
    }
    const [title, message, action, other] = labels[phase] || labels.idle
    dialog.dataset.phase = phase
    $('#update-title').textContent = title
    $('#update-message').textContent = message
    $('#update-current').textContent = current ? 'v' + current : '—'
    $('#update-latest').textContent = latest ? 'v' + latest : '—'
    $('#update-privacy').textContent = phase === 'ready' || phase === 'installer'
      ? '已校验 APK 的 SHA-256；安装时系统还会校验签名并要求确认。'
      : phase === 'permission'
        ? 'Android 需要「安装未知应用」权限才能调起系统安装器。'
        : '仅手动检查更新。连接 VPN 时优先经 mihomo 访问 GitHub，不上传订阅、节点或日志。'
    const showNotes = ['available', 'downloading', 'ready'].includes(phase)
    const key = showNotes ? JSON.stringify(state.notes || []) : ''
    if (noteKey !== key) {
      noteKey = key
      notes.replaceChildren(...(showNotes ? state.notes || [] : []).map(item => el('li', null, item)))
    }
    notes.classList.toggle('hidden', !showNotes || !notes.childElementCount)
    $('#update-progress').classList.toggle('hidden', phase !== 'downloading')
    $('#update-meter').max = total || 1
    $('#update-meter').value = received || 0
    $('#update-percent').textContent = percent + '%'
    $('#update-bytes').textContent = mib(received || 0) + ' / ' + mib(total || 0)
    const buttonText = phase === 'ready' ? '安装更新' : phase === 'downloading' ? '下载 ' + percent + '%'
      : phase === 'available' ? '发现新版' : phase === 'permission' ? '继续更新' : '检查更新'
    $('#btn-update span').textContent = buttonText
    const ariaLabel = phase === 'ready' ? '安装更新' : phase === 'permission' ? '继续更新'
      : phase === 'installer' ? '等待系统安装' : phase === 'downloading' ? '正在下载更新 ' + percent + '%'
        : phase === 'available' ? '发现新版本' : '检查软件更新'
    header.setAttribute('aria-label', ariaLabel)
    header.title = ariaLabel
    header.classList.toggle('available', phase === 'available' || phase === 'ready' || phase === 'permission')
    primary.textContent = action
    secondary.textContent = other
    primary.disabled = waiting || active.has(phase)
    secondary.disabled = waiting || phase === 'installing'
    dialog.setAttribute('aria-busy', String(phase === 'installing'))
    $('#update-dialog .dialog-dismiss').disabled = phase === 'installing'
  }

  async function send(action) {
    if (waiting) return
    clearTimeout(timer)
    waiting = true
    if (action !== 'status') {
      primary.disabled = secondary.disabled = true
      if (action === 'install') {
        state = {...state, phase: 'installing'}
        render()
      }
    }
    try {
      state = await cmd('updates.' + action)
    } catch (reason) {
      state = {...state, phase: 'error', error: reason.message}
    } finally {
      waiting = false
      render()
      if (state.phase === 'checking' || state.phase === 'downloading') timer = setTimeout(() => send('status'), 350)
    }
  }

  function open() {
    if (dialog.open || document.querySelector('dialog[open]')) return
    render()
    dialog.showModal()
    if (['idle', 'current', 'error'].includes(state.phase)) void send('check')
    else if (!waiting) void send('status')
  }

  header.addEventListener('click', open)
  window.novaPrompt?.onUpdates?.(open)
  dialog.addEventListener('cancel', event => { if (state.phase === 'installing') event.preventDefault() })
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible' && dialog.open && !waiting
      && state.phase !== 'checking' && state.phase !== 'downloading') void send('status')
  })
  primary.addEventListener('click', () => {
    if (state.phase === 'current') dialog.close()
    else if (state.phase === 'available') void send('download')
    else if (['ready', 'permission', 'installer'].includes(state.phase)) void send('install')
    else if (state.phase === 'error' || state.phase === 'idle') void send('check')
  })
  secondary.addEventListener('click', () => {
    if (state.phase === 'current') void send('check')
    else if (active.has(state.phase)) void send('cancel')
    else dialog.close()
  })
}

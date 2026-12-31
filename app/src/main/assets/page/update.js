const active = new Set(['checking','downloading','installing'])
const mib = bytes => (bytes / 1024 / 1024).toFixed(1) + ' MB'

export function setupUpdates({$,el,cmd}) {
  const dialog = $('#update-dialog')
  const header = $('#btn-update')
  const primary = $('#update-action')
  const secondary = $('#update-secondary')
  const notes = $('#update-notes')
  let state = {phase:'idle'}
  let waiting = false
  let timer
  let noteKey = ''
  function render() {
    const {phase,portable,latest,current,total,received,error} = state
    const packageName = portable ? '免安装版' : '安装版'
    const percent = total ? Math.floor(received / total * 100) : 0
    const labels = {
      idle:['检查软件更新','点击检查，从 GitHub 获取已签名的版本信息。','检查更新','关闭'],
      checking:['正在检查更新…','正在读取并验证 GitHub 上的最新正式版信息。','检查中…','取消'],
      current:['已是最新版本','你正在使用 Clash Nova ' + packageName + '，目前无需更新。','完成','重新检查'],
      available:['发现新版本','Windows x64 · ' + packageName + ' · ' + mib(total || 0),'下载更新','稍后再说'],
      downloading:['正在下载更新','下载期间可以继续使用软件，完成后将自动核对文件。','下载中…','取消下载'],
      ready:['更新已就绪',portable ? '确认后会停止核心、还原代理并打开新版。原免安装文件会保留，以后请使用新文件。'
        : '确认后会停止核心、还原代理并打开安装向导。升级会保留订阅和策略组。',portable ? '退出并运行新版' : '退出并安装','打开文件位置'],
      installing:['正在准备更新…','正在停止核心并还原网络设置。','正在退出…','关闭'],
      error:['未能更新',error || '请检查网络设置后重试。','重新检查','关闭'],
    }
    const [title,message,action,other] = labels[phase] || labels.idle
    dialog.dataset.phase = phase
    $('#update-title').textContent = title
    $('#update-message').textContent = message
    $('#update-current').textContent = current ? 'v' + current : '—'
    $('#update-latest').textContent = latest ? 'v' + latest : '—'
    $('#update-privacy').textContent = phase === 'ready'
      ? '已验证发布签名和完整文件的 SHA-256。该校验独立于 Windows 发布者签名。'
      : '仅手动检查更新。通过 GitHub 获取公开文件，不上传订阅、节点或日志。'
    const showNotes = ['available','downloading','ready'].includes(phase)
    const key = showNotes ? JSON.stringify(state.notes || []) : ''
    if (noteKey !== key) {
      noteKey = key
      notes.replaceChildren(...(showNotes ? state.notes || [] : []).map(item=>el('li',null,item)))
    }
    notes.classList.toggle('hidden',!showNotes || !notes.childElementCount)
    $('#update-progress').classList.toggle('hidden',phase !== 'downloading')
    $('#update-meter').max = total || 1
    $('#update-meter').value = received || 0
    $('#update-percent').textContent = percent + '%'
    $('#update-bytes').textContent = mib(received || 0) + ' / ' + mib(total || 0)
    $('#btn-update span').textContent = phase === 'ready' ? '安装更新' : phase === 'downloading' ? '下载 ' + percent + '%'
      : phase === 'available' ? '发现新版' : '检查更新'
    header.classList.toggle('available',phase === 'available' || phase === 'ready')
    primary.textContent = action
    secondary.textContent = other
    primary.disabled = waiting || active.has(phase)
    secondary.disabled = waiting || phase === 'installing'
    dialog.setAttribute('aria-busy',String(phase === 'installing'))
    $('#update-dialog .dialog-dismiss').disabled = phase === 'installing'
  }
  async function send(action) {
    if (waiting) return
    clearTimeout(timer)
    waiting = true
    if (action !== 'status') {
      primary.disabled = secondary.disabled = true
      if (action === 'install') {
        state = {...state,phase:'installing'}
        render()
      }
    }
    try {
      state = await cmd('updates.' + action)
    } catch (reason) {
      state = {...state,phase:'error',error:reason.message}
    } finally {
      waiting = false
      render()
      if (state.phase === 'checking' || state.phase === 'downloading') timer = setTimeout(()=>send('status'),350)
    }
  }
  function open() {
    if (dialog.open || document.querySelector('dialog[open]')) return
    render()
    dialog.showModal()
    if (['idle','current','error'].includes(state.phase)) void send('check')
    else if (!waiting) void send('status')
  }
  header.addEventListener('click',open)
  window.novaPrompt?.onUpdates?.(open)
  dialog.addEventListener('cancel',event=>{if (state.phase === 'installing') event.preventDefault()})
  primary.addEventListener('click',()=>{
    if (state.phase === 'current') dialog.close()
    else if (state.phase === 'available') void send('download')
    else if (state.phase === 'ready') void send('install')
    else if (state.phase === 'error' || state.phase === 'idle') void send('check')
  })
  secondary.addEventListener('click',()=>{
    if (state.phase === 'ready') void send('reveal')
    else if (state.phase === 'current') void send('check')
    else if (active.has(state.phase)) void send('cancel')
    else dialog.close()
  })
}

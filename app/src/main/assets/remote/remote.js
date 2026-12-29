'use strict'

const paths={
  screen:'M3 4h18v13H3z M8 21h8 M12 17v4',
  cast:'M2 8V5q0-1 1-1h18q1 0 1 1v13q0 1-1 1h-7 M2 12a8 8 0 0 1 8 8 M2 16a4 4 0 0 1 4 4 M2 20h.01',
  remote:'M9 2h6q3 0 3 3v14q0 3-3 3H9q-3 0-3-3V5q0-3 3-3Z M15 9a3 3 0 1 1-6 0 3 3 0 1 1 6 0 M10.5 16h3',
  qr:'M3 3h6v6H3Z M15 3h6v6h-6Z M3 15h6v6H3Z M15 15h2v2h-2Z M21 14v3 M14 21h3 M21 20v1',
  device:'M8 2h8q3 0 3 3v14q0 3-3 3H8q-3 0-3-3V5q0-3 3-3 M11 18h2',
  film:'M4 6h16v15H4z M8 3h8 M4 11h16 M8 6l3 5 M14 6l3 5',
  search:'M17.5 10.5a7 7 0 1 1-14 0 7 7 0 1 1 14 0 M16 16l5 5',
  heart:'M12 21C-6 10 5-3 12 6 19-3 30 10 12 21Z',
  play:'M6.5 4.2a.8.8 0 0 1 1.2-.7l13 7.8a.8.8 0 0 1 0 1.4l-13 7.8a.8.8 0 0 1-1.2-.7Z',
  pause:'M6 4h4v16H6Z M14 4h4v16h-4Z',
  prev:'M5 5v14M18 5 8 12l10 7Z',next:'M19 5v14M6 5l10 7-10 7Z',
  back10:'M8 2 4 6l4 4 M4 6h9a8 8 0 1 1-8 12',
  fwd10:'M16 2l4 4-4 4 M20 6h-9a8 8 0 1 0 8 12',
  back:'M9 5 3 11l6 6 M4 11h11a6 6 0 0 1 6 6v2',
  home:'M3 10 12 3l9 7v10h-6v-6H9v6H3Z',menu:'M4 6h16M4 12h16M4 18h16',
  vol:'M3 9h4l5-5v16l-5-5H3Z M16 9q3 3 0 6 M19 6q6 6 0 12',
  mute:'M3 9h4l5-5v16l-5-5H3Z M16 10l5 5 M21 10l-5 5',
  up:'M6 15l6-6 6 6',down:'M6 9l6 6 6-6',left:'M15 6l-6 6 6 6',right:'M9 6l6 6-6 6',
  plus:'M5 12h14 M12 5v14',minus:'M5 12h14',
  grid:'M3 3h7v7H3Z M14 3h7v7h-7Z M3 14h7v7H3Z M14 14h7v7h-7Z',
  library:'M4 4v16 M9 4v16 M14 5l5 15 M16 12l2-1',
  sliders:'M4 6h4 M12 6h8 M4 12h10 M18 12h2 M4 18h3 M11 18h9 M8 6a2 2 0 1 0 4 0 2 2 0 1 0-4 0 M14 12a2 2 0 1 0 4 0 2 2 0 1 0-4 0 M7 18a2 2 0 1 0 4 0 2 2 0 1 0-4 0',
  check:'M4 12l5 5L20 6',close:'M6 6l12 12 M18 6 6 18',
  pic:'M3 4h18v16H3Z M3 17l5-5 4 4 3-3 6 6 M17 9a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0',
  import:'M12 3v12 M7 10l5 5 5-5 M4 15v5h16v-5',
  export:'M12 15V3 M7 8l5-5 5 5 M4 15v5h16v-5',
  copy:'M8 8h13v13H8Z M4 16H3V3h13v1',
  file:'M5 3h9l5 5v13H5Z M13 3v6h6 M9 14h6 M9 17h4',
  lock:'M5 10h14v11H5Z M8 10V7a4 4 0 0 1 8 0v3 M12 15v2',
  speed:'M3 18a10 10 0 1 1 18 0 M12 14l5-6 M13 14a1 1 0 1 1-2 0 1 1 0 1 1 2 0',
  source:'M3 7h17l-4-4 M21 17H4l4 4',
  stop:'M5 5h14v14H5Z',more:'M5 12h.01 M12 12h.01 M19 12h.01',
  wifi:'M2 8q10-9 20 0 M6 12q6-5 12 0 M9 16q3-2.5 6 0 M12 20h.01',
  off:'M3 3l18 18 M9 5q7-2 13 3 M2 8q1-1 2-1 M6 12q2-2 5-2 M9 16q3-2.5 6 0 M12 20h.01',
  trash:'M3 6h18 M6 6l1 15h10l1-15 M9 6V3h6v3 M10 10v7 M14 10v7',
  eye:'M2 12q10-16 20 0-10 16-20 0 M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0',
  undo:'M8 3 3 8l5 5 M3 8h10a7 7 0 0 1 0 14',
  scan:'M3 8V3h5 M16 3h5v5 M3 16v5h5 M16 21h5v-5 M3 12h18'
}
function icon(name,size=20,solid=false){
  return `<svg class="ar-i" aria-hidden="true" width="${size}" height="${size}" viewBox="0 0 24 24"><path d="${paths[name]}" ${solid||['pause','play'].includes(name)?'fill="currentColor" stroke-width=".7"':''}/>${name.endsWith('10')?'<text x="12" y="16.7" fill="currentColor" stroke="none" font-size="8.2" font-weight="650" text-anchor="middle">10</text>':''}</svg>`
}
const wave='<span class="ar-wave" aria-hidden="true"><i></i><i></i><i></i><i></i></span>'
const esc = value => String(value).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;')
const btn=(a,label,html,cls='',attrs='')=>`<button type="button" data-op="${esc(a)}" aria-label="${esc(label)}" class="${cls}" ${attrs}>${html}</button>`
const plain=(a,label,cls='',attrs='')=>btn(a,label,esc(label),cls,attrs)
const small=(a,label,i,size=21,cls='ar-only',attrs='')=>btn(a,label,icon(i,size),cls,attrs)
const on=v=>`aria-pressed="${Boolean(v)}"`
const time=n=>[...(n>=3600?[Math.floor(n/3600)]:[]),Math.floor(n%3600/60),n%60].map(x=>String(x).padStart(2,'0')).join(':')
Object.assign(paths, {
    queue: 'M3 5h17 M3 11h9 M3 17h9 M16 10l6 5-6 5Z',
    moon: 'M21 13a9 9 0 1 1-10-10A8 8 0 0 0 21 13Z',
    keys: 'M2 5h20v14H2Z M6 9h.1 M10 9h.1 M14 9h.1 M18 9h.1 M6 12h.1 M10 12h.1 M14 12h.1 M18 12h.1 M9 15h6',
    chart: 'M2 12h5l3-9 4 18 3-9h5',
    first: 'M4 4h16 M12 21V8 M5 15l7-7 7 7',
    history: 'M4 6v5h5 M4 11a9 9 0 1 1 2 7 M12 7v5l3 2'
})
const $ = selector => document.querySelector(selector)
const header = $('header'), page = $('#page'), footer = $('footer'), mini = $('#mini')
const mask = $('.ar-mask'), sheet = $('.ar-sheet'), toast = $('#toast')
const tabs = [['remote', '遥控'], ['search', '找片'], ['library', '片库'], ['sliders', '管理']]
const walls = { orbit:'星际晨光', forest:'林间列车', dawn:'山间云海', rain:'雨夜窗边', cinema:'放映厅', device:'手机照片' }
const charts = { MOVIES:'热门电影', SERIES:'热门剧集', ACCLAIMED:'高分电影' }
const speeds = [.5, .75, 1, 1.25, 1.5, 1.75, 2]
const clock = ms => time(Math.max(0, Math.floor(ms / 1000)))
const join = (...parts) => esc(parts.filter(Boolean).join(' · '))
const desc = t => `<p class="ar-desc">${esc(t)}</p>`
const title = t => `<div class="ar-subtitle">${esc(t)}</div>`
const picks = (html, kind = '') => `<div class="ar-picks ${kind}">${html}</div>`
const list = html => `<div class="ar-list">${html}</div>`
const line = (op, i, name, detail = '', attrs = '') => btn(op, name, icon(i,21) +
    `<span class="ar-flex"><span class="ar-name">${esc(name)}</span>${detail ? `<span class="ar-meta">${esc(detail)}</span>` : ''}</span>` + icon('right',16),'',attrs)
const foot = (op, label, cancel = '取消', danger = false) =>
    `<div class="ar-foot">${plain('close', cancel, 'ar-alt')}${plain(op, label, 'ar-primary' + (danger ? ' ar-danger' : ''))}</div>`
const empty = (i, name, body, action = '') =>
    `<div class="ar-empty">${i === 'loading' ? '<span class="spinner"></span>' : icon(i,35)}<h2>${esc(name)}</h2>${body ? desc(body) : ''}${action}</div>`

let state, tab = 0, overlay = '', sheetPid, focusBefore, lastWarning = 0
let toastTimer, previewUrl, file, preview, selection, query = '', term = '', chart = '', library = 'history'
let setting = null
let editing = false, selected = new Set(), items = new Map(), listPage = 0
// A bounded in-memory window of completed pages, scoped to this catalog and role.
const catalogPages = new Map()
function catalogPage(section, offset = 0) {
    const version = section === 'results' ? state.results : state.chartsVersion
    const key = [state.catalog, section, offset, version, state.manage?.library].join(':')
    const cached = catalogPages.get(key)
    if (cached && performance.now() < cached.until) return cached.promise
    const entry = { until: performance.now() + 30000 }
    entry.promise = call('list', { section, offset }).then(data => {
        if (data.running && catalogPages.get(key) === entry) catalogPages.delete(key)
        return data
    }, error => {
        if (catalogPages.get(key) === entry) catalogPages.delete(key)
        throw error
    })
    catalogPages.set(key, entry)
    if (catalogPages.size > 6) catalogPages.delete(catalogPages.keys().next().value)
    return entry.promise
}
let pageSerial = 0, sheetSerial = 0, filmSerial = 0, listSerial = 0
const remote = connectRemote(update, disconnected)
const { call, sendFile } = remote

function notice(text) {
    clearTimeout(toastTimer)
    toast.textContent = text
    toast.hidden = false
    toastTimer = setTimeout(() => { toast.hidden = true }, 2500)
}
function failed(e) {
    if (state && e.name !== 'AbortError') notice(e instanceof TypeError ? '操作失败，请检查连接' : e.message)
}
function show(name, heading, content, forPlayer = false) {
    if (!overlay) focusBefore = document.activeElement
    sheetSerial++
    overlay = name
    sheetPid = forPlayer ? state.player?.pid : null
    mask.hidden = false
    header.inert = page.inert = footer.inert = true
    sheet.innerHTML = `<div class="ar-headrow"><h2 id="heading">${esc(heading)}</h2>${small('close','关闭','close')}</div>${content}`
    sheet.scrollTop = 0
    sheet.querySelector('button')?.focus({preventScroll:true})
    watchCovers()
}
function closeSheet() {
    if (!overlay) return
    clearPhotos()
    overlay = ''
    sheetSerial++
    sheetPid = null
    sheet.replaceChildren()
    mask.hidden = true
    header.inert = page.inert = footer.inert = false
    if (previewUrl) URL.revokeObjectURL(previewUrl)
    previewUrl = file = preview = selection = setting = null
    if (focusBefore?.isConnected) focusBefore.focus({preventScroll:true})
    focusBefore = null
}
function resetContent() {
    closeSheet()
    clearExport()
    remote.cancelPending()
    clearCovers()
    catalogPages.clear()
    items.clear()
    selected.clear()
    editing = false
    query = term = chart = ''
    listPage = 0
    filmSerial++
    listSerial++
    toast.hidden = true
    header.replaceChildren()
    mini.replaceChildren()
    mini.contentKey = null
    page.contentKey = null
    page.replaceChildren()
}
function disconnected(ended, retries, replaced) {
    state = null
    resetContent()
    header.hidden = footer.hidden = true
    if (replaced || (ended && remote.saved())) {
        page.innerHTML = empty('device', replaced ? '这台手机已在另一页连接' : '遥控连接已结束',
            replaced ? '另一页正在控制投影。你可以回到那一页，也可以在这里继续。' : '请确认投影已开启手机遥控，信任的浏览器可以再次连接。',
            plain('reopen', replaced ? '在此页继续' : '重新连接', 'ar-primary'))
        return
    }
    page.innerHTML = ended
        ? empty('scan', '请重新扫码连接', '在投影上打开「手机遥控」，用连接同一局域网的手机扫描新码。')
        : empty(retries < 7 ? 'loading' : 'off', retries < 7 ? '正在重新连接' : '暂时无法连接',
            '请确认弧光仍在前台，手机和投影连接同一网络。', plain('reconnect', '立即重连', 'ar-alt') + plain('leave', '断开连接'))
}
function update(next) {
    const old = state
    state = next
    const roleChange = !old || old.manager !== next.manager || old.catalog !== next.catalog
    if (roleChange) {
        resetContent()
        if (!old) tab = 0
        if (old && old.manager !== next.manager) notice(next.manager ? '已获得管理权限' : '已切换为访客')
        header.hidden = footer.hidden = false
        navigate(tab)
    }
    if (next.warning && lastWarning !== next.warningId) notice(next.warning)
    lastWarning = next.warningId
    if (roleChange || old.queue !== next.queue) {
        header.innerHTML = btn('session','连接信息',icon('cast',21) + '弧光投影<span class="ar-dot"></span>', 'connection') +
            `<span class="ar-mode ar-flex">${next.manager ? '管理者' : '访客'}</span>` +
            btn('queue','待播列表',icon('queue',18) + '待播' + (next.queue ? `<b>${next.queue}</b>` : ''), 'queue')
    }
    if (roleChange) return
    const p = next.player, before = old.player, m = next.manage
    if (m && (m.gallery !== old.manage.gallery || m.photo !== old.manage.photo || m.wall !== old.manage.wall)) {
        if (m.gallery !== old.manage.gallery) clearPhotos()
        if (overlay === 'wall') loadPhotos().catch(failed)
    }
    if (overlay === 'setting' && setting && m[setting.op] !== setting.current) {
        const { op, saving } = setting
        closeSheet()
        notice((saving ? '' : '投影已更新 · ') + preferences[op].name + (m[op] ? '已开启' : '已关闭'))
    }
    if (sheetPid && sheetPid !== p?.pid) closeSheet()
    if (overlay === 'queue' && (old.queueVersion !== next.queueVersion || p?.pid !== before?.pid ||
        p?.seriesFirst !== before?.seriesFirst || p?.after !== before?.after || p?.playing !== before?.playing))
        openQueue().catch(failed)
    if (overlay === 'diagnostics') $('#metrics').innerHTML = diagnostics(p)
    if (overlay === 'volume') updateVolume(p)
    if (overlay === 'timer') $('#remaining').textContent = remaining(m.timer)
    if (overlay === 'keyboard') updateKeyboard()
    if (tab === 0) {
        if (!p && !m && old.chartsVersion !== next.chartsVersion) suggestions().catch(failed)
        if (p?.pid !== before?.pid || (!p && (next.page !== old.page || m?.wall !== old.manage?.wall))) drawControls()
        else if (p) refreshPlayer(p)
        updateTools()
    } else {
        updateMini(p)
        if (tab === 1 && ((term && old.results !== next.results) || (!term && old.chartsVersion !== next.chartsVersion) ||
            next.sites !== old.sites || m?.library !== old.manage?.library)) refreshList().catch(failed)
        if (tab === 2 && m && m.library !== old.manage.library && !editing) refreshList().catch(failed)
        if (tab === 3 && m) drawManagement()
    }
}
function navigate(index) {
    closeSheet()
    pageSerial++
    page.contentKey = null
    listSerial++
    tab = index
    editing = false
    selected.clear()
    listPage = 0
    $('nav').innerHTML = tabs.map(([i,label], n) => btn('nav:' + n, label, icon(i,21) + label, '', n === tab ? 'aria-current="page"' : '')).join('')
    page.scrollTop = 0
    if (tab > 1 && !state.manager) {
        page.innerHTML = empty('lock','仅管理者可用',`请在投影上打开「手机遥控 → 管理手机」，为 ${state.name} 选择「允许管理」。`,
            plain('nav:1','继续找片','ar-primary') + plain('disconnect','断开连接','ar-alt'))
    } else if (!tab) drawControls()
    else if (tab === 1 || tab === 2) drawCatalog()
    else drawManagement()
    updateMini(state.player)
    watchCovers()
}

// Only allowlisted public posters get a direct URL. Private images always use the authenticated ID.
const covers = new Map(), inFlight = new Set(), queued = new Set()
const direct = new Set(), slowHosts = new Map()
let coverEpoch = 0
const pendingCover = 'img[data-cover]:not([src])'
const observer = 'IntersectionObserver' in window ? new IntersectionObserver(entries => {
    for (const {target, isIntersecting} of entries) {
        const img = target.querySelector(pendingCover)
        if (!img) continue
        if (isIntersecting) queued.add(img)
        else queued.delete(img)
    }
    loadCovers()
}, { rootMargin: '120px' }) : null
const picture = item => item.image ? `<img class="artwork" data-cover="${esc(item.key)}" data-public="${esc(item.publicPoster || '')}" referrerpolicy="no-referrer" decoding="async" alt="" hidden>` : ''
const thumb = item => `<span class="ar-pic">${icon('film',19)}${picture(item)}</span>`
function watchCovers() {
    observer?.disconnect()
    queued.clear()
    // The image is hidden until it decodes. Observe the visible slot, which has a layout box.
    document.querySelectorAll(pendingCover).forEach(img => {
        if (!observer || covers.has(img.dataset.cover)) queued.add(img)
        else observer.observe(img.parentElement)
    })
    loadCovers()
}
function clearCovers() {
    observer?.disconnect()
    queued.clear()
    covers.forEach(url => URL.revokeObjectURL(url))
    covers.clear()
    inFlight.clear()
    direct.clear()
    slowHosts.clear()
    coverEpoch++
}
function loadCovers() {
    for (const img of queued) {
        if (!img.isConnected) { queued.delete(img); continue }
        const id = img.dataset.cover
        const url = covers.get(id)
        if (url) {
            queued.delete(img)
            observer?.unobserve(img.parentElement)
            img.onload = () => { img.hidden = false }
            img.src = url
        } else if (!inFlight.has(id) && !direct.has(id)) {
            // Slow external hosts should never block the projector's private thumbnails.
            const host = img.dataset.public && new URL(img.dataset.public).host
            if (host && !(slowHosts.get(host) > performance.now())) {
                if (direct.size < 3) publicCover(img, id, host, coverEpoch)
            } else if (inFlight.size < 2) {
                inFlight.add(id)
                getCover(id, coverEpoch)
            }
        }
    }
}
function publicCover(img, id, host, epoch) {
    // Use the actual image element. A second probe would download uncached posters twice.
    queued.delete(img)
    observer?.unobserve(img.parentElement)
    direct.add(id)
    const timeout = setTimeout(() => {
        if (epoch === coverEpoch) slowHosts.set(host, performance.now() + 60000)
        finish(false)
    }, 4000)
    function finish(ok) {
        clearTimeout(timeout)
        img.onload = img.onerror = null
        if (epoch !== coverEpoch) return
        direct.delete(id)
        if (ok) img.hidden = false
        else {
            img.removeAttribute('src')
            delete img.dataset.public
            if (img.isConnected) queued.add(img)
            for (const other of queued) if (other.dataset.cover === id) delete other.dataset.public
        }
        loadCovers()
    }
    img.onload = () => finish(true)
    img.onerror = () => finish(false)
    img.src = img.dataset.public
}
async function getCover(id, epoch) {
    let data
    const photo = id.startsWith('photo:'), version = photoEpoch
    try { data = photo ? await sendFile('photo', null, id.slice(6)) : await sendFile('cover', null, id) }
    catch { /* Leave the placeholder on failure. */ }
    if (epoch !== coverEpoch) return
    inFlight.delete(id)
    if (photo && version !== photoEpoch) return loadCovers()
    if (data) {
        covers.set(id, URL.createObjectURL(data))
        if (covers.size > 80) {
            const first = covers.keys().next().value
            URL.revokeObjectURL(covers.get(first))
            covers.delete(first)
        }
    } else {
        // Don't poison the cache for later searches if a provider was briefly unavailable.
        for (const img of queued) if (img.dataset.cover === id) queued.delete(img)
    }
    loadCovers()
}
function status(p) {
    return p.failure ? '播放失败' : p.searching ? '正在换源' : p.ended ? '播放完毕' :
        !p.playing ? '已暂停' : p.buffering ? '正在缓冲' : '正在播放'
}
function pauseButton(p, large) {
    const [op, label, symbol] = p.failure ? ['retry','重试播放','undo'] :
        p.playing ? ['pause','暂停','pause'] : ['resume',p.ended ? '重新播放' : '继续播放','play']
    return small(op, label, symbol, large ? 27 : 20, large ? 'ar-play' : 'ar-only')
}
function favoriteButton(item) {
    if (!state.manager || item.demo) return ''
    return btn(`favorite:${item.key}:${+!item.favorite}`, item.favorite ? '取消收藏' : '收藏',
        icon('heart',21,item.favorite), 'heart ar-pill', on(item.favorite))
}
function drawControls() {
    const p = state.player, m = state.manage
    const theme = m?.wall in walls && m.wall !== 'device' ? m.wall : 'cinema'
    const cover = p ? `<div class="ar-cover">${picture(p)}
        <span class="ar-onair"></span><h2 class="cut">${esc(p.title)}</h2>
        <span class="ar-light" id="playingSpecs"></span><div id="favorite"></div></div>
        <p class="ar-desc ar-danger" id="failure" hidden></p>` :
        `<div class="ar-cover" style="background-image:url('/theme/${theme}')">
        <span class="ar-onair">${icon('home',15)}已连接</span><h2 class="cut">${esc(state.page || '弧光首页')}</h2>
        <span class="ar-light">选一部影片，在投影上播放</span></div>`
    const transport = p ? `<div class="ar-scrub">
        <input id="seek" type="range" aria-label="播放进度" min="0" value="0" step="1000">
        <div class="ar-ticks ar-time"><span id="position"></span><span id="duration"></span></div></div>
        <div class="ar-buttons">${p.count > 1 ? small('episode:' + (p.index - 1),'上一集','prev',22,'',p.index === 0 ? 'disabled' : '') : '<span></span>'}
        ${small('jump:-10','后退 10 秒','back10',28)}<div id="transport"></div>${small('jump:10','前进 10 秒','fwd10',28)}
        ${p.count > 1 ? small('episode:' + (p.index + 1),'下一集','next',22,'',p.index + 1 === p.count ? 'disabled' : '') : '<span></span>'}</div>
        <div class="ar-quick">${btn('speeds','倍速',icon('speed',17) + '<span id="speed"></span>')}
        ${p.count > 1 ? btn('episodes','选集',icon('grid',16) + '选集') : ''}
        ${p.switchable ? btn('sources','换源',icon('source',17) + '换源') : ''}
        ${small('playerOptions','更多播放选项','more',20)}</div>` :
        `<div class="ar-foot">${btn('nav:1','找片播放',icon('search',18) + '在手机上找片','ar-primary')}
        ${m ? plain('nav:2','继续观看','ar-alt') : ''}</div>`
    const side = `<div class="ar-stack">${[['back','返回'],['home','首页'],['menu','菜单']].map(([op,label]) =>
        btn('key:' + op, label, icon(op,21) + label)).join('')}</div>`
    const wheel = `<div class="ar-wheel">${[['up','上'],['left','左'],['right','右'],['down','下']].map(([op,label]) =>
        small('key:' + op, label, op, 25, 'ar-' + op[0])).join('')}${plain('key:ok','确定','ar-middle')}</div>`
    const volume = p ? `<div class="ar-stack ar-volume">${small('volumeStep:5','提高播放音量','plus',21,'')}
        ${btn('mute','静音',icon('vol',19)+'<span></span>','','id="mute"')}${small('volumeStep:-5','降低播放音量','minus',21,'')}</div>` :
        `<div class="ar-stack">${btn('keyboard','键盘',icon('keys')+'键盘')}${btn('queue','待播列表',icon('queue')+'待播')}
        ${btn('nav:3','管理投影',icon('sliders')+'设置')}</div>`
    const guest = title('一起点播') + list((p ? line('nav:1','search','在手机上找片') +
        line('volume','vol','播放音量') + line('diagnostics','chart','播放诊断') : '') +
        line('queue','queue','大家的待播列表','加入影片，当前内容播完后接着放') + line('session','device','访客权限', state.name)) + (!p ? '<div id="suggestions"></div>' : '')
    page.innerHTML = cover + transport + (m ?
        `<div class="ar-deck">${side + wheel + volume}</div><div class="tools"></div>` : guest)
    if (p) refreshPlayer(p)
    else if (!m) suggestions().catch(failed)
    updateTools()
    watchCovers()
}
async function suggestions() {
    const container = $('#suggestions')
    if (!container || !state.sites || !state.charts.length) return
    const section = state.charts.includes('MOVIES') ? 'MOVIES' : state.charts[0]
    const { items } = await catalogPage(section)
    if (container.isConnected && items.length) {
        container.innerHTML = title(charts[section]) + items.slice(0,3).map(renderRow).join('')
        watchCovers()
    }
}
function updateTools() {
    const m = state.manage
    if (!m) return
    const keys = btn('keyboard','手机键盘',icon('keys',18) + (m.typing ? '输入文字' : '键盘'), m.typing ? 'active' : '')
    unchanged($('.tools'), state.player ? keys + btn('timer','睡眠定时',icon('moon',17) + (m.timer ? remaining(m.timer) : '定时'), m.timer ? 'active' : '') +
        btn('diagnostics','播放诊断',icon('chart',18) + '诊断') : desc(m.typing ? '投影正在等待输入，点「键盘」发送文字。' : '长按方向键可连续移动'))
}
function unchanged(node, html) {
    if (node && node.contentKey !== html) {
        node.innerHTML = html
        node.contentKey = html
    }
}
function slider(input, value, max) {
    if (!input || input.dataset.drag) return
    input.disabled = max <= 0
    input.max = Math.max(1,max)
    input.value = Math.max(0,value)
    input.style.setProperty('--progress', Math.max(0,Math.min(100, 100 * value / input.max)) + '%')
}
function refreshPlayer(p) {
    unchanged($('.ar-onair'), (p.playing ? wave : icon(p.failure ? 'off' : 'pause',13)) + status(p))
    unchanged($('#playingSpecs'), join(p.episode,p.source,p.line))
    unchanged($('#transport'), pauseButton(p,true))
    unchanged($('#favorite'), favoriteButton(p))
    $('#failure').hidden = !p.failure
    $('#failure').textContent = p.failure || ''
    $('#speed').textContent = p.speed + '×'
    slider($('#seek'),p.position,p.length)
    if (!$('#seek').dataset.drag) $('#position').textContent = clock(p.position)
    $('#duration').textContent = p.length > 0 ? clock(p.length) : '--:--'
    if ($('#mute')) {
        $('#mute').setAttribute('aria-label', p.muted ? '取消静音' : '静音')
        unchanged($('#mute'),icon(p.muted ? 'mute' : 'vol',19) + (p.muted ? '静音' : p.volume))
    }
}
function updateMini(p) {
    if (!tab || !p) {
        mini.replaceChildren()
        mini.contentKey = ''
        return
    }
    const key = p.pid + status(p)
    if (mini.contentKey !== key) {
        mini.contentKey = key
        mini.innerHTML = `<div class="ar-mini">${btn('nav:0','回到遥控',thumb(p) +
            `<span class="ar-flex"><span class="cut">${esc(p.title)}</span><span class="ar-meta" id="miniState"></span></span>`,'ar-info')}${pauseButton(p,false)}</div>`
        watchCovers()
    }
    $('#miniState').textContent = status(p) + ' · ' + clock(p.position)
}
async function playerCall(op, data = {}) {
    if (!state?.player) throw Error('投影没有在播放')
    return call(op, { ...data, pid: state.player.pid })
}
function updateVolume(p) {
    slider($('#volume'), p.volume, 100)
    if (!$('#volume').dataset.drag) $('#level').textContent = p.volume
    unchanged($('#muteButton'),small('mute',p.muted ? '取消静音' : '静音',p.muted ? 'mute' : 'vol'))
}
function remaining(seconds) {
    return seconds < 0 ? '本集结束' : seconds > 0 ? '剩 ' + Math.ceil(seconds / 60) + ' 分钟' : '未开启'
}
function diagnostics(p) {
    return [['播放状态',status(p)],['当前片源',p.source],['播放线路',p.line],
        ['清晰度',p.size || '等待画面'],['字幕',p.subtitle],['音轨',p.audio],
        ['已缓冲',Math.floor(Math.max(0,p.buffered - p.position)/1000) + ' 秒'],['正在等待',p.waiting + ' 秒'],
        ['累计卡顿',`${p.stalls} 次 · ${p.seconds} 秒`],['换源次数',p.changes + ' 次']]
        .map(([name,value]) => `<div class="metric"><dt>${name}</dt><dd>${esc(value || '—')}</dd></div>`).join('')
}
// The search and library pages share rows, detail selection, and paged results.
function drawCatalog() {
    if (tab === 1) {
        page.innerHTML = `<div class="ar-headrow"><h2>找片</h2><span class="ar-light" id="siteCount"></span></div>
            <form class="ar-input" id="find">${icon('search',21)}
            <input type="search" aria-label="搜索片名" placeholder="输入片名或关键词" id="query" value="${esc(query)}"
                autocomplete="off" maxlength="100" enterkeyhint="search"><button type="submit">搜索</button></form>
            <div id="filters"></div><div id="rows"></div>`
    } else {
        page.innerHTML = `<div class="ar-headrow"><h2>片库</h2>${plain('edit',editing ? '完成' : '编辑')}</div>
            <div class="ar-seg">${plain('library:history','历史记录','',on(library === 'history'))}
            ${plain('library:favorites','我的收藏','',on(library === 'favorites'))}</div>
            <div id="filters"></div><div id="rows"></div>`
    }
    refreshList().catch(failed)
}
function renderRow(item) {
    const key = item.key
    items.set(key, item)
    if (items.size > 1500) items.delete(items.keys().next().value)
    const info = item.episode ? join(item.episode,item.position ? '看到 ' + clock(item.position) : item.duration ? '已看完' : '') :
        join(item.year,item.category,item.score ? item.score + ' 分' : '')
    const meta = [info,join(item.source,item.note,item.specs)].filter(Boolean).map(line => `<span class="cut">${line}</span>`).join('')
    const main = thumb(item) + `<span class="ar-flex"><span class="ar-name">${esc(item.title)}</span><span class="ar-meta">${meta}</span></span>`
    if (editing && tab === 2) {
        const checked = selected.has(key)
        const check = `<span class="ar-select${checked ? ' on' : ''}">${checked ? icon('check',15) : ''}</span>`
        return `<div class="ar-item">${btn('select:' + key, item.title, check + main, 'ar-info', on(checked))}</div>`
    }
    return `<div class="ar-item">${btn('detail:' + key,item.title,main,'ar-info')}
        ${small('add:' + key,'加入待播 ' + item.title,'plus',21)}
        ${btn('play:' + key,'播放 ' + item.title,icon('play',15) + (item.position ? '续播' : '播放'),'ar-pill')}</div>`
}
function drawEditing() {
    const label = library === 'history' ? '删除' : '取消收藏'
    $('#filters').innerHTML = editing ? `<div class="editbar">${plain('selectPage','选中本页')}
        <span class="ar-light">已选 ${selected.size} 项</span>${plain('remove',label,'ar-danger',selected.size ? '' : 'disabled')}</div>` : ''
}
async function refreshList() {
    const serial = ++listSerial, results = $('#rows')
    if (!results) return
    let section = library
    if (tab === 1) {
        $('#siteCount').textContent = state.sites + ' 个可搜索片源'
        if (!state.charts.includes(chart)) chart = state.charts.includes('MOVIES') ? 'MOVIES' : state.charts[0] || ''
        section = term ? 'results' : chart
        if (!term) $('#filters').innerHTML = chart ? title('投影上的榜单') +
            `<div class="ar-seg">${state.charts.map(id => plain('chart:' + id, charts[id], '', on(id === chart))).join('')}</div>` : ''
        if (!section) {
            results.contentKey = null
            results.innerHTML = state.sites ? empty('film','在这里找片','输入片名搜索，不会打断投影当前的播放。') :
                empty('import','尚无可搜索片源','请先在投影上启用片源，或用管理者手机导入。',state.manager ? plain('import','一键导入','ar-primary') : '')
            return
        }
    } else drawEditing()
    if (!results.childElementCount) results.innerHTML = title('正在读取…')
    let data
    try { data = await catalogPage(section, listPage * 30) }
    catch (e) {
        if (listSerial === serial) results.innerHTML = empty('off','读取失败',e.message,plain('refresh','重试','ar-alt'))
        return
    }
    if (listSerial !== serial || !results.isConnected) return
    if (listPage && listPage * 30 >= data.total) {
        listPage--
        return refreshList()
    }
    const more = section === 'results' && data.more
    if (section === 'results') {
        $('#filters').innerHTML = `<div class="ar-row"><span class="ar-light ar-flex cut">${join('“' + term + '”', data.total + ' 条',
            data.running ? `搜索中 ${data.complete}/${data.expected}` : '', data.failed ? data.failed + ' 个片源失败' : '')}</span>
            ${plain('clear','清空','active')}</div>`
    }
    let content = data.items.map(renderRow).join('')
    if (!content) {
        if (tab === 2) content = empty(library === 'history' ? 'history' : 'heart',library === 'history' ? '暂无观看记录' : '还没有收藏',
            '在手机上选片，直接在投影上看。',plain('nav:1','去找片','ar-primary'))
        else if (data.running) content = empty('loading','正在搜索', '结果会陆续出现。')
        else content = empty('search',term ? '没有找到相关影片' : '榜单暂无内容',
            data.failed ? '部分片源没有响应，请稍后重试。' : '试试其他片名或关键词。')
    }
    if (data.total > 30 || more) {
        const next = (listPage + 1) * 30 < data.total
        content += `<div class="ar-quick">${listPage ? plain('page:-1','上一页') : ''}
            ${next ? plain('page:1','下一页') : more ? plain('more','继续搜索') : ''}</div>`
    }
    unchanged(results,content)
    watchCovers()
}
async function search(text) {
    const q = text.trim()
    if (!q) return notice('请输入片名')
    await call('search',{ text:q })
    catalogPages.clear()
    term = query = q
    listPage = 0
    if (tab !== 1 || !$('#query')) navigate(1)
    else {
        $('#query').value = q
        page.scrollTop = 0
        await refreshList()
    }
}
async function choose(op, key, options = {}) {
    const serial = ++filmSerial, currentPage = pageSerial, currentSheet = sheetSerial
    const item = items.get(key)
    if (!item) throw Error('片单已更新，请重新选择')
    const wait = setTimeout(() => {
        if (serial === filmSerial) notice(op === 'play' ? '正在为投影准备影片…' : '正在匹配影片…')
    }, 450)
    let data
    try { data = await call(op,{key,...options}) } finally { clearTimeout(wait) }
    if (serial !== filmSerial || !state) return
    toast.hidden = true
    if (data.ok) {
        if (currentSheet === sheetSerial) closeSheet()
        if (op === 'play' && currentPage === pageSerial) navigate(0)
        notice(op === 'play' ? '已发送到投影' : '已加入待播列表')
        return
    }
    if (currentSheet !== sheetSerial || currentPage !== pageSerial) return
    if (data.choices) {
        show('versions','请选择版本',desc('找到多个版本，请按年份和片源选择。') + data.choices.map(renderRow).join('') + favoriteButton(item))
    } else if (data.search) {
        show('manual','未匹配到可播放版本',desc(data.search) + favoriteButton(item) + foot('manual','按片名搜索'))
        selection = { search:data.search }
    } else {
        selection = { item, data }
        showDetail()
    }
}
function showDetail() {
    const { item, data } = selection
    const lines = data.lines.length > 1 ? title('播放线路') +
        picks(data.lines.map((name,i) => plain('line:' + i, name, '', on(i === data.line))).join(''),'lines') : desc(data.lines[0])
    const episodes = data.episodes.length > 1 ? title(`选集 · 共 ${data.episodes.length} 集`) +
        picks(data.episodes.map((name,i) => plain('pick:' + i,name,'',on(i === data.episode))).join('')) : ''
    const favorite = state.manager ? favoriteButton(item) : ''
    show('detail',data.title,(item.image ? `<div class="art ar-preview">${picture(item)}</div>` : '') +
        desc(data.meta) + (data.actors ? desc(data.actors) : '') + (data.summary ? desc(data.summary) : '') +
        (data.position ? desc('上次看到 ' + data.episodes[data.episode] + ' · ' + clock(data.position)) : '') +
        `<div class="ar-foot">${favorite}${btn('pickAdd','加入待播',icon('plus',17)+'待播','ar-alt')}
        ${btn('pickPlay','在投影播放',icon('cast',18) + (data.position ? '继续观看' : '投影播放'),'ar-primary')}</div>` +
        (data.position ? plain('restart','从头播放','ar-wide active') : '') + lines + episodes +
        (tab === 2 && library === 'history' ? plain('forget:' + item.key,'删除这条观看记录','ar-wide ar-danger') : ''))
}
async function openQueue() {
    const before = sheetSerial, currentPage = pageSerial, data = await call('queue')
    if (before !== sheetSerial || currentPage !== pageSerial) return
    const p = state.player
    const opened = new Set(Array.from(sheet.querySelectorAll('details[open]'), el => el.dataset.group))
    const folder = (id, summary, body) => `<details class="ar-series" data-group="${id}" ${opened.has(String(id)) ? 'open' : ''}>
        <summary>${summary}</summary>${body}</details>`
    const row = (item,i) =>
        `<div class="ar-item"><span class="ar-light">${i + 1}</span><div class="ar-flex"><div class="ar-name">${esc(item.title)}</div>
        <div class="ar-meta">${join(item.episode,item.source,item.by)}</div></div>${state.manager ?
            (i > 0 ? small('first:' + item.id,'置顶 ' + item.title,'first') : '') +
            small('dequeue:' + item.id,'移除 ' + item.title,'close') + small('playItem:' + item.id,'立即播放 ' + item.title,'play') : ''}</div>`
    const groups = new Map()
    data.items.forEach((item,i) => {
        const id = item.current ? 'active' : item.group
        if (!groups.has(id)) groups.set(id, {name:item.title, rows:[]})
        groups.get(id).rows.push(row(item,i))
    })
    let rows = ''
    if (p?.count > 1) {
        const current = groups.get('active')?.rows || []
        groups.delete('active')
        const next = data.items[0]
        const following = p.after === 'PAUSE' ? '本集结束后暂停' :
            p.after === 'SERIES' ? '连播 ' + p.nextEpisode :
            next ? '接播 ' + (next.current ? next.episode : next.title) : '本集结束后停止'
        const controls = state.manager ? picks(plain('seriesFirst:0','待播优先','',on(!p.seriesFirst)) +
            plain('seriesFirst:1','本剧优先','',on(p.seriesFirst)),'lines') : ''
        rows += folder('active',`<span class="ar-name">${join(status(p),p.title)}</span>
            <span class="ar-meta">${join(p.episode + ' / 共 ' + p.count + ' 集',following,current.length ? current.length + ' 集待播' : '')}</span>`,
            controls + (controls ? '' : desc(p.seriesFirst ? '本剧优先' : '待播优先')) + current.join(''))
    }
    for (const [id,group] of groups) {
        rows += group.rows.length === 1 ? group.rows[0] :
            folder(id,join(group.name,group.rows.length + ' 集待播'),group.rows.join(''))
    }
    const top = sheet.scrollTop
    const refresh = overlay === 'queue'
    show('queue','一起点播 · ' + data.items.length, rows ? (p?.count > 1 ? '' : desc('当前影片结束后按顺序接播，睡眠定时优先。')) +
        rows + plain('nav:1','再去找片','ar-alt ar-wide') :
        empty('queue','还没有待播影片','在找片页点 ＋，和朋友一起安排接下来要看的影片。',plain('nav:1','去找片','ar-primary')))
    if (refresh) sheet.scrollTop = top
}
const preferences = {
    automatic: {
        name:'卡顿时自动换源', icon:'source', hint:'持续卡顿时尝试其他线路',
        on:'播放持续卡顿时，投影会尝试匹配同一版本和集数的其他线路。找不到合适线路时保留原线路。',
        off:'卡顿时将保留当前线路。你仍可以在播放页手动换源。'
    },
    reduced: {
        name:'减少动效', icon:'eye', hint:'减少投影界面的过渡动画',
        on:'投影上的页面切换、焦点移动和背景过渡会更直接，不影响视频播放速度。',
        off:'恢复投影界面可用的过渡动画和背景淡入效果。'
    }
}
function preferenceRow(op) {
    const {name, icon: symbol, hint} = preferences[op]
    const enabled = state.manage[op]
    const status = enabled ? '已开启' : '已关闭'
    return btn(op, name + '，' + status, icon(symbol,21) +
        `<span class="ar-flex"><span class="ar-name">${name}</span><span class="ar-meta">${hint}</span></span>
        <span class="setting-state${enabled ? ' on' : ''}">${status}<span class="toggle"></span></span>`,
        'preference', 'aria-haspopup="dialog"')
}
function editPreference(op) {
    const current = state.manage[op], pref = preferences[op]
    const verb = current ? '关闭' : '开启'
    setting = { op, current, saving:false }
    show('setting', verb + '「' + pref.name + '」？', desc(current ? pref.off : pref.on) +
        foot('confirmSetting', '确认' + verb, '取消'))
}
async function confirmPreference() {
    const change = setting
    if (!change || change.saving || state.manage?.[change.op] !== change.current) return
    const confirm = sheet.querySelector('[data-op="confirmSetting"]')
    change.saving = confirm.disabled = true
    confirm.textContent = '正在保存…'
    try {
        // A push can arrive before the acknowledgment. Never dismiss a newer dialog.
        await call(change.op, { enabled:!change.current })
        if (setting !== change) return
        closeSheet()
        notice(preferences[change.op].name + (change.current ? '已关闭' : '已开启'))
    } catch (e) {
        if (setting !== change) return
        change.saving = confirm.disabled = false
        confirm.textContent = change.current ? '确认关闭' : '确认开启'
        throw e
    }
}
let exportUrl
function clearExport() {
    if (exportUrl) URL.revokeObjectURL(exportUrl)
    exportUrl = null
}
async function exportSites() {
    if (!state.manage?.configured) return
    const blob = await sendFile('export')
    if (!state?.manage) return
    const link = document.createElement('a')
    const date = new Date()
    const pad = n => String(n).padStart(2, '0')
    const day = [date.getFullYear(), date.getMonth()+1, date.getDate()].map(pad).join('')
    const time = [date.getHours(), date.getMinutes(), date.getSeconds()].map(pad).join('')
    link.download = `弧光片源-${day}-${time}.json`
    clearExport()
    const url = exportUrl = link.href = URL.createObjectURL(blob)
    document.body.appendChild(link)
    link.click()
    link.remove()
    // Safari can start reading the blob after the click handler returns.
    setTimeout(() => { if (exportUrl === url) clearExport() }, 60000)
    notice('已请求下载片源文件，请仅分享给可信的人')
}
function drawManagement() {
    const m = state.manage, p = state.player
    unchanged(page, `<div class="ar-headrow"><h2>管理</h2><span class="ar-light">更改将应用到投影</span></div>` +
        list(line('import','import','一键导入片源', `网址或配置文件 · ${state.sites} 个可搜索片源`) +
            line('export','export','一键导出片源', m.configured ? `${m.configured} 个片源 · 文件含地址和请求头` : '暂无可导出的片源',
                m.configured ? '' : 'disabled') +
            line('wall','pic','默认背景',walls[m.wall]) + line('keyboard','keys','手机键盘',m.typing ? '投影正在等待输入' : '替投影输入文字')) +
        title('播放与显示') + list(
            (p ? line('playerOptions','sliders','播放设置',p.title) + line('timer','moon','睡眠定时',remaining(m.timer)) +
                line('diagnostics','chart','播放诊断') : '') +
            preferenceRow('automatic') + preferenceRow('reduced')) +
        title('本次连接') + list(line('session','device',state.name,m.trusted ? '已信任的浏览器' : '本次允许管理') +
            line('disconnect','off','断开手机','投影继续播放')))
}
function updateKeyboard() {
    const ready = state.manage.typing && !state.panel
    $('#keyboardTip').textContent = ready ? '发送后替换投影输入框中的文字。留空可清除内容。' : '请先用方向键将焦点移到投影的搜索框或片源网址输入框。'
    $('#type').disabled = !ready
}
function showImport() {
    show('import','一键导入片源',desc('粘贴 HTTPS 配置网址，或选择带 sites 数组的 JSON 文件。先预览，再替换。') +
        `<form id="configLink" class="ar-input">${icon('import')}<input id="url" type="url" aria-label="配置网址"
        autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="https://" maxlength="4096" required>
        <button type="submit">预览</button></form>` +
        btn('configFile','选择配置文件',icon('file') + '选择配置文件 · 最大 2 MB','ar-alt ar-wide') +
        `<input id="config" type="file" accept=".json,.txt,application/json,text/plain" hidden>` +
        plain('pasteConfig','粘贴 JSON 文本','ar-wide active') +
        desc('请仅在可信网络上传。手机与投影间使用明文连接，含敏感信息的配置建议在投影本地导入。') +
        (state.manage.undo ? plain('undo','撤销上次导入','ar-wide active') : ''))
}
async function readConfig(load) {
    show('loading','预览片源',empty('loading','正在解析配置','不会改变现有片源。'))
    const serial = sheetSerial
    try {
        const data = await load()
        if (serial !== sheetSerial) return
        preview = data.id
        const count = data.names.length
        show('preview','可导入 ' + count + ' 个片源',
            desc(`识别 ${data.count} 个，跳过 ${data.http} 个 HTTP 片源、${data.duplicate} 个重复项和 ${data.ignored} 个无效项。`) +
            (count ? desc('确认后替换投影的片源并清空待播，保留收藏和历史。可撤销一次。') +
                foot('apply','确认导入') + title('HTTPS 片源') + data.names.map(desc).join('') :
                desc('手机端只启用 HTTPS 片源。需要 HTTP 时请在投影端导入并确认。') + plain('import','重新选择','ar-alt ar-wide')))
    } catch (e) {
        if (serial === sheetSerial) { showImport(); failed(e) }
    }
}
let photoEpoch = 0, photos = [], editingPhotos = false
function clearPhotos() {
    photoEpoch++
    photos = []
    for (const [key,url] of covers) {
        if (!key.startsWith('photo:')) continue
        covers.delete(key)
        URL.revokeObjectURL(url)
    }
    for (const img of queued) if (img.dataset.cover.startsWith('photo:')) queued.delete(img)
}
function wallpaper() {
    editingPhotos = false
    show('wall','默认背景',desc('点选后立即应用。照片保存在投影上，切换时会保留。') +
        '<div id="gallery"></div><input type="file" accept="image/*" id="picture" hidden>' +
        desc('每张照片最多 32 MB。仅上传到投影，其他管理者也可查看缩略图。'))
    drawPhotos()
    return loadPhotos()
}
async function loadPhotos() {
    const serial = sheetSerial, version = photoEpoch
    const data = await call('photos')
    if (serial !== sheetSerial || version !== photoEpoch || overlay !== 'wall') return
    photos = data.photos
    if (!photos.length) editingPhotos = false
    drawPhotos()
}
function drawPhotos() {
    const { wall, photo } = state.manage
    const choices = Object.entries(walls).filter(([id]) => id !== 'device').map(([id,name]) =>
        btn('theme:' + id,name,(id === wall ? icon('check',16) : '') + name,'',on(id === wall) +
            ` style="background-image:linear-gradient(0deg,#040914c9,transparent 80%),url('/theme/${id}')" `)).join('')
    const saved = photos.map((id,i) => {
        const label = '自选背景 ' + (i+1), current = photo === id
        const name = editingPhotos ? '删除' + label : label
        const badge = editingPhotos ? icon('trash',16) : current ? icon('check',16) : ''
        return btn((editingPhotos ? 'removePhoto:' : 'selectPhoto:') + id, name,
            `<img data-cover="photo:${esc(id)}" alt="" hidden><span>${badge}${label}</span>`,
            'ar-photo' + (editingPhotos ? ' removing' : ''), on(current))
    }).reverse().join('')
    $('#gallery').innerHTML = `<div class="ar-walls">${choices}` +
        btn('imageFile','选择手机照片',icon('plus',18) + '添加照片','custom') + '</div>' +
        (photos.length ? '<div class="ar-headrow">' + title(editingPhotos ? '选择要删除的背景' : '我的背景 · ' + photos.length) +
            plain('managePhotos',editingPhotos ? '完成' : '管理图片','ar-manage') + '</div>' +
            `<div class="ar-walls">${saved}</div>` : '')
    watchCovers()
}
function picturePreview(url) {
    show('image','添加照片',`<img class="ar-preview" alt="背景预览" src="${esc(url)}">` +
        desc('原图将保存在投影上，其他管理者可查看缩略图。请避免上传含隐私的照片。') +
        foot('saveImage','保存并应用'))
}
function playerMenu() {
    const p = state.player
    show('playerOptions','播放设置',list(
        line('speeds','speed','播放倍速',p.speed + '×') +
        line('volume','vol','播放音量',p.muted ? '静音' : p.volume + '%') +
        (state.manager ? line('tracks','sliders','音轨、字幕与清晰度') +
            line('crop','screen','画面比例',p.crop ? '铺满裁切' : '原始比例') +
            (p.automaticSkip != null ? line('skipOptions','next','片头与片尾',p.automaticSkip ? '自动跳过' : '手动跳过') : '') +
            line('timer','moon','睡眠定时',remaining(state.manage.timer)) : '') +
        line('diagnostics','chart','播放诊断') +
        (state.manager ? line('exit','stop','结束播放','返回投影上一页') : '')), true)
}
async function playerList(op) {
    const p = state.player
    const label = {episodes:'选集',sources:'切换片源',tracks:'音轨、字幕与清晰度'}[op]
    show('loading',label,empty('loading',op === 'sources' ? '正在匹配相同版本和集数' : '正在读取',''),true)
    const serial = sheetSerial
    let data
    try { data = await playerCall(op) } catch (e) {
        if (sheetSerial === serial) { closeSheet(); failed(e) }
        return
    }
    if (serial !== sheetSerial) return
    let content
    if (op === 'tracks') {
        const kinds = {audio:'音轨',text:'字幕',video:'清晰度'}
        content = Object.entries(kinds).map(([k,name]) => {
            if (!data[k]?.length) return ''
            return title(name) + picks(plain('track:' + k + ':-1',k === 'text' ? '关闭字幕' : '自动') +
                data[k].map((track,i) => plain(`track:${k}:${i}`,track.name,'',on(track.active))).join(''),'lines')
        }).join('') || desc('暂无可用轨道。')
    } else if (op === 'episodes') {
        content = desc(`正在播放 ${p.episode}，点选后直接切换。`) +
            picks(data.items.map((name,i) => plain('episode:' + i,name,'',on(i === p.index))).join(''))
    } else {
        content = data.items.length ? desc('切换后保留当前进度。') +
            picks(data.items.map((name,i) => plain('switch:' + i,name)).join(''),'sources') : desc('暂时没有匹配当前版本和集数的其他线路。')
    }
    show(op,label,content,true)
}
function confirmRemove() {
    const history = library === 'history'
    show('remove',history ? `删除 ${selected.size} 条观看记录？` : `取消 ${selected.size} 项收藏？`,
        desc(history ? '仅清除所选观看记录和进度，保留收藏及下载。' : '观看进度和下载文件都会保留。') +
        foot('confirmRemove',history ? '删除记录' : '取消收藏','保留',true))
}
async function action(raw) {
    const [op,a,b] = raw.split(':')
    if (op === 'leave') return remote.leave()
    if (op === 'reopen') return location.reload()
    if (op === 'reconnect') return remote.reconnect()
    if (!state) return
    const p = state.player, m = state.manage
    const closeAfter = async (promise, text) => {
        const serial = sheetSerial
        await promise
        if (sheetSerial === serial) closeSheet()
        if (text) notice(text)
    }
    switch (op) {
        case 'nav': return navigate(+a)
        case 'close': return closeSheet()
        case 'disconnect':
            return show('disconnect','断开并忘记这台手机？',desc('如需稍后继续，直接关闭网页即可。断开会清除本机连接和信任，下次需要重新扫码。投影继续播放。') + foot('leave','断开并忘记','取消',true))
        case 'session':
            return show('session','弧光投影',desc(`${state.name} · ${m ? m.trusted ? '已信任' : '本次管理' : '访客'}`) +
                desc(m ? '你可以遥控投影、编辑片库、导入导出片源、管理背景和播放设置。可在投影的「管理手机」中撤销权限。' :
                    '可以找片、点播和控制播放。要编辑片库、使用方向键或管理设置，请在投影打开「手机遥控 → 管理手机」，选择本机的「允许管理」。') +
                title('下次打开') + (remote.saved() ?
                    desc('用同一浏览器收藏此页，或重新打开下方地址。' + (m?.trusted ?
                        '信任期间，投影开启手机遥控后可免扫码连接。' : '服务保持开启时，关闭网页后 12 小时内可直接重连。')) +
                    `<p class="remote-address">${esc(location.origin + '/')}</p>` :
                    desc('当前浏览器没有保存连接。建议用系统浏览器扫码，并允许保存网站数据。')) +
                desc('仅在可信局域网使用，连接未加密。') + plain('disconnect','断开并忘记','ar-wide ar-danger'))
        case 'queue': return openQueue()
        case 'seriesFirst': return playerCall(op,{enabled:a === '1'})
        case 'first': case 'dequeue':
            await call(op,{item:+a})
            if (overlay === "queue") return openQueue()
            return
        case 'playItem':
            await closeAfter(call('playItem',{item:+a}))
            return navigate(0)
        case 'key': return call('key',{key:a})
        case 'pause': case 'resume': case 'retry': return playerCall(op)
        case 'jump': return playerCall('jump',{value:+a})
        case 'volumeStep': return playerCall('volume',{step:+a})
        case 'mute': return playerCall('volume',{mute:!p.muted})
        case 'volume':
            show('volume','播放音量',`<div class="ar-row"><div id="muteButton"></div>
                <input type="range" id="volume" min="0" max="100" step="1" aria-label="播放音量"><span id="level"></span></div>` +
                desc('仅调节弧光的播放音量。'),true)
            return updateVolume(p)
        case 'speeds':
            return show(op,'播放倍速',picks(speeds.map((v,i) => plain('speed:' + i,v + '×','',on(v === p.speed))).join('')),true)
        case 'episodes': case 'sources': case 'tracks': return playerList(op)
        case 'episode': case 'switch': case 'speed': return closeAfter(playerCall(op,{value:+a}))
        case 'track': return closeAfter(playerCall(op,{type:a,value:+b}))
        case 'playerOptions': return playerMenu()
        case 'crop': return closeAfter(playerCall('crop',{enabled:!p.crop}),'已切换画面比例')
        case 'exit': return closeAfter(playerCall('exit'))
        case 'skipOptions':
            return show(op,'片头与片尾',desc('标记使用投影当前的播放位置，对本剧生效。') +
                list(line('skip','next','自动跳过',p.automaticSkip ? '已开启' : '已关闭') +
                    line('mark:1','first','标记片头结束位置') + line('mark:0','stop','标记片尾开始位置') +
                    (p.intro ? line('mark:1:1','undo','清除片头标记') : '') + (p.credits ? line('mark:0:1','undo','清除片尾标记') : '')), true)
        case 'mark': return closeAfter(playerCall('mark',{intro:a === '1',clear:!!b}),'请查看投影上的标记结果')
        case 'skip': return closeAfter(playerCall('skip',{enabled:!p.automaticSkip}))
        case 'diagnostics':
            return show(op,'播放诊断',`<dl id="metrics">${diagnostics(p)}</dl>` + desc('数据由投影实时更新，缓冲长度为当前播放位置之后已加载的时长。'),true)
        case 'timer':
            return show(op,'睡眠定时',`<p class="ar-desc" id="remaining">${remaining(m.timer)}</p>` +
                picks([30,60,90].map(n => plain('sleep:' + n,n + ' 分钟')).join('')) +
                picks(plain('sleep:-1','本集结束后暂停','',on(m.timer === -1)) + plain('sleep:0','关闭定时','',on(!m.timer)),'lines') +
                desc('到时暂停并停留在播放页面，保留待播列表。断开手机不影响定时。'),true)
        case 'sleep': return closeAfter(playerCall('timer',{minutes:+a}),+a ? '已设置睡眠定时' : '已关闭定时')
        case 'keyboard':
            show('keyboard','手机键盘','<p class="ar-desc" id="keyboardTip"></p>' +
                `<form id="write" class="ar-input">${icon('keys')}<input id="text" aria-label="发送给投影的文字"
                maxlength="4096" autocomplete="off" placeholder="输入或粘贴文字"><button id="type" type="submit">发送</button></form>`)
            updateKeyboard()
            return $('#text').focus()
        case 'clear':
            term = query = ''
            listPage = 0
            $('#query').value = ''
            return refreshList()
        case 'chart':
            chart = a
            listPage = 0
            return refreshList()
        case 'page':
            listPage = Math.max(0,listPage + +a)
            page.scrollTop = 0
            return refreshList()
        case 'more':
            await call('search',{next:true})
            catalogPages.clear()
            return refreshList()
        case 'refresh': return refreshList()
        case 'library':
            library = a
            return navigate(2)
        case 'edit':
            editing = !editing
            selected.clear()
            return drawCatalog()
        case 'select': case 'selectPage': {
            const keys = a ? [a] : Array.from(document.querySelectorAll('#rows [data-op^="select:"]'), el => el.dataset.op.split(':')[1])
            for (const key of keys) {
                if (a && selected.has(key)) selected.delete(key)
                else selected.add(key)
                const button = document.querySelector(`[data-op="select:${key}"]`)
                const checked = selected.has(key)
                button.setAttribute('aria-pressed',String(checked))
                const tick = button.querySelector('.ar-select')
                tick.classList.toggle('on',checked)
                tick.innerHTML = checked ? icon('check',15) : ''
            }
            return drawEditing()
        }
        case 'forget': selected = new Set([a]); return confirmRemove()
        case 'remove': return confirmRemove()
        case 'confirmRemove':
            await closeAfter(call('remove',{keys:[...selected],history:library === 'history'}),'已更新片库')
            catalogPages.clear()
            return navigate(2)
        case 'favorite': {
            const value = b === '1'
            await call('favorite',{key:a,value})
            catalogPages.clear()
            if (items.has(a)) items.get(a).favorite = value
            const button = sheet.querySelector('.heart')
            if (button && items.has(a)) {
                if (selection?.item?.key === a) selection.item.favorite = value
                button.outerHTML = favoriteButton(items.get(a))
            }
            return notice(value ? '已加入收藏' : '已取消收藏')
        }
        case 'play': case 'add': case 'detail': return choose(op,a)
        case 'manual': {
            const text = selection.search
            closeSheet()
            return search(text)
        }
        case 'pick': case 'line': case 'pickPlay': case 'pickAdd': case 'restart': {
            const {item,data} = selection
            if (op === 'line') return choose('detail',item.key,{line:+a})
            if (op === 'pick') return choose('detail',item.key,{line:data.line,episode:+a})
            return choose(op === 'pickAdd' ? 'add' : 'play',item.key,{line:data.line,episode:data.episode,restart:op === 'restart'})
        }
        case 'automatic': case 'reduced': return editPreference(op)
        case 'confirmSetting': return confirmPreference()
        case 'import': return showImport()
        case 'pasteConfig':
            return show('pasteConfig','粘贴 JSON 文本',desc('仅粘贴可信配置，局域网中以明文传输。') +
                '<textarea id="json" aria-label="配置内容" rows="7" spellcheck="false" autocapitalize="off" placeholder="{&quot;sites&quot;: [...]}"></textarea>' +
                foot('uploadText','预览片源'))
        case 'uploadText': {
            const json = new Blob([$('#json').value.trim()], { type:'application/json' })
            if (!json.size || json.size > 2 * 1024 ** 2) return notice('请输入 2 MB 以内的配置')
            return readConfig(() => sendFile('config',json))
        }
        case 'configFile': return $('#config').click()
        case 'export': return exportSites()
        case 'apply': return closeAfter(call('apply',{preview}),'导入完成')
        case 'undo': return show('undo','撤销上次导入？',desc('恢复导入前的片源并清空待播，当前收藏和历史将保留。') + foot('confirmUndo','恢复片源'))
        case 'confirmUndo': return closeAfter(call('undo'),'已恢复片源')
        case 'wall': return wallpaper()
        case 'theme': return call('wall',{wall:a})
        case 'managePhotos':
            editingPhotos = !editingPhotos
            return drawPhotos()
        case 'selectPhoto': return call(op,{photo:a})
        case 'removePhoto':
            return show('removePhoto','删除自选背景？',
                desc((m.photo === a ? '当前背景会切回「放映厅」。' : '') + '只删除投影保存的副本，原图不受影响。') +
                foot('deletePhoto:' + a,'删除','取消',true))
        case 'deletePhoto': return closeAfter(call(op,{photo:a}),'已删除自选背景')
        case 'imageFile': return $('#picture').click()
        case 'saveImage': return closeAfter(sendFile('picture',file),'背景已保存并应用')
    }
}
let hold, repeated, holdButton
function stopHolding() {
    clearTimeout(hold)
    holdButton = null
}
function handleButton(button) {
    if (!button || button.disabled || button.dataset.busy) return
    const op = button.dataset.op
    const guard = !/^(key|volumeStep|jump):/.test(op)
    if (guard) button.dataset.busy = 'true'
    action(op).catch(failed).finally(() => { delete button.dataset.busy })
}
document.addEventListener('click', event => {
    if (event.target === mask) return closeSheet()
    const button = event.target.closest('button[data-op]')
    if (button && (button !== repeated || event.detail === 0)) handleButton(button)
    repeated = null
})
document.addEventListener('pointerdown', event => {
    stopHolding()
    repeated = null
    const button = event.target.closest('button[data-op]')
    if (!button || !/^(key:(left|right|up|down)|volumeStep:)/.test(button.dataset.op)) return
    holdButton = button
    button.setPointerCapture(event.pointerId)
    function repeat() {
        if (!state || !button.isConnected || button !== holdButton) return
        repeated = button
        handleButton(button)
        hold = setTimeout(repeat, 165)
    }
    hold = setTimeout(repeat, 350)
})
for (const event of ['pointerup','pointercancel','lostpointercapture']) document.addEventListener(event,stopHolding)
window.addEventListener('blur',stopHolding)
document.addEventListener('keydown', event => {
    if (!overlay) return
    if (event.key === 'Escape') closeSheet()
    if (event.key === 'Tab') {
        const controls = [...sheet.querySelectorAll('button:enabled,input:not([hidden]):enabled,textarea:enabled')]
        const first = controls[0], last = controls[controls.length - 1]
        if (document.activeElement === (event.shiftKey ? first : last)) {
            event.preventDefault()
            const next = event.shiftKey ? last : first
            next.focus()
        }
    }
})
document.addEventListener('submit', event => {
    event.preventDefault()
    const form = event.target
    if (form.dataset.busy || !state) return
    form.dataset.busy = 'true'
    document.activeElement.blur()
    async function submit() {
        if (form.id === 'find') return search($('#query').value)
        if (form.id === 'configLink') {
            const url = $('#url').value.trim()
            return readConfig(() => call('preview',{url}))
        }
        if (form.id === 'write') {
            await call('type',{text:$('#text').value})
            closeSheet()
            notice('已发送到投影')
        }
    }
    submit().catch(failed).finally(() => { delete form.dataset.busy })
})
document.addEventListener('input', event => {
    const input = event.target
    if (input.id === 'query') query = input.value
    if (input.type !== 'range') return
    input.dataset.drag = 'true'
    input.style.setProperty('--progress', (100 * input.value / input.max) + '%')
    if (input.id === 'seek') $('#position').textContent = clock(+input.value)
    if (input.id === 'volume') $('#level').textContent = input.value
})
document.addEventListener('change', event => {
    const input = event.target
    if (input.type === 'range') {
        playerCall(input.id,{value:+input.value}).catch(failed).finally(() => { delete input.dataset.drag })
    } else if (input.type === 'file') {
        const data = input.files[0]
        input.value = ''
        if (!data) return
        const image = input.id === 'picture'
        if (!data.size || data.size > (image ? 32 : 2) * 1024 ** 2) return notice('文件为空或过大')
        if (image) {
            file = data
            previewUrl = URL.createObjectURL(file)
            picturePreview(previewUrl)
        } else readConfig(() => sendFile('config',data))
    }
})

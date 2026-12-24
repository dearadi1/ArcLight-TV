'use strict'

// The browser keeps a device secret and a separate, revocable session for this projector.
// Neither appears in a bookmark, HTTP URL or cookie.
function connectRemote(onState, onDrop) {
    const load = (key, persist = false) => {
        try { return (persist ? localStorage : sessionStorage).getItem(key) || '' }
        catch { return '' }
    }
    function save(key, value, persist = false) {
        try {
            const store = persist ? localStorage : sessionStorage
            if (value) store.setItem(key, value)
            else store.removeItem(key)
        } catch { /* Private browsing can still connect. */ }
    }

    let ticket = location.hash.slice(1)
    if (ticket) history.replaceState(null, '', '/')
    let session = load('session', true) || load('session')
    let proof = load('device', true)
    if (!proof && window.crypto?.getRandomValues) {
        const bytes = crypto.getRandomValues(new Uint8Array(24))
        save('device', Array.from(bytes, n => n.toString(16).padStart(2, '0')).join(''), true)
        proof = load('device', true)
    }
    const platform = navigator.userAgent.match(/iPhone|iPad|Android/)?.[0] || ''
    let socket, retry, retries = 0, id = 0, online = false, ended = false
    const pending = new Map()
    const uploads = new Set()
    function saved() { return Boolean(session && proof && load('session', true) === session) }
    function forgetSession() {
        if (load('session', true) === session) save('session', '', true)
        save('session', '')
        session = ''
    }

    function call(op, args = {}) {
        return new Promise((resolve, reject) => {
            if (!online || socket.readyState !== WebSocket.OPEN) return reject(Error('连接中断，请稍后再试'))
            const serial = ++id
            socket.send(JSON.stringify({ ...args, op, id: serial }))
            const timer = setTimeout(() => {
                pending.delete(serial)
                reject(Error('投影没有响应，请检查连接'))
            }, 50000)
            pending.set(serial, { resolve, reject, timer })
        })
    }

    async function sendFile(path, body, key = '') {
        if (!online) throw Error('请重新连接投影')
        const cancel = new AbortController()
        const timer = setTimeout(() => cancel.abort(), 65000)
        uploads.add(cancel)
        try {
            const request = () => fetch('/' + path, {
                method: 'POST', body, signal: cancel.signal,
                headers: { 'X-Session': session, 'X-Item': key },
                credentials: 'omit', cache: 'no-store', redirect: 'error'
            })
            let response = await request()
            // Other phones share the projector's three image slots. Never replay a write.
            for (let i = 0; key && response.status === 429 && i < 3; i++) {
                await new Promise(resolve => setTimeout(resolve, 350 * 2 ** i + Math.random() * 180))
                response = await request()
            }
            if (response.status === 429) throw Error('请求繁忙，请稍后再试')
            if (response.status === 413) throw Error('文件过大或为空')
            if (response.status === 403) throw Error('权限已改变，请重新连接')
            if (path === 'export') {
                if (!response.ok) throw Error('无法导出，请检查片源是否已变化或超过 2 MB')
                return await response.blob()
            }
            if (key) return response.ok ? await response.blob() : null
            const result = await response.json()
            if (result.error) throw Error(result.error)
            return result
        } finally {
            clearTimeout(timer)
            uploads.delete(cancel)
        }
    }

    function cancelPending() {
        for (const item of pending.values()) {
            clearTimeout(item.timer)
            item.reject(Error('连接或权限已改变'))
        }
        pending.clear()
        uploads.forEach(control => control.abort())
    }

    function disconnect(permanent = false, replaced = false) {
        if (ended) return
        clearTimeout(retry)
        online = false
        ended = permanent
        const current = socket
        socket = null
        current?.close()
        cancelPending()
        if (ended) ticket = ''
        onDrop(ended, retries, replaced)
        if (!ended && retries < 7) retry = setTimeout(open, Math.min(500 * 2 ** retries++, 7000))
    }

    function open() {
        if (ended || socket) return
        clearTimeout(retry)
        if (!ticket && !session) return disconnect(true)
        const ws = socket = new WebSocket('ws://' + location.host + '/live')
        retry = setTimeout(() => disconnect(), 10000)
        ws.onopen = () => {
            if (socket === ws) ws.send(JSON.stringify({ ticket, session, proof, platform }))
        }
        ws.onmessage = event => {
            if (socket !== ws) return
            const msg = JSON.parse(event.data)
            if (msg.expired) {
                // Scanners may reopen an old link. Retry only with our own saved credentials.
                if (ticket && session) {
                    ticket = ''
                    return disconnect()
                }
                // A previous tab being replaced or the service shutting down must not erase
                // the new tab's session or a trusted browser's 30-day return credentials.
                if (!online && !msg.replaced) forgetSession()
                return disconnect(true, msg.replaced)
            }
            if (msg.session) {
                ticket = ''
                session = msg.session
                if (proof) save('session', session, true)
                save('session', saved() ? '' : session)
            } else if (msg.state) {
                online = true
                retries = 0
                clearTimeout(retry)
                onState(msg.state)
            } else {
                const task = pending.get(msg.id)
                if (!task) return
                clearTimeout(task.timer)
                pending.delete(msg.id)
                if (msg.error) task.reject(Error(msg.error))
                else task.resolve(msg.result)
            }
        }
        ws.onclose = () => { if (ws === socket) disconnect() }
    }

    function leave() {
        if (online) call('leave').catch(() => {})
        forgetSession()
        if (load('device', true) === proof) save('device', '', true)
        disconnect(true)
    }

    function reconnect() {
        if (ended) return
        if (!online) { if (!socket) { retries = 0; open() }; return }
        const old = socket
        const timeout = setTimeout(() => { if (socket === old) disconnect() }, 5000)
        call('sync').then(state => { if (socket === old) onState(state) }).catch(() => {}).finally(() => clearTimeout(timeout))
    }

    window.addEventListener('online', reconnect)
    window.addEventListener('hashchange', () => { if (location.hash) location.reload() })
    document.addEventListener('visibilitychange', () => { if (!document.hidden) reconnect() })
    window.addEventListener('pageshow', event => { if (event.persisted) reconnect() })
    // Late replies can never replay a play, delete, or import after a disconnect.
    queueMicrotask(open)
    return { call, sendFile, leave, reconnect, cancelPending, saved }
}

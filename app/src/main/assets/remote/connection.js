'use strict'

// A scan authorizes one browser tab. Only the optional device proof survives closing it.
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
    let session = ticket ? '' : load('session')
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
            const response = await fetch('/' + path, {
                method: 'POST', body, signal: cancel.signal,
                headers: { 'X-Session': session, 'X-Item': key },
                credentials: 'omit', cache: 'no-store', redirect: 'error'
            })
            if (response.status === 429) throw Error('请求繁忙，请稍后再试')
            if (response.status === 413) throw Error('文件过大或为空')
            if (response.status === 403) throw Error('权限已改变，请重新连接')
            if (key && response.ok) return await response.blob()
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

    function disconnect(permanent = false) {
        if (ended) return
        clearTimeout(retry)
        online = false
        ended = permanent
        const current = socket
        socket = null
        current?.close()
        cancelPending()
        if (ended) {
            session = ticket = ''
            save('session', '')
        }
        onDrop(ended, retries)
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
            if (msg.expired) return disconnect(true)
            if (msg.session) {
                ticket = ''
                save('session', session = msg.session)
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
    document.addEventListener('visibilitychange', () => { if (!document.hidden) reconnect() })
    window.addEventListener('pageshow', event => { if (event.persisted) reconnect() })
    // Late replies can never replay a play, delete, or import after a disconnect.
    queueMicrotask(open)
    return { call, sendFile, leave, reconnect, cancelPending }
}

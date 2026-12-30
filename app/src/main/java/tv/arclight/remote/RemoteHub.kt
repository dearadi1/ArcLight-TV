package tv.arclight.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.core.content.edit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import tv.arclight.Page
import tv.arclight.R
import tv.arclight.Theater
import tv.arclight.canAccessLocalNetwork
import tv.arclight.data.*
import tv.arclight.playback.Playback
import java.io.InputStream

internal val visitorActions = setOf(
    "list", "search", "detail", "play", "add", "queue", "pause", "resume", "retry",
    "jump", "seek", "speed", "volume", "episodes", "episode", "sources", "switch", "sync",
)

internal class RemoteHub(private val vm: Theater, private val scope: CoroutineScope) : RemoteHost {
    private val app = vm.app
    private fun posterCache() = PosterCache(if (app.profile.limited) 512 * 1024 else 2 * 1024 * 1024)
    private var posters = posterCache()
    private val trust by lazy { app.getSharedPreferences("remote-phones", Context.MODE_PRIVATE) }
    private fun trusted(key: String) = trust.getLong(key, 0) > System.currentTimeMillis()
    private fun rememberedSession(key: String, token: String) =
        trust.getString("session-$key", null)?.let { it == digest(token) } == true
    private fun remembered(peer: RemoteAccess.Peer) = peer.device.isNotEmpty() &&
        trusted(peer.device) && rememberedSession(peer.device, peer.token)
    override val access = RemoteAccess(SystemClock::elapsedRealtime, ::trusted, ::rememberedSession) { peer, grant ->
        val key = peer.device
        trust.edit {
            if (grant) {
                putLong(key, System.currentTimeMillis() + 30L * 86_400_000)
                putString("session-$key", digest(peer.token))
            } else {
                remove(key)
                remove("session-$key")
            }
        }
    }
    val plan = ViewingPlan(SystemClock::elapsedRealtime)
    private val player = RemotePlayer(vm)
    private val lifecycle = Mutex()
    private var run: Job? = null
    private var playNumber = 0
    private var activeSites: List<Site>? = null
    private val clients = mutableMapOf<RemoteAccess.Peer, Pair<Int, RemoteCatalog>>()
    private var previousLibrary: List<Bookmark>? = null
    private var libraryVersion = 0L
    private var previousPhotos: List<String>? = null
    private var galleryVersion = 0L
    private var queueVersion = 0L
    private var previousQueue: List<RequestItem>? = null
    private var previousCharts: List<ChartRow>? = null
    private var chartsVersion = 0
    private var warning = ""
    private var warningNumber = 0L
    private val importLock = Mutex()
    var dialogKeys: ((String) -> Unit)? = null
    var keys: ((String) -> Unit)? = null
    var input: ((String) -> Unit)? = null

    // One ticket at a time. Only the explicit dialog blocks remote navigation.
    private enum class Pairing { CLOSED, PANEL, PAUSE }
    private var pairing by mutableStateOf(Pairing.CLOSED)
    val panel get() = pairing == Pairing.PANEL
    var enabled by mutableStateOf(false)
        private set
    var address by mutableStateOf("")
        private set
    var ticket by mutableStateOf("")
        private set
    var seconds by mutableIntStateOf(0)
        private set
    var error by mutableStateOf("")
        private set
    var devices by mutableStateOf(emptyList<Device>())
        private set
    data class Device(val peer: RemoteAccess.Peer, val manager: Boolean, val trusted: Boolean, val online: Boolean)

    private fun localIp(): String? {
        if (!app.online) return null
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork ?: return null
        val cap = cm.getNetworkCapabilities(net) ?: return null
        if (!cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
        if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
        return cm.getLinkProperties(net)?.linkAddresses?.map { it.address }?.firstOrNull(::lanAddress)?.hostAddress
    }

    fun setServiceEnabled(value: Boolean) {
        scope.launch {
            try {
                app.sources.phoneRemote(value)
            } catch (_: java.io.IOException) {
                vm.notify("手机遥控设置未保存")
            }
        }
    }

    fun configure(value: Boolean) {
        enabled = value && app.online
        if (!enabled) stop() else if (run == null) start()
    }

    fun open() {
        pairing = Pairing.PANEL
        if (!enabled) return
        if (address.isNotEmpty()) renew() else if (run == null) start()
    }

    fun pauseCode(visible: Boolean) {
        // The dialog may have taken over between composition and disposal of the corner code.
        if (panel) return
        if (visible && enabled && address.isNotEmpty()) {
            pairing = Pairing.PAUSE
            renew()
        } else if (pairing == Pairing.PAUSE) dismiss()
    }

    fun dismiss() {
        pairing = Pairing.CLOSED
        access.hide()
        ticket = ""
    }
    fun renew() {
        if (pairing != Pairing.CLOSED && address.isNotBlank()) {
            ticket = access.issue()
            seconds = 120
        }
    }
    fun grant(device: Device, grant: Boolean, keep: Boolean = false) {
        access.grant(device.peer, grant, keep)
        updateDevices()
        if (grant) dismiss()
    }
    fun revoke(device: Device) {
        access.disconnect(device.peer)
        updateDevices()
    }
    fun forgetTrusted() {
        trust.edit { clear() }
        access.peers.forEach { access.grant(it, false) }
        updateDevices()
    }

    private fun updateDevices() {
        access.expire()
        val peers = access.peers
        // Remember the browser for longer than its temporary search results and import preview.
        val now = SystemClock.elapsedRealtime()
        clients.keys.toList().filter {
            it !in peers || clients[it]?.first != it.permissions || (!it.online && now - it.lastSeen >= 60_000)
        }.forEach {
            clients.remove(it)?.second?.scope?.cancel()
        }
        devices = peers.map { Device(it, it.manager, remembered(it), it.online) }
        if (ticket.isNotEmpty() && ticket != access.code) {
            val scanned = access.deadline > 0L
            when {
                pairing == Pairing.PAUSE -> renew()
                scanned -> dismiss()
                else -> ticket = ""
            }
            if (scanned) peers.lastOrNull()?.let { vm.notify(it.name + " 已连接，可在「手机遥控」中管理") }
        }
        seconds = ((access.deadline - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0).toInt()
    }

    private fun start() {
        // 升级后可能保留了旧版的开启状态，未授权时不能展示手机无法连接的二维码。
        if (!app.canAccessLocalNetwork()) {
            error = "手机遥控需要局域网访问权限"
            return
        }
        error = ""
        run = scope.launch(start = CoroutineStart.LAZY) {
            var server: RemoteWire? = null
            try {
                val ip = withContext(Dispatchers.IO) { localIp() }
                    ?: throw RemoteError("请连接家庭 Wi-Fi 或有线局域网后重试")
                withContext(Dispatchers.IO) {
                    lifecycle.withLock {
                        val service = RemoteWire(this@RemoteHub, ip, 18968)
                        server = service
                        service.start()
                    }
                }
                ensureActive()
                address = requireNotNull(server).address
                syncSites()
                renew()
                var ticks = 0
                while (isActive) {
                    updateDevices()
                    if (++ticks % 8 == 0 && withContext(Dispatchers.IO) { localIp() } != ip)
                        throw RemoteError("网络已改变，请重新开启手机遥控")
                    delay(500)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Throwable) {
                if (e is VirtualMachineError) throw e
                error = (e as? RemoteError)?.reason ?: "遥控服务未能启动，请重试"
                if (!panel) vm.notify(error)
            } finally {
                if (run === currentCoroutineContext()[Job]) clear()
                withContext(NonCancellable + Dispatchers.IO) {
                    lifecycle.withLock { server?.stop() }
                }
            }
        }
        run?.start()
    }

    private fun clear() {
        run = null
        if (!panel) pairing = Pairing.CLOSED
        playNumber++
        access.clear()
        clients.values.forEach { it.second.scope.cancel() }
        clients.clear()
        posters = posterCache()
        devices = emptyList()
        address = ""
        ticket = ""
        // The queue and sleep timer belong to the player, independently of LAN service lifetime.
        previousLibrary = null
        previousPhotos = null
        previousQueue = null
        previousCharts = null
        warning = ""
    }

    fun stop() {
        dismiss()
        run?.cancel()
        clear()
    }

    override fun asset(file: String): ByteArray? {
        val resource = when (file) {
            "cinema" -> R.drawable.thumb_cinema
            "orbit" -> R.drawable.thumb_orbit
            "forest" -> R.drawable.thumb_forest
            "dawn" -> R.drawable.thumb_dawn
            "rain" -> R.drawable.thumb_rain
            "index.html", "connection.js", "remote.js", "remote.css" -> return app.assets.open("remote/$file").use { it.readBytes() }
            else -> return null
        }
        return app.resources.openRawResource(resource).use { it.readBytes() }
    }

    fun syncSites() {
        val sites = vm.settings.active
        if (activeSites == sites) return
        if (activeSites != null) plan.clearQueue()
        activeSites = sites
        posters = posterCache()
        clients.values.forEach { it.second.scope.cancel() }
        clients.clear()
        playNumber++
        chartsVersion++
    }

    private fun client(peer: RemoteAccess.Peer): RemoteCatalog {
        syncSites()
        val old = clients[peer]
        if (old != null && old.first == peer.permissions) return old.second
        old?.second?.scope?.cancel()
        return RemoteCatalog(vm, peer, CoroutineScope(scope.coroutineContext + SupervisorJob(run)), posters).also {
            clients[peer] = peer.permissions to it
        }
    }

    override fun state(peer: RemoteAccess.Peer): JSONObject {
        val user = client(peer)
        if (previousLibrary !== vm.library.value) { previousLibrary = vm.library.value; libraryVersion++ }
        if (previousQueue !== plan.items) { previousQueue = plan.items; queueVersion++ }
        if (previousCharts !== vm.chartRows) { previousCharts = vm.chartRows; chartsVersion++ }
        val settings = vm.settings
        if (previousPhotos != settings.wallpaperFiles) { previousPhotos = settings.wallpaperFiles; galleryVersion++ }
        return json("name" to peer.name, "manager" to peer.manager, "page" to vm.page.label,
            "catalog" to user.prefix, "panel" to panel, "player" to player.snapshot(user, peer.manager),
            "charts" to vm.chartRows.array { it.chart.name }, "chartsVersion" to chartsVersion,
            "sites" to settings.searchSites(SearchMode.MANUAL).size, "results" to user.revision,
            "queue" to plan.items.size, "queueVersion" to queueVersion, "warning" to warning, "warningId" to warningNumber,
            "manage" to if (peer.manager) json("library" to libraryVersion, "wall" to settings.wallpaper.id,
                "photo" to photoId(settings.wallpaperFile), "gallery" to galleryVersion,
                "configured" to settings.sites.size,
                "trusted" to remembered(peer),
                "undo" to settings.canUndo, "automatic" to settings.automatic, "reduced" to settings.reducedMotion,
                "timer" to if (plan.atEnd) -1 else plan.remaining / 1000, "typing" to (input != null)) else null)
    }

    fun attach(c: Playback) { player.attach(c) }
    fun detach(c: Playback) {
        player.detach(c)
        if (vm.page != Page.PLAYER) plan.timer(0)
    }

    fun sleepIfDue(c: Playback): Boolean {
        if (player.current !== c || !plan.consumeSleep(c.ended)) return false
        playNumber++
        c.pauseForSleep()
        vm.notify("已按定时暂停播放")
        return true
    }

    suspend fun playQueued(entry: RequestItem, validate: () -> Unit = {}) {
        val request = ++playNumber
        val previous = vm.viewing
        val page = vm.page
        val intent = entry.resolve(vm).viewing(vm)
        currentCoroutineContext().ensureActive()
        validate()
        requireRemote(request == playNumber && previous === vm.viewing && page == vm.page, "播放请求已过期")
        checkPlaybackWindow()
        requireRemote(plan.get(entry.id) === entry, "待播列表已更新")
        plan.remove(entry.id)
        vm.showRemote(intent)
        dismiss()
    }

    suspend fun finished(c: Playback) {
        if (player.current !== c || !c.ended || c.sleepPaused || sleepIfDue(c)) return
        if (c.afterEpisode == AfterEpisode.SERIES) return c.continueSeries()
        val entry = plan.items.firstOrNull() ?: return
        val request = ++playNumber
        val generation = c.generation
        try {
            val intent = entry.resolve(vm).viewing(vm)
            currentCoroutineContext().ensureActive()
            if (player.current !== c || !c.ended || c.generation != generation || c.sleepPaused ||
                request != playNumber || plan.items.firstOrNull() !== entry) return
            if (sleepIfDue(c) || c.afterEpisode != AfterEpisode.QUEUE) return
            plan.remove(entry.id)
            vm.showRemote(intent)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            if (request == playNumber) {
                warning = "待播影片无法打开，已保留在队列中"
                warningNumber++
                vm.notify(warning)
            }
        }
    }

    fun enqueue(selection: Selection, by: String) {
        val active = player.current?.takeUnless { it.ended }?.choice
        val choice = selection.choice
        requireRemote(active == null || active.film.key != choice.film.key ||
            active.episode.label != choice.episode.label, "这一集正在播放")
        plan.add(choice, selection.local, selection.position, by, vm.inspector.known(choice).label)
    }

    private fun checkPlaybackWindow() {
        // A successful scan can precede the next UI refresh by one tick.
        val justScanned = access.code.isEmpty() && access.deadline > 0L
        requireRemote(!panel || justScanned, "请先在投影上收起扫码窗口")
    }

    private suspend fun prepare(caller: Caller, request: JSONObject, user: RemoteCatalog): JSONObject {
        val play = request.getString("op") == "play"
        val serial = if (play) ++playNumber else playNumber
        val page = vm.page
        val previous = vm.viewing
        return user.select(caller, request) { choice ->
            val intent = choice.viewing(vm)
            caller.check()
            requireRemote(user === client(caller.peer), "片源已更新，请重新选择")
            if (play) {
                checkPlaybackWindow()
                requireRemote(serial == playNumber && previous === vm.viewing && page == vm.page, "播放请求已过期")
                vm.showRemote(intent)
                dismiss()
            } else enqueue(choice, caller.peer.name)
        }
    }

    private fun stage(user: RemoteCatalog, preview: Preview): JSONObject {
        user.preview = preview
        user.previewSites = vm.settings.sites
        user.previewId = secret()
        return json("id" to user.previewId, "count" to preview.sites.size, "http" to preview.plainCount,
            "ignored" to preview.ignored, "duplicate" to preview.duplicate,
            "names" to preview.sites.filter { it.api.isHttps }.array { it.name.display() })
    }
    override suspend fun upload(caller: Caller, picture: Boolean, input: InputStream): JSONObject {
        caller.check(true)
        val user = client(caller.peer)
        if (picture) {
            app.wallpaper.choose(Wallpaper.DEVICE, beforeSave = guard(caller)) { input }
            return json("ok" to true)
        }
        val preview = withContext(Dispatchers.IO) { SiteParser.preview(input.readBounded()) }
        caller.check(true)
        return stage(user, preview)
    }

    private fun guard(caller: Caller): suspend () -> Unit = {
        withContext(Dispatchers.Main.immediate) { caller.check(true) }
    }

    override suspend fun export(caller: Caller): ByteArray {
        caller.check(true)
        val snapshot = vm.settings
        val bytes = withContext(Dispatchers.Default) { snapshot.exportSites() }
        caller.check(true)
        require(snapshot.sites == vm.settings.sites)
        return bytes
    }

    private fun photoId(name: String) = name.removePrefix("image-").removeSuffix(".img")
    private fun photoFile(id: String) = vm.settings.wallpaperFiles.firstOrNull { photoId(it) == id }
        ?: throw RemoteError("背景已移除，请刷新")

    override suspend fun cover(caller: Caller, id: String, photo: Boolean): ByteArray? {
        caller.check(manager = photo)
        val user = client(caller.peer)
        if (!photo) {
            val image = user.cover(id)
            caller.check()
            return image.takeIf { user === client(caller.peer) }
        }
        val file = photoFile(id)
        val bytes = user.photo(file)
        return bytes.takeIf { file in vm.settings.wallpaperFiles }
    }

    override suspend fun command(caller: Caller, message: JSONObject): JSONObject {
        val op = message.getString("op")
        caller.check(manager = op !in visitorActions)
        val peer = caller.peer
        val user = client(peer)
        when (op) {
            "sync" -> return state(peer)
            "list" -> {
                val result = user.list(message)
                caller.check()
                requireRemote(user === client(peer), "片源已变化，请重新选择")
                return result
            }
            "search" -> user.search(message)
            "play", "detail", "add" -> return prepare(caller, message, user)
            "favorite" -> {
                val key = message.getString("key")
                requireRemote(user.item(key).film.siteKey != "internal", "测试片不支持收藏")
                user.favorite(key, message.getBoolean("value"))
            }
            "remove" -> user.remove(message)
            "queue" -> {
                val current = player.current?.choice?.takeIf { it.track.episodes.size > 1 }
                val groups = mutableMapOf<String, Int>()
                return json("items" to plan.items.array {
                    json("id" to it.id, "title" to it.film.title.display(), "episode" to it.label.display(), "by" to it.by,
                        "source" to if (it.local) "离线" else it.film.siteName.display(),
                        "specs" to it.specs.display(), "group" to groups.getOrPut(it.film.key) { it.id }, "current" to (current?.film?.key == it.film.key))
                })
            }
            "dequeue" -> plan.remove(message.getInt("item"))
            "first" -> plan.first(message.getInt("item"))
            "playItem" -> playQueued(plan.get(message.getInt("item"))) {
                caller.check(true)
                requireRemote(user === client(peer), "片源已变化，请刷新待播列表")
            }
            "key" -> {
                requireRemote(!panel, "请先在投影上收起扫码窗口")
                val send = dialogKeys ?: keys ?: throw RemoteError("弧光未在前台")
                send(message.getString("key"))
            }
            "type" -> {
                requireRemote(!panel, "请先在投影上收起扫码窗口")
                val text = message.getString("text")
                requireRemote(text.length <= 4096 && text.none { it.code < 32 }, "请输入单行文字")
                val write = input ?: throw RemoteError("请先将焦点移到投影输入框")
                write(text)
            }
            "automatic" -> app.sources.automatic(message.getBoolean("enabled"))
            "reduced" -> app.sources.reducedMotion(message.getBoolean("enabled"))
            "photos" -> return json("photos" to vm.settings.wallpaperFiles.array(::photoId))
            "selectPhoto" -> app.wallpaper.select(photoFile(message.getString("photo")), guard(caller))
            "deletePhoto" -> app.wallpaper.delete(photoFile(message.getString("photo")), guard(caller))
            "wall" -> {
                val wall = Wallpaper.entries.singleOrNull { it.id == message.getString("wall") && it != Wallpaper.DEVICE }
                    ?: throw RemoteError("请选择内置背景")
                app.wallpaper.choose(wall, beforeSave = guard(caller))
            }
            "preview" -> {
                val url = webUrl(message.getString("url"))
                requireRemote(url?.isHttps == true, "请使用 HTTPS 地址，或直接选择文件")
                val preview = app.network.importFrom(requireNotNull(url).toString(), false)
                caller.check(true)
                return stage(user, preview)
            }
            "apply", "undo" -> importLock.withLock {
                caller.check(true)
                requireRemote(user === client(peer), "片源已变化，请重新预览")
                if (op == "apply") {
                    val data = user.preview?.takeIf { user.previewId == message.getString("preview") }
                        ?: throw RemoteError("请重新预览")
                    requireRemote(vm.settings.sites == user.previewSites, "片源已变化，请重新预览")
                    requireRemote(data.accepted(false).isNotEmpty(), "没有 HTTPS 片源")
                    user.preview = null
                    app.sources.replace(data, false)
                } else {
                    requireRemote(vm.settings.canUndo, "没有可撤销的导入")
                    app.sources.undo()
                }
                plan.clearQueue()
                vm.clearSearch()
            }
            else -> return player.handle(caller, user, message)
        }
        return json("ok" to true)
    }
}

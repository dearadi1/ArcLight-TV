package tv.arclight.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.Theater
import tv.arclight.data.SiteParser
import tv.arclight.data.Wallpaper
import tv.arclight.remote.RemoteWire
import tv.arclight.remote.json
import tv.arclight.remote.secret
import java.io.ByteArrayInputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class RemoteInstrumentedTest {
    private val http = OkHttpClient.Builder().readTimeout(12, TimeUnit.SECONDS).build()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun scan(link: String): String = decodeCode(pairingImage(link))

    private fun decodeCode(qr: Bitmap): String {
        val pixels = IntArray(qr.width * qr.height)
        qr.getPixels(pixels, 0, qr.width, 0, 0, qr.width, qr.height)
        val image = RGBLuminanceSource(qr.width, qr.height, pixels)
        return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(image))).text
    }

    private fun boundsOf(description: String): Rect? {
        fun find(node: AccessibilityNodeInfo): Rect? {
            if (node.contentDescription?.toString() == description) return Rect().also(node::getBoundsInScreen)
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it) }?.let { return it }
            return null
        }
        return instrumentation.uiAutomation.activeRoot()?.let(::find)
    }

    private fun visibleCode(expectedCode: String, description: String = "手机遥控连接码"): Boolean {
        val bounds = boundsOf(description) ?: return false
        val screen = instrumentation.uiAutomation.takeScreenshot() ?: return false
        try {
            if (bounds.isEmpty || !Rect(0, 0, screen.width, screen.height).contains(bounds)) return false
            val qr = Bitmap.createBitmap(screen, bounds.left, bounds.top, bounds.width(), bounds.height())
            return try { decodeCode(qr) == expectedCode } catch (_: com.google.zxing.ReaderException) { false }
            finally { qr.recycle() }
        } finally { screen.recycle() }
    }

    private inner class Phone(val address: String, ticket: String, session: String = "", val proof: String = secret()) :
        WebSocketListener(), java.io.Closeable {
        private val frames = LinkedBlockingQueue<JSONObject>()
        private var credential = ""
        private var serial = 0
        private val ws = http.newWebSocket(Request.Builder().url(address + "/live")
            .header("Origin", address).build(), this)

        init { send(json("ticket" to ticket, "session" to session, "proof" to proof, "platform" to "Android")) }
        private fun send(msg: JSONObject) { check(ws.send(msg.toString())) }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = JSONObject(text)
            if (message.has("session")) credential = message.getString("session")
            frames.offer(message)
        }
        fun cover(key: String, expected: Int, photo: Boolean = false) {
            val request = Request.Builder().url(address + if (photo) "/photo" else "/cover")
                .header("Origin", address).header("X-Session", credential).header("X-Item", key)
                .post(ByteArray(0).toRequestBody()).build()
            http.newCall(request).execute().use {
                assertEquals(expected, it.code)
                if (expected == 200) {
                    assertEquals("image/jpeg", it.header("Content-Type"))
                    assertEquals("no-store", it.header("Cache-Control"))
                    val bytes = it.body.bytes()
                    assertTrue(bytes.size > 100)
                    if (photo) {
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                        assertTrue(opts.outWidth in 1..448 && opts.outHeight in 1..448)
                    }
                }
            }
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            frames.offer(json("failed" to t.javaClass.simpleName))
        }
        fun until(label: String, accept: (JSONObject) -> Boolean): JSONObject {
            val deadline = SystemClock.elapsedRealtime() + 18_000
            while (SystemClock.elapsedRealtime() < deadline) {
                val msg = frames.poll(1, TimeUnit.SECONDS) ?: continue
                check(!msg.has("failed")) { "WebSocket failure: " + msg.optString("failed") }
                if (accept(msg)) return msg
            }
            error("Timeout: " + label)
        }
        fun state(label: String, match: (JSONObject) -> Boolean): JSONObject =
            until(label) { it.optJSONObject("state")?.let(match) == true }.getJSONObject("state")
        fun request(op: String, vararg fields: Pair<String, Any?>, denied: Boolean = false): JSONObject {
            val id = ++serial
            send(json("op" to op, "id" to id, *fields))
            val reply = until(op) { it.optInt("id") == id }
            if (denied) {
                assertTrue(op, reply.has("error"))
                return reply
            }
            check(reply.has("result")) { op + ": " + reply.optString("error") }
            return reply.getJSONObject("result")
        }
        override fun close() { ws.close(1000, "end") }
    }

    private fun await(label: String, ok: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!ok()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timeout: " + label }
            SystemClock.sleep(100)
        }
    }

    // The API 24 AVD exposes LTE only. Its optional loopback transport lives in the test APK.
    private inner class Endpoint(val activity: ActivityScenario<MainActivity>) {
        val localOnly = InstrumentationRegistry.getArguments().getString("arcLoopback") == "true"
        lateinit var vm: Theater
        val hub get() = vm.remote
        private var wire: RemoteWire? = null
        val address get() = wire?.address ?: hub.address

        fun use(test: Endpoint.() -> Unit) {
            activity.onActivity { vm = ViewModelProvider(it)[Theater::class.java] }
            val enabled = runBlocking { vm.sources.filterNotNull().first().phoneRemote }
            try {
                if (localOnly) {
                    wire = RemoteWire(hub, "127.0.0.1", 18969)
                    runBlocking { wire!!.start() }
                }
                test()
            } finally {
                activity.onActivity { hub.stop() }
                wire?.stop()
                if (!localOnly && vm.settings.phoneRemote != enabled) {
                    runBlocking { vm.app.sources.phoneRemote(enabled) }
                    await("restore phone remote") { vm.settings.phoneRemote == enabled }
                }
            }
        }

        fun issue(): String {
            if (localOnly) {
                var ticket = ""
                activity.onActivity { ticket = hub.access.issue() }
                return ticket
            }
            if (!hub.enabled) {
                activity.onActivity { hub.setServiceEnabled(true) }
                await("service without QR") { hub.enabled && hub.address.isNotEmpty() }
                assertFalse(hub.panel)
                assertTrue(hub.ticket.isEmpty())
            }
            activity.onActivity { hub.open() }
            await("new QR") {
                check(hub.error.isEmpty()) { hub.error }
                hub.ticket.isNotBlank()
            }
            return hub.ticket
        }

        fun grant(enabled: Boolean, keep: Boolean = false) {
            await("device") { !hub.panel && (localOnly || hub.devices.size == 1) }
            activity.onActivity {
                if (localOnly) hub.access.grant(hub.access.peers.single(), enabled, keep)
                else hub.grant(hub.devices.single(), enabled, keep)
            }
        }

        fun revoke() = activity.onActivity {
            if (localOnly) hub.access.disconnect(hub.access.peers.single())
            else hub.revoke(hub.devices.single())
        }
    }

    private fun withEndpoint(test: Endpoint.() -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { Endpoint(it).use(test) }
    }

    @Test fun pauseCodeRefreshesAfterScanAndDisappearsOnResumeWithoutDisconnecting() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("arcFixtures") == "true" && args.getString("arcLoopback") != "true")
        withEndpoint {
            val corner = "暂停扫码遥控"
            fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)
            fun nextCode(old: String = ""): String {
                await("decodable pause code") {
                    val code = hub.ticket
                    code.isNotEmpty() && code != old && !hub.panel && visibleCode(address + "/#" + code, corner)
                }
                return hub.ticket
            }
            fun hidden() = await("pause code withdrawn") {
                !hub.panel && hub.ticket.isEmpty() && hub.access.code.isEmpty() && boundsOf(corner) == null
            }
            activity.onActivity { hub.setServiceEnabled(true) }
            await("service ready") { hub.address.isNotBlank() }
            activity.onActivity { vm.sample() }
            await("opening timeline") { boundsOf("播放进度") != null }
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            await("playing") { boundsOf("暂停") != null }
            hidden()
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            val first = nextCode()
            await("above controls") {
                val progress = boundsOf("播放进度") ?: return@await false
                val qr = boundsOf(corner) ?: return@await false
                qr.bottom < progress.top && qr.left > progress.centerX()
            }
            key(KeyEvent.KEYCODE_BACK)
            await("compact pause") {
                val progress = boundsOf("暂停进度") ?: return@await false
                val qr = boundsOf(corner) ?: return@await false
                val pause = boundsOf("已暂停") ?: return@await false
                // Immersive mode can clip the thin progress line out of the accessibility tree's visible bounds.
                val bottom = if (progress.isEmpty) pause.centerY() * 2 else progress.top
                qr.bottom < bottom && qr.centerY() > pause.centerY() && qr.left > pause.centerX() &&
                    !Rect.intersects(qr, pause)
            }
            assertEquals(first, hub.ticket)
            Phone(address, first).use { phone ->
                val player = phone.state("connected while paused") {
                    !it.getBoolean("panel") && !it.getBoolean("manager") && !it.getJSONObject("player").getBoolean("playing")
                }.getJSONObject("player")
                val pid = player.getString("pid")
                val afterScan = nextCode(first)
                activity.onActivity { assertNull(hub.access.enter(first, "", secret(), "Android")) }
                // Simulate the same deadline reset that RemoteAccess.expire performs after two minutes.
                activity.onActivity { hub.access.hide() }
                val refreshed = nextCode(afterScan)
                phone.request("resume", "pid" to pid)
                hidden()
                activity.onActivity { assertNull(hub.access.enter(refreshed, "", secret(), "Android")) }
                phone.request("pause", "pid" to pid)
                nextCode(refreshed)
                activity.onActivity { hub.open() }
                await("manual dialog owns the code") {
                    hub.panel && boundsOf(corner) == null && visibleCode(address + "/#" + hub.ticket)
                }
                val manual = hub.ticket
                key(KeyEvent.KEYCODE_BACK)
                nextCode(manual)
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                hidden()
                assertTrue(phone.request("sync").getJSONObject("player").getBoolean("playing"))
                phone.request("pause", "pid" to pid)
                nextCode()
                activity.onActivity { hub.setServiceEnabled(false) }
                await("remote disabled") { !hub.enabled && hub.address.isEmpty() }
                hidden()
                await("still paused with remote off") { boundsOf("已暂停") != null }
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                await("playing with remote off") { boundsOf("已暂停") == null }
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                await("paused with remote off") { boundsOf("已暂停") != null }
                hidden()
            }
        }
    }

    @Test fun projectorSwitchesAreIndependentAndOnlyTheQrActionShowsACode() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("arcFixtures") == "true" && args.getString("arcLoopback") != "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" } && !original.canUndo && !original.phoneRemote)
        val demo = app.network.importFrom("http://127.0.0.1:18758/sources.json", true)
        fun click(label: String) {
            fun find(node: AccessibilityNodeInfo, parent: AccessibilityNodeInfo?): Boolean {
                val button = if (node.isClickable) node else parent
                if (node.text?.toString() == label || node.contentDescription?.toString() == label) {
                    if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
                }
                return (0 until node.childCount).any { i -> node.getChild(i)?.let { find(it, button) } == true }
            }
            await(label) { instrumentation.uiAutomation.activeRoot()?.let { find(it, null) } == true }
        }
        try {
            app.sources.replace(demo, true)
            app.sources.state.filterNotNull().first { it.active.size == 2 }
            withEndpoint {
                activity.onActivity { vm.open(tv.arclight.Page.SITES) }
                click("手机遥控")
                await("enabled") { vm.settings.phoneRemote && hub.address.isNotEmpty() }
                assertFalse(hub.panel)
                assertEquals("", hub.ticket)
                click("样片二号")
                await("one source") { vm.settings.active.map { it.name } == listOf("样片一号") }
                click("样片二号")
                await("both sources") { vm.settings.active.size == 2 }
                click("手机遥控二维码")
                await("code") { hub.panel && hub.ticket.isNotEmpty() }
                await("decode the QR displayed on the device") { visibleCode(hub.address + "/#" + hub.ticket) }
                click("收起")
                await("hidden") { !hub.panel && hub.ticket.isEmpty() && hub.address.isNotEmpty() }
                activity.moveToState(Lifecycle.State.CREATED)
                assertTrue(hub.address.isEmpty())
                activity.moveToState(Lifecycle.State.RESUMED)
                await("foreground") { hub.address.isNotEmpty() && !hub.panel && hub.ticket.isEmpty() }
                click("手机遥控")
                await("off") { !vm.settings.phoneRemote && hub.address.isEmpty() && !hub.panel }
            }
        } finally {
            app.sources.undo()
            await("restore settings") { app.sources.state.value == original }
        }
    }

    // Use the packaged page and a real layout engine. An HTTP-only check cannot catch an
    // IntersectionObserver waiting forever for an image with display:none.
    private inner class Browser(private val activity: ActivityScenario<MainActivity>) {
        lateinit var web: WebView
        fun openPage(url: String) = activity.onActivity { screen ->
            web = WebView(screen).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                val width = minOf(resources.displayMetrics.widthPixels, (390 * resources.displayMetrics.density).toInt())
                screen.addContentView(this, ViewGroup.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT))
                loadUrl(url)
            }
        }
        fun closePage() = activity.onActivity {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        fun js(script: String): String {
            val result = LinkedBlockingQueue<String>()
            activity.onActivity { web.evaluateJavascript(script) { result.offer(it ?: "null") } }
            return checkNotNull(result.poll(5, TimeUnit.SECONDS))
        }
        fun expect(label: String, script: String) = await(label) { js("Boolean($script)") == "true" }
        fun click(op: String) {
            val selector = "document.querySelector('[data-op=\"$op\"]')"
            expect(op, selector)
            js("$selector.click()")
        }
    }

    private fun Endpoint.withBrowser(block: Browser.() -> Unit) {
        val ticket = issue()
        val link = scan(address + "/#" + ticket)
        Browser(activity).apply {
            openPage(link)
            try { block() } finally { closePage() }
        }
    }

    private fun requireBrowser() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 26 &&
            (WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull() ?: 0) >= 92)
    }

    @Test fun browserExportsTheActualFileAndManagesOnlyPersonalPhotos() = runBlocking<Unit> {
        requireBrowser()
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" } && !original.canUndo)
        assumeTrue(original.wallpaper != Wallpaper.DEVICE && original.wallpaperFiles.isEmpty())
        val demo = app.network.importFrom("http://127.0.0.1:18758/sources.json", true)
        try {
            app.sources.replace(demo, true)
            val snapshot = app.sources.state.filterNotNull().first { it.active.size == 2 && it.canUndo }
            withEndpoint {
                withBrowser {
                    expect("guest", "document.querySelector('.ar-mode')?.textContent === '访客'")
                    grant(true)
                    expect("manager", "document.querySelector('.ar-mode')?.textContent === '管理者'")
                    click("nav:3")
                    expect("export button", "document.querySelector('[data-op=\"export\"]:enabled')")
                    // Inspect the exact blob passed to the browser, without writing a public download in the AVD.
                    js("""
                        window.fixtureBlobs = new Map()
                        const create = URL.createObjectURL.bind(URL)
                        URL.createObjectURL = data => {
                            const url = create(data)
                            window.fixtureBlobs.set(url, data)
                            return url
                        }
                        HTMLAnchorElement.prototype.click = function() {
                            window.fixtureName = this.download
                            window.fixtureBlobs.get(this.href).text().then(text => window.fixtureSites = text)
                        }
                    """.trimIndent())
                    click("export")
                    expect("JSON download", "window.fixtureSites && window.fixtureName?.endsWith('.json')")
                    val downloaded = JSONArray("[" + js("window.fixtureSites") + "]").getString(0)
                    assertEquals(snapshot.exportSites().decodeToString(), downloaded)
                    click("wall")
                    js("""
                        fetch('/theme/forest').then(response => response.blob()).then(blob => {
                            const data = new DataTransfer()
                            data.items.add(new File([blob], 'sample.webp', { type: blob.type }))
                            const input = document.querySelector('#picture')
                            input.files = data.files
                            input.dispatchEvent(new Event('change', { bubbles:true }))
                        })
                    """.trimIndent())
                    expect("local preview", "document.querySelector('.ar-preview')?.naturalWidth > 0")
                    assertTrue(vm.settings.wallpaperFiles.isEmpty())
                    click("saveImage")
                    await("upload from browser") { vm.settings.wallpaper == Wallpaper.DEVICE }
                    expect("applied", "document.querySelector('.ar-mask').hidden")
                    val current = vm.settings.wallpaperFile
                    click("wall")
                    val card = "document.querySelector('.ar-photo')"
                    expect("saved gallery", card)
                    js("$card.scrollIntoView({ block:'nearest' })")
                    expect("private thumbnail", "$card?.querySelector('img')?.naturalWidth > 0")
                    expect("no overflow", "document.querySelector('#gallery').scrollWidth <= document.querySelector('#gallery').clientWidth")
                    click("theme:orbit")
                    await("switch to built-in") { vm.settings.wallpaper == Wallpaper.ORBIT }
                    expect("selection moved", "$card.getAttribute('aria-pressed') === 'false'")
                    js("$card.click()")
                    await("reuse without upload") { vm.settings.wallpaperFile == current }
                    expect("selection restored", "$card.getAttribute('aria-pressed') === 'true'")
                    click("managePhotos")
                    assertEquals("1", js("document.querySelectorAll('[data-op^=\"removePhoto:\"]').length"))
                    js("$card.click()")
                    expect("confirm", "document.querySelector('[data-op^=\"deletePhoto:\"]')")
                    assertEquals(current, vm.settings.wallpaperFile)
                    js("document.querySelector('[data-op^=\"deletePhoto:\"]').click()")
                    await("removed") { vm.settings.wallpaper == Wallpaper.CINEMA && vm.settings.wallpaperFiles.isEmpty() }
                    expect("sheet dismissed", "document.querySelector('.ar-mask').hidden")
                    click("wall")
                    expect("gallery closed on revoke", "document.querySelector('#gallery')")
                    grant(false)
                    expect("no manager actions", "!document.querySelector('#gallery, [data-op=\"export\"]')")
                }
            }
        } finally {
            app.wallpaper.choose(original.wallpaper)
            for (name in app.sources.state.filterNotNull().first().wallpaperFiles) app.wallpaper.delete(name)
            app.sources.undo()
            await("restore gallery fixture") { app.sources.state.value == original }
        }
    }

    @Test fun browserLoadsPostersAndConfirmsSettings() = runBlocking<Unit> {
        requireBrowser()
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" } && !original.canUndo)
        val demo = app.network.importFrom("http://127.0.0.1:18758/sources.json", true)
        try {
            app.sources.replace(demo, true)
            app.sources.state.filterNotNull().first { it.active.size == 2 }
            withEndpoint {
                withBrowser {
                    click("nav:1")
                    js("document.querySelector('#query').value='海报联调';document.querySelector('#find button').click()")
                    expect("search results", "document.querySelectorAll('#rows .ar-item').length === 30")
                    val images = "document.querySelectorAll('#rows img.artwork')"
                    expect("first three decoded posters", "[0,1,2].every(i => $images[i]?.naturalWidth > 0 && $images[i].getBoundingClientRect().width > 0)")
                    expect("completed search", "!document.querySelector('#filters').textContent.includes('搜索中')")
                    assertEquals("true", js("catalogPage('results') === catalogPage('results')"))
                    // Exercise actual browser image loading and CSP without contacting a public CDN.
                    val requests = LinkedBlockingQueue<WebResourceRequest>()
                    activity.onActivity {
                        web.webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                if (request.url.host != "image.tmdb.org") return null
                                requests.offer(request)
                                val stream = if (request.url.lastPathSegment == "good.jpg")
                                    app.resources.openRawResource(tv.arclight.R.drawable.thumb_cinema)
                                else ByteArrayInputStream(byteArrayOf())
                                return WebResourceResponse("image/webp", null, stream)
                            }
                        }
                    }
                    js("""
                        ['good','bad'].forEach((name, i) => {
                            const img = $images[i], key = img.dataset.cover
                            URL.revokeObjectURL(covers.get(key))
                            covers.delete(key)
                            img.parentElement.innerHTML = picture({key, image:true,
                                publicPoster:'https://image.tmdb.org/t/p/w342/'+name+'.jpg'})
                        })
                        watchCovers()
                    """.trimIndent())
                    expect("direct public image and fallback JPEG", """
                        $images[0].src.startsWith('https://image.tmdb.org/') && $images[0].naturalWidth > 0 &&
                        $images[1].src.startsWith('blob:') && $images[1].naturalWidth > 0
                    """.trimIndent())
                    assertEquals(2, requests.size)
                    requests.forEach { request ->
                        assertTrue(request.requestHeaders.keys.none {
                            it.lowercase() in setOf("x-session", "x-item", "authorization", "referer")
                        })
                    }
                    js("$images[11].parentElement.scrollIntoView()")
                    expect("poster after scrolling", "$images[11].naturalWidth > 0")
                    js("$images[11].closest('button').click()")
                    expect("same poster in details", "document.querySelector('.ar-sheet img.artwork')?.naturalWidth > 0")
                    click("close")
                    grant(true)
                    expect("manager", "document.querySelector('.ar-mode')?.textContent === '管理者'")
                    expect("bookmark without ticket", "!location.hash && localStorage.getItem('session')")
                    val first = hub.access.peers.single()
                    val originalConnection = first.connection
                    closePage()
                    openPage(address + "/")
                    expect("new tab without QR", "document.querySelector('.ar-mode')?.textContent === '管理者'")
                    assertSame(first, hub.access.peers.single())
                    assertTrue(first.connection > originalConnection)
                    val fresh = issue()
                    closePage()
                    openPage(address + "/#" + fresh)
                    expect("repeat scan", "document.querySelector('.ar-mode')?.textContent === '管理者'")
                    await("new ticket consumed") { hub.access.code.isEmpty() && !hub.panel }
                    assertSame(first, hub.access.peers.single())
                    click("nav:3")
                    for ((op, initial) in listOf("automatic" to original.automatic, "reduced" to original.reducedMotion)) {
                        fun value() = if (op == "automatic") vm.settings.automatic else vm.settings.reducedMotion
                        val row = "document.querySelector('[data-op=\"$op\"]')"
                        click(op)
                        expect("confirmation before change", "document.querySelector('[data-op=\"confirmSetting\"]')")
                        assertEquals(initial, value())
                        click("close")
                        assertEquals(initial, value())
                        click(op)
                        click("confirmSetting")
                        await("saved $op") { value() != initial }
                        val status = if (initial) "已关闭" else "已开启"
                        expect("visible state $op", "$row.textContent.includes('$status') && document.querySelector('.ar-mask').hidden")
                    }
                    click("automatic")
                    grant(false)
                    expect("permission change cancels confirmation", "!document.querySelector('[data-op=\"confirmSetting\"]') && document.querySelector('.ar-mode')?.textContent === '访客'")
                    click("session")
                    js("document.querySelector('.ar-sheet [data-op=\"disconnect\"]').click()")
                    click("leave")
                    expect("forget device", "!localStorage.getItem('session') && !localStorage.getItem('device')")
                    await("removed on TV") { hub.access.peers.isEmpty() }
                }
            }
        } finally {
            app.sources.automatic(original.automatic)
            app.sources.reducedMotion(original.reducedMotion)
            app.sources.undo()
            await("restore browser fixture") { app.sources.state.value == original }
        }
    }

    @Test fun scanControlAndRevoke() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        withEndpoint {
            val ticket = issue()
            val scan = scan(address + "/#" + ticket)
            assertTrue(scan == address + "/#" + ticket)
            for (path in listOf("/", "/connection.js", "/remote.js", "/remote.css", "/theme/orbit")) {
                http.newCall(Request.Builder().url(address + path).build()).execute().use {
                    assertEquals(path, 200, it.code)
                    assertTrue(it.body.bytes().isNotEmpty())
                    assertEquals("no-store", it.header("Cache-Control"))
                }
            }
            Phone(address, scan.substringAfter('#')).use { phone ->
                val session = phone.until("authenticated") { it.has("session") }.getString("session")
                val visitor = phone.state("visitor") { !it.getBoolean("manager") }
                assertFalse(visitor.has("manage"))
                phone.request("list", "section" to "history", denied = true)
                phone.request("type", "text" to "禁止", denied = true)
                phone.request("key", "key" to "home", denied = true)
                phone.request("wall", "wall" to "dawn", denied = true)
                Phone(address, scan.substringAfter('#')).use { replay ->
                    replay.until("used code refused") { it.optBoolean("expired") }
                }
                grant(true)
                phone.state("management") { it.has("manage") }
                phone.request("key", "key" to "home")
                phone.request("list", "section" to "favorites")
                Phone(address, "", session).use { wrongDevice ->
                    wrongDevice.until("wrong device refused") { it.optBoolean("expired") }
                }
                Phone(address, "", session, phone.proof).use { resumed ->
                    resumed.state("session restored") { it.has("manage") }
                    phone.until("older socket closed") { it.optBoolean("expired") && it.optBoolean("replaced") }
                    grant(false)
                    resumed.state("back to guest") { !it.has("manage") }
                    resumed.request("list", "section" to "favorites", denied = true)
                    revoke()
                    resumed.until("disconnected") { it.optBoolean("expired") }
                }
                Phone(address, "", session, phone.proof).use { revoked ->
                    revoked.until("revoked") { it.optBoolean("expired") }
                }
            }
        }
    }

    @Test fun trustedBrowserReturnsAfterRestartUntilRevoked() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        withEndpoint {
            val proof = secret()
            val first = issue()
            try {
                val session = Phone(address, first, proof = proof).use { phone ->
                    val token = phone.until("token") { it.has("session") }.getString("session")
                    grant(true, keep = true)
                    phone.state("remembered") { it.optJSONObject("manage")?.optBoolean("trusted") == true }
                    token
                }
                activity.moveToState(Lifecycle.State.CREATED)
                activity.moveToState(Lifecycle.State.RESUMED)
                issue()
                Phone(address, "", session, proof).use { restored ->
                    restored.state("trusted again") { it.optJSONObject("manage")?.optBoolean("trusted") == true }
                    grant(false)
                    restored.state("guest again") { !it.has("manage") }
                }
                activity.moveToState(Lifecycle.State.CREATED)
                activity.moveToState(Lifecycle.State.RESUMED)
                issue()
                Phone(address, "", session, proof).use { revoked ->
                    revoked.until("rescan required") { it.optBoolean("expired") }
                }
            } finally {
                val key = tv.arclight.remote.digest(proof)
                vm.app.getSharedPreferences("remote-phones", android.content.Context.MODE_PRIVATE)
                    .edit().remove(key).remove("session-$key").apply()
            }
        }
    }

    @Test fun backgroundRevokesAllSessionsAndRejectsOldTokensAfterRestart() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        withEndpoint {
            val original = issue()
            val url = address
            val token = Phone(url, original).use { phone ->
                val id = phone.until("token") { it.has("session") }.getString("session")
                grant(true)
                phone.state("granted") { it.has("manage") }
                activity.moveToState(Lifecycle.State.CREATED)
                assertTrue(hub.address.isEmpty() && hub.ticket.isEmpty() && !hub.panel)
                assertTrue(hub.devices.isEmpty() && hub.access.peers.isEmpty())
                if (!localOnly) await("port closed") {
                    runCatching {
                        val test = Request.Builder().url(url + "/").header("Connection", "close").build()
                        http.newCall(test).execute().use { it.code }
                    }.isFailure
                }
                id
            }
            activity.moveToState(Lifecycle.State.RESUMED)
            val next = issue()
            assertTrue(next != original)
            Phone(address, "", token).use { old -> old.until("old session") { it.optBoolean("expired") } }
            Phone(address, next).use { fresh ->
                fresh.state("guest again") { !it.has("manage") }
                fresh.request("timer", "minutes" to 30, denied = true)
            }
        }
    }

    @Test fun uploadsStayPrivateAndApplyOnlyAfterReview() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" } && !original.canUndo)
        assumeTrue(original.wallpaper != Wallpaper.DEVICE && original.wallpaperFiles.isEmpty())
        val config = """{"sites":[
            {"key":"demo","name":"测试","type":1,"api":"https://demo.invalid/fixture","header":{"X-Example":"private-value"}},
            {"key":"http","name":"明文","type":1,"api":"http://demo.invalid/clear"},
            {"key":"demo","name":"重复","type":1,"api":"https://demo.invalid/fixture"},
            {"key":"bad","name":"无效","type":7}]}""".toByteArray()
        try {
            withEndpoint {
                val ticket = issue()
                Phone(address, ticket).use { phone ->
                    val token = phone.until("token") { it.has("session") }.getString("session")
                    fun post(path: String, bytes: ByteArray, status: Int, origin: String = address,
                             credential: String = token): String {
                        val request = Request.Builder().url(address + "/" + path)
                            .header("Origin", origin).header("X-Session", credential)
                            .post(bytes.toRequestBody()).build()
                        return http.newCall(request).execute().use {
                            assertEquals(path, status, it.code)
                            if (path == "export" && status == 200) {
                                assertEquals("no-store", it.header("Cache-Control"))
                                assertEquals("application/json", it.header("Content-Type"))
                                assertTrue(it.header("Content-Disposition").orEmpty().startsWith("attachment;"))
                            }
                            it.body.string()
                        }
                    }
                    post("config", config, 403)
                    post("picture", config, 403)
                    val empty = ByteArray(0)
                    post("export", empty, 403)
                    phone.cover("test", 403, photo = true)
                    phone.request("photos", denied = true)
                    grant(true)
                    phone.state("manager") { it.has("manage") }
                    post("export", empty, 403, origin = "http://demo.invalid")
                    post("export", empty, 403, credential = secret())
                    if (original.sites.isEmpty()) post("export", empty, 400)
                    post("config", config, 403, origin = "http://demo.invalid")
                    post("config", config, 403, credential = secret())
                    post("config", ByteArray(0), 413)
                    post("config", "{".toByteArray(), 400)
                    val raw = post("config", config, 200)
                    assertFalse("headers and URLs must stay on TV", "private-value" in raw || "demo.invalid" in raw)
                    val review = JSONObject(raw)
                    assertEquals(1, review.getInt("http"))
                    assertEquals(1, review.getInt("duplicate"))
                    assertEquals(1, review.getInt("ignored"))
                    assertEquals(1, review.getJSONArray("names").length())
                    phone.request("preview", "url" to "http://demo.invalid", denied = true)
                    phone.request("apply", "preview" to secret(), denied = true)
                    assertEquals(original.sites, vm.settings.sites)
                    phone.request("apply", "preview" to review.getString("id"))
                    await("changed configuration") { vm.settings.sites.singleOrNull()?.key == "demo" }
                    assertFalse(vm.settings.allowHttp)
                    val exported = post("export", empty, 200)
                    assertEquals(vm.settings.sites, SiteParser.preview(exported).sites)
                    assertArrayEquals(vm.settings.exportSites(), exported.toByteArray())
                    assertFalse(phone.request("sync").toString().contains("private-value"))
                    phone.request("apply", "preview" to review.getString("id"), denied = true)
                    phone.request("undo")
                    await("undo") { vm.settings.sites == original.sites && !vm.settings.canUndo }
                    post("picture", config, 400)
                    assertEquals(original.wallpaper, vm.settings.wallpaper)
                    post("picture", requireNotNull(hub.asset("forest")), 200)
                    await("device wallpaper") { vm.settings.wallpaperFile.isNotEmpty() }
                    val image = requireNotNull(app.wallpaper.file(vm.settings.wallpaperFile))
                    assertTrue(image.isFile)
                    val id = phone.request("photos").getJSONArray("photos").getString(0)
                    assertFalse(id.contains("image-") || id.contains(".img"))
                    phone.cover(id, 200, photo = true)
                    phone.cover("../$id", 404, photo = true)
                    phone.request("deletePhoto", "photo" to "cinema", denied = true)
                    phone.request("deletePhoto", "photo" to "../$id", denied = true)
                    phone.request("selectPhoto", "photo" to "orbit", denied = true)
                    post("picture", requireNotNull(hub.asset("dawn")), 200)
                    await("saved both") { vm.settings.wallpaperFiles.size == 2 }
                    val second = phone.request("photos").getJSONArray("photos").getString(1)
                    phone.request("wall", "wall" to original.wallpaper.id)
                    await("restore background") { vm.settings.wallpaper == original.wallpaper }
                    assertTrue(image.isFile)
                    phone.request("selectPhoto", "photo" to id)
                    await("use stored background") { vm.settings.wallpaperFile == image.name }
                    phone.request("deletePhoto", "photo" to second)
                    await("kept current") { vm.settings.wallpaperFiles == listOf(image.name) }
                    assertEquals(image.name, vm.settings.wallpaperFile)
                    phone.cover(second, 404, photo = true)
                    grant(false)
                    post("picture", config, 403)
                    post("export", empty, 403)
                    phone.cover(id, 403, photo = true)
                    phone.request("deletePhoto", "photo" to id, denied = true)
                    phone.request("selectPhoto", "photo" to id, denied = true)
                    assertFalse(phone.request("sync").has("manage"))
                    grant(true)
                    phone.request("deletePhoto", "photo" to id)
                    await("fallback") { vm.settings.wallpaper == Wallpaper.CINEMA && !image.exists() }
                    phone.request("deletePhoto", "photo" to id, denied = true)
                    phone.cover(id, 404, photo = true)
                }
            }
        } finally {
            if (app.sources.state.filterNotNull().first().canUndo) app.sources.undo()
            app.wallpaper.choose(original.wallpaper)
            for (name in app.sources.state.filterNotNull().first().wallpaperFiles - original.wallpaperFiles)
                app.wallpaper.delete(name)
            await("restore import and photo fixture") { app.sources.state.value == original }
        }
    }

    @Test fun separateSearchQueuePlaybackAndSleep() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" } && !original.canUndo)
        val fixture = app.network.importFrom("http://127.0.0.1:18758/sources.json", true)
        val prefix = java.util.UUID.randomUUID().toString()
        val demo = fixture.copy(sites = fixture.sites.map { it.copy(key = prefix + it.key) })
        val keys = demo.sites.flatMap { site ->
            listOf("short", "audio").map { tv.arclight.data.Film(site.key, site.name, it, "").key }
        }
        try {
            app.sources.replace(demo, true)
            app.sources.state.filterNotNull().first { it.active.size == 2 }
            withEndpoint {
                fun connect(): Phone {
                    val ticket = issue()
                    val phone = Phone(address, ticket)
                    phone.state("visitor") { !it.getBoolean("manager") }
                    await("consumed") { !hub.panel }
                    return phone
                }
                fun Phone.find(term: String): String {
                    request("search", "text" to term)
                    var key = ""
                    await("search " + term) {
                        val list = request("list", "section" to "results")
                        check(!list.toString().contains("127.0.0.1"))
                        val rows = list.getJSONArray("items")
                        if (rows.length() > 0) key = rows.getJSONObject(0).getString("key")
                        key.isNotEmpty() && !list.getBoolean("running")
                    }
                    return key
                }
                // 换集后可能先有时长再起播。每次定位前都要等到进度推进，否则播放器仍会忽略跳转。
                fun JSONObject.hasStarted(title: String) =
                    optString("title") == title && getLong("length") > 2000 &&
                        getLong("position") > 0 && getBoolean("playing") && !getBoolean("buffering")

                fun Phone.playing(title: String): JSONObject = state("playing " + title) {
                    it.optJSONObject("player")?.hasStarted(title) == true
                }.getJSONObject("player")
                connect().use { phone ->
                    grant(true)
                    phone.state("authorized") { it.has("manage") }
                    activity.onActivity { vm.open(tv.arclight.Page.SEARCH) }
                    phone.state("field focused") { it.getJSONObject("manage").optBoolean("typing") }
                    phone.request("type", "text" to "湖畔来信")
                    activity.onActivity { assertEquals("湖畔来信", vm.query) }
                    phone.request("key", "key" to "right")
                    phone.state("left the field") { !it.getJSONObject("manage").optBoolean("typing") }
                    phone.request("type", "text" to "禁止", denied = true)
                    val first = phone.find("湖畔来信")
                    val source = phone.request("list", "section" to "results").getJSONArray("items")
                        .getJSONObject(0).getString("source")
                    assertTrue(source in setOf("样片一号", "样片二号"))
                    val detail = phone.request("detail", "key" to first)
                    assertEquals(2, detail.getJSONArray("episodes").length())
                    assertTrue(detail.getJSONArray("lines").getString(0).startsWith("$source  ·  HLS"))
                    assertFalse(detail.toString().contains("127.0.0.1"))
                    phone.request("favorite", "key" to first, "value" to true)
                    await("favorite") { phone.request("list", "section" to "favorites").optInt("total") > 0 }
                    phone.request("play", "key" to first)
                    val info = phone.playing("湖畔来信")
                    assertEquals(source, info.getString("source"))
                    assertEquals("HLS", info.getString("line"))
                    val pid = info.getString("pid")
                    phone.request("pause", "pid" to pid)
                    phone.request("seek", "pid" to pid, "value" to 2300)
                    phone.request("speed", "pid" to pid, "value" to 3)
                    phone.request("volume", "pid" to pid, "value" to 55)
                    val paused = phone.request("sync").getJSONObject("player")
                    assertFalse(paused.getBoolean("playing"))
                    assertEquals(2300L, paused.getLong("position"))
                    assertEquals(55, paused.getInt("volume"))
                    assertEquals(1.25, paused.getDouble("speed"), .01)
                    assertTrue(paused.has("buffered") && paused.has("changes"))
                    connect().use { guest ->
                        val second = guest.find("双音轨测试")
                        guest.request("play", "key" to first, denied = true)
                        guest.request("add", "key" to second)
                        activity.onActivity { assertEquals("双音轨测试", hub.plan.items.single().film.title) }
                        guest.request("add", "key" to second, denied = true)
                        guest.request("timer", "pid" to pid, "minutes" to -1, denied = true)
                        guest.request("seriesFirst", "pid" to pid, "enabled" to true, denied = true)
                        val pending = phone.request("queue").getJSONArray("items")
                        assertEquals(1, pending.length())
                        assertTrue(pending.getJSONObject(0).getString("source") in setOf("样片一号", "样片二号"))
                        assertFalse(pending.getJSONObject(0).getBoolean("current"))
                        assertFalse(pending.toString().contains("127.0.0.1"))
                        assertEquals("QUEUE", phone.request("sync").getJSONObject("player").getString("after"))
                        phone.request("seriesFirst", "pid" to pid, "enabled" to true)
                        assertEquals("SERIES", phone.request("sync").getJSONObject("player").getString("after"))
                        assertEquals("湖畔来信", phone.request("list", "section" to "results")
                            .getJSONArray("items").getJSONObject(0).getString("title"))
                        val mine = phone.find("海报联调")
                        val theirs = guest.find("海报联调")
                        runBlocking {
                            val concurrent = async(Dispatchers.IO) { phone.cover(mine, 200) }
                            guest.cover(theirs, 200)
                            concurrent.await()
                        }
                        guest.cover(mine, 404)
                        phone.request("seek", "pid" to pid, "value" to info.getLong("length") - 2000)
                        phone.request("resume", "pid" to pid)
                        val secondEpisode = phone.state("episode two plays before the queued film") {
                            val p = it.optJSONObject("player")
                            p?.hasStarted("湖畔来信") == true && p.optInt("index") == 1 &&
                                p.optString("after") == "QUEUE" && it.optInt("queue") == 1
                        }.getJSONObject("player")
                        phone.request("seek", "pid" to secondEpisode.getString("pid"),
                            "value" to secondEpisode.getLong("length") - 1500)
                        val next = phone.playing("双音轨测试")
                        phone.request("pause", "pid" to pid, denied = true)
                        assertEquals(0, phone.request("queue").getJSONArray("items").length())
                        val queued = vm.library.value.first { it.key in keys && it.title == "湖畔来信" }
                        activity.onActivity { vm.addToQueue(queued.film(), history = queued) }
                        phone.state("device addition visible to phone") { it.optInt("queue") == 1 }
                        assertEquals("本机", phone.request("queue").getJSONArray("items").getJSONObject(0).getString("by"))
                        phone.request("timer", "pid" to pid, "minutes" to -1, denied = true)
                        val nextPid = next.getString("pid")
                        phone.request("timer", "pid" to nextPid, "minutes" to 30)
                        assertTrue(phone.request("sync").getJSONObject("manage").getLong("timer") in 1L..1800L)
                        phone.request("timer", "pid" to nextPid, "minutes" to -1)
                        phone.request("seek", "pid" to next.getString("pid"), "value" to next.getLong("length") - 1500)
                        phone.state("pause before advancing") {
                            val paused = it.optJSONObject("player")
                            paused?.optString("pid") == nextPid && !paused.getBoolean("playing") &&
                                it.getJSONObject("manage").getLong("timer") == 0L && it.optInt("queue") == 1
                        }
                        activity.onActivity {
                            assertEquals(tv.arclight.Page.PLAYER, vm.page)
                            assertEquals("双音轨测试", vm.viewing?.choice?.film?.title)
                            vm.leavePlayer()
                        }
                        assertEquals(1, phone.request("queue").getJSONArray("items").length())
                    }
                    val favorites = phone.request("list", "section" to "favorites").getJSONArray("items")
                    val mark = (0 until favorites.length()).map { favorites.getJSONObject(it) }.first { it.getString("title") == "湖畔来信" }
                    val removed = JSONArray().put(mark.getString("key"))
                    phone.request("remove", "keys" to removed, "history" to false)
                    await("independent history") {
                        vm.library.value.any { it.key in keys && it.title == "湖畔来信" && it.updated > 0 && !it.favorite }
                    }
                    val history = phone.request("list", "section" to "history").getJSONArray("items")
                    val watched = (0 until history.length()).map { history.getJSONObject(it) }.first { it.getString("title") == "湖畔来信" }
                    phone.request("favorite", "key" to first, "value" to true)
                    phone.request("remove", "keys" to JSONArray().put(watched.getString("key")), "history" to true)
                    await("independent favorite") {
                        vm.library.value.any { it.key in keys && it.title == "湖畔来信" && it.updated == 0L && it.favorite }
                    }
                }
            }
        } finally {
            app.sources.undo()
            app.sources.state.filterNotNull().first { it.sites == original.sites }
            kotlinx.coroutines.delay(500)
            for (id in keys) app.library.get(id)?.let {
                app.library.setFavorite(it.film(), false)
                app.library.forget(it)
            }
        }
    }
}

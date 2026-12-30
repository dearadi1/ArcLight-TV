package tv.arclight.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.*
import tv.arclight.download.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Render the real player and its GL output over a known still. Only the
 * loopback sample service and an empty test download store are allowed. */
@RunWith(AndroidJUnit4::class)
class DetailPreviewInstrumentedTest {
    private val handler = Handler(Looper.getMainLooper())
    private val base = "http://127.0.0.1:18758"
    private lateinit var window: Window

    private fun frame(): Bitmap {
        if (android.os.Build.VERSION.SDK_INT < 26) {
            val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            val result = Bitmap.createScaledBitmap(screen, 320, 180, true)
            if (screen !== result) screen.recycle()
            return result
        }
        val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var status = -1
        PixelCopy.request(window, bitmap, { status = it; done.countDown() }, handler)
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(PixelCopy.SUCCESS, status)
        return bitmap
    }

    private fun still() = frame().getPixel(250, 73) == Color.MAGENTA
    private fun rendering() = Thread.getAllStackTraces().keys.any { it.name == "ArcVideoEdges" && it.isAlive }

    private fun until(timeout: Long = 6000, accept: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < deadline) {
            if (accept()) return
            SystemClock.sleep(45)
        }
        fail("Expected preview state did not arrive")
    }

    private fun moving() {
        // The signal has colour bars and a running timecode. A fixed first
        // frame, a blank surface or the still alone must all fail this check.
        until { rendering() && Color.green(frame().getPixel(250, 73)) > 60 }
        SystemClock.sleep(500)
        val first = frame()
        SystemClock.sleep(650)
        val next = frame()
        var changes = 0
        for (y in 27..51) for (x in 171..266) {
            if (kotlin.math.abs(Color.red(first.getPixel(x, y)) - Color.red(next.getPixel(x, y))) > 45) changes++
        }
        assertTrue("No moving timecode ($changes pixels changed)", changes > 12)
        assertTrue(Color.red(next.getPixel(8, 73)) < 35)
        assertTrue(Color.red(next.getPixel(250, 156)) < 20)
    }

    private fun texture(view: View): TextureView? {
        if (view is TextureView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            texture(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun button(label: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.contentDescription?.toString() == label || node.text?.toString() == label) {
                var result: AccessibilityNodeInfo? = node
                while (result != null && !result.isClickable) result = result.parent
                return result ?: node
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::find)?.let { return it }
            return null
        }
        return InstrumentationRegistry.getInstrumentation().uiAutomation.activeRoot()?.let(::find)
    }

    private fun tap(label: String) = until { button(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }

    @Test fun favoriteIsAFixedHeartAndPlaybackReusesVisiblePreviewBytes() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val ins = InstrumentationRegistry.getInstrumentation()
        val app = ins.targetContext.applicationContext as ArcLightApp
        val prefs = app.sources.state.filterNotNull().first()
        assumeTrue(prefs.sites.all { it.api.host == "127.0.0.1" } && app.library.all().first().isEmpty())
        val films = listOf("warm/clip/index.m3u8", "warm/short.mp4", "clip/index.m3u8").map { path ->
            val id = UUID.randomUUID().toString()
            Film("alpha", "样片", id, "测试信号", "2026", "电影",
                lines = listOf(Line("样片", listOf(Episode("正片", "$base/$path?test=$id")))))
        }
        try {
            if (!prefs.allowHttp) {
                app.sources.allowHttp(true)
                withTimeout(3500) { app.sources.state.filterNotNull().first { it.allowHttp } }
            }
            for ((index, film) in films.withIndex()) {
                val choice = Choice(film, 0, 0)
                val position = if (index == 1) 3_000L else 0L
                if (position > 0L) app.library.progress(choice, position, 48_000L, 1L)
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var vm: Theater
                    scenario.onActivity {
                        window = it.window
                        vm = ViewModelProvider(it)[Theater::class.java]
                        vm.select(choice)
                        vm.open(Page.DETAIL)
                    }
                    until(12_000) { vm.detailPreview?.shown == true }
                    if (index == 0) {
                        val favorite = "收藏"
                        val checked = "已收藏"
                        fun bounds(label: String) = android.graphics.Rect().also {
                            requireNotNull(button(label)).getBoundsInScreen(it)
                        }
                        until { button(favorite) != null }
                        val initial = bounds(favorite)
                        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
                        until { button(favorite)?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true ||
                            button(favorite)?.isFocused == true }
                        SystemClock.sleep(300)
                        val focused = bounds(favorite)
                        assertTrue("The heart cannot expand a label", focused.width() <= focused.height() + 2)
                        assertTrue(focused.width() < initial.width() * 1.15)
                        tap(favorite)
                        until { button(checked) != null }
                        fun red(): Boolean {
                            val rect = bounds(checked)
                            val image = ins.uiAutomation.takeScreenshot()
                            val pixel = image.getPixel(rect.centerX(), rect.centerY())
                            image.recycle()
                            return Color.red(pixel) > 180 && Color.red(pixel) - Color.green(pixel) > 95
                        }
                        until { red() }
                        tap(checked)
                        until { button(favorite) != null }
                        assertNull(app.library.get(film.key))
                    }
                    val active = requireNotNull(vm.detailPreview)
                    scenario.onActivity {
                        assertNull(active.handoff(choice, position + 1))
                        assertNull(active.handoff(choice.copy(film = film.copy(vodId = "other")), position))
                    }
                    tap(if (position == 0L) "播放" else "续播 ${duration(position)}")
                    until(12_000) { vm.page == Page.PLAYER && button(VIDEO_NOTICE) != null }
                    val intent = checkNotNull(vm.viewing)
                    assertEquals(position, intent.position)
                    if (index == 2) assertNull("Respect no-store on media segments", intent.previewBuffer)
                    else assertTrue("The player should use preview media", (intent.previewBuffer?.reused ?: 0L) > 0)
                    assertTrue(active.finished)
                    scenario.onActivity { vm.leavePlayer() }
                    until { vm.page == Page.DETAIL && button("收藏") != null }
                }
            }
        } finally {
            for (film in films) {
                app.library.get(film.key)?.let { app.library.forget(it) }
                app.library.setFavorite(film, false)
            }
            if (!prefs.allowHttp) {
                app.sources.allowHttp(false)
                withTimeout(3500) { app.sources.state.filterNotNull().first { !it.allowHttp } }
            }
        }
    }

    @Test fun detailSheetsKeepTheSameMovingPreview() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val prefs = app.sources.state.filterNotNull().first()
        assumeTrue(prefs.sites.all { it.api.host == "127.0.0.1" })
        val film = Film("alpha", "样片", UUID.randomUUID().toString(), "测试信号", summary = "简介测试",
            lines = listOf(Line("HLS", listOf(Episode("第01集", "$base/multi/levels.m3u8")))))
        try {
            if (!prefs.allowHttp) {
                app.sources.allowHttp(true)
                withTimeout(3500) { app.sources.state.filterNotNull().first { it.allowHttp } }
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    window = activity.window
                    val vm = ViewModelProvider(activity)[Theater::class.java]
                    vm.select(Choice(film, 0, 0))
                    vm.open(Page.DETAIL)
                }
                // 先打开弹窗，再等静音预览读出双画质、字幕和音轨。
                val expected = "720p/360p · 字幕 中文 · 音轨 中文/英语"
                tap("换源")
                until(10_000) { button(expected)?.let { it == button("当前线路") } == true }
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                until { button("样片 · $expected") != null }
                fun preview() = texture(window.decorView)
                var original: TextureView? = null
                until(10_000) {
                    scenario.onActivity { original = preview()?.takeIf { it.isAvailable && it.surfaceTexture?.timestamp != 0L } }
                    original != null
                }
                val view = requireNotNull(original)
                fun timestamp(): Long {
                    var value = 0L
                    scenario.onActivity {
                        assertSame("A sheet must not replace the preview surface", view, preview())
                        value = requireNotNull(view.surfaceTexture).timestamp
                    }
                    return value
                }
                for (label in listOf("影片简介", "下载", "换源")) {
                    val before = timestamp()
                    tap(label)
                    until { !window.decorView.hasWindowFocus() }
                    until { timestamp() > before }
                    val during = timestamp()
                    SystemClock.sleep(500)
                    assertTrue("$label must not pause the preview", timestamp() > during)
                    instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    until { window.decorView.hasWindowFocus() }
                    assertTrue(timestamp() > during)
                }
                assertNull(app.library.get(film.key))
            }
        } finally {
            if (!prefs.allowHttp) {
                app.sources.allowHttp(false)
                withTimeout(3500) { app.sources.state.filterNotNull().first { !it.allowHttp } }
            }
        }
    }

    @Test fun delayedOnlineAndLocalFramesDoNotBecomeWatchHistory() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ArcLightApp
        val prefs = app.sources.state.filterNotNull().first()
        assumeTrue(prefs.sites.all { it.api.host == "127.0.0.1" })
        val main = Dispatchers.Main
        val store = withContext(main) { app.offline.apply { reopen() } }
        assumeTrue(withTimeout(5000) { store.snapshot() }.isEmpty())
        val id = UUID.randomUUID().toString()
        val film = Film("alpha", "样片", id, "测试信号", "2026", "电视剧", lines = listOf(
            Line("HLS", listOf(Episode("第01集", "$base/clip/index.m3u8"))),
            Line("MP4", listOf(Episode("第02集", "$base/short.mp4?fixture=$id"))),
            Line("404", listOf(Episode("第03集", "$base/speed/missing.ts")))
        ))
        val online = Choice(film, 0, 0)
        val local = Choice(film, 1, 0)
        val meta = OfflineMeta.from(local)
        val request = DownloadRequest.Builder(meta.downloadId, Uri.parse(local.episode.url))
            .setData(meta.toBytes()).build()
        val choice = mutableStateOf(online)
        val enabled = mutableStateOf(false)
        val saved = mutableStateOf<SavedItem?>(null)
        val position = mutableStateOf(0L)
        try {
            if (!prefs.allowHttp) {
                app.sources.allowHttp(true)
                app.sources.state.filterNotNull().first { it.allowHttp }
            }
            app.sources.downloadEpisodes(3)
            app.sources.removeWatchedOnExit(true)
            app.sources.state.filterNotNull().first { it.downloadEpisodes == 3 && it.removeWatchedOnExit }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    window = activity.window
                    val vm = ViewModelProvider(activity)[Theater::class.java]
                    activity.setContent {
                        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Magenta)) {
                            if (enabled.value) DetailVideo(vm, choice.value, saved.value, position.value, Modifier.matchParentSize())
                        }
                    }
                }
                until { still() }
                scenario.onActivity { enabled.value = true }
                SystemClock.sleep(760)
                assertTrue(still())
                assertFalse(rendering())
                moving()
                assertEquals(1, withContext(main) { store.manager.maxParallelDownloads })
                scenario.moveToState(Lifecycle.State.STARTED)
                // On Nougat takeScreenshot captures the entire display, including
                // the activity that paused us. Check the app's surface directly.
                until {
                    var detached = false
                    scenario.onActivity { detached = texture(it.window.decorView) == null }
                    detached && !rendering()
                }
                assertEquals(3, withContext(main) { store.manager.maxParallelDownloads })
                if (android.os.Build.VERSION.SDK_INT >= 26) until { still() }
                scenario.onActivity { enabled.value = false }
                scenario.moveToState(Lifecycle.State.RESUMED)
                until { still() && !rendering() }
                withContext(main) { store.manager.addDownload(request) }
                val row = withTimeout(15_000) { store.entries.first { it.singleOrNull()?.completed == true }.single() }
                val threshold = row.copy(state = Download.STATE_DOWNLOADING, percent = 10f)
                val paused = row.copy(state = Download.STATE_STOPPED, reason = STOP_USER)
                val damaged = row.copy(damaged = true)
                assertEquals(paused, listOf(paused).previewCopy(local))
                assertEquals(damaged, listOf(damaged).previewCopy(local))
                assertNull(listOf(paused).previewCopy(online))
                assertNull(listOf(paused).playbackCopy(local))
                scenario.onActivity {
                    choice.value = local
                    saved.value = threshold
                    enabled.value = true
                }
                SystemClock.sleep(PREVIEW_DELAY_MS + 350)
                assertFalse(rendering())
                assertTrue(still())
                scenario.onActivity {
                    position.value = 45_500L
                    saved.value = row
                }
                moving()
                until { still() && !rendering() }
                assertTrue(withContext(main) { store.exitFolders().isEmpty() })
                assertNull(app.library.get(film.key))
                scenario.onActivity { position.value = 0L }
                moving()
                // A deleted item cannot silently turn into a network session.
                withContext(main) { store.manager.removeDownload(request.id) }
                withTimeout(8000) { store.entries.first { it.isEmpty() } }
                scenario.onActivity { saved.value = null }
                until { still() && !rendering() }
                SystemClock.sleep(PREVIEW_DELAY_MS + 350)
                assertFalse(rendering())
                assertTrue(still())
                scenario.onActivity { choice.value = Choice(film, 2, 0) }
                until { rendering() }
                until(16_000) { still() && !rendering() }
                assertEquals(3, withContext(main) { store.manager.maxParallelDownloads })
                assertNull(app.library.get(film.key))
            }
        } finally {
            withContext(main) { store.manager.removeDownload(request.id) }
            withTimeout(8000) { store.entries.first { it.isEmpty() } }
            app.sources.downloadEpisodes(prefs.downloadEpisodes)
            app.sources.removeWatchedOnExit(prefs.removeWatchedOnExit)
            if (!prefs.allowHttp) {
                app.sources.allowHttp(false)
                withTimeout(3500) { app.sources.state.filterNotNull().first { !it.allowHttp } }
            }
        }
    }
}

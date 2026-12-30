package tv.arclight.ui

import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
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
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.*
import tv.arclight.download.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CollectionInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val base = "http://127.0.0.1:18758"

    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 8_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < end) { "Missing $label" }
            SystemClock.sleep(60)
        }
    }

    private fun control(label: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo, parent: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
            // 收藏和历史复用卡片，切换后平台仍可能缓存上一页的控件树。
            if (!node.refresh()) return null
            val button = if (node.isClickable) node else parent
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return button ?: node
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it, button) }?.let { return it }
            return null
        }
        return instrumentation.uiAutomation.activeRoot()?.let { find(it) }
    }

    private fun click(label: String) = await(label) {
        control(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun longPress(label: String) {
        await("card focus") {
            val card = control(label)
            card?.isFocused == true || card?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true
        }
        val down = SystemClock.uptimeMillis()
        val center = KeyEvent.KEYCODE_DPAD_CENTER
        instrumentation.sendKeySync(KeyEvent(down, down, KeyEvent.ACTION_DOWN, center, 0))
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 80L)
        instrumentation.sendKeySync(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, center, 0))
        await("online option") { control("查看在线页面") != null }
    }

    private fun historyMenu(label: String, enqueue: Boolean = false, online: Boolean = false) {
        longPress(label)
        val center = KeyEvent.KEYCODE_DPAD_CENTER
        await("history menu") {
            control("取消收藏") != null && control("加入待播列表") != null && control("删除观看记录") != null
        }
        if (online) {
            instrumentation.sendKeyDownUpSync(center)
            return
        }
        if (enqueue) {
            repeat(2) { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN) }
            instrumentation.sendKeyDownUpSync(center)
        } else instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await("retained focus") { control("删除观看记录") == null && control(label)?.isFocused == true }
    }

    private suspend fun withSampleDownload(
        paused: Boolean, check: (Theater, OfflineMeta, OfflineStore, ActivityScenario<MainActivity>) -> Unit,
    ) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" } && !original.canUndo)
        val offline = withContext(Dispatchers.Main) { app.offline.apply { refresh() } }
        assumeTrue(withTimeout(5_000) { offline.snapshot().isEmpty() })
        val source = app.network.importFrom("$base/sources.json", true)
        val site = source.sites.first().copy(key = UUID.randomUUID().toString())
        val meta = OfflineMeta(site.key, site.name, "short", "湖畔来信", "2026", "样片", "第01集", Quality())
        fun request(episode: OfflineMeta) = DownloadRequest.Builder(episode.downloadId, Uri.parse("$base/short.mp4"))
            .setData(episode.toBytes()).build()
        // 同一文件夹内混合两种状态，检查跨行时焦点回到播放或继续。
        val next = if (paused) null else meta.copy(label = "第02集")
        val ids = listOfNotNull(meta.downloadId, next?.downloadId)
        try {
            app.sources.replace(source.copy(sites = listOf(site)), true)
            withContext(Dispatchers.Main) {
                offline.reopen()
                if (paused) offline.manager.addDownload(request(meta), STOP_USER) else offline.manager.addDownload(request(meta))
                if (next != null) offline.manager.addDownload(request(next), STOP_USER)
            }
            withTimeout(15_000) {
                offline.entries.first { rows ->
                    rows.size == ids.size && rows.all { if (paused || it.meta == next) it.canResume else it.completed }
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: Theater
                await("home") { control("首页") != null }
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
                scenario.onActivity {
                    vm = ViewModelProvider(it)[Theater::class.java]
                    vm.open(Page.SAVED)
                }
                check(vm, meta, offline, scenario)
            }
        } finally {
            withContext(Dispatchers.Main) { ids.forEach { offline.manager.removeDownload(it) } }
            withTimeout(5_000) { offline.entries.first { rows -> rows.none { it.request.id in ids } } }
            app.library.get(meta.film().key)?.let { app.library.forget(it) }
            if (app.sources.state.filterNotNull().first().canUndo) app.sources.undo()
            withTimeout(5_000) { app.sources.state.filterNotNull().first { it == original } }
        }
    }

    @Test fun sourceSheetUsesTracksReadFromTheLocalPreview() = runBlocking<Unit> {
        withSampleDownload(paused = false) { vm, meta, _, scenario ->
            // 整文件下载没有预存选轨信息，只有静音预览读出了画质和字幕状态。
            val choice = meta.choice("$base/short.mp4")
            val expected = "360p · 无可选字幕"
            assertNull(meta.selectedTracks)
            scenario.onActivity {
                vm.select(choice)
                vm.open(Page.DETAIL)
            }
            await("本地预览识别画质") { control("${meta.source} · $expected") != null }
            scenario.onActivity { assertEquals(MediaInfo(), vm.inspector.known(choice)) }
            click("换源")
            await("当前线路显示详情页规格") {
                control(expected)?.let { it == control("当前线路") } == true
            }
            click("当前线路")
            await("返回详情") { control("换源") != null }
            scenario.onActivity { vm.select(meta.copy(label = "第02集").choice("$base/short.mp4")) }
            await("暂停下载的下一集不沿用预览规格") { control(meta.source) != null }
            click("换源")
            await("当前集已改变") { control("${meta.title}   /   第02集") != null && control("当前线路") != null }
            assertNull(control(expected))
        }
    }

    @Test fun anotherLinesLocalCopyCannotOverrideTheOnlineStream() = runBlocking<Unit> {
        withSampleDownload(paused = false) { vm, meta, _, scenario ->
            val online = meta.copy(line = "在线 720p").choice("$base/probe/master.m3u8")
            scenario.onActivity {
                vm.select(online)
                vm.open(Page.DETAIL)
            }
            await("复用同集的其他线路副本") { vm.detailPreview?.shown == true && control("离线播放") != null }
            await("保留在线线路的标注") { control("${meta.source} · 720p") != null }
            click("换源")
            val actual = "1080p · 字幕 中文 · 音轨 英语"
            await("探测结果优先于在线标注") { control(actual)?.let { it == control("当前线路") } == true }
            assertNull(control("360p · 无可选字幕"))
        }
    }

    @Test fun pausedDownloadOpensOnlineDetailsAndReturnsToTheSameFolderAndEpisode() = runBlocking<Unit> {
        withSampleDownload(paused = true) { vm, meta, offline, scenario ->
            val folder = "${meta.title}，下载文件夹"
            fun checkDetails(label: String, menu: Boolean = true) {
                if (menu) longPress(label)
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                await("online details") { vm.page == Page.DETAIL && vm.detail?.film?.key == meta.film().key }
                scenario.onActivity {
                    assertFalse(vm.downloadDetail)
                    assertNull(vm.viewing)
                    assertEquals(STOP_USER, offline.entries.value.single().reason)
                    vm.back()
                }
                await("restored download focus") { vm.page == Page.SAVED && control(label)?.isFocused == true }
            }
            checkDetails(folder)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            checkDetails("继续")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("查看在线按钮") { control("查看在线")?.isFocused == true }
            checkDetails("查看在线", menu = false)
            assertEquals(meta.folderKey(), vm.downloadFolder)
            assertEquals(meta.downloadId, vm.focusedDownload)
        }
    }

    @Test fun completedDownloadHasDirectOnlineDetailsAndFixedPlaybackIcon() = runBlocking<Unit> {
        withSampleDownload(paused = false) { vm, meta, _, scenario ->
            val folder = "${meta.title}，下载文件夹"
            fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)
            fun bounds(label: String) = Rect().also { requireNotNull(control(label)).getBoundsInScreen(it) }
            await("下载文件夹") { control(folder)?.isFocused == true }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("单集播放") { control("播放")?.isFocused == true && control("查看在线") != null }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("播放右侧的查看在线") { control("查看在线")?.isFocused == true }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("单集在线详情") { vm.page == Page.DETAIL && control("离线播放")?.isFocused == true }
            assertNull(vm.viewing)
            key(KeyEvent.KEYCODE_BACK)
            await("回到查看在线") { vm.page == Page.SAVED && control("查看在线")?.isFocused == true }
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            await("第二集主按钮") { control("继续")?.isFocused == true }
            key(KeyEvent.KEYCODE_DPAD_UP)
            await("第一集主按钮") { control("播放")?.isFocused == true && vm.focusedDownload == meta.downloadId }
            key(KeyEvent.KEYCODE_BACK)
            await("回到原文件夹") { control(folder)?.isFocused == true }
            longPress(folder)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("在线选集") { control("离线播放")?.isFocused == true && control("在线播放") != null }
            val neighbor = bounds("收藏").centerX()
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("第二个按钮") { control("下载")?.isFocused == true }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("第三个按钮") { control("在线播放")?.isFocused == true }
            // 旧版文字展开动画需要 182 ms，等动画结束再测，允许图标本身轻微缩放。
            SystemClock.sleep(300)
            val icon = bounds("在线播放")
            assertTrue("在线图标应保持正方形 $icon", icon.width() in 1..(icon.height() + 2))
            assertTrue("收藏按钮不应被推开", bounds("收藏").centerX() in (neighbor - 2)..(neighbor + 2))
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("在线播放") { vm.page == Page.PLAYER && vm.viewing?.choice?.film?.key == meta.film().key }
            scenario.onActivity {
                val playing = requireNotNull(vm.viewing)
                assertNull(playing.saved)
                assertFalse(playing.downloadsOnly)
                vm.leavePlayer()
            }
        }
    }

    @Test fun favoritesAndHistoryResumeTheSavedEpisodeButFinishedAndNewTitlesOpenDetails() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" } && !original.canUndo)
        assumeTrue(app.library.all().first().isEmpty())
        val offline = withContext(Dispatchers.Main) { app.offline.apply { refresh() } }
        assumeTrue(withTimeout(5_000) { offline.snapshot().isEmpty() })
        val source = app.network.importFrom("$base/sources.json", true)
        val site = source.sites.first().copy(key = UUID.randomUUID().toString())
        val saved = Subject("1234567", "湖畔来信", "", true, "2026").asFavorite()
        val lake = Film(site.key, site.name, "short", saved.title, "2026", "电视剧")
        val star = Film(site.key, site.name, "fileplay", "星轨回声", "2026", "电影")
        val fresh = Film(site.key, site.name, "markers", "潮汐放映室", "2026", "电视剧",
            poster = "$base/posters/rain.webp")
        try {
            app.sources.replace(source.copy(sites = listOf(site)), true)
            withTimeout(5_000) { app.sources.state.filterNotNull().first { it.active.firstOrNull()?.key == site.key } }
            val episode = Choice(app.network.details(lake).copy(poster = "$base/posters/forest.webp"), 0, 1)
            val movie = Choice(app.network.details(star).copy(poster = "$base/posters/orbit.webp"), 0, 0)
            for (film in listOf(saved, fresh, star)) assertTrue(app.library.setFavorite(film, true))
            app.library.progress(episode, 12_000, 48_000, 2)
            app.library.progress(movie, 939_000, 940_000, 1)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: Theater
                await("home") { control("首页") != null }
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
                scenario.onActivity {
                    vm = ViewModelProvider(it)[Theater::class.java]
                }
                longPress("第02集")
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                await("continue watching details") { vm.page == Page.DETAIL && vm.detail?.film?.key == lake.key }
                scenario.onActivity {
                    assertNull(vm.viewing)
                    assertFalse(vm.downloadDetail)
                    vm.back()
                    assertEquals(Page.HOME, vm.page)
                    vm.open(Page.LIBRARY)
                }
                await("favorite watch state") {
                    control("第02集") != null && control("00:12") != null && control("已看完") != null
                }
                historyMenu(lake.title, online = true)
                await("online episode list") { vm.page == Page.DETAIL && vm.detail?.film?.key == lake.key }
                scenario.onActivity {
                    assertFalse(vm.downloadDetail)
                    assertNull(vm.viewing)
                    assertEquals(1, vm.detail?.index)
                    assertEquals(saved.key, vm.restoredCollection)
                    vm.back()
                }
                await("favorite focus") { vm.page == Page.LIBRARY && control(lake.title)?.isFocused == true }
                historyMenu(lake.title, enqueue = true)
                val plan = vm.remote.plan
                await("added from chart favorite") { plan.items.size == 1 && !vm.busy }
                assertEquals("第02集", plan.items.single().label)
                assertEquals(12_000L, plan.items.single().position)
                historyMenu(star.title, enqueue = true)
                await("second title") { plan.items.size == 2 && !vm.busy }
                scenario.onActivity { vm.remote.stop() }
                click("待播列表")
                await("queue with artwork") { control("下一部") != null && plan.items.all { it.film.poster.isNotBlank() } }
                click("更多操作 星轨回声 第01集")
                click("置顶")
                await("new front") { plan.items.first().film.key == star.key && control("置顶") == null }
                click("更多操作 星轨回声 第01集")
                click("移出待播")
                await("removed front") {
                    plan.items.singleOrNull()?.film?.key == lake.key && control("移出待播") == null &&
                        control("播放 星轨回声 第01集") == null && control("1 项") != null
                }
                click("更多操作 湖畔来信 第02集")
                click("移出待播")
                await("empty queue") { plan.items.isEmpty() && control("暂无待播影片") != null }
                click("关闭待播列表")
                await("library visible") { control("我的收藏") != null }
                fun detail(film: Film) {
                    click(film.title)
                    await("details for ${film.title}") { vm.page == Page.DETAIL && vm.detail?.film?.key == film.key }
                    assertNull(vm.viewing)
                    scenario.onActivity { vm.back() }
                    await("library") { control("我的收藏") != null && vm.page == Page.LIBRARY }
                }
                detail(fresh)
                detail(star)
                fun resume(from: Film, position: Long) {
                    if (from == lake) instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                    else click(lake.title)
                    // Wait for a real frame. Leaving during the navigation transaction can
                    // otherwise send the next accessibility click to the outgoing library.
                    await("resume first frame") { vm.page == Page.PLAYER && control(VIDEO_NOTICE) != null }
                    scenario.onActivity {
                        val playback = checkNotNull(vm.viewing)
                        assertEquals(lake.key, playback.choice.film.key)
                        assertEquals(1, playback.choice.index)
                        assertEquals(position, playback.position)
                        assertEquals(from.key, vm.restoredCollection)
                        vm.leavePlayer()
                        assertEquals(Page.DETAIL, vm.page)
                        vm.back()
                        assertEquals(Page.LIBRARY, vm.page)
                    }
                    await("back in the library") { control("我的收藏") != null && control(VIDEO_NOTICE) == null }
                }
                resume(saved, 12_000L)
                click("观看历史")
                await("history watch state") { vm.historyTab == true && control("清空历史") != null && control("第02集") != null }
                historyMenu(lake.title)
                // The first playback may have advanced before the player closed.
                val latest = checkNotNull(app.library.get(lake.key)).position
                assertTrue(latest >= 12_000L)
                await("latest progress") { control(duration(latest)) != null }
                resume(lake, latest)
                await("history is visible") { vm.page == Page.LIBRARY && control("清空历史") != null }
                historyMenu(lake.title, enqueue = true)
                await("queued again") { plan.items.singleOrNull()?.film?.key == lake.key && !vm.busy }
                click("待播列表")
                click("播放 湖畔来信 第02集")
                await("play from queue") { vm.page == Page.PLAYER && plan.items.isEmpty() }
                await("player ready") { control("播放进度") != null }
                scenario.onActivity {
                    assertEquals(1, vm.viewing?.choice?.index)
                    for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                        it.window.superDispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                    }
                }
                await("previous episode") { vm.detail?.index == 0 && control("播放进度") != null }
                scenario.onActivity {
                    plan.add(movie, false, 0, "本机")
                    plan.add(episode, false, 0, "本机")
                }
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_MENU)
                click("待播列表")
                await("one collapsed series") {
                    control("接播 星轨回声  ·  1 集待播") != null && control("播放 湖畔来信 第02集") == null &&
                        control("播放 星轨回声 第01集") != null
                }
                click("正在播放的剧集")
                await("current series requests") { control("播放 湖畔来信 第02集") != null }
                click("本剧优先")
                await("series first changes the queued film to follow the series") {
                    control("本剧之后") != null && control("下一部") == null
                }
                click("正在播放的剧集")
                await("collapsed again") { control("播放 湖畔来信 第02集") == null }
                click("关闭待播列表")
                scenario.onActivity {
                    assertEquals(listOf(star.key, lake.key), plan.items.map { it.film.key })
                    vm.leavePlayer()
                    assertEquals(Page.LIBRARY, vm.page)
                }
            }
        } finally {
            for (film in listOf(lake, saved, star, fresh)) {
                app.library.get(film.key)?.let { app.library.forget(it) }
                app.library.setFavorite(film, false)
            }
            if (app.sources.state.filterNotNull().first().canUndo) app.sources.undo()
            // DataStore commits before its StateFlow necessarily reflects the restored HTTP policy.
            withTimeout(5_000) { app.sources.state.filterNotNull().first { it == original } }
        }
    }
}

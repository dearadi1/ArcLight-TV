package tv.arclight.ui

import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.MaterialTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.*
import tv.arclight.data.*
import tv.arclight.download.Quality

@RunWith(AndroidJUnit4::class)
class ViewingPreferencesInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as ArcLightApp

    private fun node(label: String): AccessibilityNodeInfo? {
        fun find(current: AccessibilityNodeInfo, parent: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
            // 更新选集数量时按钮仍有焦点，部分系统会一直返回操作前的缓存标签。
            if (!current.refresh()) return null
            val button = if (current.isClickable) current else parent
            if (current.contentDescription?.toString() == label || current.text?.toString() == label) return button ?: current
            for (index in 0 until current.childCount) current.getChild(index)?.let { find(it, button) }?.let { return it }
            return null
        }
        return instrumentation.uiAutomation.activeRoot()?.let { find(it) }
    }

    private fun await(label: String, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 7_000
        while (!ready()) {
            check(SystemClock.elapsedRealtime() < deadline) { "未找到 $label" }
            SystemClock.sleep(70)
        }
    }

    private fun tap(label: String) = await(label) {
        node(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)

    private fun ActivityScenario<MainActivity>.render(content: @Composable (Theater) -> Unit): Theater {
        lateinit var theater: Theater
        onActivity { activity ->
            theater = ViewModelProvider(activity)[Theater::class.java]
            theater.open(Page.SITES)
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalLayout provides windowLayout(), LocalMotion provides false) {
                        RemoteInput(force = true)
                        content(theater)
                    }
                }
            }
        }
        return theater
    }

    private class TestUpdates : UpdateSource {
        var readNotes: suspend () -> String? = { null }
        override suspend fun notes(release: Release) = readNotes()
        var downloads = 0
        var hold = false
        var cancelled = false
        override suspend fun restore(current: Release): Release? = null
        override suspend fun forInstall(release: Release) = null
        override suspend fun prepare(release: Release, manual: Boolean, progress: (Int) -> Unit) {
            downloads++
            progress(42)
            if (hold) try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
    }

    @Test fun aboutCanRetryImmediatelyAndDistinguishesCachedResultsFromFreshOnes() {
        val results = listOf(null, "v1.0.0", "v1.0.1", null, "v1.0.2").iterator()
        val check = ReleaseCheck("1.0.0", SystemClock::elapsedRealtime, TestUpdates()) {
            results.next()?.let { Release.parse(it) }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.render { Column { AboutUpdates(check) {} } }
            await("检查失败") { node("无法获取 GitHub 正式版，请检查网络后重试") != null && node("发版页") != null }
            await("检查按钮焦点") { node("检查更新")?.isFocused == true }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("当前正式版") { node("已是最新版本  ·  GitHub 正式版 1.0.0") != null }
            tap("检查更新")
            await("可下载新版") { node("立即下载") != null && check.update?.version == "1.0.1" }
            tap("检查更新")
            await("提示上次结果") { node("本次检查失败，上次发现的新版为 1.0.1") != null }
            assertTrue(check.delayMillis < CHECK_INTERVAL / 2)
            tap("检查更新")
            await("重新获取新版") { check.update?.version == "1.0.2" && node("本次检查失败，上次发现的新版为 1.0.1") == null }
        }
    }

    @Test fun promptWaitsForPlaybackAndCanBeDismissedUntilNextVersion() {
        var calls = 0
        val packages = TestUpdates()
        val check = ReleaseCheck("0.9.0", SystemClock::elapsedRealtime, packages) {
            calls++
            Release.parse("v10.1.0")
        }
        val blocked = mutableStateOf(true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val vm = scenario.render {
                Label(it.page.label)
                ReleaseReminder(it, blocked.value, check, idleMillis = 250)
            }
            await("发现更新") { check.pending != null }
            assertNull(node("发现新版弧光"))
            scenario.onActivity { vm.sample(); blocked.value = false }
            await("播放页") { node("播放") != null }
            assertNull(node("发现新版弧光"))
            assertEquals(0, packages.downloads)
            scenario.onActivity { vm.leavePlayer() }
            await("新版") { node("v10.1.0") != null && node("安装") != null }
            await("说明不可用时仍能安装") { node("此版本暂无可用的更新说明。") != null }
            assertNull(node("扫码查看 GitHub 正式版"))
            assertNull(node("发版页"))
            tap("稍后")
            await("关闭提醒") { node("发现新版弧光") == null && check.pending == null }
            assertEquals(check.update, check.ready)
            assertEquals(1, packages.downloads)
            assertEquals(1, calls)
        }
    }

    @Test fun delayedNotesDoNotBlockInstallOrMoveFocus() {
        val response = CompletableDeferred<String>()
        val packages = TestUpdates().apply { readNotes = { response.await() } }
        val check = ReleaseCheck("0.9.0", SystemClock::elapsedRealtime, packages) { Release.parse("v10.1.0") }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.render { ReleaseReminder(it, false, check, idleMillis = 250) }
            await("已就绪的安装包") { node("安装")?.isFocused == true && node("正在读取更新说明…") != null }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("稍后") { node("稍后")?.isFocused == true }
            response.complete("离线影片支持续播")
            await("更新说明") { node("离线影片支持续播") != null }
            assertEquals(true, node("稍后")?.isFocused)
            assertEquals(1, packages.downloads)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("关闭") { check.pending == null }
        }
    }

    @Test fun releaseNotesScrollWithoutLosingTheInstallAndLaterButtons() {
        val paragraphs = (1..28).joinToString("\n") { "• 第${it}条更新，调整播放与下载体验。" }
        val packages = TestUpdates().apply { readNotes = { "第一条说明\n$paragraphs\n最后一条说明" } }
        val check = ReleaseCheck("0.9.0", SystemClock::elapsedRealtime, packages) { Release.parse("v10.1.0") }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.render { ReleaseReminder(it, false, check, idleMillis = 250) }
            await("安装与更新说明") {
                node("安装")?.isFocused == true && node("本次更新") != null && node("第一条说明")?.isVisibleToUser == true
            }
            assertNull(node("扫码查看 GitHub 正式版"))
            assertNull(node("发版页"))
            assertTrue(node("最后一条说明")?.isVisibleToUser != true)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("稍后") { node("稍后")?.isFocused == true }
            repeat(32) {
                if (node("最后一条说明")?.isVisibleToUser != true) key(KeyEvent.KEYCODE_DPAD_DOWN)
            }
            await("末尾") { node("最后一条说明")?.isVisibleToUser == true }
            assertEquals(true, node("稍后")?.isFocused)
            assertEquals(true, node("安装")?.isVisibleToUser)
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            await("返回安装") { node("安装")?.isFocused == true }
            repeat(32) {
                if (node("第一条说明")?.isVisibleToUser != true) key(KeyEvent.KEYCODE_DPAD_UP)
            }
            await("回到开头") { node("第一条说明")?.isVisibleToUser == true }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("延后更新") { check.pending == null && node("安装") == null }
            assertEquals(check.update, check.ready)
            assertEquals(1, packages.downloads)
        }
    }

    @Test fun manualDownloadSurvivesRemoteKeysAndStillYieldsToPlayback() {
        val packages = TestUpdates().apply { hold = true }
        val check = ReleaseCheck("0.9.0", SystemClock::elapsedRealtime, packages) { Release.parse("v10.1.0") }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val vm = scenario.render {
                Column { AboutUpdates(check) {} }
                ReleaseReminder(it, false, check)
            }
            await("立即下载") { node("立即下载") != null && node("检查更新")?.isFocused == true }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("下载按钮焦点") { node("立即下载")?.isFocused == true }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("手动下载") { check.requested && check.progress == 42 }
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            await("返回检查按钮") { node("检查更新")?.isFocused == true }
            instrumentation.waitForIdleSync()
            assertFalse(packages.cancelled)
            assertEquals(1, packages.downloads)
            assertEquals(42, check.progress)
            scenario.onActivity { vm.sample() }
            await("进入播放后停止更新下载") { packages.cancelled && check.progress < 0 }
            assertNull(check.problem)
        }
    }

    @Test fun idleDownloadYieldsToPlaybackAndResumesWithoutInterruptingIt() {
        val packages = TestUpdates().apply { hold = true }
        val check = ReleaseCheck("0.9.0", SystemClock::elapsedRealtime, packages) { Release.parse("v10.1.0") }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val vm = scenario.render {
                Label(it.page.label)
                ReleaseReminder(it, false, check, idleMillis = 250)
            }
            await("正在下载") { check.progress == 42 }
            assertNull(node("发现新版弧光"))
            scenario.onActivity { vm.sample() }
            await("播放暂停下载") { packages.cancelled && check.progress < 0 && node("播放") != null }
            assertNull(check.ready)
            assertNull(check.problem)
            scenario.onActivity { packages.hold = false; vm.leavePlayer() }
            await("空闲后继续") { node("安装") != null && node("稍后") != null }
            assertEquals(2, packages.downloads)
            key(KeyEvent.KEYCODE_BACK)
            await("关闭更新") { check.pending == null }
        }
    }

    @Test fun storedPreferencesAndCancelledEdits() = runBlocking<Unit> {
        val original = app.sources.state.filterNotNull().first().tracks
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { ViewModelProvider(it)[Theater::class.java].open(Page.SITES) }
                tap("播放偏好")
                tap("720p")
                tap("关闭")
                tap("保存")
                val desired = original.copy(height = 720, text = SUBTITLES_OFF)
                withTimeout(5_000) { app.sources.state.filterNotNull().first { it.tracks == desired } }
                await("偏好摘要") { node(desired.description) != null }
                tap("播放偏好")
                tap("恢复自动")
                key(KeyEvent.KEYCODE_BACK)
                await("取消") { node("恢复自动") == null }
                assertEquals(desired, app.sources.state.value?.tracks)
            }
        } finally {
            app.sources.tracks(original)
            withTimeout(5_000) { app.sources.state.filterNotNull().first { it.tracks == original } }
        }
    }

    private fun syntheticChoice(): Choice {
        val episodes = (1..15).map { Episode("第${it}集", "http://127.0.0.1:18758/multi/levels.m3u8?n=$it") }
        return Choice(Film("test", "样片站点", "test", "海岸信号", "2026", "电视剧",
            lines = listOf(Line("内部线路", episodes)), actors = "合成演员", summary = "信号消失在海岸的另一端。".repeat(120)), 0, 4)
    }

    @Test fun switchingRowsShowProviderAndTracksAndKeepTheSameEpisode() {
        assumeTrue(runBlocking { app.sources.state.filterNotNull().first().active.isEmpty() })
        val current = syntheticChoice()
        val first = current.track.copy(name = "线路甲")
        val second = current.track.copy(name = "线路乙 1080p 英语 无字幕")
        val choice = current.copy(film = current.film.copy(lines = listOf(first, second),
            resolution = "720p", language = "日语", subtitle = "中文"))
        var result by mutableStateOf<Pair<Choice, Boolean>?>(null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.render { vm ->
                AlternativesSheet(vm, choice, {}) { next, keep -> result = next to keep }
            }
            val alternative = "样片站点  ·  ${second.name}"
            await("带站名的线路") { node(alternative) != null }
            assertNotNull(node("样片站点  ·  ${first.name}"))
            assertNotNull(node("720p · 字幕 中文 · 音轨 日语"))
            assertNull(node("1080p · 无可选字幕 · 音轨 英语"))
            tap(alternative)
            await("切换并保留进度") { result == (choice.copy(line = 1) to true) }
        }
    }

    @Test fun latePreviewTracksUpdateOnlyTheCurrentRowAndSkipSpecsInItsName() {
        assumeTrue(runBlocking { app.sources.state.filterNotNull().first().active.isEmpty() })
        val base = syntheticChoice()
        val first = base.track.copy(name = "线路甲 1080p")
        val second = base.track.copy(name = "线路乙")
        var current by mutableStateOf(base.copy(film = base.film.copy(lines = listOf(first, second))))
        var reported by mutableStateOf<MediaInfo?>(null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.render { vm ->
                AlternativesSheet(vm, current, {}, currentInfo = reported) { _, _ -> }
            }
            await("换源弹窗") { node("当前线路") != null && node("样片站点  ·  线路乙") != null }
            val tracks = MediaInfo(setOf(1080), setOf("zh"), setOf("ja"))
            val extra = "字幕 中文 · 音轨 日语"
            assertNull(node(extra))
            scenario.onActivity { reported = tracks }
            await("只补充线路名缺少的语种") { node(extra)?.let { it == node("当前线路") } == true }
            // 等一次没有测到轨道的候选探测返回，不能覆盖已有结果或把规格填入另一条线路。
            SystemClock.sleep(400)
            assertNotNull(node(extra))
            assertNull(node(tracks.label))
            val other = MediaInfo(setOf(720), audio = setOf("en"), noSubtitles = true)
            scenario.onActivity {
                current = current.copy(line = 1)
                reported = other
            }
            await("另一条线路显示自己的规格") { node(other.label)?.let { it == node("当前线路") } == true }
            assertNull(node(extra))
            scenario.onActivity {
                current = current.copy(index = current.index + 1)
                reported = null
            }
            await("换集清除上一集的识别结果") {
                node("海岸信号   /   第6集") != null && node(other.label) == null && node(extra) == null
            }
        }
    }

    @Test fun searchShowsSiteNamesAndOnlyProbesTheFocusedResult() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(!original.canUndo && original.sites.all { it.api.host == "127.0.0.1" })
        val demo = app.network.importFrom("http://127.0.0.1:18758/sources.json", true)
        val target = TrackPreferences(720, "en", "zh")
        try {
            app.sources.replace(demo, true)
            app.sources.tracks(target)
            withTimeout(5_000) { app.sources.state.filterNotNull().first { it.active.size == 2 && it.tracks == target } }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val vm = ViewModelProvider(activity)[Theater::class.java]
                    vm.open(Page.SEARCH)
                    vm.query = "轨道选择"
                    vm.find()
                }
                await("两个站点的搜索结果") { node("2026 · 样片一号") != null && node("2026 · 样片二号") != null }
                tap("全部片源")
                await("片源名和数量") { node("样片一号  ·  1 条") != null }
                tap("样片二号  ·  1 条")
                await("筛选结果") { node("样片二号") != null && node("2026 · 样片一号") == null }
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                await("焦点探测") { node("360p") != null }
                scenario.onActivity { activity ->
                    val vm = ViewModelProvider(activity)[Theater::class.java]
                    val rows = vm.search.results.associateBy { it.siteName }
                    assertTrue(vm.listingInfo(rows.getValue("样片一号")).heights.isEmpty())
                    assertEquals(setOf(360), vm.listingInfo(rows.getValue("样片二号")).heights)
                }
            }
        } finally {
            app.sources.undo()
            app.sources.tracks(original.tracks)
            withTimeout(5_000) { app.sources.state.filterNotNull().first { it == original } }
        }
    }

    @Test fun downloadBatchKeepsSelectionAndUsesTemporaryQuality() {
        val choice = syntheticChoice()
        val original = runBlocking { app.sources.state.filterNotNull().first().tracks }
        var request by mutableStateOf<Pair<List<Choice>, Quality>?>(null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.render { vm ->
                CompositionLocalProvider(LocalDownload provides { choices, quality -> request = choices to quality }) {
                    DownloadSheet(vm, choice) {}
                }
            }
            tap("全选")
            await("全选") { node("加入队列（15）") != null }
            tap("规格")
            tap("480p")
            tap("应用")
            tap("加入队列（15）")
            await("下载请求") { request != null }
            assertEquals((0..14).toList(), request?.first?.map { it.index })
            assertEquals(480, request?.second?.height)
            assertEquals(original, app.sources.state.value?.tracks)
        }
    }

    @Test fun longSummaryScrollsToCastAndClosesWithDpad() {
        val choice = syntheticChoice()
        var show by mutableStateOf(true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.render {
                if (show) SummarySheet(choice.film, true) { show = false }
            }
            await("简介") { node("关闭")?.isFocused == true && node("上下翻阅") != null }
            repeat(22) {
                if (node("合成演员")?.isVisibleToUser != true) key(KeyEvent.KEYCODE_DPAD_DOWN)
            }
            await("演职员") { node("合成演员")?.isVisibleToUser == true }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("关闭简介") { !show }
        }
    }
}

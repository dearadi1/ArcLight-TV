package tv.arclight.ui

import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PlayerPageInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun skippingTheIntroConsumesOnlyOneGesture() {
        val intro = LaunchIntro().apply { active = true }
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(intro.intercept(KeyEvent.changeTimeRepeat(down, down.eventTime + 400, 1)))
        assertTrue(intro.active)
        assertFalse(intro.intercept(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)))
        assertTrue(intro.active)
        assertTrue(intro.intercept(down))
        assertFalse(intro.active)
        assertTrue(intro.intercept(KeyEvent.changeTimeRepeat(down, down.eventTime + 400, 1)))
        assertTrue(intro.intercept(KeyEvent(KeyEvent.ACTION_UP, down.keyCode)))
        assertFalse(intro.intercept(down))
        intro.active = true
        assertTrue(intro.intercept(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP)))
        assertFalse(intro.active)
        assertFalse(intro.intercept(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP)))
        assertFalse(intro.intercept(KeyEvent(KeyEvent.ACTION_UP, down.keyCode)))
    }

    private fun labels(): Map<String, Rect> {
        val root = instrumentation.uiAutomation.activeRoot() ?: return emptyMap()
        val found = mutableMapOf<String, Rect>()
        fun read(node: AccessibilityNodeInfo) {
            // Android may keep a cached copy of the focused slider across
            // seeks even though the decoder has delivered the new frame.
            if (!node.refresh()) return
            val state = AccessibilityNodeInfoCompat.wrap(node).stateDescription
            for (s in listOfNotNull(node.text, node.contentDescription, state)) {
                found[s.toString()] = Rect().also { node.getBoundsInScreen(it) }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::read)
        }
        read(root)
        return found
    }

    private fun until(message: String, timeout: Long = 6000, ready: (Map<String, Rect>) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        do {
            if (ready(labels())) return
            SystemClock.sleep(55)
        } while (SystemClock.elapsedRealtime() < deadline)
        val times = labels().keys.filter { Regex("\\d+:\\d+").containsMatchIn(it) }
        fail("$message. Visible timing labels $times")
    }

    private fun ActivityScenario<MainActivity>.touch(bounds: Rect? = null, hold: Long = 55) {
        val start = SystemClock.uptimeMillis()
        fun send(action: Int) = onActivity { activity ->
            val view = activity.window.decorView
            val x = bounds?.exactCenterX() ?: view.width * .5f
            val y = bounds?.exactCenterY() ?: view.height * .25f
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN)
        SystemClock.sleep(hold)
        send(MotionEvent.ACTION_UP)
    }

    // The slide-in and an accessibility refresh can temporarily expose only part
    // of the row. Use the same complete, settled snapshot for layout and taps.
    private fun settledControls(primary: String): Map<String, Rect> {
        val names = setOf("退出", "后退 10 秒", primary, "前进 10 秒", "睡眠定时", "播放设置", "待播列表", "手机遥控")
        var previous = emptyMap<String, Rect>()
        until("Playback buttons did not settle with $primary visible") { labels ->
            val current = labels.filterKeys { it in names }
            val ready = current.size == names.size && current.values.none { it.isEmpty } && current == previous
            previous = current
            ready
        }
        return previous
    }

    @Test fun sleepTimerWorksWithRemoteServiceOffAndKeepsThePlayerOpen() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: Theater
            scenario.onActivity {
                vm = ViewModelProvider(it)[Theater::class.java]
                vm.sample()
            }
            until("opening timeline") { "播放进度" in it }
            scenario.touch()
            val buttons = settledControls("暂停")
            scenario.touch(buttons.getValue("睡眠定时"))
            until("sleep choices") { listOf("30 分钟", "60 分钟", "90 分钟", "本集结束后暂停", "关闭定时").all(it::containsKey) }
            SystemClock.sleep(250)
            scenario.touch(labels().getValue("30 分钟"))
            until("timer on") { vm.remote.plan.minutes == 30 && "播放设置" in it }
            scenario.onActivity { vm.remote.stop() }
            assertTrue(vm.remote.plan.remaining > 0)
            scenario.touch(settledControls("暂停").getValue("睡眠定时"))
            until("countdown") { "本集结束后暂停" in it && it.keys.any { s -> s.startsWith("剩余 ") } }
            SystemClock.sleep(250)
            scenario.touch(labels().getValue("本集结束后暂停"))
            until("timer follows current episode") { vm.remote.plan.atEnd && "播放设置" in it }
            scenario.onActivity { vm.leavePlayer() }
            until("manual exit cancels timer") { vm.remote.plan.minutes == 0 }
        }
    }

    @Test fun touchControlsFitAndStayIndependentOfPlayback() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { ViewModelProvider(it)[Theater::class.java].sample() }
            until("Missing opening timeline") { "播放进度" in it }
            scenario.touch()
            val visible = settledControls("暂停")
            val buttons = visible.values.toList()
            for ((i, rect) in buttons.withIndex()) {
                assertFalse(rect.isEmpty)
                assertFalse("Overlapping controls at $rect", buttons.take(i).any { Rect.intersects(it, rect) })
            }
            scenario.touch(visible.getValue("暂停"))
            until("Touching pause also hid the controls") { "播放" in it && "播放设置" in it }
            scenario.touch()
            until("Expected a compact pause after a tap") { "已暂停" in it && "播放设置" !in it }
            scenario.touch()
            scenario.touch(settledControls("播放").getValue("退出"))
            until("One tap on exit must leave the paused player without confirmation") {
                "首页" in it && "退出" !in it && PLAYER_EXIT_HINT !in it
            }
        }
    }

    @Test fun doubleTapTogglesPlaybackWithoutTogglingTheControls() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun twice() {
                // Avoid waiting for an idle activity between taps on a busy decoder.
                var x = 0f
                var y = 0f
                scenario.onActivity {
                    x = it.window.decorView.width * .5f
                    y = it.window.decorView.height * .25f
                }
                repeat(2) { index ->
                    if (index > 0) SystemClock.sleep(65)
                    val down = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                        event.source = InputDevice.SOURCE_TOUCHSCREEN
                        try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
                        if (action == MotionEvent.ACTION_DOWN) SystemClock.sleep(35)
                    }
                }
            }
            scenario.onActivity { ViewModelProvider(it)[Theater::class.java].sample() }
            until("The sample must be playing") { "播放进度" in it && "00:01" in it }
            twice()
            until("Double tapping the picture must pause without opening the bar") {
                "已暂停" in it && "暂停进度" in it && "播放设置" !in it
            }
            twice()
            until("A second double tap must resume playback") {
                "已暂停" !in it && "暂停进度" !in it && "播放设置" !in it
            }
            scenario.touch()
            until("A single tap still opens the controls") { "暂停" in it && "播放设置" in it }
            twice()
            until("Pausing must leave the full controls visible") { "播放" in it && "播放设置" in it }
            twice()
            until("Resuming must leave the full controls visible") { "暂停" in it && "播放设置" in it }
        }
    }

    @Test fun menuExitButtonReturnsToTheOriginWithOneConfirm() {
        fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                val vm = ViewModelProvider(it)[Theater::class.java]
                vm.open(Page.SITES)
                vm.sample()
            }
            until("The sample must be playing") { "播放进度" in it && "00:20" in it }
            key(KeyEvent.KEYCODE_MENU)
            until("Menu opens the full controls") { "暂停" in it && "退出" in it }
            // Pause -> rewind -> sleep timer -> speed -> exit, also when the controls wrap.
            SystemClock.sleep(350)
            repeat(4) { key(KeyEvent.KEYCODE_DPAD_LEFT) }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            until("One confirm must return directly to the source page") {
                "片源与设置" in it && "退出" !in it && PLAYER_EXIT_HINT !in it
            }
        }
    }

    @Test fun touchHoldOpensCardOptionsWithoutActivatingTheCardOnRelease() {
        var clicks = 0
        var favorites = 0
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val scope = rememberCoroutineScope()
                    val menu = remember { CardMenuState(scope) }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CompositionLocalProvider(LocalCardMenu provides menu) {
                            Tile(Modifier.size(110.dp), options = {
                                listOf(CardOption("收藏", Mark.HEART) { favorites++ })
                            }, click = { clicks++ }) { Label("长按样片") }
                        }
                        CardMenuOverlay(menu)
                    }
                }
            }
            until("Card not placed") { "长按样片" in it }
            val card = labels().getValue("长按样片")
            scenario.touch(card, ViewConfiguration.getLongPressTimeout() + 250L)
            until("Long press did not reveal menu") { "收藏" in it }
            assertEquals(0, clicks)
            assertEquals(0, favorites)
            SystemClock.sleep(200)
            scenario.touch(labels().getValue("收藏"))
            until("Touch did not dismiss menu") { "收藏" !in it }
            assertEquals(1, favorites)
            scenario.touch(card)
            assertEquals(1, clicks)
        }
    }

    @Test fun pausedControlsCollapseWithoutPlayingSeekingOrArmingExit() {
        val down = KeyEvent.KEYCODE_DPAD_DOWN
        val up = KeyEvent.KEYCODE_DPAD_UP
        val center = KeyEvent.KEYCODE_DPAD_CENTER
        fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)
        fun compact() = until("Expected the paused picture with no exit prompt or transport controls") {
            "已暂停" in it && "暂停进度" in it && "播放进度" !in it && "播放设置" !in it && PLAYER_EXIT_HINT !in it
        }
        fun expanded() = until("Expected the full transport bar while still paused") {
            "播放" in it && "播放进度" in it && "播放设置" in it && "已暂停" !in it && PLAYER_EXIT_HINT !in it
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { ViewModelProvider(it)[Theater::class.java].sample() }
            until("The local test signal must be playing") {
                "播放进度" in it && "播放设置" !in it &&
                    ("00:01" in it || "00:02" in it || it.keys.any { s -> s.startsWith("00:01 /") })
            }
            key(center)
            compact()
            val atPause = labels().keys.firstOrNull { " / " in it }
            key(up)
            compact()
            key(KeyEvent.KEYCODE_MENU)
            expanded()
            key(up)
            compact()
            // A held direction may repeat after the overlay has moved focus.
            fun holdDown(afterPress: () -> Unit) {
                val press = KeyEvent(KeyEvent.ACTION_DOWN, down)
                scenario.onActivity { it.window.superDispatchKeyEvent(press) }
                afterPress()
                scenario.onActivity {
                    it.window.superDispatchKeyEvent(KeyEvent.changeTimeRepeat(press, press.eventTime + 450, 1))
                    it.window.superDispatchKeyEvent(KeyEvent.changeAction(press, KeyEvent.ACTION_UP))
                }
                SystemClock.sleep(280)
                afterPress()
            }
            holdDown(::expanded)
            holdDown(::compact)
            for (close in listOf(up, down, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_TV_CONTENTS_MENU,
                KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU, KeyEvent.KEYCODE_BACK)) {
                key(down)
                expanded()
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
                key(close)
                compact()
            }
            if (atPause != null) assertTrue("Overlay changes must keep the same position", atPause in labels())
            key(down)
            expanded()
            repeat(2) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
            key(center)
            until("Open the settings drawer") { "画面比例" in it && "播放速度" in it }
            key(down)
            key(up)
            key(center)
            until("Vertical keys inside settings must keep navigating the drawer") { "正常" in it }
            key(KeyEvent.KEYCODE_BACK)
            until("Return to the settings list") { "画面比例" in it && "正常" !in it }
            key(KeyEvent.KEYCODE_BACK)
            expanded()
            key(up)
            compact()
            key(center)
            until("Confirm must resume playback with no overlay") {
                "已暂停" !in it && "暂停进度" !in it && "播放进度" !in it && it.keys.none { s -> s.startsWith("当前时间") }
            }
            key(KeyEvent.KEYCODE_MENU)
            until("Options during playback must still show the normal controls") { "暂停" in it && "播放进度" in it }
        }
    }

    @Test fun openingAndClosingTheButtonRowIsIndependentOfPlayback() {
        fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)
        val up = KeyEvent.KEYCODE_DPAD_UP
        val down = KeyEvent.KEYCODE_DPAD_DOWN
        val confirm = KeyEvent.KEYCODE_DPAD_CENTER
        val menu = KeyEvent.KEYCODE_MENU
        fun full(paused: Boolean) = until("Full controls should stay open, paused=$paused") { view ->
            val action = if (paused) "播放" else "暂停"
            "播放进度" in view && action in view && "播放设置" in view && "已暂停" !in view &&
                "暂停进度" !in view && PLAYER_EXIT_HINT !in view && view.keys.any { it.startsWith("当前时间") } == paused
        }
        fun closed(paused: Boolean) = until("Only the video or compact pause should remain, paused=$paused") {
            "播放设置" !in it && "播放进度" !in it && PLAYER_EXIT_HINT !in it &&
                ("已暂停" in it) == paused && ("暂停进度" in it) == paused
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { ViewModelProvider(it)[Theater::class.java].sample() }
            until("Opening shows only a temporary timeline") {
                "播放进度" in it && "播放设置" !in it && "暂停" !in it && "00:20" in it
            }
            key(up)
            closed(false)
            key(menu)
            full(false)
            key(up)
            closed(false)
            key(up)
            SystemClock.sleep(300)
            closed(false)
            key(KeyEvent.KEYCODE_TV_CONTENTS_MENU)
            full(false)
            key(confirm)
            full(true)
            // A playing timer that was armed before the pause cannot dismiss this row.
            SystemClock.sleep(4_650)
            full(true)
            key(confirm)
            full(false)
            key(confirm)
            full(true)
            key(up)
            closed(true)
            key(down)
            full(true)
            key(confirm)
            full(false)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(up)
            closed(false)
            for (close in listOf(down, menu, KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU, KeyEvent.KEYCODE_BACK)) {
                key(down)
                full(false)
                key(close)
                closed(false)
            }
            key(menu)
            full(false)
            key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            full(true)
            key(KeyEvent.KEYCODE_MEDIA_PLAY)
            full(false)
            closed(false)
        }
    }

    @Test fun explicitChaptersSupportOnePressAndAutomaticActions() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val prefs = app.sources.state.filterNotNull().first()
        assumeTrue(prefs.sites.all { it.api.host == "127.0.0.1" })
        val id = UUID.randomUUID().toString()
        val show = Film("alpha", "样片", id, "章节测试 $id", "2026", "电视剧", lines = listOf(Line("HLS",
            (1..2).map { Episode("第0${it}集", "http://127.0.0.1:18758/marked/$it/index.m3u8") })))
        val original = app.skips.observe(show.skipKey()).first()
        val intro = "按右键跳过片头"
        val credits = "按右键播放下一集"
        fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)
        fun atBody(view: Map<String, Rect>) = view.keys.any { it.startsWith("00:1") }
        try {
            app.sources.allowHttp(true)
            app.sources.state.filterNotNull().first { it.allowHttp }
            app.skips.setAuto(false)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { ViewModelProvider(it)[Theater::class.java].play(Choice(show, 0, 0)) }
                until("An HLS introduction offers a shortcut over the initial timeline") {
                    intro in it && "播放进度" in it && "播放设置" !in it
                }
                key(KeyEvent.KEYCODE_MENU)
                until("The button row owns its arrows even during the intro") { "暂停" in it && intro !in it }
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
                key(KeyEvent.KEYCODE_DPAD_UP)
                until("Navigation must not have skipped the intro") { intro in it && "播放设置" !in it }
                scenario.onActivity {
                    val event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)
                    it.window.superDispatchKeyEvent(event)
                    it.window.superDispatchKeyEvent(KeyEvent.changeTimeRepeat(event, event.eventTime + 350, 1))
                    it.window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, event.keyCode))
                }
                key(KeyEvent.KEYCODE_MENU)
                until("Holding right must skip exactly once, not also seek ten seconds") {
                    "播放设置" in it && atBody(it) && intro !in it
                }
                key(KeyEvent.KEYCODE_DPAD_UP)
                key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
                key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
                until("Only the marked credits offer the next episode") { credits in it }
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
                until("Starting episode two should arm its own intro") { intro in it && credits !in it }
                key(KeyEvent.KEYCODE_MENU)
                until("Next should keep the selected series") { it.keys.any { label -> "第02集" in label } }
                app.skips.setAuto(true)
                until("Automatic intro skips without manual hint") { atBody(it) && intro !in it }
                key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
                key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
                delay(2650)
                if ("播放设置" !in labels()) key(KeyEvent.KEYCODE_MENU)
                until("Final episode should continue, without a phantom next episode") {
                    it.keys.any { label -> "第02集" in label } && credits !in it && "下一集" !in it
                }
                scenario.onActivity {
                    val window = it.window
                    window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                    window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
                }
                until("Restarting episode one should skip directly to the main programme") { atBody(it) && intro !in it }
                key(KeyEvent.KEYCODE_MENU)
                until("The first episode should be active") { it.keys.any { s -> "第01集" in s } }
                repeat(2) { key(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) }
                until("Automatic credits should advance and skip the next intro", 5500) {
                    "播放设置" !in it && atBody(it) && credits !in it && intro !in it
                }
                key(KeyEvent.KEYCODE_MENU)
                until("Automatic skip must play episode two") { it.keys.any { s -> "第02集" in s } }
            }
        } finally {
            delay(350)
            app.library.get(show.key)?.let { app.library.forget(it) }
            app.skips.setAuto(original.automatic)
            if (!prefs.allowHttp) {
                app.sources.allowHttp(false)
                withTimeout(3500) { app.sources.state.filterNotNull().first { !it.allowHttp } }
            }
        }
    }

    /** Only for the isolated sample installation. No real film or system clock is changed. */
    @Test fun noticeClockAndEpisodeChangeFollowActualPlayback() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val prefs = app.sources.state.filterNotNull().first()
        assumeTrue(prefs.sites.all { it.api.host == "127.0.0.1" })
        val sample = "http://127.0.0.1:18758/short.mp4"
        val id = UUID.randomUUID().toString()
        val episodes = listOf(Episode("第01集", "$sample?episode=1"), Episode("第02集", "$sample?episode=2"))
        val film = Film("alpha", "样片", id, "播放控件", "2026", "电视剧", lines = listOf(Line("MP4", episodes)))
        val clock = Regex("当前时间 [0-9]{2}:[0-9]{2}")
        fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)
        try {
            if (!prefs.allowHttp) {
                app.sources.allowHttp(true)
                app.sources.state.filterNotNull().first { it.allowHttp }
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var width = 0
                var height = 0
                scenario.onActivity { activity ->
                    width = activity.window.decorView.width
                    height = activity.window.decorView.height
                    ViewModelProvider(activity)[Theater::class.java].play(Choice(film, 0, 0))
                }
                until("First picture should show one top-centred warning") { view ->
                    val r = view[VIDEO_NOTICE] ?: return@until false
                    r.centerX() in width * 4/10..width * 6/10 && r.bottom < height / 4 &&
                        view.keys.none(clock::matches)
                }
                until("Notice should remain when the initial transport bar has gone") {
                    "播放进度" !in it && "退出" !in it && "暂停" !in it && VIDEO_NOTICE in it
                }
                delay(1_000)
                assertTrue("Hold notice for more than one second after the bar", VIDEO_NOTICE in labels())
                until("Notice must fade out on its own", 1_550) { VIDEO_NOTICE !in it }
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                until("One press should show a centred pause glyph, a thin bottom line and clock only") { view ->
                    val r = view.entries.firstOrNull { clock.matches(it.key) }?.value ?: return@until false
                    val icon = view["已暂停"] ?: return@until false
                    val line = view["暂停进度"] ?: return@until false
                    r.left > width * 7/10 && r.right <= width && r.height() < height / 10 && r.bottom < height / 4 &&
                        kotlin.math.abs(icon.centerX() - width / 2) < 3 && kotlin.math.abs(icon.centerY() - height / 2) < 3 &&
                        line.bottom > height * 95/100 && line.height() < height / 80 && line.width() > width * 9/10 &&
                        "播放进度" !in view && "退出" !in view && "播放设置" !in view
                }
                key(KeyEvent.KEYCODE_DPAD_UP)
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
                until("Seeking while paused should update only the faint progress line") {
                    it.keys.any { s -> s.startsWith("00:1") } && "已暂停" in it && "播放进度" !in it
                }
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                until("Down while paused opens the full controls") {
                    "播放设置" in it && "播放" in it && "已暂停" !in it && "暂停进度" !in it
                }
                key(KeyEvent.KEYCODE_BACK)
                until("Back returns to compact pause without priming exit") {
                    "已暂停" in it && "播放设置" !in it && PLAYER_EXIT_HINT !in it
                }
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                until("Confirm resumes directly without showing the controls") {
                    "已暂停" !in it && "暂停进度" !in it && "退出" !in it && it.keys.none(clock::matches)
                }
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                until("Bringing back controls must not issue another notice") { "暂停" in it && VIDEO_NOTICE !in it }
                scenario.onActivity { activity ->
                    val window = activity.window
                    window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                    window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
                }
                until("A new episode must issue its own notice") {
                    VIDEO_NOTICE in it && "播放进度" in it && "退出" !in it
                }
                key(KeyEvent.KEYCODE_MENU)
                until("Options should open the main controls on episode two") {
                    "退出" in it && it.keys.any { label -> "第02集" in label }
                }
                key(KeyEvent.KEYCODE_BACK)
                until("Back hides only the main controls") { "退出" !in it && PLAYER_EXIT_HINT !in it }
                key(KeyEvent.KEYCODE_BACK)
                until("First back on a clean picture should show the exit hint", 1_200) { PLAYER_EXIT_HINT in it }
                delay(1_150)
                assertTrue(PLAYER_EXIT_HINT in labels())
                until("An unconfirmed request should time out", 1_500) { PLAYER_EXIT_HINT !in it }
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
                until("Right displays a mini timeline") { "播放进度" in it }
                key(KeyEvent.KEYCODE_BACK)
                until("Back closes only the mini timeline") { "播放进度" !in it && PLAYER_EXIT_HINT !in it }
                key(KeyEvent.KEYCODE_MEDIA_PAUSE)
                until("System pause also uses the compact view") { "已暂停" in it && "播放" !in it && it.keys.any(clock::matches) }
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                until("Expand the paused controls") { "播放" in it && it.keys.any(clock::matches) }
                key(KeyEvent.KEYCODE_BACK)
                until("Back can also collapse controls without leaving pause") {
                    "播放进度" !in it && "退出" !in it && PLAYER_EXIT_HINT !in it && it.keys.any(clock::matches)
                }
                key(KeyEvent.KEYCODE_BACK)
                until("Another back after timeout starts a fresh confirmation", 1_200) { PLAYER_EXIT_HINT in it }
                key(KeyEvent.KEYCODE_BACK)
                until("Two presses must return to home without opening the app exit dialog") {
                    "首页" in it && "确定退出弧光？" !in it && PLAYER_EXIT_HINT !in it
                }
            }
        } finally {
            delay(400)
            app.library.get(film.key)?.let { app.library.forget(it) }
            if (!prefs.allowHttp) {
                app.sources.allowHttp(false)
                withTimeout(3500) { app.sources.state.filterNotNull().first { !it.allowHttp } }
            }
        }
    }
}

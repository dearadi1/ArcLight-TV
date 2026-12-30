package tv.arclight.ui

import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.download.WatchedFolder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class HomeExitInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)

    private fun expect(label: String, focused: Boolean? = null) {
        // Compose exposes a TV tile's focus and its label on separate nodes.
        fun matches(node: AccessibilityNodeInfo, insideFocus: Boolean = false): Boolean {
            if (!node.refresh()) return false
            val active = insideFocus || node.isFocused
            if ((focused == null || focused == active) &&
                (node.contentDescription?.toString() == label || node.text?.toString() == label)) return true
            return (0 until node.childCount).any { i -> node.getChild(i)?.let { matches(it, active) } == true }
        }
        val deadline = SystemClock.elapsedRealtime() + 6000
        do {
            if (instrumentation.uiAutomation.activeRoot()?.let { matches(it) } == true) return
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)
        fail("Missing control $label (focused=$focused)")
    }

    private fun requireTv() {
        val config = instrumentation.targetContext.resources.configuration
        org.junit.Assume.assumeTrue(config.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            (config.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH ||
                config.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION))
    }

    @Test fun rapidTabChangesKeepTheLastDestinationFocused() {
        requireTv()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            expect("首页")
            key(KeyEvent.KEYCODE_DPAD_UP)
            key(KeyEvent.KEYCODE_TV_CONTENTS_MENU)
            expect("首页", focused = true)
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            fun move(code: Int, destination: Page) {
                instrumentation.runOnMainSync {
                    activity.window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    activity.window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                    assertEquals(destination, ViewModelProvider(activity)[Theater::class.java].page)
                }
                SystemClock.sleep(65)
            }
            listOf(Page.SEARCH, Page.LIBRARY, Page.SAVED, Page.SITES).forEach {
                move(KeyEvent.KEYCODE_DPAD_RIGHT, it)
            }
            move(KeyEvent.KEYCODE_DPAD_LEFT, Page.SAVED)
            expect("离线下载")
            expect("下载", focused = true)
            move(KeyEvent.KEYCODE_DPAD_LEFT, Page.LIBRARY)
            expect("我的收藏")
            expect("片库", focused = true)
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            key(KeyEvent.KEYCODE_TV_CONTENTS_MENU)
            expect("片库", focused = true)
        }
    }

    private fun heldArrow(code: Int, repeats: Int) {
        val start = SystemClock.uptimeMillis()
        for (repeat in 0..repeats) {
            instrumentation.sendKeySync(KeyEvent(start, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, repeat))
            SystemClock.sleep(40)
        }
        instrumentation.sendKeySync(KeyEvent(start, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
    }

    @Test fun singleAndHeldArrowsCanReverseWithOrWithoutMotion() = runBlocking<Unit> {
        requireTv()
        val store = (instrumentation.targetContext.applicationContext as ArcLightApp).sources
        val settings = store.state.filterNotNull()
        val original = settings.first().reducedMotion
        suspend fun changeMotion(reduced: Boolean) {
            store.reducedMotion(reduced)
            withTimeout(5_000) { settings.first { it.reducedMotion == reduced } }
        }
        try {
            for (reduced in listOf(false, true)) {
                changeMotion(reduced)
                ActivityScenario.launch(MainActivity::class.java).use {
                    expect("首页")
                    key(KeyEvent.KEYCODE_DPAD_UP)
                    key(KeyEvent.KEYCODE_TV_CONTENTS_MENU)
                    expect("首页", focused = true)
                    key(KeyEvent.KEYCODE_DPAD_RIGHT)
                    expect("搜索", focused = true)
                    heldArrow(KeyEvent.KEYCODE_DPAD_RIGHT, 2)
                    heldArrow(KeyEvent.KEYCODE_DPAD_LEFT, 1)
                    expect("片库", focused = true)
                    expect("我的收藏")
                    heldArrow(KeyEvent.KEYCODE_DPAD_LEFT, 1)
                    expect("首页", focused = true)
                }
            }
        } finally {
            changeMotion(original)
        }
    }

    @Test fun backAndCancelKeepHomeFocusAndBackgroundingDiscardsTheChoice() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            expect("首页")
            key(KeyEvent.KEYCODE_DPAD_UP) // Skip any remaining launch animation.
            key(KeyEvent.KEYCODE_TV_CONTENTS_MENU)
            expect("首页", focused = true)
            key(KeyEvent.KEYCODE_BACK)
            expect("确定退出弧光？")
            expect("取消", focused = true)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            expect("首页", focused = true)
            key(KeyEvent.KEYCODE_BACK)
            expect("取消", focused = true)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            expect("退出", focused = true)
            key(KeyEvent.KEYCODE_BACK)
            expect("首页", focused = true)
            key(KeyEvent.KEYCODE_BACK)
            expect("取消", focused = true)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            expect("退出", focused = true)
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            expect("首页", focused = true)
            key(KeyEvent.KEYCODE_BACK)
            expect("取消", focused = true)
            key(KeyEvent.KEYCODE_BACK)
            expect("首页", focused = true)
        }
    }

    @Test fun openingExitAfterTouchOnlyHighlightsCancelOnRemoteScreens() {
        val config = instrumentation.targetContext.resources.configuration
        val remote = config.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH ||
            config.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            expect("首页")
            key(KeyEvent.KEYCODE_DPAD_UP)
            // Nougat may still own the top edge while the system bars are hiding.
            // Touch the artwork inside the activity, away from the tabs and cards.
            val bounds = Rect()
            scenario.onActivity { it.window.decorView.getWindowVisibleDisplayFrame(bounds) }
            assertFalse(bounds.isEmpty)
            val x = bounds.left + bounds.width() * .84f
            val y = bounds.top + bounds.height() * .26f
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
            }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            expect("确定退出弧光？")
            SystemClock.sleep(350)
            expect("取消", focused = remote)
            expect("退出", focused = false)
            key(KeyEvent.KEYCODE_BACK)
            expect("首页")
        }
    }

    @Test fun completedFolderShowsExactWarningAndOnlyConfirmsOnceWithReducedMotion() {
        val exits = AtomicInteger()
        val cancellations = AtomicInteger()
        val sample = WatchedFolder("fixture", "湖畔来信", mapOf("first" to 1L, "second" to 2L))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Start in directional mode even on a tablet with a touch screen.
            key(KeyEvent.KEYCODE_DPAD_UP)
            key(KeyEvent.KEYCODE_TV_CONTENTS_MENU)
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalMotion provides false) {
                        HomeExitDialog(listOf(sample), resolving = true, downloading = true,
                            onCancel = { cancellations.incrementAndGet() }) { exits.incrementAndGet() }
                    }
                }
            }
            expect("《湖畔来信》已看完，将删除 2 项本地下载。")
            expect("未加入队列的剧集将停止解析，已加入的下载会继续。")
            expect("取消", focused = true)
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            expect("取消", focused = true)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            expect("退出并删除", focused = true)
            key(KeyEvent.KEYCODE_DPAD_UP)
            expect("退出并删除", focused = true)
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            expect("取消", focused = true)
            assertEquals(0, exits.get())
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            expect("退出并删除", focused = true)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            expect("正在退出", focused = true)
            key(KeyEvent.KEYCODE_BACK)
            instrumentation.waitForIdleSync()
            assertEquals(1, exits.get())
            assertEquals(0, cancellations.get())
        }
    }
}

package me.dearadi.yingjian.ui

import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.dearadi.yingjian.MainActivity
import me.dearadi.yingjian.download.WatchedFolder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class HomeExitInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun key(code: Int) = instrumentation.sendKeyDownUpSync(code)

    private fun expect(label: String, focused: Boolean = false) {
        // Compose exposes a TV tile's focus and its label on separate nodes.
        fun matches(node: AccessibilityNodeInfo, insideFocus: Boolean = false): Boolean {
            if (!node.refresh()) return false
            val active = insideFocus || node.isFocused
            if ((!focused || active) &&
                (node.contentDescription?.toString() == label || node.text?.toString() == label)) return true
            return (0 until node.childCount).any { i -> node.getChild(i)?.let { matches(it, active) } == true }
        }
        val deadline = SystemClock.elapsedRealtime() + 6000
        do {
            if (instrumentation.uiAutomation.rootInActiveWindow?.let { matches(it) } == true) return
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)
        fail("Missing control $label (focused=$focused)")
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

    @Test fun completedFolderShowsExactWarningAndOnlyConfirmsOnceWithReducedMotion() {
        val exits = AtomicInteger()
        val cancellations = AtomicInteger()
        val sample = WatchedFolder("fixture", "湖畔来信", mapOf("first" to 1L, "second" to 2L))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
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

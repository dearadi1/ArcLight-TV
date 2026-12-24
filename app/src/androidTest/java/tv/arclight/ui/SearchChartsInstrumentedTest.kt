package tv.arclight.ui

import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.MainActivity
import tv.arclight.data.Chart
import tv.arclight.data.ChartRow
import tv.arclight.data.Subject
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class SearchChartsInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun expect(label: String, focused: Boolean = false) {
        fun matches(node: AccessibilityNodeInfo, parentFocused: Boolean = false): Boolean {
            val active = parentFocused || node.isFocused
            if ((!focused || active) && (node.text?.toString() == label ||
                    node.contentDescription?.toString() == label)) return true
            return (0 until node.childCount).any { node.getChild(it)?.let { child -> matches(child, active) } == true }
        }
        val deadline = SystemClock.elapsedRealtime() + 5000
        do {
            if (instrumentation.uiAutomation.activeRoot()?.let { matches(it) } == true) return
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)
        fail("Missing $label (focused=$focused)")
    }

    @Test fun wideLayoutUsesVerticalChartNavigation() = selectSeries(960, 540, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)

    @Test fun narrowLayoutUsesHorizontalChartNavigation() = selectSeries(320, 520, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN)

    private fun selectSeries(width: Int, height: Int, nextChart: Int, enterGrid: Int) {
        val movie = Subject("1", "测试电影", "8.5", false)
        val series = Subject("2", "测试剧集", "", true)
        val rows = listOf(ChartRow(Chart.SERIES, listOf(series)), ChartRow(Chart.MOVIES, listOf(movie)))
        val opened = AtomicReference<Subject>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalTabs provides remember { TabNavigation() },
                        LocalLayout provides WindowLayout(width.dp, height.dp), LocalMotion provides false) {
                        RemoteInput(force = true)
                        Column(Modifier.size(LocalLayout.current.contentWidth, 420.dp)) {
                            Action("搜索", modifier = Modifier.focusRequester(rememberInitialFocus())) {}
                            SearchCharts(rows, false, 2, { null }, opened::set)
                        }
                    }
                }
            }
            expect("测试电影")
            expect("搜索", true)
            fun press(key: Int) = instrumentation.sendKeyDownUpSync(key)
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            expect("热门电影", true)
            press(nextChart)
            expect("热门剧集", true)
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            expect("测试剧集")
            press(enterGrid)
            expect("测试剧集", true)
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            instrumentation.waitForIdleSync()
            assertEquals(series, opened.get())
        }
    }
}

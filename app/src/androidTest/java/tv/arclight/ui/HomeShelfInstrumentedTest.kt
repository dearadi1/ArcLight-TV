package tv.arclight.ui

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.MainActivity
import tv.arclight.Theater
import tv.arclight.data.Bookmark
import tv.arclight.data.Settings
import tv.arclight.data.Site

@RunWith(AndroidJUnit4::class)
class HomeShelfInstrumentedTest {
    @Test fun consecutiveArrowsVisitEveryCardAcrossTheViewportAndStopAtBothEnds() {
        val source = Site("sample", "样片", "https://127.0.0.1/".toHttpUrl())
        val settings = Settings(sites = listOf(source), reducedMotion = true)
        val rows = List(12) { i ->
            Bookmark("item-$i", source.key, source.name, "$i", "测试 $i", "", "", "",
                updated = 1, position = 1000, duration = 60_000)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: Theater
            scenario.onActivity { activity ->
                vm = ViewModelProvider(activity)[Theater::class.java]
                vm.homeSelection = ""
                activity.setContent {
                    val scope = rememberCoroutineScope()
                    val travel = remember { Travel() }
                    val layout = WindowLayout(320.dp, 280.dp) // Three full cards fit.
                    CompositionLocalProvider(
                        LocalTabs provides remember { TabNavigation() },
                        LocalCardMenu provides remember { CardMenuState(scope) },
                        LocalLayout provides layout, LocalMotion provides false, LocalTravel provides travel,
                    ) {
                        RemoteInput(force = true)
                        Box(Modifier.size(layout.width, layout.height).trackTravel(travel)) {
                            Home(vm, settings, rows, emptyList(), opening = false)
                        }
                    }
                }
            }
            val deadline = SystemClock.uptimeMillis() + 5000
            var ready = false
            while (!ready && SystemClock.uptimeMillis() < deadline) {
                scenario.onActivity { ready = vm.homeSelection == "继续观看item-0" }
                if (!ready) SystemClock.sleep(40)
            }
            assertTrue("The first card must have focus", ready)
            // Deliver bursts on the same main-thread turn. Waiting for a frame
            // between presses would hide stale spatial bounds during a scroll.
            fun burst(key: Int, range: List<Int>) = scenario.onActivity { activity ->
                for (index in range) {
                    activity.window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                    activity.window.superDispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                    assertEquals("继续观看item-$index", vm.homeSelection)
                }
            }
            burst(KeyEvent.KEYCODE_DPAD_LEFT, listOf(0))
            burst(KeyEvent.KEYCODE_DPAD_RIGHT, (1..11).toList() + 11)
            burst(KeyEvent.KEYCODE_DPAD_LEFT, (10 downTo 0).toList() + 0)
        }
    }
}

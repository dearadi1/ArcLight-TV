package tv.arclight.ui

import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.MainActivity

@RunWith(AndroidJUnit4::class)
class LaunchArtworkInstrumentedTest {
    private fun waitForFrame(scenario: ActivityScenario<MainActivity>, condition: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 6_000L
        var observed = false
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity { observed = condition(it) }
            if (observed) return
            SystemClock.sleep(20)
        }
        fail("未在限定时间内看到预期开场画面")
    }

    @Test fun slowLayoutHoldsTheLogoBeforeRevealAndStillReachesTheHeader() {
        val intro = LaunchIntro().apply { active = true }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        if (intro.active) LaunchArtwork(intro, Modifier.matchParentSize())
                    }
                }
            }
            waitForFrame(scenario) { it.hasWindowFocus() }
            scenario.onActivity { intro.prepareHome = true }
            // 顶栏落点尚未测出，即使超过原来的展开时长也不能推进动画。
            SystemClock.sleep(1_050)
            scenario.onActivity {
                assertTrue(intro.active)
                assertFalse(intro.playing)
                assertEquals(LaunchPose(), intro.pose)
                intro.target = Rect(32f, 18f, 129f, 50f)
            }
            waitForFrame(scenario) { intro.playing && !intro.homeVisible }
            waitForFrame(scenario) { intro.pose.speed > 0f && intro.homeAlpha in 0.01f..0.99f }
            waitForFrame(scenario) { !intro.active }
            assertEquals(1f, intro.homeAlpha)
            assertEquals(0f, intro.pose.speed)
        }
    }
}

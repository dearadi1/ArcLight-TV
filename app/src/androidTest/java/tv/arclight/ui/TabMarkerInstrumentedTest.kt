package tv.arclight.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.MainActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class TabMarkerInstrumentedTest {
    // 只取选中条右侧的文字区，排除左侧图标和圆角外的深色背景。
    private fun hasLabel(screen: Bitmap, bounds: Rect): Boolean {
        val left = bounds.center.x.toInt()
        val right = (left + bounds.width * .32f).toInt()
        val top = (bounds.top + bounds.height * .1f).toInt()
        val bottom = (bounds.bottom - bounds.height * .1f).toInt()
        var ink = 0
        var paper = 0
        for (y in top until bottom) for (x in left until right) {
            val red = Color.red(screen.getPixel(x, y))
            if (red < 180) ink++
            if (red > 220) paper++
        }
        val area = (right - left) * (bottom - top)
        return ink > area * .03f && paper > area * .4f
    }

    @Test fun everyHalfwayFrameStillHasContrastingText() {
        val positions = listOf(0f, .5f, 1.5f, 2.5f, 3.5f, 4f)
        val cells = Array(positions.size) { Rect.Zero }
        val placed = CountDownLatch(positions.size)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    Box(Modifier.fillMaxSize().background(Night), contentAlignment = Alignment.Center) {
                        Column {
                            positions.forEachIndexed { index, position ->
                                val marker = Modifier.size(90.dp, 38.dp).clip(Pill).background(Ink)
                                    .onGloballyPositioned {
                                        if (cells[index].isEmpty) {
                                            cells[index] = it.boundsInWindow()
                                            placed.countDown()
                                        }
                                    }
                                TvTabMarker(marker, remember { mutableFloatStateOf(position) }, 39.dp,
                                    focused = true, source = remember { MutableInteractionSource() })
                            }
                        }
                    }
                }
            }
            assertTrue(placed.await(5, TimeUnit.SECONDS))
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val deadline = SystemClock.uptimeMillis() + 4_000
            do {
                automation.takeScreenshot()?.let { screen ->
                    try {
                        if (cells.all { hasLabel(screen, it) }) return
                    } finally {
                        screen.recycle()
                    }
                }
                SystemClock.sleep(60)
            } while (SystemClock.uptimeMillis() < deadline)
            throw AssertionError("选中条移动过程中出现空白文字区")
        }
    }
}

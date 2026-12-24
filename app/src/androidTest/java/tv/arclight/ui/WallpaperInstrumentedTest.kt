package tv.arclight.ui

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.R
import tv.arclight.data.Wallpaper
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class WallpaperInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun eachWindowPicksADecodableMatchingWallpaperAndThumbnail() {
        val resources = instrumentation.targetContext.resources
        val windows = listOf(IntSize(1080, 2400), IntSize(1536, 2048), IntSize(1920, 1080), IntSize(2560, 1080))
        val ids = mutableSetOf<Int>()
        for (window in windows) {
            val expected = wallpaperFormat(window.width, window.height)
            for (theme in Wallpaper.entries.filterNot { it == Wallpaper.DEVICE }) {
                val pair = theme.sceneImage(window)
                val name = resources.getResourceEntryName(pair.full)
                assertTrue(name, name == "topic_${theme.id}" || name.startsWith("topic_${theme.id}_"))
                assertEquals(name.replaceFirst("topic_", "thumb_"), resources.getResourceEntryName(pair.thumb))
                for (id in listOf(pair.full, pair.thumb)) {
                    assertTrue("Reused bitmap for $theme and $expected", ids.add(id))
                    // Exercise the actual WebP decoder without holding a large image on a small heap.
                    val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                    val bitmap = requireNotNull(BitmapFactory.decodeResource(resources, id, options)) { name }
                    try {
                        assertEquals(name, expected, wallpaperFormat(bitmap.width, bitmap.height))
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    private fun focusOn(name: String) {
        // Compose may put the label on a descendant of the clickable tile.
        fun matches(node: AccessibilityNodeInfo, inside: Boolean = false): Boolean {
            if (!node.refresh()) return false
            val focused = inside || node.isFocused
            // The row also contains the current name as plain text. Wait for
            // the preview tile's content description in the new window.
            if (focused && (node.contentDescription?.toString() == name ||
                    name == "默认背景" && node.text?.toString() == name)) return true
            return (0 until node.childCount).any { i ->
                node.getChild(i)?.let { matches(it, focused) } == true
            }
        }
        val deadline = SystemClock.elapsedRealtime() + 4000
        while (SystemClock.elapsedRealtime() < deadline) {
            val root = instrumentation.uiAutomation.activeRoot()
            if (root != null && matches(root)) return
            SystemClock.sleep(50)
        }
        fail("Wallpaper did not receive focus: $name")
    }

    @Test fun previewCanBeDiscardedAndConfirmChoosesOnlyTheFocusedImage() {
        val open = mutableStateOf(false)
        val saved = AtomicReference<Wallpaper?>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    // The preceding touch scenarios can leave a hybrid AVD in touch mode.
                    RemoteInput(force = true)
                    Box(Modifier.focusRequester(rememberInitialFocus())) {
                        WallpaperSetting(Wallpaper.FOREST) { open.value = true }
                    }
                    if (open.value) WallpaperPicker(Wallpaper.FOREST, { open.value = false }) {
                        saved.set(it)
                        open.value = false
                    }
                }
            }
            focusOn("默认背景")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            focusOn("林间列车")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            focusOn("山间云海")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            focusOn("雨夜窗边")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            focusOn("从设备选择")
            assertNull(saved.get())
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            focusOn("默认背景")
            assertFalse(open.value)
            assertNull(saved.get())
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            focusOn("林间列车")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT)
            focusOn("星际晨光")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            focusOn("默认背景")
            assertEquals(Wallpaper.ORBIT, saved.get())
        }
    }

    @Test fun savingTheWallpaperLeavesAllOtherPreferencesAlone() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val source = (instrumentation.targetContext.applicationContext as ArcLightApp).sources
        val before = source.state.filterNotNull().first()
        assumeTrue(before.sites.all { it.api.host == "127.0.0.1" } && before.wallpaper != Wallpaper.DEVICE)
        suspend fun switchTo(choice: Wallpaper) {
            source.wallpaper(choice)
            val after = withTimeout(3500) { source.state.filterNotNull().first { it.wallpaper == choice } }
            assertEquals(before.copy(wallpaper = choice), after)
        }
        try {
            for (choice in Wallpaper.entries.filterNot { it == Wallpaper.DEVICE }) switchTo(choice)
        } finally {
            switchTo(before.wallpaper)
        }
    }

    @Test fun deviceImageIsCopiedReplacedAndKeptOnDecodeFailure() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val source = app.sources.state.filterNotNull()
        val before = source.first()
        assumeTrue(before.sites.all { it.api.host == "127.0.0.1" } && before.wallpaper != Wallpaper.DEVICE)
        val wallpapers = app.wallpaper
        assertNull(wallpapers.file("../image-invalid.img"))
        try {
            wallpapers.choose(Wallpaper.DEVICE) { app.resources.openRawResource(R.drawable.topic_forest) }
            val first = withTimeout(4000) { source.first { it.wallpaper == Wallpaper.DEVICE } }
            val file = requireNotNull(wallpapers.file(first.wallpaperFile))
            assertTrue(file.isFile)
            assertEquals(before.copy(wallpaper = Wallpaper.DEVICE, wallpaperFile = file.name), first)
            val failed = runCatching { wallpapers.choose(Wallpaper.DEVICE) { "bad image".byteInputStream() } }
            assertTrue(failed.isFailure)
            assertEquals(first, source.first())
            assertTrue(file.isFile)
            wallpapers.choose(Wallpaper.DEVICE) { app.resources.openRawResource(R.drawable.topic_dawn) }
            val replaced = withTimeout(4000) { source.first { it.wallpaperFile != first.wallpaperFile } }
            assertFalse(file.exists())
            assertTrue(requireNotNull(wallpapers.file(replaced.wallpaperFile)).isFile)
        } finally {
            wallpapers.choose(before.wallpaper)
            assertEquals(before, withTimeout(4000) { source.first { it.wallpaper == before.wallpaper } })
        }
    }
}

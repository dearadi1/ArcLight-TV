package tv.arclight.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.Window
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.asImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import kotlinx.coroutines.CompletableDeferred
import tv.arclight.MainActivity
import tv.arclight.data.ArtSize
import tv.arclight.data.Film
import tv.arclight.data.Stills
import tv.arclight.data.Wallpaper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The actual renderer and its frame clock, with controlled local images and no HTTP requests. */
@RunWith(AndroidJUnit4::class)
class BackdropInstrumentedTest {
    private val handler = Handler(Looper.getMainLooper())
    private val film = Film("test", "样片", "test", "测试", poster = "https://source.invalid/card.jpg")
    private fun art(name: String) = CinemaArt.Found(Stills("https://p0.pipi.cn/fixtures/$name.jpg", ""))

    private fun pixel(window: Window, horizontal: Int = 90): Int {
        val x = window.decorView.width * horizontal / 100
        val y = window.decorView.height / 3
        if (android.os.Build.VERSION.SDK_INT < 26) {
            // PixelCopy's Window overload was added in O. The test activity is immersive.
            val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            return try { screen.getPixel(x, y) } finally { screen.recycle() }
        }
        val image = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var status = -1
        PixelCopy.request(window, Rect(x, y, x + 2, y + 2), image,
            { status = it; done.countDown() }, handler)
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(PixelCopy.SUCCESS, status)
        return image.getPixel(0, 0)
    }

    private fun until(window: Window, horizontal: Int = 90, accept: (Int) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 4500
        while (SystemClock.elapsedRealtime() < deadline) {
            if (accept(pixel(window, horizontal))) return
            SystemClock.sleep(12)
        }
        fail("Expected frame did not arrive")
    }

    @Test fun pendingThenSlowDecodeHoldsPreviousBeforeBlending() = render(ArtSize(1280, 720), true)
    @Test fun uhdReducedMotionHoldsPreviousAndSkipsTheFade() = render(ArtSize(3840, 2160), false)

    @OptIn(DelicateCoilApi::class)
    @Test fun browsingStartsOnTheLampAndHoldsItUntilARealImageCanFadeIn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = SingletonImageLoader.get(context)
        val ready = CompletableDeferred<Unit>()
        val started = CountDownLatch(1)
        val failed = CountDownLatch(1)
        val covers = AtomicInteger()
        val loader = ImageLoader.Builder(context).components {
            add(Interceptor { chain ->
                val model = chain.request.data.toString()
                if (model == film.poster) covers.incrementAndGet()
                if ("unavailable.jpg" in model || model == film.poster) {
                    if ("unavailable.jpg" in model) failed.countDown()
                    return@Interceptor ErrorResult(null, chain.request, java.io.IOException("fixture"))
                }
                if ("blue.jpg" !in model) return@Interceptor chain.proceed()
                started.countDown()
                ready.await()
                val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
                SuccessResult(bitmap.asImage(), chain.request, DataSource.MEMORY)
            })
        }.build()
        val size = mutableStateOf<ArtSize?>(null)
        val lookup = mutableStateOf<CinemaArt>(CinemaArt.Pending)
        try {
            SingletonImageLoader.setUnsafe(loader)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var window: Window
                scenario.onActivity { activity ->
                    window = activity.window
                    activity.setContent {
                        CompositionLocalProvider(LocalArtSize provides size.value) {
                            Box(Modifier.fillMaxSize()) {
                                WallpaperSurface(Wallpaper.CINEMA, Modifier.matchParentSize())
                                Backdrop(film, Modifier.matchParentSize(), art = lookup.value)
                            }
                        }
                    }
                }
                // Sample the amber beam while even the output dimensions are unavailable.
                val beam = 72
                until(window, beam) { Color.red(it) > 140 && Color.red(it) > Color.blue(it) + 35 }
                SystemClock.sleep(400)
                val lamp = pixel(window, beam)
                scenario.onActivity { size.value = ArtSize(1280, 720) }
                repeat(4) { SystemClock.sleep(60); assertEquals(lamp, pixel(window, beam)) }
                scenario.onActivity { lookup.value = art("blue") }
                assertTrue(started.await(3, TimeUnit.SECONDS))
                repeat(5) { SystemClock.sleep(80); assertEquals(lamp, pixel(window, beam)) }
                assertEquals(1L, failed.count)
                ready.complete(Unit)
                var blended = false
                until(window, beam) {
                    if (Color.red(it) > 20 && Color.blue(it) > Color.blue(lamp) + 10) blended = true
                    Color.blue(it) > 235 && Color.red(it) < 5
                }
                assertTrue(blended)
                scenario.onActivity { lookup.value = art("unavailable") }
                assertTrue(failed.await(3, TimeUnit.SECONDS))
                until(window, beam) { it == lamp }
                scenario.onActivity { lookup.value = CinemaArt.Missing }
                SystemClock.sleep(460)
                assertEquals(lamp, pixel(window, beam))
                assertEquals(0, covers.get())
            }
        } finally {
            ready.complete(Unit)
            SingletonImageLoader.setUnsafe(original)
            loader.shutdown()
        }
    }

    @OptIn(DelicateCoilApi::class)
    private fun render(size: ArtSize, motion: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = SingletonImageLoader.get(context)
        val next = CompletableDeferred<Unit>()
        val started = CountDownLatch(1)
        val cover = CountDownLatch(1)
        val reads = AtomicInteger()
        val loader = ImageLoader.Builder(context).components {
            add(Interceptor { chain ->
                val model = chain.request.data.toString()
                val color = when {
                    "red.jpg" in model -> { reads.incrementAndGet(); Color.RED }
                    "blue.jpg" in model -> {
                        started.countDown()
                        next.await()
                        Color.BLUE
                    }
                    model == film.poster -> { cover.countDown(); Color.GREEN }
                    else -> Color.GRAY
                }
                val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                SuccessResult(bitmap.asImage(), chain.request, DataSource.MEMORY)
            })
        }.build()
        val state = mutableStateOf<CinemaArt>(art("red"))
        try {
            SingletonImageLoader.setUnsafe(loader)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var window: Window
                scenario.onActivity { activity ->
                    window = activity.window
                    activity.setContent {
                        CompositionLocalProvider(LocalArtSize provides size, LocalMotion provides motion) {
                            Backdrop(film, Modifier.fillMaxSize(), art = state.value, home = true)
                        }
                    }
                }
                until(window) { Color.red(it) > 245 && Color.green(it) < 5 }
                // On Nougat the screenshot includes the system's activity transition,
                // which can still brighten the first sample even with app motion disabled.
                if (motion || android.os.Build.VERSION.SDK_INT < 26) SystemClock.sleep(400)
                val before = pixel(window)
                scenario.onActivity { state.value = CinemaArt.Pending }
                repeat(6) { SystemClock.sleep(105); assertEquals(before, pixel(window)) }
                scenario.onActivity { state.value = art("blue") }
                assertTrue(started.await(4, TimeUnit.SECONDS))
                repeat(5) { SystemClock.sleep(105); assertEquals(before, pixel(window)) }
                next.complete(Unit)
                var blended = false
                until(window) { color ->
                    assertTrue(Color.green(color) < 6)
                    if (Color.red(color) > 5 && Color.blue(color) > 5) blended = true
                    Color.blue(color) > 248
                }
                assertEquals(motion, blended)
                if (size.width <= 1920) {
                    scenario.onActivity { state.value = art("red") }
                    until(window) { it == before }
                    assertEquals(1, reads.get())
                }
                assertEquals(1L, cover.count)
            }
        } finally {
            next.complete(Unit)
            SingletonImageLoader.setUnsafe(original)
            loader.shutdown()
        }
    }
}

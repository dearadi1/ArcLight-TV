package tv.arclight.ui

import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.ArcLightApp
import tv.arclight.MainActivity
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CollectionInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val base = "http://127.0.0.1:18758"

    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 8_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < end) { "Missing $label" }
            SystemClock.sleep(60)
        }
    }

    private fun control(label: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo, parent: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
            val button = if (node.isClickable) node else parent
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return button ?: node
            for (i in 0 until node.childCount) node.getChild(i)?.let { find(it, button) }?.let { return it }
            return null
        }
        return instrumentation.uiAutomation.activeRoot()?.let { find(it) }
    }

    private fun click(label: String) = await(label) {
        control(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun checkHistoryMenu(label: String) {
        await("card focus") {
            val card = control(label)
            card?.isFocused == true || card?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true
        }
        val down = SystemClock.uptimeMillis()
        val center = KeyEvent.KEYCODE_DPAD_CENTER
        instrumentation.sendKeySync(KeyEvent(down, down, KeyEvent.ACTION_DOWN, center, 0))
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 80L)
        instrumentation.sendKeySync(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, center, 0))
        await("history menu") { control("取消收藏") != null && control("删除观看记录") != null }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await("retained focus") { control("删除观看记录") == null && control(label)?.isFocused == true }
    }

    @Test fun favoritesAndHistoryResumeTheSavedEpisodeButFinishedAndNewTitlesOpenDetails() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = instrumentation.targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" } && !original.canUndo)
        assumeTrue(app.library.all().first().isEmpty())
        val offline = withContext(Dispatchers.Main) { app.offline.apply { refresh() } }
        assumeTrue(withTimeout(5_000) { offline.snapshot().isEmpty() })
        val source = app.network.importFrom("$base/sources.json", true)
        val site = source.sites.first().copy(key = UUID.randomUUID().toString())
        val saved = Subject("1234567", "湖畔来信", "", true, "2026").asFavorite()
        val lake = Film(site.key, site.name, "short", saved.title, "2026", "电视剧")
        val star = Film(site.key, site.name, "fileplay", "星轨回声", "2026", "电影")
        val fresh = Film(site.key, site.name, "markers", "潮汐放映室", "2026", "电视剧",
            poster = "$base/posters/rain.webp")
        try {
            app.sources.replace(source.copy(sites = listOf(site)), true)
            withTimeout(5_000) { app.sources.state.filterNotNull().first { it.active.firstOrNull()?.key == site.key } }
            val episode = Choice(app.network.details(lake).copy(poster = "$base/posters/forest.webp"), 0, 1)
            val movie = Choice(app.network.details(star).copy(poster = "$base/posters/orbit.webp"), 0, 0)
            for (film in listOf(saved, fresh, star)) assertTrue(app.library.setFavorite(film, true))
            app.library.progress(episode, 12_000, 48_000, 2)
            app.library.progress(movie, 939_000, 940_000, 1)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: Theater
                await("home") { control("首页") != null }
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
                scenario.onActivity {
                    vm = ViewModelProvider(it)[Theater::class.java]
                    vm.open(Page.LIBRARY)
                }
                await("favorite watch state") {
                    control("第02集") != null && control("00:12") != null && control("已看完") != null
                }
                fun detail(film: Film) {
                    click(film.title)
                    await("details for ${film.title}") { vm.page == Page.DETAIL && vm.detail?.film?.key == film.key }
                    assertNull(vm.viewing)
                    scenario.onActivity { vm.back() }
                    await("library") { control("我的收藏") != null && vm.page == Page.LIBRARY }
                }
                detail(fresh)
                detail(star)
                fun resume(from: Film, position: Long) {
                    if (from == lake) instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                    else click(lake.title)
                    await("player") { vm.page == Page.PLAYER }
                    scenario.onActivity {
                        val playback = checkNotNull(vm.viewing)
                        assertEquals(lake.key, playback.choice.film.key)
                        assertEquals(1, playback.choice.index)
                        assertEquals(position, playback.position)
                        assertEquals(from.key, vm.restoredCollection)
                        vm.leavePlayer()
                        assertEquals(Page.DETAIL, vm.page)
                        vm.back()
                        assertEquals(Page.LIBRARY, vm.page)
                    }
                }
                resume(saved, 12_000L)
                click("观看历史")
                await("history watch state") { control("清空历史") != null && control("第02集") != null }
                checkHistoryMenu(lake.title)
                // The first playback may have advanced before the player closed.
                val latest = checkNotNull(app.library.get(lake.key)).position
                assertTrue(latest >= 12_000L)
                await("latest progress") { control(duration(latest)) != null }
                resume(lake, latest)
            }
        } finally {
            for (film in listOf(lake, saved, star, fresh)) {
                app.library.get(film.key)?.let { app.library.forget(it) }
                app.library.setFavorite(film, false)
            }
            if (app.sources.state.filterNotNull().first().canUndo) app.sources.undo()
        }
    }
}

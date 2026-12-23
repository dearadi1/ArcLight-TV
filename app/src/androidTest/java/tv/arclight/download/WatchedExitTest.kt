package tv.arclight.download

import android.net.Uri
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tv.arclight.ArcLightApp
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Only runs with the loopback fixture in an empty test environment. */
@RunWith(AndroidJUnit4::class)
class WatchedExitTest {
    @Test fun exitRevalidatesTheEntireFolderAndLeavesOtherCopiesAlone() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ArcLightApp
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(original.sites.all { it.api.host == "127.0.0.1" })
        val main = Dispatchers.Main
        val store = withContext(main) { app.offline.apply { reopen() } }
        assumeTrue(withTimeout(5000) { store.snapshot() }.isEmpty())
        val first = OfflineMeta(UUID.randomUUID().toString(), "样片", "a", "春海", "2026", "MP4", "第01集", Quality())
        val second = first.copy(label = "第02集")
        val other = first.copy(id = "b", year = "2012")
        val extra = first.copy(label = "第03集")
        val requests = listOf(first, second, other, extra).mapIndexed { i, meta ->
            val url = Uri.parse("http://127.0.0.1:18758/short.mp4?fixture=exit$i")
            DownloadRequest.Builder(meta.downloadId, url).setData(meta.toBytes()).build()
        }
        suspend fun complete(count: Int) = withTimeout(15_000) {
            store.entries.first { rows -> rows.size == count && rows.all { it.completed } }
        }
        suspend fun setting(enabled: Boolean) {
            app.sources.removeWatchedOnExit(enabled)
            app.sources.state.filterNotNull().first { it.removeWatchedOnExit == enabled }
        }
        try {
            if (!original.allowHttp) {
                app.sources.allowHttp(true)
                app.sources.state.filterNotNull().first { it.allowHttp }
            }
            setting(true)
            withContext(main) { requests.take(3).forEach { store.manager.addDownload(it) } }
            val rows = complete(3)
            val one = rows.single { it.meta == first }
            val two = rows.single { it.meta == second }
            val plan = withContext(main) {
                assertTrue(store.exitFolders().isEmpty())
                store.setFinished(two, true)
                assertTrue(store.exitFolders().isEmpty())
                store.setFinished(one, true)
                val candidate = store.exitFolders()
                assertEquals(2, candidate.single().copies.size)
                store.setFinished(one, false)
                store.removeFinished(candidate)
                assertTrue(store.exitFolders().isEmpty())
                store.setFinished(one, true)
                store.exitFolders()
            }
            setting(false)
            withContext(main) {
                assertTrue(store.exitFolders().isEmpty())
                store.removeFinished(plan)
            }
            setting(true)
            withContext(main) { store.manager.addDownload(requests.last()) }
            val third = complete(4).single { it.meta == extra }
            withContext(main) {
                store.removeFinished(plan)
                assertTrue(store.exitFolders().isEmpty())
                store.setFinished(third, true)
                val updated = store.exitFolders()
                assertEquals(3, updated.single().copies.size)
                store.removeFinished(updated)
            }
            assertEquals(other, complete(1).single().meta)
            // A new request for the same episode must not inherit the old completion.
            withContext(main) { store.manager.addDownload(requests.first()) }
            val again = complete(2).single { it.meta == first }
            assertNotEquals(one.startedAt, again.startedAt)
            assertTrue(withContext(main) { store.exitFolders().isEmpty() })
        } finally {
            withContext(main) { requests.forEach { store.manager.removeDownload(it.id) } }
            setting(original.removeWatchedOnExit)
            if (!original.allowHttp) {
                app.sources.allowHttp(false)
                withTimeout(3500) { app.sources.state.filterNotNull().first { !it.allowHttp } }
            }
            complete(0)
        }
    }
}

package tv.arclight.download

import android.net.Uri
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tv.arclight.ArcLightApp
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Opt-in test against a loopback fixture in an otherwise idle, disposable TV emulator. */
@RunWith(AndroidJUnit4::class)
class FolderQueueTest {
    @Test fun folderCommandsLeaveOtherYearsAndNewEntriesAlone() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ArcLightApp
        val settings = app.sources.state.filterNotNull().first()
        assumeTrue(settings.sites.all { it.api.host == "127.0.0.1" })
        val store = withContext(Dispatchers.Main) { app.offline }
        val session = UUID.randomUUID().toString()
        val first = OfflineMeta(session, "样片", "a", "山间回响", "2026", "MP4", "第01集", Quality())
        val rows = listOf(first, first.copy(site = "b-$session", label = "第02集"),
            first.copy(id = "c", year = "1993"), first.copy(label = "第03集"))
        val requests = rows.mapIndexed { index, meta ->
            val address = Uri.parse("http://127.0.0.1:18758/queue/long.mp4?episode=$index")
            DownloadRequest.Builder(meta.downloadId, address).setData(meta.toBytes()).build()
        }
        val ids = requests.map { it.id }.toSet()
        suspend fun await(predicate: (List<SavedItem>) -> Boolean) = withTimeout(15_000) {
            store.entries.map { all -> all.filter { it.request.id in ids } }.first(predicate)
        }
        val main = Dispatchers.Main
        suspend fun setParallel(value: Int) {
            app.sources.downloadEpisodes(value)
            app.sources.state.filterNotNull().first { it.downloadEpisodes == value }
            withTimeout(3000) {
                while (withContext(main) { store.manager.maxParallelDownloads } != value) kotlinx.coroutines.delay(20)
            }
        }
        try {
            if (!settings.allowHttp) {
                app.sources.allowHttp(true)
                app.sources.state.filterNotNull().first { it.allowHttp }
            }
            setParallel(1)
            withContext(main) {
                store.reopen()
                requests.take(3).forEach { store.manager.addDownload(it, STOP_USER) }
            }
            val original = await { it.size == 3 && it.all { row -> row.canResume } }
            val grouped = downloadFolders(original.map { it.meta })
            assertEquals(2, grouped.size)
            val selected = grouped.single { it.year == "2026" }.indices.map(original::get)
            val confirmed = selected.map { it.request.id }.toSet()
            assertEquals(2, confirmed.size)
            withContext(main) { store.resumeFolder(selected) }
            val running = await { list -> list.any { it.state == Download.STATE_DOWNLOADING && it.bytes > 0 } }
            assertEquals(1, running.count { it.state == Download.STATE_DOWNLOADING })
            assertEquals(1, running.count { it.state == Download.STATE_QUEUED })
            assertEquals(STOP_USER, running.single { it.meta.year == "1993" }.reason)
            setParallel(2)
            val pair = await { list -> list.count { it.state == Download.STATE_DOWNLOADING && it.bytes > 0 && it.speed > 0 } == 2 }
            assertEquals(confirmed, pair.filter { it.speed > 0 }.map { it.request.id }.toSet())
            setParallel(1)
            val limited = await { list -> list.count { it.state == Download.STATE_DOWNLOADING } == 1 &&
                list.any { it.state == Download.STATE_QUEUED && it.bytes > 0 } }
            setParallel(2)
            val restored = await { list -> list.count { it.state == Download.STATE_DOWNLOADING && it.bytes > 0 } == 2 }
            assertTrue(restored.filter { it.canPause }.all { it.bytes >= limited.single { row -> row.request.id == it.request.id }.bytes })
            // Take the only slot for a later, still queued episode. The other year is
            // manually paused, so no transition is allowed to resume it.
            app.sources.downloadThreads(12)
            app.sources.state.filterNotNull().first { it.downloadThreads == 12 }
            setParallel(1)
            val queued = await { it.any { row -> row.state == Download.STATE_QUEUED } }
                .single { it.state == Download.STATE_QUEUED }.request.id
            val preview = Any()
            withContext(main) { store.beginPreview(preview, queued) }
            val playing = await { list -> list.any {
                it.request.id == queued && it.state == Download.STATE_DOWNLOADING && it.speed > 0
            } && list.any { it.reason == STOP_PLAYBACK } }
            assertEquals(1, playing.count { it.state == Download.STATE_DOWNLOADING })
            assertEquals(STOP_USER, playing.single { it.meta.year == "1993" }.reason)
            assertEquals(if (app.profile.limited) 3 else DEFAULT_THREADS, withContext(main) { store.effectiveThreads })
            val waiting = playing.single { it.reason == STOP_PLAYBACK }
            assertTrue(waiting.bytes > 0)
            app.sources.downloadEpisodes(4)
            app.sources.state.filterNotNull().first { it.downloadEpisodes == 4 }
            withContext(main) {
                assertEquals(1, store.manager.maxParallelDownloads)
                store.setWatching(true, waiting.request.id)
                // A late release or attach from the details page must not change
                // the full screen player's episode or restore background limits.
                store.endPreview(preview)
                store.beginPreview(preview, queued)
                store.endPreview(preview)
                assertEquals(1, store.manager.maxParallelDownloads)
            }
            await { list -> list.any { it.request.id == waiting.request.id &&
                it.state == Download.STATE_DOWNLOADING && it.speed > 0 } &&
                list.single { it.request.id == queued }.reason == STOP_PLAYBACK }
            withContext(main) { store.setWatching(false) }
            val resumed = await { list -> list.count { it.state == Download.STATE_DOWNLOADING } == 2 }
            assertEquals(4, withContext(main) { store.manager.maxParallelDownloads })
            assertEquals(12, withContext(main) { store.effectiveThreads })
            assertEquals(STOP_USER, resumed.single { it.meta.year == "1993" }.reason)
            withContext(main) { store.pauseFolder(resumed.filter { it.request.id in confirmed }) }
            val stopped = await { it.size == 3 && it.all { row -> row.reason == STOP_USER } }
            assertTrue(stopped.any { it.bytes > 0 })
            withContext(main) { store.manager.addDownload(requests.last(), STOP_USER) }
            val enlarged = await { it.size == 4 }
            val key = first.folderKey()
            val oldList = stopped.filter { it.request.id in confirmed }
            val newList = enlarged.filter { it.meta.folderKey() == key }
            assertEquals(3, newList.size)
            withContext(main) {
                assertFalse(store.deleteFolderIfCurrent(key, oldList))
                assertFalse(store.deleteFolderIfCurrent(key, newList.map { it.copy(startedAt = it.startedAt - 1) }))
            }
            withContext(main) { store.removeFolder(enlarged.filter { it.request.id in confirmed }) }
            val others = await { it.size == 2 }
            assertEquals(ids - confirmed, others.map { it.request.id }.toSet())
            assertTrue(others.all { it.reason == STOP_USER })
            val remaining = others.filter { it.meta.folderKey() == key }
            withContext(main) { assertTrue(store.deleteFolderIfCurrent(key, remaining)) }
            assertEquals("1993", await { it.size == 1 }.single().meta.year)
        } finally {
            withContext(main) {
                store.setWatching(false)
                ids.forEach { store.manager.removeDownload(it) }
            }
            app.sources.downloadThreads(settings.downloadThreads)
            setParallel(settings.downloadEpisodes)
            if (!settings.allowHttp) {
                app.sources.allowHttp(false)
                withTimeout(3500) { app.sources.state.filterNotNull().first { !it.allowHttp } }
            }
            await { it.isEmpty() }
        }
    }
}

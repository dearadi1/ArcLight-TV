package tv.arclight.download

import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class DownloadPlaybackTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, UUID.randomUUID().toString())
    private val db = StandaloneDatabaseProvider(context)
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var cache: SimpleCache
    private val meta = OfflineMeta("test", "样片", "local", "海风", "2026", "主线", "第1集", Quality())
    private val id = meta.downloadId
    private val url = Uri.parse("https://example.invalid/film.mp4")
    private val request = DownloadRequest.Builder(id, url).setData(meta.toBytes()).build()
    private val base = SavedItem(request, meta, Download.STATE_DOWNLOADING, 0, 256, 10f, 0)
    @Volatile private var current = base.copy(percent = 21f)
    private val enteredGap = CountDownLatch(1)
    private fun source() = DownloadPlayback(cache, id) {
        enteredGap.countDown()
        current
    }.createDataSource()

    @Before fun setup() { cache = SimpleCache(directory, NoOpCacheEvictor(), db) }

    @After fun release() {
        executor.shutdownNow()
        assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS))
        cache.release()
        SimpleCache.delete(directory, db)
        db.close()
    }

    private fun write(uri: Uri, start: Long, text: String, length: Long, episode: String = id) {
        val target = MediaCacheTarget(cache, "$episode|$uri")
        target.prepare(Representation(length, "version"))
        target.write(start, text.length.toLong()) { it.write(text.toByteArray()) }
    }

    @Test fun strictThresholdAndSavedCopyPrecedence() {
        assertFalse(base.playable)
        assertTrue(base.copy(percent = 10.01f).playable)
        assertFalse(base.copy(percent = -1f).playable)
        assertFalse(current.copy(state = Download.STATE_STOPPED, reason = STOP_USER).playable)
        assertTrue(current.copy(state = Download.STATE_QUEUED).playable)
        assertFalse(current.copy(state = Download.STATE_COMPLETED, damaged = true).playable)
        val copy = current.copy(state = Download.STATE_COMPLETED, meta = meta.copy(line = "备用"))
        assertSame(copy, listOf(current, copy).playbackCopy(meta.choice(url.toString())))
        assertSame(base, listOf(base).playbackCopy(meta.choice(url.toString())))
    }

    @Test fun browsingOnlyChangesWhenTheCopyOrAvailabilityChanges() {
        assertTrue(current.sameAvailability(current.copy(bytes = 3200L, percent = 62f, speed = 480L)))
        assertFalse(current.sameAvailability(base))
        assertFalse(current.sameAvailability(current.copy(state = Download.STATE_COMPLETED)))
        assertFalse(current.sameAvailability(current.copy(damaged = true)))
        assertFalse(current.sameAvailability(current.copy(startedAt = current.startedAt + 1)))
        assertFalse(current.sameAvailability(current.copy(reason = STOP_PLAYBACK)))
    }

    @Test fun nonContiguousBytesBlockAtTheGapWithoutLockingOrSkipping() {
        write(url, 0, "0123", 12)
        write(url, 8, "89ab", 12)
        write(url, 4, "oops", 12, "other")
        DataSourceInputStream(source(), DataSpec(url)).use { input ->
            val head = ByteArray(4)
            assertEquals(4, input.read(head))
            assertEquals("0123", String(head))
            val next = executor.submit<String> { String(input.readBytes()) }
            assertTrue(enteredGap.await(2, TimeUnit.SECONDS))
            assertFalse(next.isDone)
            // The independent downloader can commit the missing range. No network data
            // source is installed, and bytes from another episode are never visible.
            write(url, 4, "4567", 12)
            current = current.copy(state = Download.STATE_COMPLETED, percent = 100f)
            assertEquals("456789ab", next.get(3, TimeUnit.SECONDS))
        }
    }

    @Test fun seekWaitsForAnEntirelyAbsentSegmentThenReadsOnlyTheRequestedSlice() {
        val segment = Uri.parse("https://example.invalid/not-here-yet.ts")
        val spec = DataSpec.Builder().setUri(segment).setPosition(1).setLength(3).build()
        val task = executor.submit<String> { DataSourceInputStream(source(), spec).use { String(it.readBytes()) } }
        assertTrue(enteredGap.await(2, TimeUnit.SECONDS))
        assertFalse(task.isDone)
        assertTrue(cache.keys.isEmpty())
        write(segment, 0, "hello", 5)
        assertEquals("ell", task.get(3, TimeUnit.SECONDS))
    }

    @Test fun cancellingAWaitReleasesTheLoaderAndCompletedHolesFailLocally() {
        val task = executor.submit { DataSourceInputStream(source(), DataSpec(url)).use { it.read() } }
        assertTrue(enteredGap.await(2, TimeUnit.SECONDS))
        assertTrue(task.cancel(true))
        assertTrue(executor.submit<Boolean> { true }.get(1, TimeUnit.SECONDS))
        current = base.copy(state = Download.STATE_COMPLETED)
        try {
            DataSourceInputStream(source(), DataSpec(url)).use { it.read() }
            fail("Incomplete cache accepted")
        } catch (failure: IOException) {
            assertTrue(failure.message.orEmpty().contains("缺少"))
        }
    }
}

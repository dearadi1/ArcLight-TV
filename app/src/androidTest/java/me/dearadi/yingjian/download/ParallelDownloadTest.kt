package me.dearadi.yingjian.download

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Opt in on a disposable emulator using the loopback fixtures described in README.md. */
@RunWith(AndroidJUnit4::class)
class ParallelDownloadTest {
    private val root = "http://127.0.0.1:18758/"
    private class Connections : EventListener() {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        override fun callStart(call: Call) {
            val count = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, count) }
        }
        override fun callEnd(call: Call) { active.decrementAndGet() }
        override fun callFailed(call: Call, ioe: IOException) { active.decrementAndGet() }
    }

    @Test fun sameEpisodeThroughputAndIntegrity() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val db = StandaloneDatabaseProvider(instrumentation.targetContext)
        val folder = File(instrumentation.targetContext.cacheDir, UUID.randomUUID().toString())
        val cache = SimpleCache(folder, NoOpCacheEvictor(), db)
        val pool = EpisodeWorkers(DEFAULT_THREADS)
        val connections = Connections()
        val http = OkHttpClient.Builder().eventListener(connections).build()
        val reference = http.newCall(Request.Builder().url(root + "long.mp4").build()).execute().use {
            assertEquals(200, it.code)
            it.body.bytes()
        }
        fun measure(path: String, workers: Int, legacy: Boolean = false) {
            val req = DownloadRequest.Builder(UUID.randomUUID().toString(), Uri.parse(root + path)).build()
            val keys = CacheKeyFactory { spec -> "${req.id}|${CacheKeyFactory.DEFAULT.buildCacheKey(spec)}" }
            val factory = CacheDataSource.Factory().setCache(cache).setCacheKeyFactory(keys)
                .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(http))
            pool.resize(workers)
            val transfer = if (legacy) DefaultDownloaderFactory(factory, pool).createDownloader(req)
            else EpisodeDownloader(req.id, cache, EpisodePools(workers)) { executor ->
                val original = DefaultDownloaderFactory(factory, executor).createDownloader(req)
                if (req.isWholeFile()) FileDownloader(original, req, http, executor, cache) else original
            }
            connections.peak.set(0)
            val start = SystemClock.elapsedRealtime()
            var total = 0L
            transfer.download { _, downloaded, _ -> total = downloaded }
            val elapsed = SystemClock.elapsedRealtime() - start
            val peak = connections.peak.get()
            val files = cache.keys.count { it.startsWith(req.id + "|") }
            val line = "$path workers=$workers legacy=$legacy active=$peak elapsedMs=$elapsed bytes=$total files=$files"
            instrumentation.sendStatus(1, Bundle().apply { putString("stream", "\n$line\n") })
            assertEquals(0, connections.active.get())
            if (req.isWholeFile()) {
                assertEquals(reference.size.toLong(), total)
                assertTrue(cache.isCached("${req.id}|${req.uri}", 0, reference.size.toLong()))
                if (!legacy && path.startsWith("speed/")) {
                    val spans = cache.getCachedSpans("${req.id}|${req.uri}")
                    assertEquals(16, spans.size)
                    assertEquals(reference.size / 80L, spans.first().length)
                }
                // Verify every byte through the very same read-only path used during airplane-mode playback.
                val reader = CacheDataSource.Factory().setCache(cache).setCacheKeyFactory(keys)
                    .setCacheWriteDataSinkFactory(null).setUpstreamDataSourceFactory(null).createDataSource()
                val buffer = ByteArray(32768)
                var offset = 0
                try {
                    val length = reader.open(DataSpec(req.uri))
                    assertEquals(reference.size.toLong(), length)
                    while (true) {
                        val count = reader.read(buffer, 0, buffer.size)
                        if (count == C.RESULT_END_OF_INPUT) break
                        for (i in 0 until count) if (buffer[i] != reference[offset + i]) fail("mismatch at $offset")
                        offset += count
                    }
                } finally { reader.close() }
                assertEquals(reference.size, offset)
            } else {
                assertTrue("missing segments", files >= 13)
                var committed = 0L
                for (key in cache.keys.filter { it.startsWith(req.id + "|") }) {
                    val uri = key.substringAfter("|")
                    val originalUrl = uri.replace(root + "speed/", root)
                    val expected = http.newCall(Request.Builder().url(originalUrl).build()).execute().use {
                        assertEquals(200, it.code)
                        it.body.bytes()
                    }
                    val reader = CacheDataSource.Factory().setCache(cache).setCacheKeyFactory(keys)
                        .setCacheWriteDataSinkFactory(null).setUpstreamDataSourceFactory(null).createDataSource()
                    val actual = DataSourceInputStream(reader, DataSpec(Uri.parse(uri))).use { it.readBytes() }
                    assertArrayEquals(expected, actual)
                    committed += actual.size
                }
                if (!legacy) assertEquals(committed, total)
            }
            if (legacy && req.isWholeFile() || path.startsWith("sequential/")) assertEquals(1, peak)
            else assertEquals(workers, peak)
            cache.keys.filter { it.startsWith(req.id + "|") }.forEach(cache::removeResource)
        }
        try {
            measure("speed/clip/index.m3u8", 3, true)
            measure("speed/clip/index.m3u8", 8)
            measure("speed/index.mpd", 3, true)
            measure("speed/index.mpd", 8)
            measure("speed/long.mp4", 3, true)
            measure("speed/long.mp4", 8)
            measure("sequential/long.mp4", 8)
        } finally {
            pool.shutdownNow()
            cache.release()
            SimpleCache.delete(folder, db)
            db.close()
        }
    }
}

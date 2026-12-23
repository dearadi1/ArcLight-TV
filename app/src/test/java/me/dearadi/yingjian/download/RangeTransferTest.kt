package me.dearadi.yingjian.download

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.io.OutputStream
import java.util.BitSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RangeTransferTest {
    private val source = ByteArray(2 * 1024 * 1024 + 123) { (it * 19 xor (it ushr 12)).toByte() }

    private class Target(size: Int) : RangeTarget {
        val data = ByteArray(size)
        val present = BitSet(size)
        val firstWrite = CountDownLatch(1)
        var deleted = 0
        var writes = 0L
        override fun prepare(value: Representation): Long = present.cardinality().toLong()

        @Synchronized override fun coverage(position: Long, length: Long): Long {
            val i = position.toInt()
            if (present[i]) return minOf(length, present.nextClearBit(i) - position)
            val next = present.nextSetBit(i)
            return if (next == -1) -length else -minOf(length, next - position)
        }

        override fun write(position: Long, length: Long, work: (OutputStream) -> Unit) {
            var next = position.toInt()
            work(object : OutputStream() {
                override fun write(b: Int) = throw UnsupportedOperationException()
                override fun write(b: ByteArray, off: Int, len: Int) = synchronized(this@Target) {
                    val end = next + len
                    check(!present[next] && present.nextClearBit(next) == next)
                    check(end <= position + length)
                    b.copyInto(data, next, off, off + len)
                    present.set(next, end)
                    writes += len
                    next = end
                    firstWrite.countDown()
                }
            })
        }

        override fun discard() {
            deleted++
            data.fill(0)
            present.clear()
        }
    }

    private fun response(request: RecordedRequest, mode: String = ""): MockResponse {
        val spec = request.headers["Range"]!!
        val (first, last) = spec.removePrefix("bytes=").split("-").map(String::toInt)
        if (mode == "no-range") return MockResponse.Builder().code(200).body("whole").build()
        val probe = last == 0
        if (!probe) check(request.headers["If-Range"] == "\"v1\"")
        val begin = if (!probe && mode == "shifted") first + 1 else first
        val builder = MockResponse.Builder().code(206)
            .addHeader("ETag", if (!probe && mode == "changed") "\"v2\"" else "\"v1\"")
            .addHeader("Content-Range", "bytes $begin-$last/${source.size}")
            .body(Buffer().write(source, first, last - first + 1))
        if (mode == "slow" && !probe) builder.throttleBody(4096, 30, TimeUnit.MILLISECONDS)
        return builder.build()
    }

    private fun trial(mode: () -> String, block: (EpisodeWorkers, Target, () -> RangeTransfer) -> Unit) {
        val pool = EpisodeWorkers(8)
        try {
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = response(request, mode())
                }
                server.start()
                val http = OkHttpClient()
                val request = Request.Builder().url(server.url("/episode.mp4")).build()
                val target = Target(source.size)
                block(pool, target) { RangeTransfer(http, request, pool, target) }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun progressIsMonotonicAndOnlyMissingBytesAreRequested() = trial({ "" }) { _, target, job ->
        val prior = listOf(0..13875, 262002..472009, 980109..1000000)
        prior.forEach { range ->
            source.copyInto(target.data, range.first, range.first, range.last + 1)
            target.present.set(range.first, range.last + 1)
        }
        val start = target.present.cardinality()
        var written = 0L
        assertTrue(job().download { length, value ->
            assertEquals(source.size.toLong(), length)
            assertTrue(value in written..length)
            written = value
        })
        assertEquals(source.size.toLong(), written)
        assertEquals(source.size.toLong() - start, target.writes)
        assertArrayEquals(source, target.data)
        assertTrue(job().download { _, _ -> })
        assertEquals(source.size.toLong() - start, target.writes)
    }

    @Test fun pauseClosesAllWritersThenResumeAtAnotherThreadCount() {
        var mode = "slow"
        trial({ mode }) { pool, target, job ->
            val coordinator = Executors.newSingleThreadExecutor()
            try {
                val running = job()
                val result = coordinator.submit<Boolean> {
                    try { running.download { _, _ -> } } catch (_: IOException) { false }
                }
                assertTrue(target.firstWrite.await(4, TimeUnit.SECONDS))
                running.cancel()
                assertFalse(result.get(4, TimeUnit.SECONDS))
                assertTrue(target.writes in 1 until source.size.toLong())
                pool.resize(3)
                mode = ""
                assertTrue(job().download { _, _ -> })
                assertEquals(source.size.toLong(), target.writes)
                assertArrayEquals(source, target.data)
            } finally { coordinator.shutdownNow() }
        }
    }

    @Test fun rejectInconsistentResponsesAndFallbackOnUnsupportedServer() {
        for (mode in listOf("no-range", "shifted", "changed")) {
            trial({ mode }) { _, target, job ->
                assertFalse(job().download { _, _ -> })
                assertEquals(0, target.present.cardinality())
                assertEquals(if (mode == "no-range") 0 else 1, target.deleted)
            }
        }
    }

    @Test fun speedUsesOnlyNewBytesFromTheActiveEpisode() {
        val meter = DownloadSpeed()
        assertEquals(0L, meter.sample("a", 4096, 100))
        assertEquals(1024L, meter.sample("a", 5120, 1100))
        assertEquals(0L, meter.sample("a", 5120, 2100))
        assertEquals(0L, meter.sample("b", 9000, 3100))
        assertEquals(2000L, meter.sample("b", 10000, 3600))
        meter.reset()
        assertEquals(0L, meter.sample("b", 12000, 4100))
        assertEquals(0L, meter.sample("b", 0, 4600))
    }

    @Test fun openingWindowUsesTheSameRequestBudgetAndBoundsForEveryWorkerCount() {
        val mib = 1024L * 1024
        for (workers in listOf(1, 3, 6, 8, 12)) {
            for (size in listOf(mib, 2 * mib + 3, 12_842_268L, 27 * mib, 65 * mib, 247 * mib, 4097 * mib)) {
                val layout = RangeLayout(size, workers)
                val previous = (1 + (size - 1) / (workers * 2L)).coerceIn(mib / 4, 4 * mib)
                var position = 0L
                var count = 0L
                while (position < size) {
                    val length = minOf(size - position, layout.block(position))
                    assertTrue(length in 1..(4 * mib))
                    position += length
                    count++
                }
                assertEquals(size, position)
                assertEquals(1 + (size - 1) / previous, count)
            }
        }
        assertEquals(160_528L, RangeLayout(12_842_268, 8).block(0))
    }
}

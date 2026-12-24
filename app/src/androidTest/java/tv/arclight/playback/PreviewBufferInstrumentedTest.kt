package tv.arclight.playback

import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PreviewBufferInstrumentedTest {
    private val media = ByteArray(256) { it.toByte() }
    private val request = DataSpec.Builder().setUri("https://fixture.invalid/watch.mp4?version=1").build()
    private val opens = mutableListOf<Long>()

    private fun upstream(
        type: String = "video/mp4", ranges: Boolean = true, policy: String = "private", unknown: Boolean = false,
        age: Int = 0,
    ) = DataSource.Factory {
        val source = ByteArrayDataSource(media)
        object : DataSource by source {
            override fun open(dataSpec: DataSpec): Long {
                opens.add(dataSpec.position)
                val size = source.open(dataSpec)
                return if (unknown) -1L else size
            }
            override fun getResponseHeaders() = mapOf(
                "content-TYPE" to listOf(type), "Cache-Control" to listOf(policy),
                "Age" to listOf(age.toString()), "Accept-Ranges" to listOf(if (ranges) "bytes" else "none"))
        }
    }

    private fun DataSource.Factory.read(spec: DataSpec = request) =
        DataSourceInputStream(createDataSource(), spec).use { it.readBytes() }

    @Test fun prefixHandsOffOnceAndResumesAtTheFirstMissingByte() {
        val buffer = PreviewBuffer(63)
        val range = request.subrange(20)
        val expected = buffer.capture(upstream()).read(range)
        assertSame(buffer, buffer.seal())
        assertNull(buffer.seal())
        val playback = buffer.replay(upstream())
        assertArrayEquals(expected, playback.read(range))
        assertEquals(63L, buffer.reused)
        assertEquals(listOf(20L, 83L), opens)
        assertArrayEquals(expected, playback.read(range))
        assertEquals(listOf(20L, 83L, 20L), opens)
    }

    @Test fun matchingIncludesQueryHeadersAndRangeAndClearDiscardsUnusedMedia() {
        val buffer = PreviewBuffer(512)
        val capture = buffer.capture(upstream(unknown = true))
        val second = request.subrange(48)
        capture.read()
        capture.read(second)
        assertSame(buffer, buffer.seal())
        val playback = buffer.replay(upstream())
        playback.read(request.buildUpon().setUri("https://fixture.invalid/watch.mp4?version=2").build())
        playback.read(request.buildUpon().setHttpRequestHeaders(mapOf("X-Test" to "changed")).build())
        playback.read(request.subrange(1))
        assertEquals(0L, buffer.reused)
        assertArrayEquals(media, playback.read())
        assertEquals(256L, buffer.reused)
        buffer.clear()
        playback.read(second)
        assertEquals(listOf(0L, 48L, 0L, 0L, 1L, 48L), opens)
    }

    @Test fun aPartThatExpiresDuringThePreviewIsRequestedAgain() {
        var clock = 1L
        val buffer = PreviewBuffer(512) { clock }
        val server = upstream(policy = "private, max-age=10", age = 9)
        buffer.capture(server).read()
        clock += 1_000
        buffer.seal()
        assertArrayEquals(media, buffer.replay(server).read())
        assertEquals(0L, buffer.reused)
        assertEquals(listOf(0L, 0L), opens)
    }

    @Test fun manifestsRestrictedMediaAndTruncatedUnknownLengthsAreNeverReplayed() {
        for (factory in listOf(upstream("application/vnd.apple.mpegurl"), upstream("application/octet-stream"),
            upstream(policy = "no-store"), upstream(policy = "private, no-cache"), upstream(ranges = false),
            upstream(policy = "max-age=0"), upstream(policy = "private, max-age=5", age = 7),
            upstream(unknown = true))) {
            val buffer = PreviewBuffer(64)
            assertArrayEquals(media, buffer.capture(factory).read())
            assertNull(buffer.seal())
        }
    }
}

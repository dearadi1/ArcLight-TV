package tv.arclight.playback

import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import okio.Buffer

/**
 * One detail preview, handed to one initial playback. Keep a bounded prefix of
 * actual media reads only. Playlists, keys, retries and later episodes always
 * use the regular source. The player still selects its own quality and audio.
 */
internal class PreviewBuffer(private var free: Int, private val now: () -> Long = SystemClock::elapsedRealtime) {
    private class Part(
        val request: DataSpec, val resolved: Uri, val headers: Map<String, List<String>>,
        var size: Long, val ranges: Boolean, val expires: Long,
    ) {
        val bytes = Buffer()

        fun matches(spec: DataSpec) = spec.uri == request.uri && spec.position == request.position &&
            spec.length == request.length && spec.uriPositionOffset == request.uriPositionOffset &&
            spec.httpRequestHeaders == request.httpRequestHeaders && spec.key == request.key &&
            spec.flags == request.flags && spec.httpMethod == DataSpec.HTTP_METHOD_GET && spec.httpBody == null
    }

    private val mediaHeaders = setOf("content-type", "content-length", "content-range", "accept-ranges",
        "content-encoding", "cache-control", "age", "pragma")
    private val parts = mutableListOf<Part>()
    private var frozen = false
    @Volatile var reused = 0L
        private set

    // Only short buffer operations hold this lock. No open, read or close on an upstream source.
    @Synchronized
    private fun record(spec: DataSpec, source: DataSource, size: Long): Part? {
        if (frozen || free <= 0 || parts.size >= 32 || spec.httpMethod != DataSpec.HTTP_METHOD_GET ||
            spec.httpBody != null || spec.position < 0 || parts.any { it.matches(spec) }) return null
        val headers = source.responseHeaders.filterKeys { it.lowercase() in mediaHeaders }
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value.orEmpty()
            .joinToString(",").lowercase()
        val type = header("Content-Type")
        val policy = header("Cache-Control")
        if ((!type.startsWith("video/") && !type.startsWith("audio/") && !type.startsWith("application/mp4")) ||
            "mpegurl" in type || "no-store" in policy || "no-cache" in policy || "no-cache" in header("Pragma") ||
            header("Content-Encoding").let { it.isNotBlank() && it != "identity" }) return null
        val maxAge = policy.split(',').firstOrNull { it.substringBefore('=').trim() == "max-age" }
        val expires = if (maxAge == null) Long.MAX_VALUE else {
            val seconds = maxAge.substringAfter('=').trim().trim('"').toIntOrNull() ?: return null
            val age = header("Age").trim().ifBlank { "0" }.toLongOrNull() ?: return null
            if (age < 0 || age >= seconds) return null
            now() + (seconds - age) * 1000
        }
        val ranges = "bytes" in header("Accept-Ranges") || header("Content-Range").startsWith("bytes ")
        if (size > free && !ranges) return null
        return Part(spec, source.uri ?: spec.uri, headers, size, ranges, expires).also(parts::add)
    }

    @Synchronized
    private fun append(part: Part, data: ByteArray, offset: Int, count: Int) {
        if (frozen) return
        if (count == C.RESULT_END_OF_INPUT && part.size == C.LENGTH_UNSET.toLong()) {
            part.size = part.bytes.size
        } else if (count > 0) {
            // An unknown-length stream that exceeded the budget cannot be replayed as complete.
            if (count > free && part.size == C.LENGTH_UNSET.toLong()) part.size = 0
            if (free == 0) return
            val amount = minOf(free, count)
            part.bytes.write(data, offset, amount)
            free -= amount
        }
    }

    @Synchronized
    fun seal(): PreviewBuffer? {
        if (frozen) return null
        frozen = true
        parts.removeAll { it.bytes.size == 0L || it.size < it.bytes.size || it.size != it.bytes.size && !it.ranges }
        return takeIf { parts.isNotEmpty() }
    }

    @Synchronized
    private fun take(spec: DataSpec): Part? {
        if (!frozen) return null
        val part = parts.firstOrNull { it.matches(spec) } ?: return null
        parts.remove(part)
        return part.takeIf { now() < it.expires }
    }

    @Synchronized
    private fun served(amount: Int) { reused += amount }

    @Synchronized
    fun clear() {
        frozen = true
        parts.clear()
    }

    fun capture(upstream: DataSource.Factory) = DataSource.Factory { Recorder(upstream.createDataSource()) }
    fun replay(upstream: DataSource.Factory) = DataSource.Factory { Reader(upstream.createDataSource()) }

    private inner class Recorder(private val source: DataSource) : DataSource by source {
        private var part: Part? = null

        override fun open(dataSpec: DataSpec): Long {
            val size = source.open(dataSpec)
            part = record(dataSpec, source, size)
            return size
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = source.read(buffer, offset, length)
            part?.let { append(it, buffer, offset, count) }
            return count
        }

        override fun close() {
            part = null
            source.close()
        }
    }

    private inner class Reader(private val source: DataSource) : DataSource by source {
        private var part: Part? = null
        private var offset = 0L
        private var opened = false

        override fun open(dataSpec: DataSpec): Long {
            offset = 0L
            part = take(dataSpec)
            part?.let { return it.size }
            opened = true
            return source.open(dataSpec)
        }

        override fun getUri(): Uri? = part?.resolved ?: source.uri
        override fun getResponseHeaders() = part?.headers ?: source.responseHeaders

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            part?.let {
                if (!it.bytes.exhausted()) {
                    val read = it.bytes.read(buffer, offset, length)
                    this.offset += read
                    served(read)
                    return read
                }
                if (this.offset == it.size) return C.RESULT_END_OF_INPUT
                // A large progressive file can outgrow the prefix. Resume precisely
                // at the first missing byte through the ordinary guarded HTTP source.
                part = null
                opened = true
                source.open(it.request.subrange(this.offset))
            }
            return source.read(buffer, offset, length)
        }

        override fun close() {
            part = null
            if (opened) {
                opened = false
                source.close()
            }
        }
    }
}

package me.dearadi.yingjian.download

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.ContentMetadata
import java.io.IOException
import java.io.InterruptedIOException

private fun mediaKey(id: String, spec: DataSpec) = "$id|${CacheKeyFactory.DEFAULT.buildCacheKey(spec)}"

// The same segment URL in two episodes must never share a cache key.
internal fun episodeCache(cache: Cache, id: String) = CacheDataSource.Factory().setCache(cache)
    .setCacheKeyFactory { spec -> mediaKey(id, spec) }

internal fun offlineReader(cache: Cache, id: String) = episodeCache(cache, id)
    .setCacheWriteDataSinkFactory(null).setUpstreamDataSourceFactory(null)

/** The downloader is the sole writer and network client. Playback only opens bounded,
 * committed spans. A gap blocks the loader thread without reserving the missing range,
 * so the downloader can fill it. A seek/release interrupts the wait immediately. */
internal class DownloadPlayback(
    private val cache: Cache, private val id: String, private val current: () -> SavedItem?,
) : DataSource.Factory {
    private val local = offlineReader(cache, id)
    override fun createDataSource(): DataSource = Reader(local.createDataSource())

    private inner class Reader(private val disk: DataSource) : DataSource {
        private lateinit var key: String
        private lateinit var request: DataSpec
        private var consumed = 0L
        private var active = false
        private var resolved: Uri? = null
        @Volatile private var closed = true

        override fun addTransferListener(transferListener: TransferListener) =
            disk.addTransferListener(transferListener)

        override fun getUri() = resolved

        private fun length(): Long {
            val total = ContentMetadata.getContentLength(cache.getContentMetadata(key))
            val requested = request.length
            if (total == C.LENGTH_UNSET.toLong()) return requested
            if (request.position > total) throw IOException("播放位置超出已知文件长度")
            val available = total - request.position
            return if (requested < 0L) available else minOf(available, requested)
        }

        override fun open(dataSpec: DataSpec): Long {
            request = dataSpec
            key = mediaKey(id, dataSpec)
            consumed = 0
            closed = false
            resolved = dataSpec.uri
            if (!nextSpan()) return 0L
            return length()
        }

        private fun nextSpan(): Boolean {
            while (!closed && !Thread.currentThread().isInterrupted) {
                val size = length()
                if (size >= 0 && consumed >= size) return false
                val position = request.position + consumed
                val limit = if (size < 0) C.LENGTH_UNSET.toLong() else size - consumed
                val span = cache.getCachedLength(key, position, limit)
                if (span > 0) {
                    active = true
                    disk.open(request.subrange(consumed, span))
                    resolved = disk.uri ?: request.uri
                    return true
                }
                val row = current()
                if (row == null || row.busy || row.damaged) throw IOException("下载已移除或缓存缺失")
                if (row.completed) {
                    // A final commit can race the first lookup. Never interpret a hole
                    // between two spans as the end of a resource with unknown length.
                    if (cache.isCached(key, position, 1L)) continue
                    if (length() == consumed || (size < 0 && consumed > 0 &&
                            cache.getCachedSpans(key).none { it.position >= position })) return false
                    throw IOException("已完成的下载缺少所需片段")
                }
                if (!row.canPause) throw IOException("下载已停止")
                try {
                    Thread.sleep(125)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException()
                }
            }
            throw InterruptedIOException()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            while (true) {
                if (!active && !nextSpan()) return C.RESULT_END_OF_INPUT
                val count = disk.read(buffer, offset, length)
                if (count != C.RESULT_END_OF_INPUT) {
                    consumed += count
                    return count
                }
                active = false
                disk.close()
            }
        }

        override fun close() {
            closed = true
            resolved = null
            if (active) {
                active = false
                disk.close()
            }
        }
    }
}

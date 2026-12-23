package me.dearadi.yingjian.download

import androidx.media3.common.MimeTypes
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

const val DEFAULT_THREADS = 8
val threadOptions = listOf(1, 3, 6, DEFAULT_THREADS, 12)
const val DEFAULT_EPISODES = 2
val episodeOptions = listOf(1, DEFAULT_EPISODES, 3, 4)

/** Each active episode has its own pool, regardless of transport. */
internal class EpisodeWorkers(initial: Int) : ThreadPoolExecutor(
    initial, initial, 25, TimeUnit.SECONDS, LinkedBlockingQueue(),
) {
    init { allowCoreThreadTimeOut(true) }

    fun resize(count: Int) {
        require(count in threadOptions)
        if (count > maximumPoolSize) maximumPoolSize = count
        corePoolSize = count
        maximumPoolSize = count
    }
}

internal class EpisodePools(private var threads: Int) {
    private val active = mutableSetOf<EpisodeWorkers>()

    @Synchronized fun open() = EpisodeWorkers(threads).also { active.add(it) }

    @Synchronized fun close(pool: EpisodeWorkers) {
        active.remove(pool)
        pool.shutdown()
    }

    @Synchronized fun resize(count: Int) {
        require(count in threadOptions)
        threads = count
        active.forEach { it.resize(count) }
    }
}

internal class MediaCacheTarget(private val cache: Cache, private val key: String) : RangeTarget {
    private val tag = ContentMetadata.KEY_CUSTOM_PREFIX + "arc_validator"

    override fun prepare(value: Representation): Long {
        val before = cache.getContentMetadata(key)
        val length = ContentMetadata.getContentLength(before)
        if ((length >= 0L && length != value.length) ||
            (before.contains(tag) && before.get(tag, "") != value.validator)) discard()
        val changes = ContentMetadataMutations.setContentLength(ContentMetadataMutations(), value.length)
        cache.applyContentMetadataMutations(key, changes.set(tag, value.validator))
        return cache.getCachedBytes(key, 0, value.length)
    }

    override fun discard() {
        cache.removeResource(key)
        cache.applyContentMetadataMutations(key, ContentMetadataMutations().remove(tag)
            .remove(ContentMetadata.KEY_CONTENT_LENGTH).remove(ContentMetadata.KEY_REDIRECTED_URI))
    }

    override fun coverage(position: Long, length: Long) = cache.getCachedLength(key, position, length)

    override fun write(position: Long, length: Long, work: (OutputStream) -> Unit) {
        val hole = cache.startReadWrite(key, position, length)
        if (hole.isCached) throw IOException("重复文件分段")
        try {
            if (!hole.isOpenEnded && hole.length < length) throw IOException("分段重叠")
            val part = cache.startFile(key, position, length)
            try {
                part.outputStream().use(work)
            } finally {
                // A verified prefix is safe to keep even if the viewer pauses mid-response.
                // The next run asks SimpleCache for just the remaining holes.
                cache.commitFile(part, part.length())
            }
        } finally {
            cache.releaseHoleSpan(hole)
        }
    }
}

internal fun DownloadRequest.isWholeFile(): Boolean {
    if (byteRange != null || timeRange != null || mimeType == MimeTypes.APPLICATION_M3U8 ||
        mimeType == MimeTypes.APPLICATION_MPD || uri.getQueryParameter("format").equals("m3u8", true)) return false
    val name = uri.lastPathSegment ?: return false
    return listOf(".mp4", ".m4v", ".mkv", ".webm", ".mov").any { name.endsWith(it, true) }
}

/** Supports the exact cache keys used by Media3, including episodes downloaded by older builds. */
internal class FileDownloader(
    private val fallback: Downloader,
    private val request: DownloadRequest,
    private val client: OkHttpClient,
    private val workers: EpisodeWorkers,
    private val cache: Cache,
) : Downloader {
    @Volatile private var cancelled = false
    @Volatile private var running: RangeTransfer? = null
    private var serial = false

    override fun download(progressListener: Downloader.ProgressListener?) {
        if (cancelled) throw InterruptedException()
        if (!serial) {
            val url = request.uri.toString()
            val http = Request.Builder().url(url)
                .header("User-Agent", "ArcLight/${me.dearadi.yingjian.BuildConfig.VERSION_NAME} AndroidTV").build()
            val key = "${request.id}|${request.customCacheKey ?: url}"
            val job = RangeTransfer(client, http, workers, MediaCacheTarget(cache, key))
            running = job
            try {
                if (cancelled) throw InterruptedException()
                if (job.download { size, bytes ->
                    progressListener?.onProgress(size, bytes, 100f * bytes / size)
                }) return
                serial = true
            } finally {
                running = null
            }
        }
        if (!cancelled) fallback.download(progressListener)
    }

    override fun cancel() {
        cancelled = true
        running?.cancel()
        fallback.cancel()
    }

    override fun remove() = fallback.remove()
}

/**
 * Adaptive segment progress callbacks can race. Consolidate them on a single monotonically
 * increasing display value, then reconcile the completed index against actual persisted spans.
 */
internal class EpisodeDownloader(
    private val id: String,
    private val cache: Cache,
    private val pools: EpisodePools,
    private val create: (EpisodeWorkers) -> Downloader,
) : Downloader {
    @Volatile private var cancelled = false
    @Volatile private var running: Downloader? = null

    override fun download(progressListener: Downloader.ProgressListener?) {
        if (cancelled) throw InterruptedException()
        val pool = pools.open()
        try {
            val delegate = create(pool)
            running = delegate
            if (cancelled) throw InterruptedException()
            transfer(delegate, progressListener)
        } finally {
            running = null
            pools.close(pool)
        }
    }

    private fun transfer(delegate: Downloader, progressListener: Downloader.ProgressListener?) {
        val lock = Any()
        var maxBytes = 0L
        var percent = -1f
        delegate.download { size, bytes, progress ->
            synchronized(lock) {
                maxBytes = maxOf(maxBytes, bytes)
                percent = maxOf(percent, progress)
                progressListener?.onProgress(size, maxBytes, percent)
            }
        }
        if (cancelled) return
        val committed = cache.keys.asSequence().filter { it.startsWith("$id|") }
            .sumOf { key -> cache.getCachedSpans(key).sumOf { span -> span.length } }
        if (committed == 0L) throw IOException("未写入离线数据")
        progressListener?.onProgress(committed, committed, 100f)
    }

    override fun cancel() {
        cancelled = true
        running?.cancel()
    }

    override fun remove() {
        // Even an incomplete manifest must not prevent removal of this episode's own bytes.
        cache.keys.filter { it.startsWith("$id|") }.forEach(cache::removeResource)
    }
}

package tv.arclight.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.media3.inspector.MetadataRetriever
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import tv.arclight.ArcLightApp
import tv.arclight.data.Choice
import tv.arclight.data.MediaInfo
import tv.arclight.data.optional

private fun TrackGroupArray.mediaInfo(): MediaInfo {
    val summary = TrackSummary()
    for (index in 0 until length) {
        val group = get(index)
        for (track in 0 until group.length) summary.add(group.type, group.getFormat(track))
    }
    return summary.build()
}

private const val PROBE_TIMEOUT = 2_500L

// 服务器忽略非零 Range 时，Media3 会在 open 内顺序跳过前面的文件内容，绕过读取额度。
internal fun OkHttpClient.forProbe() = newBuilder()
    .callTimeout(PROBE_TIMEOUT, TimeUnit.MILLISECONDS)
    .addNetworkInterceptor { chain ->
        val request = chain.request()
        val range = request.header("Range")
        val response = chain.proceed(request)
        if (response.code == 200 && range != null && !range.startsWith("bytes=0-")) {
            response.close()
            throw IOException("媒体探测不支持顺序跳过数据")
        }
        response
    }.build()

// 清单、初始化分片和探测到的媒体字节共用额度，避免为了显示规格而下载整部影片。
private class ProbeSource(
    private val upstream: DataSource.Factory,
    private val finished: () -> Boolean,
) : DataSource.Factory {
    private val remaining = AtomicInteger(512 * 1024)
    override fun createDataSource(): DataSource {
        val source = upstream.createDataSource()
        return object : DataSource by source {
            override fun open(dataSpec: DataSpec): Long {
                // 读完主清单后，Media3 的加载线程可能在释放前抢先打开子清单。
                if (finished() || remaining.get() <= 0) throw IOException("媒体探测已结束")
                return source.open(dataSpec)
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                // 多条音视频轨道能并发读取，先预留额度，短读时再退还。
                val previous = remaining.getAndUpdate { (it - length).coerceAtLeast(0) }
                val limit = minOf(previous, length)
                if (limit <= 0) throw IOException("媒体探测已达读取上限")
                val count = source.read(buffer, offset, limit)
                if (count < limit) remaining.addAndGet(limit - count.coerceAtLeast(0))
                return count
            }
        }
    }
}

private fun HlsMultivariantPlaylist.mediaInfo(): MediaInfo {
    val summary = TrackSummary()
    variants.forEach { summary.add(C.TRACK_TYPE_VIDEO, it.format) }
    audios.forEach { summary.add(C.TRACK_TYPE_AUDIO, it.format) }
    muxedAudioFormat?.let { summary.add(C.TRACK_TYPE_AUDIO, it) }
    subtitles.forEach { summary.add(C.TRACK_TYPE_TEXT, it.format) }
    muxedCaptionFormats?.forEach { summary.add(C.TRACK_TYPE_TEXT, it) }
    // 主清单可能省略封装在片段里的字幕，不能据此判断没有字幕。
    return summary.build().copy(noSubtitles = false)
}

private class ProbePlaylists(
    private val onMaster: (MediaInfo) -> Unit,
) : HlsPlaylistParserFactory by DefaultHlsPlaylistParserFactory() {
    override fun createPlaylistParser() = ParsingLoadable.Parser<HlsPlaylist> { uri, input ->
        HlsPlaylistParser().parse(uri, input).also {
            if (it is HlsMultivariantPlaylist) onMaster(it.mediaInfo())
        }
    }
}

internal class MediaProbe(private val app: ArcLightApp, private val choice: Choice) {
    private val result = CompletableDeferred<MediaInfo?>()
    @Volatile var master: MediaInfo? = null
        private set
    private val preferences = app.sources.state.value?.tracks

    private fun onMaster(info: MediaInfo) {
        master = info
        val enough = preferences != null && preferences.matchesSources && info.satisfies(preferences)
        val languages = info.audio.isNotEmpty() && info.subtitles.isNotEmpty()
        if (info.heights.isNotEmpty() && (enough || languages)) result.complete(info)
    }

    private fun reader(item: MediaItem): MetadataRetriever {
        val upstream = ProbeSource(app.online(choice.film.siteKey, probe = true)) { result.isCompleted }
        val factory = if (item.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8) {
            // 复用同一次清单请求。仅探测时允许继续读片头，避免只有 CODECS 的线路丢失实际分辨率。
            HlsMediaSource.Factory(upstream).setPlaylistParserFactory(ProbePlaylists(::onMaster))
                .setAllowChunklessPreparation(false).setLoadErrorHandlingPolicy(NoRetryLoads)
        } else DefaultMediaSourceFactory(upstream).setLoadErrorHandlingPolicy(NoRetryLoads)
        return MetadataRetriever.Builder(app, item).setMediaSourceFactory(factory).build()
    }

    private suspend fun MetadataRetriever.awaitTracks(): MediaInfo? {
        val groups = retrieveTrackGroups()
        groups.addListener({
            result.complete(runCatching { groups.get().mediaInfo() }.getOrNull())
        }, { it.run() })
        return try {
            result.await()
        } finally {
            result.cancel()
            groups.cancel(true)
        }
    }

    suspend fun read(): MediaInfo? {
        val tracks = withTimeoutOrNull(PROBE_TIMEOUT) {
            optional { reader(choice.mediaItem()).use { it.awaitTracks() } }
        }
        // 子清单失效或读取额度耗尽时，已经读到的档位和语种仍可参与比较。
        val declared = master?.takeUnless { it == MediaInfo() } ?: return tracks
        return tracks?.withFallback(declared) ?: declared
    }
}

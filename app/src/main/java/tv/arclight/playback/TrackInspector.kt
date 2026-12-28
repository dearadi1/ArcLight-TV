package tv.arclight.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.inspector.MetadataRetriever
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import tv.arclight.ArcLightApp
import tv.arclight.data.*
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal fun TrackSelectionParameters.preferred(tracks: TrackPreferences): TrackSelectionParameters {
    val builder = buildUpon().clearOverrides()
    if (tracks.height > 0) builder.setMaxVideoSize(Int.MAX_VALUE, tracks.height)
        .setForceHighestSupportedBitrate(true)
    if (tracks.audio.isNotEmpty()) builder.setPreferredAudioLanguage(tracks.audio)
    if (tracks.text == SUBTITLES_OFF) builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
    else if (tracks.text.isNotEmpty()) builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .setPreferredTextLanguage(tracks.text)
    return builder.build()
}

internal class TrackSummary {
    private val heights = sortedSetOf<Int>()
    private val subtitles = linkedSetOf<String>()
    private val audio = linkedSetOf<String>()
    private var hasText = false

    fun add(tracks: Tracks, selectedOnly: Boolean) {
        for (group in tracks.groups) for (index in 0 until group.length) {
            if (group.isTrackSupported(index) && (!selectedOnly || group.isTrackSelected(index))) {
                add(group.type, group.getTrackFormat(index))
            }
        }
    }

    fun add(type: Int, format: Format) {
        when (type) {
            C.TRACK_TYPE_VIDEO -> if (format.height > 0) heights.add(format.height)
            C.TRACK_TYPE_AUDIO -> audio += format.languageCodes()
            C.TRACK_TYPE_TEXT -> {
                hasText = true
                subtitles += format.languageCodes()
            }
        }
    }

    private fun Format.languageCodes(): Set<String> {
        val code = language.orEmpty().substringBefore('-').lowercase()
        return languages(code).ifEmpty { languages(label.orEmpty()) }
            .ifEmpty { if (code.length in 2..3 && code != "und" && code.all { it in 'a'..'z' }) setOf(code) else emptySet() }
    }

    fun build() = MediaInfo(heights, subtitles, audio, !hasText)
}

internal fun Tracks.mediaInfo(selectedOnly: Boolean = false): MediaInfo {
    val summary = TrackSummary()
    summary.add(this, selectedOnly)
    return summary.build()
}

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
private class ProbeSource(private val upstream: DataSource.Factory) : DataSource.Factory {
    private val remaining = AtomicInteger(512 * 1024)
    override fun createDataSource(): DataSource {
        val source = upstream.createDataSource()
        return object : DataSource by source {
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

private suspend fun ArcLightApp.probe(choice: Choice): MediaInfo {
    val source = DefaultMediaSourceFactory(ProbeSource(online(choice.film.siteKey, probe = true)))
        .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0))
    val reader = MetadataRetriever.Builder(this, choice.mediaItem()).setMediaSourceFactory(source).build()
    return reader.use {
        val result = it.retrieveTrackGroups()
        val groups = suspendCancellableCoroutine<TrackGroupArray> { continuation ->
            continuation.invokeOnCancellation { result.cancel(true) }
            result.addListener({
                if (continuation.isActive) continuation.resumeWith(runCatching { result.get() })
            }, { command -> command.run() })
        }
        groups.mediaInfo()
    }
}

internal class TrackInspector(private val app: ArcLightApp) {
    private data class Key(val site: Site, val url: String)
    private data class Entry(val info: MediaInfo?, val expires: Long)
    private val cache = linkedMapOf<Key, Entry>()
    private val locks = KeyedLock<Key>()
    private val slots = Semaphore(if (app.profile.limited) 1 else 2)

    private fun key(choice: Choice): Key? {
        val site = app.sources.state.value?.active?.find { it.key == choice.film.siteKey } ?: return null
        return Key(site, choice.episode.url)
    }

    private fun cached(key: Key) = cache[key]?.takeIf { it.expires > SystemClock.elapsedRealtime() }
    private fun publish(key: Key, info: MediaInfo?) {
        cache[key] = Entry(info, SystemClock.elapsedRealtime() + if (info == null) 30_000L else 600_000L)
        if (cache.size > 96) cache.remove(cache.keys.first())
    }

    fun remember(choice: Choice, tracks: Tracks) {
        if (tracks.groups.isEmpty()) return
        key(choice)?.let { publish(it, tracks.mediaInfo()) }
    }

    fun known(choice: Choice) = key(choice)?.let(::cached)?.info?.withFallback(choice.advertised())
        ?: choice.advertised()

    suspend fun inspect(choice: Choice): MediaInfo {
        val key = key(choice) ?: return choice.advertised()
        if (!app.online) return known(choice)
        return locks.run(key) {
            if (cached(key) == null) slots.withPermit {
                if (key(choice) != key) return@withPermit
                val info = withTimeoutOrNull(PROBE_TIMEOUT) { optional { app.probe(choice) } }
                if (cached(key) == null && key(choice) == key) publish(key, info)
            }
            known(choice)
        }
    }
}

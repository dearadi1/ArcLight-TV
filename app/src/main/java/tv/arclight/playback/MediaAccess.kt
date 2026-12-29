package tv.arclight.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import tv.arclight.ArcLightApp
import tv.arclight.data.Choice
import tv.arclight.data.webUrl
import tv.arclight.download.SavedItem

fun Choice.mediaItem(): MediaItem {
    val uri = requireNotNull(webUrl(episode.url))
    val mime = when {
        uri.encodedPath.endsWith(".m3u8", true) || uri.queryParameter("format").equals("m3u8", true) -> MimeTypes.APPLICATION_M3U8
        uri.encodedPath.endsWith(".mpd", true) -> MimeTypes.APPLICATION_MPD
        else -> null
    }
    return MediaItem.Builder().setUri(uri.toString()).setMimeType(mime)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(film.title).setSubtitle(caption).build()).build()
}

fun ArcLightApp.online(siteKey: String, probe: Boolean = false): OkHttpDataSource.Factory {
    val site = sources.state.value?.active?.find { it.key == siteKey }
    val client = network.client(site)
    return OkHttpDataSource.Factory(if (probe) client.forProbe() else client).setUserAgent("ArcLight/${tv.arclight.BuildConfig.VERSION_NAME} AndroidTV")
}

internal object NoRetryLoads : DefaultLoadErrorHandlingPolicy(0) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo) = C.TIME_UNSET
}

/** Both playback surfaces use the same source and the same local-only reader.
 * A missing local segment can never open the provider URL as a fallback. */
internal fun ArcLightApp.videoSource(
    choice: Choice, saved: SavedItem?, localOnly: Boolean, demo: Boolean = false, preview: Boolean = false,
    buffer: PreviewBuffer? = null,
): MediaSource {
    check(!localOnly || saved != null)
    val source = when {
        saved != null -> DefaultMediaSourceFactory(offline.playback(saved))
        demo -> DefaultMediaSourceFactory(DefaultDataSource.Factory(this))
        else -> {
            val upstream = online(choice.film.siteKey)
            DefaultMediaSourceFactory(when {
                buffer == null -> upstream
                preview -> buffer.capture(upstream)
                else -> buffer.replay(upstream)
            })
        }
    }
    // 预览和探测失败后可以回退，只有正式播放才需要重试。
    if (preview) source.setLoadErrorHandlingPolicy(NoRetryLoads)
    val media = saved?.request?.toMediaItem() ?: if (demo) MediaItem.fromUri(choice.episode.url) else choice.mediaItem()
    return source.createMediaSource(media)
}

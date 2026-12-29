package tv.arclight.download

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tv.arclight.ArcLightApp
import tv.arclight.data.Choice
import tv.arclight.playback.TrackSummary
import tv.arclight.playback.byTrackName
import tv.arclight.playback.mediaItem
import tv.arclight.playback.online
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private fun Tracks.requireDownloadable() {
    require(isTypeSelected(C.TRACK_TYPE_VIDEO)) { "未选中视频轨道" }
    for (group in groups) for (index in 0 until group.length) {
        if (group.isTrackSelected(index)) require(group.getTrackFormat(index).drmInitData == null) {
            "不支持离线授权内容"
        }
    }
}

private fun DownloadHelper.selectedTracks(quality: Quality, parameters: TrackSelectionParameters) = TrackSummary().apply {
    require(periodCount > 0)
    for (period in 0 until periodCount) {
        parameters.byTrackName(getTracks(period), quality.audio, quality.text)?.let { replaceTrackSelections(period, it) }
        val tracks = getTracks(period)
        tracks.requireDownloadable()
        add(tracks, selectedOnly = true)
    }
}.build()

private fun Quality.parameters() = TrackSelectionParameters.Builder()
    .setForceHighestSupportedBitrate(true)
    .setMaxVideoSize(Int.MAX_VALUE, if (height == 0) Int.MAX_VALUE else height)
    .setPreferredAudioLanguage(audio.ifEmpty { null })
    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, text.isEmpty())
    .setPreferredTextLanguage(text.takeUnless { it.isEmpty() || it == "auto" }).build()

suspend fun ArcLightApp.prepareDownload(choice: Choice, quality: Quality): DownloadRequest =
    withContext(Dispatchers.Main.immediate) {
        val meta = OfflineMeta.from(choice, quality)
        val item = choice.mediaItem()
        val config = requireNotNull(item.localConfiguration)
        require(config.drmConfiguration == null)
        if (config.mimeType !in listOf(MimeTypes.APPLICATION_M3U8, MimeTypes.APPLICATION_MPD)) {
            val path = config.uri.path.orEmpty()
            require(listOf(".mp4", ".m4v", ".mkv", ".webm", ".mov").any { path.endsWith(it, true) }) {
                "不支持保存该类型"
            }
            return@withContext DownloadRequest.Builder(meta.downloadId, config.uri)
                .setData(meta.toBytes()).build()
        }
        val parameters = quality.parameters()
        val helper = DownloadHelper.Factory().setDataSourceFactory(online(meta.site))
            .setRenderersFactory(DefaultRenderersFactory(this@prepareDownload).setEnableDecoderFallback(true))
            .setTrackSelectionParameters(parameters).create(item)
        try {
            withTimeout(35_000) {
                suspendCancellableCoroutine { continuation ->
                    helper.prepare(object : DownloadHelper.Callback {
                        override fun onPrepared(helper: DownloadHelper, tracksInfoAvailable: Boolean) {
                            if (tracksInfoAvailable) continuation.resume(Unit)
                            else continuation.resumeWithException(IOException("无法读取轨道"))
                        }
                        override fun onPrepareError(helper: DownloadHelper, e: IOException) {
                            continuation.resumeWithException(e)
                        }
                    })
                }
            }
            val selected = meta.copy(selectedTracks = helper.selectedTracks(quality, parameters))
            helper.getDownloadRequest(meta.downloadId, selected.toBytes())
        } finally {
            helper.release()
        }
    }

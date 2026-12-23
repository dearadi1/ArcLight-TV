package me.dearadi.yingjian.download

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.dearadi.yingjian.ArcLightApp
import me.dearadi.yingjian.data.Choice
import me.dearadi.yingjian.playback.mediaItem
import me.dearadi.yingjian.playback.online
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
        val params = DefaultTrackSelector.Parameters.Builder(this@prepareDownload)
            .setForceHighestSupportedBitrate(true)
            .setMaxVideoSize(Int.MAX_VALUE, if (quality.height == 0) Int.MAX_VALUE else quality.height)
            .setPreferredAudioLanguage(quality.audio.ifEmpty { null })
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, quality.text.isEmpty())
            .setPreferredTextLanguage(quality.text.ifEmpty { null }).build()
        val helper = DownloadHelper.Factory().setDataSourceFactory(online(meta.site))
            .setRenderersFactory(DefaultRenderersFactory(this@prepareDownload).setEnableDecoderFallback(true))
            .setTrackSelectionParameters(params).create(item)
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
            require(helper.periodCount > 0)
            for (p in 0 until helper.periodCount) {
                val tracks = helper.getTracks(p)
                require(tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) { "未选中视频轨道" }
                for (group in tracks.groups) {
                    for (i in 0 until group.length) {
                        if (group.isTrackSelected(i)) require(group.getTrackFormat(i).drmInitData == null) {
                            "不支持离线授权内容"
                        }
                    }
                }
            }
            helper.getDownloadRequest(meta.downloadId, meta.toBytes())
        } finally {
            helper.release()
        }
    }

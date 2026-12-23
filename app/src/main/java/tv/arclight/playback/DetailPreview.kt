package tv.arclight.playback

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import tv.arclight.ArcLightApp
import tv.arclight.BuildConfig
import tv.arclight.data.Choice
import tv.arclight.download.SavedItem
import tv.arclight.download.previewCopy

/** A silent decoder for one selected episode. No media session, audio focus,
 * source switching, progress writes or watched-file bookkeeping. */
internal class DetailPreview(
    private val app: ArcLightApp,
    private val choice: Choice,
    private val saved: SavedItem?,
    private val localOnly: Boolean,
    private val position: Long,
) {
    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var ratio: ((Float) -> Unit)? = null
    var shown by mutableStateOf(false)
        private set
    var finished by mutableStateOf(false)
        private set

    private val listener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                ratio?.invoke(videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height)
            }
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) main.post { close() }
        }
        override fun onPlayerError(error: PlaybackException) {
            if (BuildConfig.DEBUG) Log.d("ArcPreview", "decoder error ${error.errorCode}")
            main.post { close() }
        }
    }

    fun attach(surface: Surface, videoAspect: (Float) -> Unit) {
        if (finished || player != null) return
        val current = app.offline.entries.value.previewCopy(choice)
        // Ignore changing byte counts, but never reuse a removed or repaired file.
        if (saved?.request != current?.request || saved?.startedAt != current?.startedAt ||
            current?.playable == false || localOnly && current == null) return close()
        try {
            val source = app.videoSource(choice, current, localOnly, preview = true)
            ratio = videoAspect
            val load = DefaultLoadControl.Builder()
                .setBufferDurationsMsForStreaming(2500, 7000, 450, 900)
                .setBufferDurationsMsForLocalPlayback(1500, 5500, 250, 650)
                .setTargetBufferBytes((if (app.profile.limited) 3 else 8) * 1024 * 1024)
                .apply {
                    if (app.profile.limited) {
                        setPrioritizeTimeOverSizeThresholdsForLocalPlayback(false)
                        setPrioritizeTimeOverSizeThresholdsForStreaming(false)
                    }
                }.build()
            val decoder = ExoPlayer.Builder(app, DefaultRenderersFactory(app).setEnableDecoderFallback(true))
                .setLoadControl(load).setAudioAttributes(AudioAttributes.DEFAULT, false).build()
            player = decoder
            decoder.addListener(listener)
            decoder.volume = 0f
            decoder.trackSelectionParameters = decoder.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .apply { if (app.profile.limited) setMaxVideoSize(854, 480) else setMaxVideoSize(1280, 720) }
                .build()
            decoder.setVideoSurface(surface)
            decoder.setMediaSource(source, position)
            app.offline.beginPreview(this, current?.request?.id)
            decoder.playWhenReady = true
            decoder.prepare()
            if (BuildConfig.DEBUG) Log.d("ArcPreview", "prepare offline=${current != null} partial=${current?.streaming == true}")
        } catch (error: Exception) {
            if (BuildConfig.DEBUG) Log.d("ArcPreview", "unavailable ${error.javaClass.simpleName}")
            close()
        }
    }

    fun firstFrame() {
        if (finished || player == null) return
        shown = true
        if (BuildConfig.DEBUG) Log.d("ArcPreview", "visible")
    }

    fun close() {
        if (finished) return
        finished = true
        ratio = null
        val previous = player
        player = null
        try {
            previous?.removeListener(listener)
            previous?.release()
        } finally {
            // Let a full-screen player taking over in this same UI pass claim
            // the queue before any waiting episode is allowed to restart.
            if (previous != null) main.post { app.offline.endPreview(this) }
        }
        if (BuildConfig.DEBUG && previous != null) Log.d("ArcPreview", "released")
    }
}

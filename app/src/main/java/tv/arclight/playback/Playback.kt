package tv.arclight.playback

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.*
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.transform
import tv.arclight.data.MediaInfo
import tv.arclight.data.preferredSource
import tv.arclight.BuildConfig
import tv.arclight.Theater
import tv.arclight.Viewing
import tv.arclight.data.Choice
import tv.arclight.data.Matching
import tv.arclight.data.SkipOptions
import tv.arclight.data.SkipPart
import tv.arclight.data.SourceMarks
import tv.arclight.data.advertised
import tv.arclight.data.at
import tv.arclight.data.followingEpisode
import tv.arclight.data.resolve
import tv.arclight.data.skipKey
import tv.arclight.download.OfflineMeta
import tv.arclight.download.SavedItem
import tv.arclight.download.WAIT_FOR_DOWNLOAD
import tv.arclight.download.playbackCopy
import tv.arclight.remote.AfterEpisode

/** All player and MediaSession calls are confined to the composition's main thread. */
class Playback(private val vm: Theater, val initial: Viewing, private val scope: CoroutineScope) {
    private val app = vm.app
    private val watch = StallWatch()
    private val attempted = mutableSetOf<String>()
    private val replaced = mutableMapOf<String, String>()
    private val attemptedIds = mutableSetOf<String>()
    val canSwitch get() = !initial.demo && !initial.downloadsOnly && saved == null
    var saved by mutableStateOf(initial.saved)
        private set
    private var openedOffline = false
    private var playedOffline = false
    private var episodeId: String? = null
    private var released = false
    private var wasPlaying = false
    private var inBackground = false
    private var prepared = false
    private var started = false
    private var errorPending = false
    private var lastStored = 0L
    private var lastReported = 0L
    private var lastPhase: Phase? = null
    private var switchJob: Job? = null
    private var tipJob: Job? = null
    private var marksJob: Job? = null
    private var showKey = ""
    private var nextEpisode: Choice? = null
    private var introUsed = false
    private var creditsUsed = false
    internal var skipOptions by mutableStateOf<SkipOptions?>(null)
        private set
    internal var sourceMarks by mutableStateOf(SourceMarks())
        private set
    internal var skipPart by mutableStateOf<SkipPart?>(null)
        private set

    val player = ExoPlayer.Builder(app, DefaultRenderersFactory(app).setEnableDecoderFallback(true))
        .setLoadControl(DefaultLoadControl.Builder().apply {
            setBufferDurationsMsForStreaming(12_000, 25_000, 1500, 2500)
            // Keep startup and rebuffer thresholds. Limit compressed sample queues on small heaps
            // for local files as well as streams. Never restrict the viewer's video resolution.
            app.profile.bufferMiB?.let {
                setTargetBufferBytes(it * 1024 * 1024)
                setPrioritizeTimeOverSizeThresholdsForLocalPlayback(false)
                setPrioritizeTimeOverSizeThresholdsForStreaming(false)
            }
        }.build())
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build()
    private val defaultTracks = player.trackSelectionParameters
    internal var selectedInfo by mutableStateOf(MediaInfo())
        private set

    internal val playingInfo: MediaInfo get() {
        val height = size.substringAfter('×').toIntOrNull() ?: return selectedInfo
        return selectedInfo.copy(heights = setOf(height))
    }
    internal val playingSubtitles get() = when {
        selectedInfo.noSubtitles -> "字幕关闭"
        selectedInfo.subtitles.isNotEmpty() -> selectedInfo.textName
        else -> declaredTrack(C.TRACK_TYPE_TEXT) ?: selectedInfo.textName
    }
    internal val playingAudio get() = if (selectedInfo.audio.isNotEmpty()) selectedInfo.audioName
        else declaredTrack(C.TRACK_TYPE_AUDIO) ?: selectedInfo.audioName
    internal val playingLabel get() = "${playingInfo.videoName} · $playingSubtitles · $playingAudio"

    private fun applyTrackNames(tracks: Tracks) {
        if (initial.demo) return
        val preferences = vm.settings.tracks
        val params = player.trackSelectionParameters.byTrackName(tracks, preferences.audio, preferences.text)
        if (params != null) player.trackSelectionParameters = params
    }

    private fun declaredTrack(type: Int): String? {
        // 只有可用轨道和片源标注都唯一时才能对应，不能从多语种简介推断当前选中的是哪一条。
        if (saved != null || initial.demo || !tracks.isTypeSelected(type)) return null
        val count = tracks.groups.filter { it.type == type }.sumOf { group ->
            (0 until group.length).count { group.isTrackSupported(it) }
        }
        if (count != 1) return null
        val info = choice.advertised()
        val label = if (type == C.TRACK_TYPE_AUDIO) info.audioName.takeIf { info.audio.size == 1 }
            else info.textName.takeIf { info.subtitles.size == 1 }
        return label?.let { "$it（片源标注）" }
    }

    // 新会话创建时，旧会话可能仍在等待 Compose 释放。
    private var session: MediaSession? = null
    internal var crop by mutableStateOf(false)
    internal var generation = 0
        private set

    var choice by mutableStateOf(initial.choice)
        private set
    var progress by mutableLongStateOf(initial.position)
        private set
    var buffered by mutableLongStateOf(initial.position)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var paused by mutableStateOf(false)
        private set
    var videoStart by mutableIntStateOf(0)
        private set
    private var firstFramePending = false
    var length by mutableLongStateOf(0L)
        private set
    var failure by mutableStateOf("")
        private set
    var searching by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    var waiting by mutableIntStateOf(0)
        private set
    private var waitingSince = 0L
    var playing by mutableStateOf(true)
        private set
    var ended by mutableStateOf(false)
        private set
    var sleepPaused by mutableStateOf(false)
        private set
    internal val plan get() = vm.remote.plan
    internal var seriesFirst by mutableStateOf(false)
    internal val afterEpisode get() = plan.afterEpisode(usableNext() != null, seriesFirst)
    var tip by mutableStateOf("")
        private set
    var captions by mutableStateOf<List<Cue>>(emptyList())
        private set
    var tracks by mutableStateOf(Tracks.EMPTY)
        private set
    var count by mutableIntStateOf(0)
        private set
    var seconds by mutableIntStateOf(0)
        private set
    var changes by mutableIntStateOf(0)
        private set
    var size by mutableStateOf("")
        private set

    private fun report(event: String) {
        if (BuildConfig.DEBUG) Log.i("ArcLight", "event=$event pos=$progress duration=$length stalls=$count " +
            "waitMs=${watch.totalMs(SystemClock.elapsedRealtime())} changes=$changes offline=${saved != null} " +
            "downloading=${saved?.streaming == true} video=$size")
    }

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            // Only a failed read from a previously completed copy can flag missing files.
            if (openedOffline && error.errorCode in 2000..2999) saved?.let { vm.offline.markDamaged(it.request.id) }
            report("error_${error.errorCode}")
            errorPending = true
        }

        override fun onCues(cueGroup: CueGroup) { captions = cueGroup.cues }
        override fun onRenderedFirstFrame() {
            // The renderer may signal again on a seek, surface replacement
            // or track change. Only a new load or a replay arms the notice.
            if (!firstFramePending || released) return
            firstFramePending = false
            if (!initial.demo) {
                videoStart++
                // Direct selection and series autoplay can reach a queued episode first.
                if (vm.viewing === initial) plan.started(choice)
            }
        }
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            speed = playbackParameters.speed
        }
        override fun onTracksChanged(tracks: Tracks) {
            this@Playback.tracks = tracks
            if (prepared) {
                sourceMarks = tracks.chapterMarks().fillFrom(sourceMarks)
                selectedInfo = tracks.mediaInfo(selectedOnly = true)
                if (saved == null && !initial.demo) vm.inspector.remember(choice, tracks, player.videoSize.height)
                applyTrackNames(tracks)
            }
        }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (prepared && reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
                sourceMarks = player.currentManifest.playlistMarks().fillFrom(sourceMarks)
        }
        override fun onMetadata(metadata: Metadata) {
            if (prepared) sourceMarks = metadata.chapterMarks().fillFrom(sourceMarks)
        }
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            size = if (videoSize.height > 0) "${videoSize.width}×${videoSize.height}" else ""
            if (prepared && saved == null && !initial.demo && videoSize.height > 0) {
                vm.inspector.remember(choice, tracks, videoSize.height)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
        ) {
            if (started && reason == Player.DISCONTINUITY_REASON_SEEK) {
                watch.sample(SystemClock.elapsedRealtime(), Phase.SEEKING)
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (prepared && !released && !errorPending && !searching && failure.isEmpty()) sample()
        }
    }

    fun start() {
        session = MediaSession.Builder(app, player).build()
        player.addListener(listener)
        load(initial.choice, initial.position, copy = initial.saved)
    }

    private fun load(next: Choice, startMs: Long, newEpisode: Boolean = false, copy: SavedItem?) {
        if (copy != null && !copy.playable) {
            hint(WAIT_FOR_DOWNLOAD)
            return
        }
        if (initial.downloadsOnly && copy == null) {
            hint("该集的本地缓存已不可用")
            return
        }
        generation++
        prepared = false
        errorPending = false
        started = false
        ended = false
        searching = false
        failure = ""
        waitingSince = 0L
        waiting = 0
        lastPhase = null
        watch.reset(SystemClock.elapsedRealtime(), newEpisode)
        attempted.add(next.episode.url)
        attemptedIds.add(OfflineMeta.from(next).downloadId)
        if (newEpisode) replaced.clear()
        else if (choice.film.key != next.film.key) replaced[choice.film.key] = choice.episode.label
        choice = next
        saved = copy
        resetSkips()
        sourceMarks = copy?.meta?.sourceMarks ?: next.film.sourceMarks
        if (!initial.demo) {
            nextEpisode = next.followingEpisode()
            val key = (copy?.meta?.film() ?: next.film).skipKey()
            if (showKey != key) {
                showKey = key
                marksJob?.cancel()
                skipOptions = null
                marksJob = scope.launch { app.skips.observe(key).collect { skipOptions = it } }
            }
        }
        openedOffline = copy?.completed == true
        playedOffline = false
        episodeId = copy?.request?.id ?: if (initial.demo) null else OfflineMeta.from(next).downloadId
        lastStored = 0L
        if (!initial.demo && (!initial.downloadsOnly || newEpisode)) vm.select(next)
        progress = startMs.coerceAtLeast(0)
        buffered = progress
        paused = false
        length = 0
        tracks = Tracks.EMPTY
        selectedInfo = MediaInfo()
        captions = emptyList()
        size = ""
        val prefix = initial.previewBuffer?.takeIf { generation == 1 && copy == null && next == initial.choice }
        if (prefix != null) scope.launch {
            delay(20_000)
            prefix.clear()
        }
        val source = app.videoSource(next, copy, initial.downloadsOnly, initial.demo, buffer = prefix)
        player.trackSelectionParameters = if (initial.demo) defaultTracks else defaultTracks.preferred(vm.settings.tracks)
        firstFramePending = true
        player.setMediaSource(source, progress)
        player.playWhenReady = !inBackground && !sleepPaused
        prepared = true
        vm.offline.setWatching(player.playWhenReady, episodeId)
        player.prepare()
        report("prepare")
    }

    fun tick() {
        val current = saved
        if (!released && current != null && !current.completed) {
            val latest = vm.offline.entries.value.firstOrNull { it.request.id == current.request.id &&
                it.request.uri == current.request.uri }
            if (latest != null && latest != current) {
                saved = latest
                if (latest.completed) report("download_complete")
            }
        }
        if (!prepared || released || searching || failure.isNotEmpty() || inBackground) return
        if (errorPending) {
            errorPending = false
            fail(Trigger.ERROR)
        } else {
            sample()
            skipPart = availableSkip()
        }
    }

    private fun sample() {
        if (released || !prepared || searching || errorPending || failure.isNotEmpty()) return
        val now = SystemClock.elapsedRealtime()
        val state = player.playbackState
        val phase = when {
            !player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE ||
                inBackground || state == Player.STATE_IDLE || state == Player.STATE_ENDED -> Phase.PAUSED
            state == Player.STATE_BUFFERING -> Phase.BUFFERING
            else -> Phase.PLAYING
        }
        if (state == Player.STATE_READY || state == Player.STATE_ENDED) started = true
        if (started) progress = player.currentPosition.coerceAtLeast(0)
        buffered = player.bufferedPosition.coerceAtLeast(progress)
        if (player.duration > 0) length = player.duration
        if (player.playWhenReady) sleepPaused = false
        playing = phase != Phase.PAUSED
        // While seeking in pause, BUFFERING must not toggle the compact UI or close a user's controls.
        paused = started && state != Player.STATE_ENDED && !player.playWhenReady && !inBackground
        if (phase == Phase.PLAYING && !playedOffline) saved?.let {
            // A replay interrupted before the end should remain available.
            vm.offline.setFinished(it, false)
            playedOffline = true
        }
        vm.offline.setWatching(playing, episodeId)
        buffering = phase == Phase.BUFFERING
        // Download gaps are intentional. The online watchdog must not switch a local
        // session to a network stream or kill a long seek after twelve seconds.
        val waitingForDisk = saved != null && phase == Phase.BUFFERING
        val reason = watch.sample(now, if (waitingForDisk) Phase.PAUSED else phase)
        if (waitingForDisk) {
            if (waitingSince == 0L) waitingSince = now
            waiting = ((now - waitingSince) / 1000).toInt()
        } else {
            waitingSince = 0
            waiting = (watch.waitingMs(now) / 1000).toInt()
        }
        count = watch.count
        seconds = (watch.totalMs(now) / 1000).toInt()
        if (lastPhase != phase || now - lastReported >= 30_000) {
            report(phase.name)
            lastReported = now
            lastPhase = phase
        }
        if (!ended && state == Player.STATE_ENDED) {
            ended = true
            if (playedOffline && length > 0 && progress > 0 && progress >= length - 3_000) {
                saved?.let { vm.offline.setFinished(it, true) }
            }
            playedOffline = false
            save()
            report("ended")
        }
        if (phase == Phase.PLAYING && now - lastStored > 5_000) save()
        if (reason != null) fail(reason)
    }

    private fun save() {
        if (initial.demo || !started) return
        lastStored = SystemClock.elapsedRealtime()
        val row = choice
        val ms = if (ended) length else progress
        val duration = length
        val now = System.currentTimeMillis()
        val old = replaced.toMap()
        replaced.clear()
        app.appScope.launch { app.library.progress(row, ms, duration, now, old) }
    }

    private fun candidates(alternates: List<tv.arclight.data.Film>): List<Choice> =
        Matching.candidates(choice, alternates, attempted)
            .filter { OfflineMeta.from(it).downloadId !in attemptedIds &&
                vm.offline.entries.value.playbackCopy(it)?.playable != false }

    private suspend fun replacement(otherSources: Boolean): Choice? {
        if (!canSwitch || !vm.settings.automatic) return null
        val sameSite = candidates(emptyList())
        val preferences = vm.settings.tracks
        if (sameSite.size == 1) return sameSite.first()
        if (sameSite.isNotEmpty()) return sameSite.asFlow()
            .preferredSource(preferences, vm.inspector::known, vm.inspector::inspect)
        if (!otherSources) return null
        return withTimeoutOrNull(22_000) {
            vm.alternatives(choice, true).transform { film ->
                candidates(listOf(film)).forEach { emit(it) }
            }.preferredSource(preferences, vm.inspector::known, vm.inspector::inspect)
        }
    }

    private fun fail(reason: Trigger) {
        if (released || searching || failure.isNotEmpty()) return
        save()
        report(reason.name)
        searching = true
        buffering = false
        playing = false
        paused = false
        player.pause()
        val position = progress
        val otherSources = vm.settings.active.firstOrNull { it.key == choice.film.siteKey }?.changeable == true
        switchJob = scope.launch {
            yield() // Avoid re-entering the player during event dispatch.
            val target = replacement(otherSources)
            if (released) return@launch
            if (target == null) {
                failure = when {
                    saved?.completed == true -> "离线内容不完整或无法解码，请到下载页修复"
                    saved != null -> "下载已停止或缓存缺失，请回到下载页继续或修复"
                    initial.demo -> "样片播放失败，请检查设备解码支持"
                    !vm.settings.automatic -> "${reason.description}，自动换源已关闭"
                    else -> "${reason.description}，未找到其他可确认的同集线路"
                }
                searching = false
                player.stop()
                vm.offline.setWatching(false)
                report("exhausted")
            } else {
                changes++
                val same = choice.film.key == target.film.key
                hint("${reason.description} · 已切换至 ${target.sourceName}")
                report(if (same) "switch_line" else "switch_site")
                load(target, position, copy = vm.offline.entries.value.playbackCopy(target))
            }
        }
    }

    fun choose(next: Choice, keep: Boolean, preferLocal: Boolean = true) {
        if (!preferLocal && keep && saved != null) return
        val copy = if (preferLocal) vm.offline.entries.value.playbackCopy(next) else null
        if (copy != null && !copy.playable) return hint(WAIT_FOR_DOWNLOAD)
        if (preferLocal && copy == null && (initial.downloadsOnly || keep && saved != null)) {
            return hint("请先到下载页继续下载或修复")
        }
        switchJob?.cancel()
        save()
        sleepPaused = false
        attempted.clear()
        attemptedIds.clear()
        if (!keep) changes = 0
        load(next, if (keep) progress else 0, newEpisode = !keep, copy = copy)
    }

    fun retry() = choose(choice, true, preferLocal = saved != null)

    fun adjacent(step: Int) {
        val index = choice.index + step
        if (!searching && index in choice.track.episodes.indices) choose(choice.copy(index = index), false)
    }

    fun changeSpeed(value: Float) {
        if (value in .5f..2f) player.setPlaybackSpeed(value)
    }

    private fun resetSkips() {
        skipPart = null
        introUsed = false
        creditsUsed = false
    }

    internal fun usableNext(): Choice? {
        val next = nextEpisode ?: return null
        val local = vm.offline.entries.value.playbackCopy(next)
        // A jump out of a local episode must not silently start streaming.
        if (local?.playable == false || local == null && (initial.downloadsOnly || saved != null)) return null
        return next
    }

    internal fun continueSeries() {
        if (!ended || sleepPaused || released || inBackground) return
        val next = usableNext() ?: return
        if (afterEpisode == AfterEpisode.SERIES) choose(next, keep = false)
    }

    private fun availableSkip(): SkipPart? {
        val options = skipOptions ?: return null
        if (!prepared || released || firstFramePending || inBackground || searching || ended || errorPending ||
            failure.isNotEmpty() || !player.isPlaying || player.isCurrentMediaItemLive || length <= 0) return null
        val marks = options.marks.resolve(sourceMarks, length)
        return when (marks.at(player.currentPosition, length)) {
            SkipPart.INTRO -> SkipPart.INTRO.takeIf { !introUsed && player.isCurrentMediaItemSeekable }
            SkipPart.CREDITS -> SkipPart.CREDITS.takeIf { !creditsUsed && afterEpisode == AfterEpisode.SERIES }
            null -> null
        }
    }

    internal fun skip(part: SkipPart) {
        // Re-check actual time, local availability and episode on key-down, not on key-up.
        skipPart = null
        if (availableSkip() != part) return
        when (part) {
            SkipPart.INTRO -> {
                introUsed = true
                seekTo(requireNotNull(skipOptions).marks.resolve(sourceMarks, length).introEnd)
            }
            SkipPart.CREDITS -> {
                val next = usableNext() ?: return
                creditsUsed = true
                choose(next, keep = false)
            }
        }
    }

    internal fun automaticSkip(enabled: Boolean) {
        app.appScope.launch {
            try { app.skips.setAuto(enabled) }
            catch (_: java.io.IOException) { if (!released) hint("无法保存跳过设置") }
        }
    }

    internal fun mark(part: SkipPart, clear: Boolean = false) {
        val id = showKey
        val position = player.currentPosition
        if (id.isEmpty()) return
        if (!clear && (!started || length <= 0 || position !in 1 until length || player.isCurrentMediaItemLive))
            return hint("请先定位到要标记的位置")
        if (!clear && part == SkipPart.INTRO && position > length / 2) return hint("请先定位到片头结束处")
        if (!clear && part == SkipPart.CREDITS && position <= length / 2) return hint("请先定位到片尾开始处")
        val time = if (clear) 0L else if (part == SkipPart.INTRO) position else length - position
        val name = if (part == SkipPart.INTRO) "片头" else "片尾"
        app.appScope.launch {
            try {
                app.skips.mark(id, part, time)
                if (!released && showKey == id) hint(if (clear) "已清除${name}标记" else "已标记$name，将用于本剧")
            } catch (_: java.io.IOException) { if (!released) hint("无法保存跳过设置") }
        }
    }

    internal fun pauseForSleep() {
        sleepPaused = true
        wasPlaying = false
        player.pause()
        // Keep a decodable frame on screen. Continuing from here can finish the episode normally.
        if (ended && length > 0 && player.isCurrentMediaItemSeekable) seekTo(length)
    }

    fun toggle() {
        if (searching || failure.isNotEmpty()) return
        sleepPaused = false
        if (ended) {
            ended = false
            resetSkips()
            firstFramePending = true
            player.seekTo(0)
            player.play()
        } else if (player.playWhenReady) player.pause() else player.play()
    }

    fun seek(delta: Long) = seekTo(player.currentPosition + delta)

    fun seekTo(position: Long) {
        if (!started || searching || failure.isNotEmpty()) return
        val end = if (length > 0) (length - 500).coerceAtLeast(0) else Long.MAX_VALUE
        ended = false
        player.seekTo(position.coerceIn(0, end))
        progress = player.currentPosition
        report("seek")
    }

    fun selectTrack(type: Int, group: Tracks.Group?, index: Int) {
        val builder = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type).setTrackTypeDisabled(type, group == null && type == C.TRACK_TYPE_TEXT)
        if (type == C.TRACK_TYPE_VIDEO) {
            // 用户手动选画质或切回自动时，本集不再受默认清晰度上限约束。
            builder.setMaxVideoSize(defaultTracks.maxVideoWidth, defaultTracks.maxVideoHeight)
                .setForceHighestSupportedBitrate(false)
        }
        if (group != null) builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        watch.sample(SystemClock.elapsedRealtime(), Phase.SEEKING)
        player.trackSelectionParameters = builder.build()
        hint("已更新播放轨道")
    }

    private fun hint(text: String) {
        tip = text
        tipJob?.cancel()
        tipJob = scope.launch { delay(4300); tip = "" }
    }

    fun stopForBackground() {
        if (released || inBackground) return
        inBackground = true
        wasPlaying = !sleepPaused && (player.playWhenReady || searching)
        player.pause()
        vm.offline.setWatching(false)
        save()
    }

    fun foreground() {
        if (released || !inBackground) return
        inBackground = false
        if (!vm.remote.sleepIfDue(this) && wasPlaying && !ended && !searching && failure.isEmpty()) player.play()
    }

    fun release() {
        initial.previewBuffer?.clear()
        if (released) return
        released = true
        save()
        report("release")
        switchJob?.cancel()
        tipJob?.cancel()
        marksJob?.cancel()
        player.removeListener(listener)
        session?.release()
        player.release()
        vm.offline.setWatching(false)
    }
}

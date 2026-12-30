package tv.arclight.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tv.arclight.ArcLightApp
import tv.arclight.data.*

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

private fun Format.languageCodes(type: Int): Set<String> {
    val code = language.orEmpty().substringBefore('-').lowercase()
    if (code.length in 2..3 && code != "und" && code.all { it in 'a'..'z' }) {
        return languages(code).ifEmpty { setOf(code) }
    }
    return labels.flatMapTo(linkedSetOf()) { trackLanguages(it.value, type == C.TRACK_TYPE_TEXT) }
}

private fun Tracks.namedTrack(type: Int, wanted: String): TrackSelectionOverride? {
    if (wanted !in languageNames) return null
    var candidate: TrackSelectionOverride? = null
    for (group in groups) {
        if (group.type != type) continue
        for (index in 0 until group.length) {
            if (!group.isTrackSupported(index)) continue
            val format = group.getTrackFormat(index)
            if (wanted !in format.languageCodes(type)) continue
            // 有明确语言代码时由 Media3 处理码率、声道等条件，不强制选中某个版本。
            if (group.isTrackSelected(index) || !format.language.isNullOrBlank() && format.language != "und") return null
            if (candidate == null) candidate = TrackSelectionOverride(group.mediaTrackGroup, index)
        }
    }
    return candidate
}

// 只写 NAME 的字幕不会因偏好语言而自动启用。播放和下载共用回退规则，尊重手选和关闭字幕。
internal fun TrackSelectionParameters.byTrackName(tracks: Tracks, audio: String, text: String): TrackSelectionParameters? {
    fun match(type: Int, code: String) = if (type in disabledTrackTypes || overrides.values.any { it.type == type }) null
        else tracks.namedTrack(type, code)
    val sound = match(C.TRACK_TYPE_AUDIO, audio)
    val subtitles = match(C.TRACK_TYPE_TEXT, text)
    if (sound == null && subtitles == null) return null
    val builder = buildUpon()
    sound?.let(builder::setOverrideForType)
    subtitles?.let(builder::setOverrideForType)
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
            C.TRACK_TYPE_AUDIO -> audio += format.languageCodes(type)
            C.TRACK_TYPE_TEXT -> {
                hasText = true
                subtitles += format.languageCodes(type)
            }
        }
    }

    fun build() = MediaInfo(heights, subtitles, audio, !hasText)
}

internal fun Tracks.mediaInfo(selectedOnly: Boolean = false): MediaInfo {
    val summary = TrackSummary()
    summary.add(this, selectedOnly)
    return summary.build()
}

internal fun MediaInfo.withVideoHeight(height: Int) =
    if (heights.isEmpty() && height > 0) copy(heights = setOf(height)) else this

internal class TrackInspector(private val app: ArcLightApp) {
    private data class Key(val site: Site, val url: String)
    private data class Entry(val info: MediaInfo?, val expires: Long)
    private val cache = linkedMapOf<Key, Entry>()
    private val pending = mutableMapOf<Key, MediaProbe>()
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

    fun remember(choice: Choice, tracks: Tracks, height: Int = 0): MediaInfo? {
        if (tracks.groups.isEmpty()) return null
        val measured = tracks.mediaInfo().withVideoHeight(height)
        val key = key(choice) ?: return measured
        // 播放器只报告默认轨、或尚未解出画面时，保留探测到的规格。
        val info = cached(key)?.info?.let(measured::withFallback) ?: measured
        publish(key, info)
        return info
    }

    fun measured(choice: Choice) = key(choice)?.let { cached(it)?.info ?: pending[it]?.master }

    fun known(choice: Choice): MediaInfo {
        val advertised = choice.advertised()
        return measured(choice)?.withFallback(advertised) ?: advertised
    }

    private suspend fun probe(choice: Choice, key: Key) {
        val reader = MediaProbe(app, choice)
        pending[key] = reader
        try {
            val info = reader.read()
            if (cached(key) == null && key(choice) == key) publish(key, info)
        } finally {
            pending.remove(key)
        }
    }

    suspend fun inspect(choice: Choice): MediaInfo {
        val key = key(choice) ?: return choice.advertised()
        if (!app.online) return known(choice)
        return locks.run(key) {
            if (cached(key) == null) slots.withPermit {
                if (key(choice) == key && cached(key) == null) probe(choice, key)
            }
            known(choice)
        }
    }
}

package me.dearadi.yingjian.data

import org.json.JSONObject
import java.security.MessageDigest

/** Absolute positions in one copy of one episode. Missing boundaries are zero. */
data class SourceMarks(val introStart: Long = 0, val introEnd: Long = 0, val creditsStart: Long = 0) {
    fun fillFrom(other: SourceMarks) = SourceMarks(
        if (introEnd > 0) introStart else other.introStart,
        if (introEnd > 0) introEnd else other.introEnd,
        if (creditsStart > 0) creditsStart else other.creditsStart,
    )

    fun writeTo(json: JSONObject): JSONObject = json.apply {
        if (introEnd > 0) put("vod_intro_start_ms", introStart).put("vod_intro_end_ms", introEnd)
        if (creditsStart > 0) put("vod_outro_start_ms", creditsStart)
    }

    companion object {
        // Only explicit times, never infer anything from vod_duration, vod_play_note or vod_isend.
        fun read(json: JSONObject): SourceMarks {
            fun time(key: String): Long {
                val ms = json.textOrEmpty("vod_${key}_ms")
                if (ms.isNotBlank()) return ms.toLongOrNull()?.takeIf { it in 0..86_400_000 } ?: -1
                val seconds = json.textOrEmpty("vod_${key}_seconds")
                if (seconds.isBlank()) return 0L
                return seconds.toDoubleOrNull()?.takeIf { it in 0.0..86_400.0 }?.let { (it * 1000).toLong() } ?: -1
            }
            val start = time("intro_start")
            val end = time("intro_end")
            val credits = time("outro_start").coerceAtLeast(0)
            return if (start in 0 until end) SourceMarks(start, end, credits) else SourceMarks(creditsStart = credits)
        }
    }
}

/** A manually marked outro is a distance from the end. Episode lengths can differ. */
internal data class ManualMarks(val intro: Long = 0, val credits: Long = 0)

internal enum class SkipPart { INTRO, CREDITS }

internal data class SkipOptions(val automatic: Boolean = false, val marks: ManualMarks = ManualMarks())

internal fun Film.skipKey(): String {
    // Keep seasons and cuts apart. For an undated title never share guesses across providers.
    val work = when {
        validSubjectId(doubanId) -> "subject/$doubanId"
        year.isNotBlank() -> "title/$year/${normalize(title)}"
        else -> "source/$key"
    }
    val identity = listOf(work, normalize(season), edition, kind).joinToString("") { "${it.length}:$it" }
    return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).toHexString()
}

internal fun ManualMarks.resolve(source: SourceMarks, length: Long): SourceMarks {
    if (length <= 0) return SourceMarks()
    val mid = length / 2
    val custom = intro in 1..mid
    val start = if (custom) 0 else source.introStart
    val end = if (custom) intro else source.introEnd
    val tail = if (credits in 1 until mid) length - credits else source.creditsStart
    val usableTail = tail.takeIf { it > mid && it < length } ?: 0
    return if (start in 0 until end && end <= mid) SourceMarks(start, end, usableTail)
        else SourceMarks(creditsStart = usableTail)
}

internal fun SourceMarks.at(position: Long, length: Long): SkipPart? = when {
    position < 0 || position >= length -> null
    position in introStart until introEnd -> SkipPart.INTRO
    creditsStart > 0 && position >= creditsStart -> SkipPart.CREDITS
    else -> null
}

/** Never jump to a trailer, a preceding episode, or over a gap in a downloaded folder. */
internal fun Choice.followingEpisode(): Choice? {
    val current = episode.number ?: return null
    val next = track.episodes.indices.singleOrNull { track.episodes[it].number == current + 1 } ?: return null
    // Two offline entries can have the same upstream URI but distinct per-episode cache IDs.
    return copy(index = next)
}

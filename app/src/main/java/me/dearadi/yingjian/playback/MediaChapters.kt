package me.dearadi.yingjian.playback

import androidx.media3.common.Metadata
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.extractor.metadata.Chapter
import me.dearadi.yingjian.data.SourceMarks
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

private val attribute = Regex("""(?:^|,)([A-Z0-9-]+)=(?:"([^"]*)"|([^,]+))""")

private fun instant(text: String?): Long? = try {
    if (text == null || text.length > 50) null else OffsetDateTime.parse(text).toInstant().toEpochMilli()
} catch (_: DateTimeParseException) {
    null
} catch (_: ArithmeticException) {
    null
}

private fun namedRange(title: String?, start: Long, end: Long): SourceMarks {
    if (start < 0) return SourceMarks()
    return when (title?.trim()?.lowercase()) {
        "片头", "片头曲", "intro", "opening", "opening credits" ->
            if (end > start) SourceMarks(start, end) else SourceMarks()
        "片尾", "片尾曲", "outro", "credits", "end credits", "ending credits", "closing credits" ->
            SourceMarks(creditsStart = start)
        else -> SourceMarks()
    }
}

// Use only explicitly named ranges on an anchored VOD timeline. Neither advertising,
// discontinuities nor EXT-X-START are an indication of the actual programme content.
internal fun dateRanges(tags: List<String>, originMs: Long): SourceMarks {
    var result = SourceMarks()
    for (tag in tags) {
        if (!tag.startsWith("#EXT-X-DATERANGE:") || tag.length > 4096) continue
        val fields = attribute.findAll(tag.substringAfter(':')).associate {
            it.groupValues[1] to it.groupValues[2].ifEmpty { it.groupValues[3] }
        }
        if (fields.keys.any { it.startsWith("SCTE35-") } || fields["CLASS"] == "com.apple.hls.interstitial") continue
        val name = fields["X-TYPE"] ?: fields["X-TITLE"] ?: fields["CLASS"] ?: continue
        val start = instant(fields["START-DATE"]) ?: continue
        val end = instant(fields["END-DATE"]) ?: fields["DURATION"]?.toDoubleOrNull()
            ?.takeIf { it in 0.0..86_400.0 }?.let { start + (it * 1000).toLong() }
        result = result.fillFrom(namedRange(name, start - originMs, end?.minus(originMs) ?: 0))
    }
    return result
}

internal fun Any?.playlistMarks(): SourceMarks {
    val list = (this as? HlsManifest)?.mediaPlaylist ?: return SourceMarks()
    if (!list.hasEndTag || !list.hasProgramDateTime) return SourceMarks()
    return dateRanges(list.tags, list.startTimeUs / 1000)
}

internal fun Metadata.chapterMarks(): SourceMarks {
    var result = SourceMarks()
    for (i in 0 until length()) {
        val entry = get(i) as? Chapter ?: continue
        if (entry.isHidden) continue
        result = result.fillFrom(namedRange(entry.title?.value, entry.startTimeMs, entry.endTimeMs))
    }
    return result
}

internal fun Tracks.chapterMarks(): SourceMarks {
    var result = SourceMarks()
    for (group in groups) {
        for (i in 0 until group.length) {
            if (!group.isTrackSelected(i)) continue
            val meta = group.getTrackFormat(i).metadata ?: continue
            result = result.fillFrom(meta.chapterMarks())
        }
    }
    return result
}

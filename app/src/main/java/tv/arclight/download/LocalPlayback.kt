package tv.arclight.download

import tv.arclight.data.Bookmark
import tv.arclight.data.Choice
import tv.arclight.data.Episode
import tv.arclight.data.Film
import tv.arclight.data.Line
import tv.arclight.data.normalize

/** A folder groups versions for management. Playback needs a particular edition and episode. */
private fun OfflineMeta.sameWork(film: Film): Boolean {
    if (title.isBlank() || title != film.title && normalizedTitle != film.normalizedTitle) return false
    if (year.isNotBlank() && film.year.isNotBlank() && year != film.year) return false
    if (subject.isNotBlank() && film.doubanId.isNotBlank() && subject != film.doubanId) return false
    if (season.isNotBlank() && film.season.isNotBlank() && season != film.season) return false
    if (site == film.siteKey && id == film.vodId) return true
    if (year.isBlank() || year != film.year || film.kind != "正片" || (kind.isNotBlank() && kind != film.kind)) return false
    if ((kind.isNotBlank() || edition.isNotBlank()) && edition != film.edition) return false
    if (category.isNotBlank() && film.category.isNotBlank() && film().series != film.copy(lines = emptyList()).series) return false
    return true
}

internal fun OfflineMeta.playbackRank(film: Film, requestedLine: String, requestedLabel: String): Int? {
    if (requestedLabel.isBlank() || !sameWork(film)) return null
    val sameSource = site == film.siteKey && id == film.vodId
    val selected = Episode(requestedLabel, "")
    val candidate = Episode(label, "")
    val labelRank = when {
        label == requestedLabel -> 0
        normalize(label) == normalize(requestedLabel) -> 1
        selected.number != null && selected.number == candidate.number -> 2
        !film.series && selected.isFeature && candidate.isFeature -> 3
        else -> return null
    }
    return (if (sameSource) 0 else 16) + (if (line == requestedLine) 0 else 4) + labelRank
}

internal const val PLAYBACK_THRESHOLD = 10
internal const val WAIT_FOR_DOWNLOAD = "下载超过 10% 后可边下边播"
internal fun readyForPlayback(percent: Float, bytes: Long) =
    bytes > 0L && percent > PLAYBACK_THRESHOLD && percent <= 100f

// Prefer a completed copy even on another line. Never attach to an unrelated partial
// download. Keep the matching pending row so callers can enforce the threshold.
internal fun OfflineMeta.downloadRank(film: Film, line: String, label: String, completed: Boolean): Int? {
    val rank = playbackRank(film, line, label) ?: return null
    return when {
        completed -> rank
        site == film.siteKey && id == film.vodId && this.line == line -> 32 + rank
        else -> null
    }
}

internal fun List<SavedItem>.playbackCopy(film: Film, line: String, label: String): SavedItem? {
    var winner: SavedItem? = null
    var rank = Int.MAX_VALUE
    for (item in this) {
        if (!item.completed && !item.canPause) continue
        val score = item.meta.downloadRank(film, line, label, item.completed) ?: continue
        if (score < rank) {
            winner = item
            rank = score
            if (score == 0) break
        }
    }
    return winner
}

internal fun List<SavedItem>.playbackCopy(mark: Bookmark) = playbackCopy(mark.film(), mark.line, mark.label)
internal fun List<SavedItem>.playbackCopy(choice: Choice) = playbackCopy(choice.film, choice.track.name, choice.episode.label)

// A paused, missing or failed copy still rules out silently starting an online
// preview. Explicit playback keeps its normal controls and source selection.
internal fun List<SavedItem>.previewCopy(choice: Choice, active: SavedItem? = playbackCopy(choice)): SavedItem? =
    active ?: lineCopy(choice)

// 其他片源的同集副本可以用来续播，但它的画质和语言不能用来描述当前线路。
internal fun OfflineMeta.matchesLine(choice: Choice) =
    downloadRank(choice.film, choice.track.name, choice.episode.label, completed = false) != null

internal fun List<SavedItem>.lineCopy(choice: Choice) = firstOrNull { it.meta.matchesLine(choice) }

/** Build the library's first frame entirely from disk. Preserve the bookmark key and label so
 * playing a copy from another source resumes the right position without splitting the history. */
internal fun List<SavedItem>.localSelection(mark: Bookmark, selected: SavedItem): Choice {
    val film = mark.film()
    val line = mark.line.ifBlank { selected.meta.line }
    val current = Episode(mark.label.ifBlank { selected.meta.label }, selected.request.uri.toString())
    val choices = if (current.number == null) listOf(current) else buildList {
        add(current)
        for (item in this@localSelection) {
            if (item.playable && item.meta.downloadRank(film, line, item.meta.label, item.completed) != null) {
                val episode = Episode(item.meta.label, item.request.uri.toString())
                if (episode.number != null) add(episode)
            }
        }
    }.distinctBy { it.number }.sortedBy { it.number }
    return Choice(film.copy(lines = listOf(Line(line, choices))), 0, choices.indexOf(current))
}

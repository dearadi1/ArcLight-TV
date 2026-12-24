package tv.arclight.remote

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import tv.arclight.data.Choice
import tv.arclight.data.Film

/** Queue entries retain the exact requested edition and label, not a possibly expiring media URL. */
internal class RequestItem(
    val id: Int, val film: Film, val line: String, val label: String, val local: Boolean,
    val position: Long, val by: String,
) {
    fun restore(details: Film): Choice? {
        if (details.key != film.key) return null
        val i = details.lines.indices.singleOrNull { details.lines[it].name == line } ?: return null
        val episodes = details.lines[i].episodes
        val j = episodes.indices.singleOrNull { episodes[it].label == label } ?: return null
        return Choice(details, i, j)
    }
}

internal class ViewingPlan(private val now: () -> Long) {
    var items by mutableStateOf(emptyList<RequestItem>())
        private set
    private var nextId = 0
    var atEnd by mutableStateOf(false)
        private set
    var deadline by mutableStateOf(0L)
        private set
    val overrideCredits get() = atEnd || items.isNotEmpty()
    val remaining get() = (deadline - now()).coerceAtLeast(0)

    fun add(choice: Choice, local: Boolean, position: Long, by: String) {
        requireRemote(items.size < 50, "待播列表已满")
        requireRemote(items.none { it.film.key == choice.film.key && it.label == choice.episode.label }, "已在待播列表")
        items = items + RequestItem(++nextId, choice.film.copy(lines = emptyList(), summary = "", poster = "", backdrop = ""),
            choice.track.name, choice.episode.label, local, position, by)
    }
    fun get(id: Int) = items.firstOrNull { it.id == id } ?: throw RemoteError("待播列表已更新")
    fun remove(id: Int) { items = items - get(id) }
    fun first(id: Int) {
        val entry = get(id)
        items = listOf(entry) + (items - entry)
    }
    fun timer(minutes: Int) {
        requireRemote(minutes in listOf(-1, 0, 30, 60, 90), "无效定时")
        atEnd = minutes == -1
        deadline = if (minutes > 0) now() + minutes * 60_000L else 0L
    }
    fun consumeSleep(ended: Boolean): Boolean {
        if (!(ended && atEnd) && (deadline == 0L || now() < deadline)) return false
        timer(0)
        return true
    }
    fun clearQueue() { items = emptyList() }
    fun clear() { clearQueue(); timer(0) }
}

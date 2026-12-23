package tv.arclight.data

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Scores, position and shelf names are deliberately absent from the identity. */
internal data class HomeItem(val subject: Subject? = null, val film: Film? = null) {
    val key = if (subject != null) "chart:${subject.id}" else "film:${requireNotNull(film).key}"
}

internal data class HomePlan(
    val cards: List<HomeItem>,
    val backgrounds: List<HomeItem>,
    val near: Set<String>,
    val visibleOnly: Boolean = false,
) {
    fun withVisible(visible: Collection<HomeItem>): HomePlan {
        if (visible.isEmpty()) return this
        val merged = (visible + cards).distinctBy { it.key }
        return copy(cards = merged, near = merged.mapTo(mutableSetOf()) { it.key })
    }
}

/** Keep the entire small catalog ready, but fetch high resolution files only a
 * few moves ahead. A changed rank reorders outstanding work without restarting it. */
internal fun homePlan(
    rows: List<List<HomeItem>>, row: Int, index: Int, opening: Boolean = false, limited: Boolean = false,
): HomePlan {
    val current = rows.getOrNull(row).orEmpty()
    if (limited) {
        // Resolve only nearby covers. Visible AsyncImages already request their own pixels,
        // and the selected backdrop has an independent foreground request.
        val cards = (index..index + 7).mapNotNull(current::getOrNull) +
            (index - 1 downTo index - 3).mapNotNull(current::getOrNull)
        return HomePlan(cards.distinctBy { it.key }, emptyList(), cards.mapTo(mutableSetOf()) { it.key },
            visibleOnly = true)
    }
    if (opening) {
        // At 960 dp, seven cards and the leading edge of the eighth are visible.
        // Use the same queue after landing so completed lookups aren't repeated.
        val visible = current.drop(index.coerceAtLeast(0)).take(8).distinctBy { it.key }
        return HomePlan(visible, emptyList(), visible.mapTo(mutableSetOf()) { it.key }, visibleOnly = true)
    }
    val adjacent = rows.indices.filter { it != row }.sortedBy { kotlin.math.abs(it - row) }
    val next = listOf(1, -1, 2).mapNotNull { current.getOrNull(index + it) }
    val others = adjacent.mapNotNull { rows[it].firstOrNull() }
    val nearby = buildList {
        current.getOrNull(index)?.let { add(it) }
        addAll(next)
        addAll(current.drop(index.coerceAtLeast(0)).take(9))
        addAll(current.take(index.coerceAtLeast(0)).takeLast(4).asReversed())
        addAll(others)
    }.distinctBy { it.key }
    val ordered = buildList {
        addAll(nearby)
        adjacent.forEach { addAll(rows[it].take(7)) }
        addAll(current)
        rows.forEach { addAll(it) }
    }.distinctBy { it.key }
    val selected = current.getOrNull(index)?.key
    val backgrounds = (next + others).filterNot { it.key == selected }.distinctBy { it.key }.take(8)
    return HomePlan(ordered, backgrounds, nearby.mapTo(mutableSetOf()) { it.key })
}

/** A main-thread queue shared by the workers. Only pending entries are reordered.
 * Completing one job wakes another worker without making a coroutine per card. */
internal class PreloadQueue {
    private var pending = ArrayDeque<HomeItem>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val claimed = mutableSetOf<String>()

    fun submit(items: List<HomeItem>) {
        pending = items.filterNotTo(ArrayDeque()) { it.key in claimed }
        if (pending.isNotEmpty()) wake.trySend(Unit)
    }

    fun release(item: HomeItem) { claimed.remove(item.key) }

    suspend fun next(): HomeItem {
        while (true) {
            currentCoroutineContext().ensureActive()
            val item = pending.removeFirstOrNull()
            if (item == null) {
                wake.receive()
            } else if (claimed.add(item.key)) {
                if (pending.isNotEmpty()) wake.trySend(Unit)
                return item
            }
        }
    }
}

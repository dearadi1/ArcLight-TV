package me.dearadi.yingjian.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class LookupResult(
    val selected: Film?,
    val choices: List<Film> = emptyList(),
    val received: Int = 0,
    val failed: Int = 0,
)

/** A click resolves a detail page, never starts playback. The list and detail responses
 * must both match. The first verified result cancels all other calls, including year lookup. */
class SubjectLookup(
    private val search: (String) -> Flow<ResponsePage>,
    private val year: suspend (Subject) -> Subject,
    private val details: suspend (Film) -> Film,
) {
    private sealed interface Update {
        data class Page(val value: ResponsePage) : Update
        data class Year(val value: Subject) : Update
    }

    private suspend fun checked(subject: Subject, film: Film): Film? {
        if (subject.identity(film) != Identity.EXACT) return null
        return withTimeoutOrNull(3000) { optional { details(film) } }
            ?.takeIf { it.lines.isNotEmpty() && subject.identity(it) == Identity.EXACT }
    }

    suspend fun resolve(entry: Subject, preview: Film?): LookupResult {
        var subject = entry
        if (preview != null && entry.identity(preview) == Identity.EXACT) {
            subject = entry.copy(year = entry.year.ifBlank { preview.year })
            checked(subject, preview)?.let { return LookupResult(it) }
        }

        val updates = channelFlow {
            if (subject.year.isBlank()) launch {
                val resolved = optional { year(entry) }
                if (resolved != null && resolved.id == entry.id && resolved.year.isNotEmpty())
                    send(Update.Year(entry.copy(year = resolved.year)))
            }
            search(entry.term).collect { send(Update.Page(it)) }
        }
        var received = 0
        var failed = 0
        val matches = linkedMapOf<String, Film>()
        val tried = hashSetOf<String>()
        val selected = withTimeoutOrNull(10_000) {
            updates.mapNotNull { update ->
                when (update) {
                    is Update.Year -> subject = update.value
                    is Update.Page -> {
                        received++
                        if (update.value.failed) failed++
                        for (film in update.value.films) {
                            val identity = subject.identity(film)
                            if (identity == Identity.OTHER) continue
                            if (matches.size < MAX_SEARCH_RESULTS) matches.putIfAbsent(film.key, film)
                            else if (identity == Identity.EXACT && tried.add(film.key)) {
                                // A full manual list must not prevent an exact match from a later source.
                                checked(subject, film)?.let { return@mapNotNull it }
                            }
                        }
                    }
                }
                for ((key, film) in matches) {
                    if (key in tried || subject.identity(film) != Identity.EXACT) continue
                    tried.add(key)
                    checked(subject, film)?.let { return@mapNotNull it }
                }
                null
            }.firstOrNull()
        }
        return LookupResult(selected, matches.values.filter {
            it.key !in tried && subject.identity(it) == Identity.POSSIBLE
        }, received, failed)
    }
}

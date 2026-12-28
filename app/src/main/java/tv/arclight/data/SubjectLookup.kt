package tv.arclight.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class LookupResult(
    val selected: Film?,
    val choices: List<Film> = emptyList(),
    val received: Int = 0,
    val failed: Int = 0,
)

/** 自动选择只接受列表和详情都精确匹配的正片，未确认的条目留给用户手选。 */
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

    suspend fun resolve(entry: Subject, preview: Film?) =
        resolve(entry, preview) { candidates -> candidates.firstOrNull() }

    suspend fun resolve(
        entry: Subject, preview: Film?,
        select: suspend (Flow<Film>) -> Film?,
    ): LookupResult {
        var subject = entry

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
        val verified = flow {
            if (preview != null && entry.identity(preview) == Identity.EXACT) {
                subject = entry.copy(year = entry.year.ifBlank { preview.year })
                checked(subject, preview)?.let {
                    tried.add(it.key)
                    emit(it)
                }
            }
            updates.collect { update ->
                val rows = when (update) {
                    is Update.Year -> {
                        subject = update.value
                        // 只有年份补全时才需重新核对早先返回的候选。
                        matches.values
                    }
                    is Update.Page -> {
                        received++
                        if (update.value.failed) failed++
                        update.value.films
                    }
                }
                for (film in rows) {
                    val identity = subject.identity(film)
                    if (identity == Identity.OTHER) continue
                    if (update is Update.Page && matches.size < MAX_SEARCH_RESULTS) matches.putIfAbsent(film.key, film)
                    // 手选列表满额后，仍需检查后来返回的精确候选。
                    if (identity == Identity.EXACT && tried.add(film.key)) checked(subject, film)?.let { emit(it) }
                }
            }
        }
        // 若最后一刻才有精确候选，整体超时时仍可使用已核验的正片。
        var fallback: Film? = null
        val selected = withTimeoutOrNull(10_000) {
            select(verified.onEach { if (fallback == null) fallback = it })
        } ?: fallback
        return LookupResult(selected, matches.values.filter {
            it.key !in tried && subject.identity(it) == Identity.POSSIBLE
        }, received, failed)
    }
}

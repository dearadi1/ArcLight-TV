package me.dearadi.yingjian.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import me.dearadi.yingjian.Theater
import me.dearadi.yingjian.data.*

/** Manual browsing can inspect uncertain versions. Only verified episodes enter automatic switching. */
fun Theater.alternatives(base: Choice, auto: Boolean): Flow<Film> = channelFlow {
    val mode = if (auto) SearchMode.FALLBACK else SearchMode.MANUAL
    val sites = settings.searchSites(mode).filterNot { it.key == base.film.siteKey }
    val sameTitle = { film: Film -> normalize(film.title) == normalize(base.film.title) }
    val seen = mutableSetOf<String>()
    fun consider(row: Film) {
        if (!sameTitle(row) || sites.none { it.key == row.siteKey } || !seen.add(row.key)) return
        launch {
            try {
                val film = app.network.details(row)
                if (!auto || Matching.sameVersion(base.film, film)) send(film)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* A single site cannot cancel the others. */ }
        }
    }
    for (known in search.results) consider(known)
    if (sites.isNotEmpty()) {
        app.network.search(base.film.title, mode, skip = base.film.siteKey).collect { page ->
            page.films.filter(sameTitle).take(8).forEach(::consider)
        }
    }
}

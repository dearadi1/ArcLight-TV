package tv.arclight.remote

import android.graphics.Bitmap
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.firstOrNull
import org.json.JSONArray
import org.json.JSONObject
import tv.arclight.SearchState
import tv.arclight.Theater
import tv.arclight.Viewing
import tv.arclight.data.*
import tv.arclight.download.*
import java.io.ByteArrayOutputStream

private val url = Regex("(?i)(?:[a-z][a-z0-9+.-]*://|www[.])\\S+")
internal fun String.display() = url.replace(take(400), "…")

internal fun Film.coverCandidates(allowHttp: Boolean) = listOf(poster, backdrop)
    .mapNotNull { webUrl(it) }.filter { it.isHttps || allowHttp }.distinct()

internal data class Pick(val film: Film, val subject: Subject? = null, val mark: Bookmark? = null)
internal data class Selection(val choice: Choice, val position: Long, val local: Boolean) {
    suspend fun viewing(vm: Theater): Viewing {
        val copy = vm.offline.snapshot().playbackCopy(choice)
        requireRemote(!local || copy != null, "本地文件已变化，请重新选片")
        requireRemote(copy?.playable != false, WAIT_FOR_DOWNLOAD)
        return Viewing(choice, position, copy, downloadsOnly = local)
    }
}

internal suspend fun RequestItem.resolve(vm: Theater): Selection {
    val details = if (local) {
        val mark = Bookmark.from(film).copy(label = label, line = line)
        val saved = vm.offline.snapshot()
        val item = saved.playbackCopy(mark) ?: throw RemoteError("本地文件已不可用")
        saved.localSelection(mark, item).film
    } else vm.app.network.details(film, force = true)
    val choice = restore(details) ?: throw RemoteError("线路或集数已变化，请重新选择")
    return Selection(choice, position, local)
}

internal class VersionChoices(val title: String, val films: List<Film>) : Exception()

/** The device and authorized browsers use the same edition, saved episode and offline rules. */
internal suspend fun Pick.resolve(vm: Theater, personal: Boolean): Selection {
    val bookmark = if (personal && mark != null) vm.library.value.firstOrNull { it.key == mark.key } else null
    if (bookmark != null) {
        val entries = vm.offline.snapshot()
        entries.playbackCopy(bookmark)?.let { copy ->
            requireRemote(copy.playable, WAIT_FOR_DOWNLOAD)
            val choice = entries.localSelection(bookmark, copy)
            return Selection(choice, bookmark.positionFor(choice), true)
        }
    }
    val details = if (subject != null) {
        val match = vm.resolveSubject(subject)
        match.selected ?: throw VersionChoices(subject.title, match.choices)
    } else vm.app.network.details(film)
    val saved = if (personal) vm.app.library.get(details.key) else null
    // Some sources only supply artwork on the search card or saved bookmark.
    val poster = film.poster.takeIf { film.key == details.key && it.isNotEmpty() } ?: saved?.poster.orEmpty()
    val edition = if (details.poster.isBlank() && poster.isNotEmpty()) details.copy(poster = poster) else details
    val choice = vm.preferredChoice(edition, saved)
    return Selection(choice, saved?.positionFor(choice, matchedLine = vm.settings.tracks.matchesSources) ?: 0L, false)
}

/** IDs belong to one browser and one permission level. Only known public poster
 * formats may bypass the thumbnail endpoint. Provider and playback URLs stay local. */
internal class RemoteCatalog(
    private val vm: Theater, private val peer: RemoteAccess.Peer, val scope: CoroutineScope,
    private val posters: PosterCache,
) {
    private val app = vm.app
    private val refs = LinkedHashMap<String, Pick>()
    val prefix = secret().take(10)
    private var seq = 0
    private val ids = mutableMapOf<String, String>()
    private var searchJob: Job? = null
    private var search = SearchState()
    var revision = 0
        private set
    var preview: Preview? = null
    var previewId = ""
    var previewSites: List<Site>? = null
    var switching: Pair<Choice, List<Choice>>? = null
    private var opened: Pair<String, Selection>? = null
    private var openedTime = 0L
    private val now get() = android.os.SystemClock.elapsedRealtime()

    private fun ref(pick: Pick): String {
        val key = (if (pick.mark != null) "lib:" else "item:") + pick.film.key
        val id = ids.getOrPut(key) { prefix + "-" + ++seq }
        refs[id] = pick
        if (refs.size > 1500) {
            val first = refs.keys.first()
            refs.remove(first)
            ids.values.remove(first)
        }
        return id
    }

    fun current(film: Film): String {
        val old = ids["item:" + film.key]
        if (old != null && refs[old]?.film?.title == film.title) return old
        return ref(Pick(film.copy(lines = emptyList(), summary = "")))
    }
    fun item(id: String) = refs[id] ?: throw RemoteError("片单已更新，请重新选择")
    private fun favorite(pick: Pick) = vm.library.value.favoriteFor(pick.film, pick.subject)

    private class Card(val id: String, val pick: Pick, val art: Film, val specs: String?)

    private suspend fun describe(rows: List<Pick>): JSONArray {
        // Capture peer-scoped IDs and live inspector state on Main. Matching favorites,
        // parsing advertised tracks and formatting JSON only need immutable snapshots.
        val library = if (peer.manager) vm.library.value else emptyList()
        val searchable = vm.settings.active.any { it.api.isHttps && it.quickSearch && it.searchable }
        val cards = rows.map { pick ->
            val f = pick.film
            val specs = when {
                pick.subject != null || f.siteKey.isBlank() -> ""
                f.lines.isEmpty() -> null
                else -> vm.listingInfo(f).label
            }
            Card(ref(pick), pick, pick.subject?.let(vm::artworkFor) ?: f, specs)
        }
        return withContext(Dispatchers.Default) {
            cards.array { card ->
                ensureActive()
                val pick = card.pick
                val f = pick.film
                val mark = library.firstOrNull { it.key == f.key }
                val label = if (mark != null && mark.updated > 0) mark.label else ""
                val pos = if (mark?.isFinished() == false) mark.position else 0
                val art = card.art
                json("key" to card.id, "title" to f.title.display(), "year" to f.year.display(),
                    "category" to f.category.display(), "source" to f.siteName.display(),
                    "specs" to (card.specs ?: f.advertised().label).display(),
                    "note" to f.note.display(), "score" to pick.subject?.score.orEmpty(),
                    "image" to (pick.subject != null && searchable || art.poster.isNotEmpty() || art.backdrop.isNotEmpty()),
                    "publicPoster" to art.publicPoster(),
                    "favorite" to (library.favoriteFor(f, pick.subject) != null),
                    "position" to pos, "episode" to label.display(), "duration" to (mark?.duration ?: 0))
            }
        }
    }

    suspend fun cover(id: String): ByteArray? {
        val row = item(id)
        val film = row.subject?.let { vm.loadArtwork(it) } ?: row.film
        for (address in film.coverCandidates(vm.settings.allowHttp)) {
            val url = address.toString()
            posters.get(url) {
                thumbnail(ImageRequest.Builder(app).data(url).allowHardware(false).size(480, 360).build())
            }?.let { return it }
        }
        return null
    }

    suspend fun photo(name: String): ByteArray? {
        val file = app.wallpaper.file(name) ?: return null
        return thumbnail(ImageRequest.Builder(app).data(file).allowHardware(false)
            .size(448, 448).scale(Scale.FIT).precision(Precision.EXACT).build())
    }

    private suspend fun thumbnail(request: ImageRequest): ByteArray? {
        val result = SingletonImageLoader.get(app).execute(request) as? SuccessResult ?: return null
        val bitmap = (result.image as? BitmapImage)?.bitmap ?: return null
        return withContext(Dispatchers.Default) {
            ByteArrayOutputStream().use { out ->
                if (bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)) out.toByteArray() else null
            }
        }
    }

    fun search(message: JSONObject) {
        val next = message.optBoolean("next")
        val term = if (next) search.query else message.getString("text").trim()
        requireRemote(term.length in 1..100, "请输入片名")
        requireRemote(!next || !search.running && !search.exhausted && !search.full, "无更多结果")
        val sites = vm.settings.searchSites(SearchMode.MANUAL)
        requireRemote(sites.isNotEmpty(), "请先在投影上配置可搜索的片源")
        searchJob?.cancel()
        val initial = if (next) search.results else emptyList()
        val page = if (next) search.page + 1 else 1
        search = SearchState(term, initial, expected = sites.size, page = page)
        revision++
        searchJob = scope.launch {
            try {
                app.network.search(term, page = page).firstOrNull { response ->
                    // Keep search light even if a provider includes entire series playlists.
                    val previous = search
                    search = withContext(Dispatchers.Default) {
                        val rows = response.films.map { it.copy(lines = emptyList(), summary = "") }
                        previous.append(response.copy(films = rows), initial.size)
                    }
                    revision++
                    search.full
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { search = search.copy(failed = sites.size) }
            if (search.running) search = search.copy(complete = sites.size, exhausted = true)
            revision++
        }
    }

    suspend fun list(request: JSONObject): JSONObject {
        val snapshot = search
        val section = request.getString("section")
        val page = request.optInt("offset").coerceAtLeast(0)
        // Only turn the requested slice into films and browser references.
        fun <T> slice(rows: List<T>, pick: (T) -> Pick): Pair<Int, List<Pick>> {
            val start = minOf(page, rows.size)
            return rows.size to rows.subList(start, minOf(start + 30, rows.size)).map(pick)
        }
        val (total, rows) = when (section) {
            "results" -> slice(snapshot.results) { Pick(it) }
            "favorites", "history" -> {
                requireRemote(peer.manager, "需管理权限")
                val marks = vm.library.value.filter { if (section == "history") it.updated > 0 else it.favorite }
                slice(marks) { Pick(it.film(), it.chartSubject(), it) }
            }
            else -> slice(vm.chartRows.find { it.chart.name == section }?.items.orEmpty()) { Pick(it.asFavorite(), it) }
        }
        return json("items" to describe(rows), "total" to total,
            "complete" to snapshot.complete, "expected" to snapshot.expected, "failed" to snapshot.failed,
            "running" to snapshot.running, "more" to (!snapshot.running && !snapshot.exhausted && !snapshot.full))
    }

    suspend fun favorite(id: String, value: Boolean) {
        val pick = item(id)
        val film = if (value) pick.film else favorite(pick)?.film() ?: return
        requireRemote(app.library.setFavorite(film, value), "收藏已达上限")
    }

    suspend fun remove(request: JSONObject) {
        val ids = request.getJSONArray("keys")
        requireRemote(ids.length() in 1..500, "请选择要移除的条目")
        val marks = (0 until ids.length()).map { item(ids.getString(it)).mark ?: throw RemoteError("请刷新片库") }
        app.library.removeSelected(marks, request.getBoolean("history"))
    }

    suspend fun select(caller: Caller, request: JSONObject, selected: suspend (Selection) -> Unit): JSONObject {
        val id = request.getString("key")
        val row = item(id)
        // Only an explicit episode/line selection may use the just-opened detail.
        // A later one-tap play must read the latest bookmark, even for the same title.
        val initial = try {
            opened?.takeIf { request.has("line") && it.first == id && now - openedTime < 120_000 }
                ?.second ?: row.resolve(vm, personal = peer.manager)
        } catch (options: VersionChoices) {
            caller.check()
            if (options.films.isEmpty()) return json("search" to options.title.display())
            return json("choices" to describe(options.films.take(30).map { Pick(it) }))
        }
        caller.check()
        val film = initial.choice.film
        val line = request.optInt("line", initial.choice.line)
        val track = film.lines.getOrNull(line) ?: throw RemoteError("线路已改变")
        val episode = request.optInt("episode", if (line == initial.choice.line) initial.choice.index else 0)
        requireRemote(episode in track.episodes.indices, "集数已改变")
        val choice = Choice(film, line, episode)
        val offset = if (choice.episode.label == initial.choice.episode.label && !request.optBoolean("restart"))
            initial.position else 0L
        if (request.getString("op") == "detail") {
            opened = id to initial
            openedTime = now
            return json("title" to film.title.display(), "summary" to film.summary.display(), "position" to offset,
                "meta" to film.description.display(), "actors" to film.actors.display(),
                "lines" to film.lines.indices.array { index ->
                    val sameEpisode = Matching.episodeIndex(choice, film, film.lines[index])
                    val alternative = if (index == line) choice else Choice(film, index, sameEpisode ?: 0)
                    listOf(alternative.sourceName, vm.inspector.known(alternative).lineLabel(alternative.track.name))
                        .filter(String::isNotBlank).joinToString(" · ").display()
                }, "line" to line, "episode" to episode,
                "episodes" to track.episodes.array { it.label.display() })
        }
        selected(Selection(choice, offset, initial.local))
        return json("ok" to true)
    }
}

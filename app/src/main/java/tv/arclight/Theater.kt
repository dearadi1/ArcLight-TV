package tv.arclight

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tv.arclight.data.*
import tv.arclight.download.OfflineMeta
import tv.arclight.download.Quality
import tv.arclight.download.SavedItem
import tv.arclight.download.WAIT_FOR_DOWNLOAD
import tv.arclight.download.WatchedFolder
import tv.arclight.download.folderKey
import tv.arclight.download.playbackCopy
import tv.arclight.download.lineCopy
import tv.arclight.download.localSelection
import tv.arclight.playback.DetailPreview
import tv.arclight.playback.PreviewBuffer
import tv.arclight.remote.Pick
import tv.arclight.remote.RemoteError
import tv.arclight.remote.Selection
import tv.arclight.remote.VersionChoices
import tv.arclight.remote.requireRemote
import tv.arclight.remote.resolve
import java.io.File
import java.time.LocalDate

enum class Page(val label: String) {
    HOME("首页"), SEARCH("搜索"), LIBRARY("片库"), SAVED("下载"), SITES("片源"), DETAIL("详情"), PLAYER("播放")
}

data class Viewing(
    val choice: Choice, val position: Long = 0, val saved: SavedItem? = null,
    val demo: Boolean = false, val downloadsOnly: Boolean = false,
) {
    internal val instance = Any()
    internal var previewBuffer: PreviewBuffer? = null
}

data class SearchState(
    val query: String = "", val results: List<Film> = emptyList(), val complete: Int = 0,
    val expected: Int = 0, val failed: Int = 0, val page: Int = 1, val exhausted: Boolean = false,
    val fromChart: Boolean = false,
) {
    val full get() = results.size >= MAX_SEARCH_RESULTS
    val running get() = !full && complete < expected

    private fun merge(incoming: List<Film>): List<Film> {
        if (incoming.isEmpty()) return results
        val seen = results.mapTo(hashSetOf()) { it.key }
        val additions = incoming.asSequence().filter { seen.add(it.key) }
            .take(MAX_SEARCH_RESULTS - results.size).toList()
        return if (additions.isEmpty()) results else results + additions
    }

    internal fun append(response: ResponsePage, initialSize: Int): SearchState {
        if (full) return this
        val merged = merge(response.films)
        val done = complete + 1
        return copy(results = merged, complete = done,
            failed = failed + if (response.failed) 1 else 0,
            exhausted = merged.size >= MAX_SEARCH_RESULTS || done == expected && merged.size == initialSize)
    }
}

class Theater(application: Application) : AndroidViewModel(application) {
    val app = application as ArcLightApp
    val sources = app.sources.state
    internal val lastInteraction = MutableStateFlow(0L)
    internal val releases by lazy {
        ReleaseCheck(BuildConfig.VERSION_NAME, android.os.SystemClock::elapsedRealtime, app.updates, app.network::latestRelease)
    }
    val settings get() = sources.value ?: Settings()
    internal var detailPreview: DetailPreview? = null
    internal val inspector by lazy { tv.arclight.playback.TrackInspector(app) }
    private val libraryLoaded = CompletableDeferred<Unit>()
    val library = app.library.all().onStart { app.library.trimHistory() }
        .onEach { libraryLoaded.complete(Unit) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val offline = app.offline
    val staged get() = File(app.filesDir, "incoming.json")
    var page by mutableStateOf(Page.HOME)
        private set
    private var beforeDetail = Page.HOME
    private var beforePlayer = Page.HOME
    private var interruptedDetail: Choice? = null
    var viewing by mutableStateOf<Viewing?>(null, androidx.compose.runtime.referentialEqualityPolicy())
        private set
    var detail by mutableStateOf<Choice?>(null)
        private set
    var downloadDetail by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    var search by mutableStateOf(SearchState())
        private set
    var selectedResult by mutableStateOf("")
    var homeSelection = ""
    var restoredCollection = ""
    var downloadFolder by mutableStateOf<String?>(null)
        private set
    var focusedFolder = ""
    var focusedDownload = ""
    internal var onlineDownloadFocus = ""
    var historyTab: Boolean? = null
    var searchFilter by mutableStateOf("")
    internal val remote by lazy { tv.arclight.remote.RemoteHub(this, viewModelScope) }
    internal var showingQueue by mutableStateOf(false)
    internal var queueVersions by mutableStateOf<List<Film>>(emptyList())
    private val charts = Charts(File(app.noBackupFilesDir, "charts-v1"), app.network::chartJson)
    private val dailyFilms = DailyFilms(File(app.noBackupFilesDir, "charts-v1/daily.json"), app.network::chartJson)
    internal var dailyPool by mutableStateOf<DailyPool?>(null)
        private set
    internal var homeDate by mutableStateOf(LocalDate.now())
        private set
    internal var dailyReady by mutableStateOf(false)
        private set
    private val posters = ChartPosters(File(app.cacheDir, "chart-art-v1"), app.network::previewFilms)
    private val online = app.online
    var chartRows by mutableStateOf<List<ChartRow>>(emptyList())
        private set
    var chartLoading by mutableStateOf(true)
        private set
    var chartSnapshotReady by mutableStateOf(false)
        private set
    private var chartJob: Job? = null
    // A single arriving cover should invalidate only subscribers of that film.
    private val artwork = mutableMapOf<String, androidx.compose.runtime.MutableState<Film?>>()
    private val artworkRequests = KeyedLock<String>()
    private val misses = mutableMapOf<String, Long>()
    var preview by mutableStateOf<Preview?>(null)
        private set
    internal var siteExport by mutableStateOf<SiteFile?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var queueText by mutableStateOf("")
        private set
    var notice by mutableStateOf("")
        private set
    private var messageJob: Job? = null
    private var searchJob: Job? = null
    private var screenJob: Job? = null
    private var queueJob: Job? = null
    private var queueFolders = emptySet<String>()

    init {
        viewModelScope.launch {
            sources.filterNotNull().first()
            offline.reopen()
            sources.filterNotNull().map { it.active }.distinctUntilChanged().collect {
                remote.syncSites()
                queueVersions = emptyList()
            }
        }
    }

    private var lastChartLoad: Long? = null

    // 空片库也算读取完成。只等首屏所需的本机快照，联网刷新和图片加载仍可继续。
    internal suspend fun awaitHomeSnapshot() {
        libraryLoaded.await()
        offline.snapshot()
        snapshotFlow { chartSnapshotReady }.first { it }
    }

    fun refreshCharts(automatic: Boolean = false) {
        if (page != Page.HOME || chartJob?.isActive == true) return
        val today = LocalDate.now()
        val last = lastChartLoad
        if (automatic && last != null && reuseCharts(android.os.SystemClock.elapsedRealtime() - last,
                homeDate == today, chartRows.isNotEmpty())) return
        chartJob = viewModelScope.launch {
            chartLoading = true
            try {
                if (!chartSnapshotReady) dailyPool = dailyFilms.saved()
                val batch = async {
                    if (online) dailyFilms.refresh(today, dailyPool) else dailyPool
                }
                val rows = (if (chartRows.isEmpty()) charts.saved() else chartRows.associateBy { it.chart }).toMutableMap()
                fun publish() {
                    chartRows = Chart.entries.mapNotNull(rows::get)
                }
                publish()
                if (dailyPool != null && !dailyReady) {
                    homeDate = dailyPool!!.day
                    dailyReady = true
                }
                chartSnapshotReady = true
                if (online) charts.refresh(rows.toMap()).collect { row ->
                    rows[row.chart] = row
                    // Prefer the high-rated films on cold start. Never displace an existing focused shelf.
                    if (Chart.ACCLAIMED in rows || chartRows.isNotEmpty()) publish()
                }
                publish()
                dailyPool = batch.await()
                homeDate = today
                dailyReady = true
                val current = chartRows.flatMapTo(mutableSetOf()) { row -> row.items.map { it.id } }
                dailyPool?.let { pool ->
                    (pool.classics + pool.discoveries).mapTo(current) { it.id }
                }
                artwork.keys.toList().filterNot(current::contains).forEach { artwork.remove(it) }
                misses.keys.retainAll(current)
                posters.clean()
                app.years.clean()
                app.cinema.clean()
                lastChartLoad = android.os.SystemClock.elapsedRealtime()
            } finally {
                chartSnapshotReady = true
                chartLoading = false
            }
        }
    }

    private fun artCell(subject: Subject) = artwork.getOrPut(subject.id) { mutableStateOf(null) }

    fun artworkFor(subject: Subject): Film? = artCell(subject).value

    suspend fun loadArtwork(subject: Subject): Film? = artworkRequests.run(subject.id) {
        val cell = artCell(subject)
        cell.value?.let { return@run it }
        if (page != Page.HOME || (misses[subject.id] ?: 0L) > android.os.SystemClock.elapsedRealtime()) return@run null
        val enabled = settings.active
        val film = posters.resolve(subject, enabled, online)
        if (enabled != settings.active || artwork[subject.id] !== cell) return@run null
        if (film != null) cell.value = film
        else misses[subject.id] = android.os.SystemClock.elapsedRealtime() + 45_000
        film
    }

    fun notify(text: String) {
        notice = text
        messageJob?.cancel()
        messageJob = viewModelScope.launch { delay(3400); notice = "" }
    }

    fun open(section: Page) {
        screenJob?.cancel()
        showingQueue = false
        queueVersions = emptyList()
        busy = false
        preview = null
        siteExport = null
        if (section == Page.SAVED && page != Page.PLAYER && page != Page.DETAIL) {
            downloadFolder = null
            focusedFolder = ""
            focusedDownload = ""
            onlineDownloadFocus = ""
        }
        if (page == Page.PLAYER) {
            if (section == Page.DETAIL) interruptedDetail?.let { detail = it }
            interruptedDetail = null
        }
        // Downloads refreshes on composition. Only an already visible page (e.g. a
        // second notification tap) needs an explicit index read here.
        if (section == Page.SAVED && page == section) offline.refresh()
        page = section
        if (section != Page.PLAYER) viewing = null
    }

    fun enterFolder(key: String) {
        focusedFolder = key
        downloadFolder = key
    }

    fun leaveFolder() {
        downloadFolder = null
        onlineDownloadFocus = ""
    }

    fun leavePlayer() {
        if (page == Page.PLAYER) open(beforePlayer)
    }

    fun back() {
        when {
            busy -> { screenJob?.cancel(); busy = false }
            siteExport != null -> siteExport = null
            preview != null -> preview = null
            page == Page.PLAYER -> leavePlayer()
            page == Page.DETAIL -> open(beforeDetail)
            page == Page.SAVED && downloadFolder != null -> leaveFolder()
            page != Page.HOME -> open(Page.HOME)
        }
    }

    fun find(next: Boolean = false) {
        if (next && (search.running || search.exhausted || search.full)) return
        val term = if (next) search.query else query.trim()
        if (term.isBlank()) return notify("请先输入片名")
        val expected = settings.searchSites(SearchMode.MANUAL).size
        if (expected == 0) return notify("请先启用可搜索的片源")
        searchJob?.cancel()
        selectedResult = ""
        if (!next) searchFilter = ""
        val initial = if (next) search.results else emptyList()
        val num = if (next) search.page + 1 else 1
        search = SearchState(term, initial, expected = expected, page = num)
        searchJob = viewModelScope.launch {
            // Stop remaining requests once this search has filled the entire list.
            app.network.search(term, page = num).firstOrNull { response ->
                search = search.append(response, initial.size)
                search.full
            }
        }
    }

    private fun operation(error: String, block: suspend () -> Unit) {
        if (busy) return
        screenJob = viewModelScope.launch {
            busy = true
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: RemoteError) { notify(e.reason) }
            catch (_: Exception) { notify(error) }
            finally { if (kotlinx.coroutines.currentCoroutineContext()[Job]?.isCancelled != true) busy = false }
        }
    }

    fun previewFile(uri: Uri? = null) = operation("无法读取配置，请检查文件和 sites 数组") {
        val file = withContext(Dispatchers.IO) {
            val input = if (uri != null) app.contentResolver.openInputStream(uri)
                else if (BuildConfig.DEBUG) staged.inputStream() else null
            val result = SiteParser.preview(requireNotNull(input).use { it.readBounded() })
            if (uri == null && BuildConfig.DEBUG) staged.delete()
            result
        }
        if (file.sites.isEmpty()) notify("文件中没有可导入的片源") else preview = file
    }

    fun previewLink(url: String, plain: Boolean) = operation("读取失败，请检查地址、网络或明文选项") {
        preview = app.network.importFrom(url, plain)
    }

    internal fun clearSearch() {
        resetSearch()
        artwork.values.forEach { it.value = null }
        artwork.clear()
        misses.clear()
        viewModelScope.launch { posters.clean(clear = true) }
    }

    fun filterBy(key: String) {
        searchFilter = key
        selectedResult = ""
    }

    fun resetSearch() {
        searchJob?.cancel()
        search = SearchState()
        selectedResult = ""
        searchFilter = ""
        query = ""
    }

    fun applyPreview(plain: Boolean) {
        val data = preview ?: return
        operation("未导入，请选择可用的片源") {
            app.sources.replace(data, plain)
            clearSearch()
            preview = null
            notify("已导入 ${data.accepted(plain).size} 个片源")
        }
    }

    internal fun prepareSiteExport() = operation("无法导出片源，配置文件不能超过 2 MB") {
        val snapshot = settings
        if (snapshot.sites.isEmpty()) return@operation notify("还没有可导出的片源")
        siteExport = withContext(Dispatchers.Default) { SiteFile(snapshot) }
    }

    internal fun saveSiteFile(file: SiteFile, destination: Uri?) {
        siteExport = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (destination != null) file.write(app.contentResolver, destination)
                    else if (Build.VERSION.SDK_INT >= 29) file.saveInDownloads(app.contentResolver)
                    else error("No document picker")
                }
                notify(if (destination == null) "已保存到下载目录 · ${file.name}" else "已导出 ${file.count} 个片源")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notify("保存失败，请检查存储空间或改用分享文件") }
        }
    }

    fun forgetSites() = operation("清除失败") {
        app.sources.clear()
        clearSearch()
        notify("已清除片源")
    }

    fun toggle(site: Site) = operation("设置未保存") {
        app.sources.changeSite(site.key)
        clearSearch()
    }

    fun setTracks(value: TrackPreferences) = operation("播放偏好未保存") { app.sources.tracks(value) }
    fun autoSwitch(value: Boolean) = operation("设置未保存") { app.sources.automatic(value) }
    fun reduceMotion(value: Boolean) = operation("设置未保存") { app.sources.reducedMotion(value) }
    // A quick tab change cancels the current page's lookups, never a confirmed choice.
    private fun changeWallpaper(error: String, save: suspend () -> Unit) {
        viewModelScope.launch {
            try { save() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { notify(error) }
        }
    }
    fun wallpaper(value: Wallpaper, file: String) = changeWallpaper("背景未保存") {
        if (value == Wallpaper.DEVICE) app.wallpaper.select(file) else app.wallpaper.choose(value)
    }
    fun importWallpaper(image: Uri) = changeWallpaper("无法读取背景，请选择 32 MB 以内的图片") {
        app.wallpaper.importImage(image)
    }
    fun deleteWallpaper(file: String) = changeWallpaper("背景未删除") { app.wallpaper.delete(file) }
    fun downloadThreads(count: Int) = operation("线程设置未保存") { app.sources.downloadThreads(count) }
    fun downloadEpisodes(count: Int) = operation("并行集数未保存") { app.sources.downloadEpisodes(count) }
    fun removeWatchedOnExit(enabled: Boolean) = operation("设置未保存") {
        app.sources.removeWatchedOnExit(enabled)
    }
    fun allowPlain(value: Boolean) = operation("设置未保存") { app.sources.allowHttp(value); clearSearch() }
    fun forgetHistory() = operation("清除失败") { app.library.forgetHistory(); notify("已清除观看历史") }
    fun forget(mark: Bookmark) = operation("删除观看记录失败") { app.library.forget(mark) }
    fun favorite(film: Film, value: Boolean) = operation("收藏未保存") {
        if (!app.library.setFavorite(film, value)) notify("收藏已达 $MAX_FAVORITES 条，请在片库长按确定键取消收藏")
    }

    internal fun onlineDetails(film: Film, subject: Subject?, history: Bookmark?) {
        if (page == Page.LIBRARY) restoredCollection = film.key
        val saved = history ?: subject?.historyIn(library.value)
        val provider = saved?.takeIf { mark -> settings.active.any { it.key == mark.siteKey } }
        when {
            provider != null -> loadDetails(provider.film(), resume = false)
            subject != null -> explore(subject)
            settings.active.none { it.key == film.siteKey } -> notify("请先在片源设置中启用原片源")
            else -> details(film)
        }
    }

    fun details(film: Film, resume: Boolean = false) {
        if (page == Page.SEARCH) selectedResult = film.key
        if (page == Page.LIBRARY) restoredCollection = film.key
        loadDetails(film, resume)
    }

    private fun loadDetails(film: Film, resume: Boolean) {
        operation("未找到有效线路，可在搜索页选择其他片源") {
            showDetail(app.network.details(film), resume)
        }
    }

    private suspend fun addSelection(selection: Selection, sites: List<Site>) {
        selection.viewing(this)
        requireRemote(sites == settings.active, "片源已更新，请重新选片")
        remote.syncSites()
        remote.enqueue(selection, "本机")
        notify("已加入待播列表 · ${selection.choice.film.title}")
    }

    internal fun addToQueue(film: Film, subject: Subject? = null, history: Bookmark? = null) =
        operation("无法加入待播列表，请检查片源或下载内容") {
            val sites = settings.active
            val saved = history ?: subject?.historyIn(library.value)
            val pick = if (saved != null && saved.siteKey.isNotBlank() &&
                (subject == null || sites.any { it.key == saved.siteKey } || offline.entries.value.playbackCopy(saved) != null)) {
                Pick(saved.film(), mark = saved)
            } else Pick(film, subject, history)
            try {
                addSelection(pick.resolve(this@Theater, personal = true), sites)
            } catch (choices: VersionChoices) {
                requireRemote(sites == settings.active, "片源已更新，请重新选片")
                requireRemote(choices.films.isNotEmpty(), "没有匹配的影片，请先搜索或启用片源")
                queueVersions = choices.films
            }
        }

    internal fun addToQueue(item: SavedItem) = operation("本地文件已变化，请重新选择") {
        val sites = settings.active
        val entries = offline.snapshot()
        val copy = entries.firstOrNull { it.request.id == item.request.id && it.playable && it.startedAt == item.startedAt }
            ?: throw RemoteError("本地文件已变化，请重新选择")
        val mark = Bookmark.from(copy.meta.film()).copy(label = copy.meta.label, line = copy.meta.line)
        val choice = entries.localSelection(mark, copy)
        addSelection(Selection(choice, app.library.get(mark.key)?.positionFor(choice) ?: 0L, true), sites)
    }

    fun openCollection(item: Bookmark, history: Bookmark, recent: Boolean) {
        historyTab = recent
        restoredCollection = item.key
        // A chart favorite can still be matched again if its previous provider is unavailable.
        val resume = history.canResume() && (item.key == history.key ||
            settings.active.any { it.key == history.siteKey } || offline.entries.value.playbackCopy(history) != null)
        bookmark(if (resume) history else item, resume)
    }

    fun bookmark(mark: Bookmark, resume: Boolean = false) {
        mark.chartSubject()?.let { explore(it); return }
        operation("无法读取影片，请检查原片源或下载内容") {
            val entries = offline.snapshot()
            val copy = entries.playbackCopy(mark)
            if (copy != null) {
                if (resume && !copy.playable) return@operation notify(WAIT_FOR_DOWNLOAD)
                val choice = entries.localSelection(mark, copy)
                if (resume) {
                    show(Viewing(choice, mark.positionFor(choice), copy, downloadsOnly = true))
                } else {
                    beforeDetail = page
                    downloadDetail = true
                    detail = choice
                    page = Page.DETAIL
                }
            } else {
                showDetail(app.network.details(mark.film()), resume)
            }
        }
    }

    private var matchedDetail: Choice? = null

    internal fun detailPosition(choice: Choice, mark: Bookmark?) =
        mark?.positionFor(choice, matchedLine = matchedDetail === choice) ?: 0L

    private suspend fun showDetail(full: Film, resume: Boolean = false) {
        val mark = app.library.get(full.key)
        val selection = preferredChoice(full, mark)
        if (page != Page.DETAIL && page != Page.PLAYER) beforeDetail = page
        downloadDetail = false
        detail = selection
        matchedDetail = selection.takeIf { mark != null && it.episode.label != mark.label && settings.tracks.matchesSources }
        page = Page.DETAIL
        if (resume) startPlayback(selection, preferLocal = true)
    }

    internal fun listingInfo(film: Film) = film.listingInfo(settings.tracks, inspector::known)

    internal suspend fun inspectListing(film: Film): MediaInfo {
        val preferences = settings.tracks
        if (!online || !preferences.matchesSources) return listingInfo(film)
        val full = if (film.lines.isNotEmpty()) film else withTimeoutOrNull(1_500) {
            optional { app.network.details(film) }
        } ?: return listingInfo(film)
        val candidate = full.listingTrack(preferences, inspector::known) ?: return full.advertised()
        val copy = offline.entries.value.lineCopy(candidate.choice)
        if (copy != null) return copy.meta.selectedTracks ?: candidate.info
        if (candidate.info.satisfies(preferences)) return candidate.info
        inspector.inspect(candidate.choice)
        return listingInfo(full)
    }

    internal suspend fun preferredChoice(film: Film, mark: Bookmark?): Choice {
        val original = mark?.restore(film) ?: Choice(film, 0, 0)
        val preferences = settings.tracks
        if (!preferences.matchesSources || film.lines.size == 1 || offline.entries.value.playbackCopy(original) != null)
            return original
        return original.sameEpisodeOptions().asFlow()
            .preferredSource(preferences, inspector::known, inspector::inspect) ?: original
    }

    internal suspend fun resolveSubject(subject: Subject): LookupResult {
        val preferences = settings.tracks
        val preview = artworkFor(subject)
        if (!preferences.matchesSources) return lookup.resolve(subject, preview)
        return lookup.resolve(subject, preview) { films ->
            films.transform { film ->
                val first = Choice(film, 0, 0)
                for (option in first.sameEpisodeOptions()) emit(option)
            }.preferredSource(preferences, inspector::known, inspector::inspect)?.film
        }
    }

    private val lookup = SubjectLookup(
        search = { app.network.search(it) },
        year = { app.years.resolve(it, online) },
        details = { app.network.details(it) }
    )

    fun explore(subject: Subject) {
        if (settings.searchSites(SearchMode.MANUAL).isEmpty()) {
            open(Page.SITES)
            return
        }
        operation("未找到可用正片，请在搜索中选择其他版本") {
            val result = resolveSubject(subject)
            if (result.selected != null) {
                showDetail(result.selected)
            } else {
                resetSearch()
                query = subject.title
                search = SearchState(query, result.choices, complete = result.received, expected = result.received,
                    failed = result.failed, exhausted = true, fromChart = true)
                selectedResult = result.choices.firstOrNull()?.key.orEmpty()
                page = Page.SEARCH
            }
        }
    }

    fun select(choice: Choice) {
        if (choice !== matchedDetail) matchedDetail = null
        detail = choice
    }

    fun play(choice: Choice, preferLocal: Boolean = true) = operation("无法打开播放内容") {
        startPlayback(choice, preferLocal)
    }

    private suspend fun startPlayback(choice: Choice, preferLocal: Boolean) {
        val copy = if (preferLocal) offline.snapshot().playbackCopy(choice) else null
        if (copy != null && !copy.playable) return notify(WAIT_FOR_DOWNLOAD)
        if (downloadDetail && copy == null) return notify("本地缓存已变更，请重新选集")
        val pos = detailPosition(choice, library.value.firstOrNull { it.key == choice.film.key })
        val intent = Viewing(choice, pos, copy, downloadsOnly = downloadDetail)
        if (page == Page.DETAIL && copy == null) intent.previewBuffer = detailPreview?.handoff(choice, pos)
        show(intent)
    }

    fun playSaved(selected: SavedItem) {
        val item = offline.entries.value.firstOrNull { it.request.id == selected.request.id && it.playable }
            ?: return notify("下载状态已改变，请重新选择")
        // Provide the same local-only episode list when starting in a folder
        // as when starting from a library bookmark.
        val selectedMark = Bookmark.from(item.meta.film()).copy(label = item.meta.label, line = item.meta.line)
        val choice = offline.entries.value.localSelection(selectedMark, item)
        val pos = library.value.firstOrNull { it.key == choice.film.key }?.positionFor(choice) ?: 0L
        show(Viewing(choice, pos, saved = item, downloadsOnly = true))
    }

    fun sample() {
        val film = Film("internal", "本机", "signal", "声画测试", lines = listOf(
            Line("720p", listOf(Episode("左右声道", "asset:///signal.mp4")))))
        show(Viewing(Choice(film, 0, 0), demo = true))
    }

    internal fun showRemote(intent: Viewing) {
        screenJob?.cancel()
        busy = false
        preview = null
        siteExport = null
        if (page == Page.DETAIL || page == Page.PLAYER && beforePlayer == Page.DETAIL && interruptedDetail == null)
            interruptedDetail = detail
        show(intent)
    }

    private fun show(intent: Viewing) {
        showingQueue = false
        queueVersions = emptyList()
        if (page != Page.PLAYER) beforePlayer = page
        viewing = intent
        page = Page.PLAYER
    }

    fun download(batch: List<Choice>, quality: Quality) {
        if (batch.isEmpty()) return notify("请选择要下载的剧集")
        if (queueJob?.isActive == true) return notify("上一批仍在解析，请稍候")
        queueJob = viewModelScope.launch {
            queueFolders = batch.mapTo(mutableSetOf()) { OfflineMeta.from(it).folderKey() }
            var added = 0
            var failed = 0
            try {
                batch.forEachIndexed { index, choice ->
                    queueText = "正在解析 ${index + 1} / ${batch.size}"
                    try {
                        if (offline.enqueue(choice, quality)) added++
                    } catch (_: TimeoutCancellationException) { failed++ }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failed++ }
                }
                val skipped = batch.size - added - failed
                notify(listOfNotNull("已加入 $added 集",
                    if (skipped > 0) "已有 $skipped 集" else null,
                    if (failed > 0) "$failed 集无法下载，请检查线路或授权" else null).joinToString("  ·  "))
            } finally {
                queueText = ""
                queueFolders = emptySet()
            }
        }
    }

    internal fun exitFolders() = optional { offline.exitFolders().filterNot { it.key in queueFolders } }.orEmpty()

    internal suspend fun confirmedExit(folders: List<WatchedFolder>) {
        queueJob?.cancel()
        if (folders.isEmpty() || page != Page.HOME) return
        // If the index is unavailable, keep the files and still allow the user to exit.
        kotlinx.coroutines.withTimeoutOrNull(2_500) { optional { offline.removeFinished(folders) } }
    }

    fun cancelQueue() {
        queueJob?.cancel()
        notify("已停止解析，已加入的任务保留")
    }

    fun restore(item: SavedItem) = operation("可用空间不足，请先清理") { offline.resume(item) }
    fun deleteFolder(key: String, snapshot: List<SavedItem>) = operation("删除下载失败") {
        if (key in queueFolders || !offline.deleteFolderIfCurrent(key, snapshot)) {
            notify("下载已变化，请重新选择文件夹")
        }
    }
    fun restoreFolder(items: List<SavedItem>) = operation("可用空间不足，请先清理") {
        offline.resumeFolder(items)
    }
    fun repair(item: SavedItem) = operation("重新获取失败，请检查片源、网络或可用空间") {
        offline.repair(item)
        notify("已重新获取地址，正在更新缓存")
    }
}

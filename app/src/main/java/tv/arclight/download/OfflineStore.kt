package tv.arclight.download

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.DownloaderFactory
import androidx.media3.exoplayer.scheduler.Requirements
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.arclight.ArcLightApp
import tv.arclight.BuildConfig
import tv.arclight.data.Choice
import tv.arclight.playback.online
import java.io.File
import java.util.concurrent.ConcurrentHashMap

const val STOP_USER = 1
const val STOP_SPACE = 2
const val STOP_LIMIT = 3
internal const val STOP_PLAYBACK = 4
const val RESERVE = 256L * 1024 * 1024

data class SavedItem(
    val request: DownloadRequest, val meta: OfflineMeta,
    val state: Int, val reason: Int, val bytes: Long, val percent: Float, val unmet: Int, val damaged: Boolean = false,
    val speed: Long = 0, val startedAt: Long = 0,
) {
    val completed get() = state == Download.STATE_COMPLETED && !damaged
    val canPause get() = !damaged && (state == Download.STATE_DOWNLOADING || state == Download.STATE_QUEUED ||
        state == Download.STATE_STOPPED && reason == STOP_PLAYBACK)
    val streaming get() = canPause && readyForPlayback(percent, bytes)
    val playable get() = completed || streaming
    internal fun sameAvailability(other: SavedItem) =
        state == other.state && reason == other.reason && damaged == other.damaged && playable == other.playable &&
            startedAt == other.startedAt && request == other.request

    val canResume get() = state == Download.STATE_STOPPED && reason != STOP_PLAYBACK || state == Download.STATE_FAILED
    val busy get() = state == Download.STATE_REMOVING || state == Download.STATE_RESTARTING
    val status get() = when (state) {
        Download.STATE_QUEUED -> when {
            unmet and Requirements.DEVICE_STORAGE_NOT_LOW != 0 -> "空间不足，请清理"
            unmet and Requirements.NETWORK != 0 -> "等待网络"
            else -> "排队中"
        }
        Download.STATE_DOWNLOADING -> when {
            percent < 0 || !percent.isFinite() -> "下载中"
            streaming && percent.toInt() == PLAYBACK_THRESHOLD -> "下载中  >10%"
            else -> "下载中  ${percent.toInt().coerceAtMost(100)}%"
        }
        Download.STATE_STOPPED -> when (reason) {
            STOP_SPACE -> "空间不足，请清理"
            STOP_LIMIT -> "已达系统时限"
            STOP_PLAYBACK -> "排队中"
            else -> "已暂停"
        }
        Download.STATE_COMPLETED -> if (damaged) "缓存缺失" else "已下载"
        Download.STATE_FAILED -> "下载失败"
        Download.STATE_REMOVING -> "删除中"
        else -> "准备中"
    }
}

class OfflineStore(private val app: ArcLightApp) {
    private val database = StandaloneDatabaseProvider(app)
    private val directory = File(app.noBackupFilesDir, "media")
    private val cache = SimpleCache(directory, NoOpCacheEvictor(), database)
    private val index = DefaultDownloadIndex(database)
    private val initialThreads = app.sources.state.value?.downloadThreads ?: app.profile.defaults.downloadThreads
    private val pools = EpisodePools(initialThreads)
    private val meters = mutableMapOf<String, DownloadSpeed>()
    private val service = OfflineService::class.java
    private val pending = mutableMapOf<String, DownloadRequest>()
    private val submitted = mutableMapOf<String, String>()
    private val finished = app.getSharedPreferences("offline_finished", Context.MODE_PRIVATE)
    private val _entries = MutableStateFlow<List<SavedItem>>(emptyList())
    val entries = _entries.asStateFlow()
    // 百分比和速度只影响下载页，浏览页面仅在可播状态或副本变化时重新计算。
    internal val browsing = entries.distinctUntilChanged { old, new ->
        old.size == new.size && old.indices.all { old[it].sameAvailability(new[it]) }
    }.stateIn(app.appScope, SharingStarted.Eagerly, emptyList())
    private val initialized = MutableStateFlow(false)
    suspend fun snapshot(): List<SavedItem> {
        initialized.first { it }
        return entries.value
    }
    private val _free = MutableStateFlow(0L)
    val free = _free.asStateFlow()
    private val _used = MutableStateFlow(0L)
    val used = _used.asStateFlow()
    private var revision = 0
    private var polling = false
    private var refreshScheduled = false
    private val checked = ConcurrentHashMap<String, Boolean>()
    private var watching = false
    private var priorityId: String? = null
    private var previewOwner: Any? = null
    internal var effectiveThreads = initialThreads
        private set
    private fun availableBytes() = StatFs(app.noBackupFilesDir.path).availableBytes

    fun markDamaged(id: String) {
        checked[id] = false
        refresh()
    }

    // Index completion alone cannot detect files removed by a cleaner. Check once at cold start
    // and again after a repair. A read error catches individual holes in short or reused segments.
    private fun hasMedia(row: Download, keys: Map<String, List<String>>): Boolean {
        val id = row.request.id
        val main = "$id|${row.request.uri}"
        if (!cache.isCached(main, 0, 1)) return false
        val actual = keys[id].orEmpty().sumOf { key -> cache.getCachedSpans(key).sumOf { it.length } }
        return actual > 0 && actual >= row.bytesDownloaded
    }

    fun playback(item: SavedItem): DataSource.Factory {
        require(item.playable)
        val id = item.request.id
        if (item.completed) return offlineReader(cache, id)
        return DownloadPlayback(cache, id) {
            entries.value.firstOrNull { it.request.id == id && it.request.uri == item.request.uri }
        }
    }

    private val factory = DownloaderFactory { request ->
        EpisodeDownloader(request.id, cache, pools) { executor ->
            val meta = OfflineMeta.parse(request.data)
            val writer = episodeCache(cache, request.id).setUpstreamDataSourceFactory(app.online(meta.site))
            val media = DefaultDownloaderFactory(writer, executor).createDownloader(request)
            if (request.isWholeFile()) {
                val site = app.sources.state.value?.active?.find { it.key == meta.site }
                FileDownloader(media, request, app.network.client(site), executor, cache)
            } else media
        }
    }

    val manager = DownloadManager(app, index, factory).apply {
        // Start conservatively until DataStore has restored the viewer's concurrency limit.
        maxParallelDownloads = app.sources.state.value?.downloadEpisodes ?: 1
        requirements = Requirements(Requirements.NETWORK or Requirements.DEVICE_STORAGE_NOT_LOW)
        addListener(object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) {
                balanceQueue(downloadManager)
                refresh()
            }
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                submitted.remove(download.request.id)
                scheduleRefresh()
            }
            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                val id = download.request.id
                checked.remove(id)
                finished.edit { remove(id) }
                submitted.remove(id)
                pending.remove(id)?.let {
                    submitted[id] = OfflineMeta.parse(it.data).folderKey()
                    downloadManager.addDownload(it)
                }
                scheduleRefresh()
            }
            override fun onRequirementsStateChanged(downloadManager: DownloadManager, requirements: Requirements,
                                                    notMetRequirements: Int) = refresh()
        })
    }

    init {
        app.appScope.launch {
            app.sources.state.filterNotNull().map { it.downloadThreads to it.downloadEpisodes }
                .distinctUntilChanged().collect {
                    applyLimits()
                }
        }
    }

    /** A foreground player borrows bandwidth without overwriting the user's preferences. */
    internal fun setWatching(active: Boolean, episode: String? = null) {
        previewOwner = null
        applyWatching(active, episode)
    }

    // Preview disposal can overlap a transition into the full-screen player.
    // An outgoing surface must never undo the new player's download priority.
    internal fun beginPreview(owner: Any, episode: String?) {
        if (watching && previewOwner == null) return
        previewOwner = owner
        applyWatching(true, episode)
    }

    internal fun endPreview(owner: Any) {
        if (previewOwner !== owner) return
        previewOwner = null
        applyWatching(false, null)
    }

    private fun applyWatching(active: Boolean, episode: String?) {
        val preferred = episode.takeIf { active }
        if (watching == active && priorityId == preferred) return
        watching = active
        priorityId = preferred
        applyLimits()
    }

    private fun applyLimits() {
        val preferences = app.sources.state.value
        val configured = preferences?.downloadThreads ?: initialThreads
        effectiveThreads = if (watching) app.profile.playbackThreads(configured) else configured
        pools.resize(effectiveThreads)
        manager.maxParallelDownloads = if (watching) 1 else preferences?.downloadEpisodes ?: 1
        if (BuildConfig.DEBUG) Log.i("ArcLight", "event=download_limits playing=$watching " +
            "episodes=${manager.maxParallelDownloads} threads=$effectiveThreads")
        if (manager.isInitialized) balanceQueue(manager)
    }

    // Hold earlier queued requests AND a later one that may already own the sole slot.
    // Only our own holds are lifted on release, including after process death.
    private fun balanceQueue(downloads: DownloadManager) {
        val rows = downloads.currentDownloads
        val preferred = priorityId
        val target = if (preferred == null) -1 else rows.indexOfFirst {
            it.request.id == preferred && (it.state == Download.STATE_DOWNLOADING ||
                it.state == Download.STATE_QUEUED || it.stopReason == STOP_PLAYBACK)
        }
        for (i in rows.indices.reversed()) {
            val row = rows[i]
            val hold = target >= 0 && i != target &&
                (i < target || row.state == Download.STATE_DOWNLOADING || row.stopReason == STOP_PLAYBACK)
            if (hold && (row.state == Download.STATE_QUEUED || row.state == Download.STATE_DOWNLOADING)) {
                downloads.setStopReason(row.request.id, STOP_PLAYBACK)
            } else if (!hold && row.state == Download.STATE_STOPPED && row.stopReason == STOP_PLAYBACK) {
                downloads.setStopReason(row.request.id, Download.STOP_REASON_NONE)
            }
        }
    }

    // A folder operation can emit dozens of callbacks in a single frame. Read the index once.
    private fun scheduleRefresh() {
        if (refreshScheduled) return
        refreshScheduled = true
        app.appScope.launch {
            delay(50)
            refreshScheduled = false
            balanceQueue(manager)
            refresh()
        }
    }

    fun refresh() {
        val run = ++revision
        app.appScope.launch {
            val current = manager.currentDownloads.associateBy { it.request.id }
            val previous = _entries.value
            val unmet = manager.notMetRequirements
            val result = withContext(Dispatchers.IO) {
                val known = previous.associateBy { it.request.id }
                val storage = availableBytes()
                val saved = cache.cacheSpace
                val keys by lazy { cache.keys.groupBy { it.substringBefore('|') } }
                val items = buildList {
                    index.getDownloads().use { cursor ->
                        while (cursor.moveToNext()) {
                            val persisted = cursor.download
                            val row = current[persisted.request.id] ?: persisted
                            val meta = known[row.request.id]?.takeIf { it.request.data.contentEquals(row.request.data) }
                                ?.meta ?: OfflineMeta.parse(row.request.data)
                            val damaged = row.state == Download.STATE_COMPLETED &&
                                !checked.getOrPut(row.request.id) { hasMedia(row, keys) }
                            add(SavedItem(row.request, meta, row.state, row.stopReason, row.bytesDownloaded,
                                row.percentDownloaded, unmet, damaged, startedAt = row.startTimeMs))
                        }
                    }
                }
                Triple(storage, saved, items)
            }
            if (run != revision) return@launch
            _free.value = result.first
            _used.value = result.second
            val now = SystemClock.elapsedRealtime()
            meters.keys.retainAll(result.third.filter { it.state == Download.STATE_DOWNLOADING }
                .mapTo(mutableSetOf()) { it.request.id })
            _entries.value = result.third.map { item ->
                if (item.state != Download.STATE_DOWNLOADING) item else {
                    val meter = meters.getOrPut(item.request.id) { DownloadSpeed() }
                    item.copy(speed = meter.sample(item.request.id, item.bytes, now))
                }
            }
            if (manager.isInitialized) initialized.value = true
            if (result.first < RESERVE) {
                result.third.filter { it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED }
                    .forEach { manager.setStopReason(it.request.id, STOP_SPACE) }
            }
            if (!polling && current.values.any { it.state == Download.STATE_DOWNLOADING }) {
                polling = true
                delay(750)
                polling = false
                refresh()
            }
        }
    }

    suspend fun enqueue(choice: Choice, quality: Quality): Boolean {
        val id = OfflineMeta.from(choice).downloadId
        val existing = withContext(Dispatchers.IO) { index.getDownload(id) }
        if (existing != null || id in pending || id in submitted) return false
        val request = app.prepareDownload(choice, quality)
        val reason = if (spaceAvailable()) Download.STOP_REASON_NONE else STOP_SPACE
        submitted[id] = OfflineMeta.parse(request.data).folderKey()
        try {
            DownloadService.sendAddDownload(app, service, request, reason, true)
        } catch (e: Exception) {
            submitted.remove(id)
            throw e
        }
        return true
    }

    private suspend fun spaceAvailable() = withContext(Dispatchers.IO) { availableBytes() >= RESERVE }

    fun remove(item: SavedItem) {
        pending.remove(item.request.id)
        DownloadService.sendRemoveDownload(app, service, item.request.id, true)
    }

    fun pause(item: SavedItem) {
        DownloadService.sendSetStopReason(app, service, item.request.id, STOP_USER, true)
    }

    // Scope commands to the exact requests selected on screen, never to the whole manager.
    fun pauseFolder(items: List<SavedItem>) {
        items.filter { it.canPause }.sortedBy { it.state == Download.STATE_DOWNLOADING }
            .forEach { manager.setStopReason(it.request.id, STOP_USER) }
    }

    suspend fun resumeFolder(items: List<SavedItem>) {
        check(spaceAvailable())
        DownloadService.start(app, service)
        items.filter { it.canResume }.forEach { item ->
            if (item.state == Download.STATE_FAILED) manager.addDownload(item.request)
            else manager.setStopReason(item.request.id, Download.STOP_REASON_NONE)
        }
    }

    internal fun deleteFolderIfCurrent(key: String, snapshot: List<SavedItem>): Boolean {
        if (snapshot.isEmpty() || key in submitted.values ||
            pending.values.any { OfflineMeta.parse(it.data).folderKey() == key }) return false
        val current = entries.value.filter { it.meta.folderKey() == key }
        if (current.size != snapshot.size || current.any { it.busy }) return false
        val versions = snapshot.associate { it.request.id to it.startedAt }
        if (current.any { versions[it.request.id] != it.startedAt }) return false
        removeFolder(current)
        return true
    }

    internal fun removeFolder(items: List<SavedItem>) {
        DownloadService.start(app, service)
        // Remove queued episodes before the active one so the next one cannot start in between.
        items.filterNot { it.busy }.sortedBy { it.state == Download.STATE_DOWNLOADING }.forEach {
            pending.remove(it.request.id)
            manager.removeDownload(it.request.id)
        }
    }

    // Only actual local playback records a completion. An online bookmark, a
    // matching title, or finishing the last episode alone never authorizes removal.
    internal fun setFinished(item: SavedItem, playedToEnd: Boolean) {
        val id = item.request.id
        if (item.startedAt <= 0 || item.meta.downloadId != id) return
        if (!playedToEnd) {
            if (finished.contains(id)) finished.edit { remove(id) }
            return
        }
        if (app.sources.state.value?.removeWatchedOnExit != true || id in pending) return
        val current = entries.value.firstOrNull { it.request.id == id && it.startedAt == item.startedAt }
        if (current?.playable == true) finished.edit { putLong(id, item.startedAt) }
    }

    internal fun exitFolders(): List<WatchedFolder> {
        if (app.sources.state.value?.removeWatchedOnExit != true || !initialized.value) return emptyList()
        val blocked = submitted.values.toMutableSet()
        pending.values.forEach { blocked.add(OfflineMeta.parse(it.data).folderKey()) }
        manager.currentDownloads.forEach { blocked.add(OfflineMeta.parse(it.request.data).folderKey()) }
        val copies = entries.value.map {
            OfflineCopy(it.meta, it.request.id, it.startedAt, it.completed && it.bytes > 0)
        }
        return watchedFolders(copies, finished.all, blocked)
    }

    /** Recheck membership and version against the persisted index after confirmation.
     * A repair, a new episode, or a removed episode invalidates the whole folder. */
    internal suspend fun removeFinished(plan: List<WatchedFolder>) {
        if (plan.isEmpty() || watching) return
        val versions = plan.flatMap { it.copies.keys }.toSet()
        val validated = withContext(Dispatchers.IO) {
            val keys by lazy { cache.keys.groupBy { it.substringBefore('|') } }
            val copies = buildList {
                index.getDownloads().use { cursor ->
                    while (cursor.moveToNext()) {
                        val row = cursor.download
                        val id = row.request.id
                        val complete = id in versions && row.state == Download.STATE_COMPLETED &&
                            row.bytesDownloaded > 0 && checked[id] != false && hasMedia(row, keys)
                        add(OfflineCopy(OfflineMeta.parse(row.request.data), id, row.startTimeMs, complete))
                    }
                }
            }
            watchedFolders(copies, finished.all).toSet()
        }
        if (watching || validated.isEmpty()) return
        val confirmed = plan.intersect(validated).intersect(exitFolders().toSet())
        if (confirmed.isEmpty()) return
        val ids = confirmed.flatMap { it.copies.keys }.toSet()
        removeFolder(entries.value.filter { it.request.id in ids })
    }

    suspend fun resume(item: SavedItem) {
        check(spaceAvailable())
        if (item.state == Download.STATE_FAILED) {
            DownloadService.sendAddDownload(app, service, item.request, true)
        } else {
            DownloadService.sendSetStopReason(app, service, item.request.id, Download.STOP_REASON_NONE, true)
        }
    }

    suspend fun repair(item: SavedItem) {
        check(spaceAvailable())
        val detail = app.network.details(item.meta.film(), force = true)
        val choice = requireNotNull(item.meta.refreshed(detail))
        // Don't remove old bytes until the replacement manifest and track selection are ready.
        val request = app.prepareDownload(choice, item.meta.quality)
        check(request.id == item.request.id)
        pending[request.id] = request
        DownloadService.sendRemoveDownload(app, service, request.id, true)
    }

    fun reopen() {
        refresh()
        // Reconnect the service after a process restart. Nonzero per-item stop reasons persist.
        DownloadService.start(app, service)
    }
}

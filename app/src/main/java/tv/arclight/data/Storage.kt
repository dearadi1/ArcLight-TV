package tv.arclight.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.io.IOException
import tv.arclight.download.episodeOptions
import tv.arclight.download.threadOptions

private val Context.config by preferencesDataStore("library")
private val current = stringPreferencesKey("sites")
private val backup = stringPreferencesKey("backup")
private val switch = booleanPreferencesKey("switch")
private val motion = booleanPreferencesKey("reduced_motion")
private val remote = booleanPreferencesKey("phone_remote")
private val background = stringPreferencesKey("wallpaper")
private val picture = stringPreferencesKey("wallpaper_image")
private val gallery = stringPreferencesKey("wallpaper_gallery")
private val videoHeight = intPreferencesKey("preferred_video_height")
private val audioLanguage = stringPreferencesKey("preferred_audio")
private val subtitleLanguage = stringPreferencesKey("preferred_text")
private val threads = intPreferencesKey("episode_threads")
private val parallel = intPreferencesKey("parallel_episodes")
private val cleanup = booleanPreferencesKey("remove_watched_on_exit")

const val MAX_HISTORY = 500
const val MAX_FAVORITES = 500

// Versions with a single personal background only stored the selected filename.
private fun Preferences.photos() = (this[gallery] ?: this[picture]).orEmpty().lines()
    .filter(privateImage::matches).distinct()

class SiteStore(context: Context, scope: CoroutineScope, defaults: Settings = Settings()) {
    private val store = context.config
    private var parsedText: String? = null
    private var parsedSites = Settings()

    // 只有片源配置改变时才重新解析。调节播放偏好和下载并发不必再次解码整份配置。
    private fun sites(raw: String?): Settings {
        if (raw != parsedText) {
            parsedSites = SiteParser.saved(raw)
            parsedText = raw
        }
        return parsedSites
    }

    val state = store.data.map { prefs ->
        sites(prefs[current]).copy(
            canUndo = prefs.contains(backup), automatic = prefs[switch] ?: true,
            reducedMotion = prefs[motion] ?: defaults.reducedMotion, phoneRemote = prefs[remote] ?: false,
            tracks = TrackPreferences.restore(prefs[videoHeight], prefs[audioLanguage], prefs[subtitleLanguage]),
            wallpaper = Wallpaper.restore(prefs[background]),
            wallpaperFile = prefs[picture].orEmpty(),
            wallpaperFiles = prefs.photos(),
            removeWatchedOnExit = prefs[cleanup] ?: true,
            downloadEpisodes = prefs[parallel]?.takeIf { it in episodeOptions } ?: defaults.downloadEpisodes,
            downloadThreads = prefs[threads]?.takeIf { it in threadOptions } ?: defaults.downloadThreads)
    }.flowOn(Dispatchers.Default).catch { e -> if (e is IOException) emit(defaults) else throw e }
        .stateIn(scope, SharingStarted.Eagerly, null)

    suspend fun replace(preview: Preview, allowPlain: Boolean) {
        val chosen = preview.accepted(allowPlain)
        require(chosen.isNotEmpty())
        store.edit {
            it[backup] = it[current].orEmpty()
            it[current] = Settings(chosen, allowPlain).serialize()
        }
    }

    suspend fun undo() {
        store.edit { it[current] = it.remove(backup) ?: it[current].orEmpty() }
    }

    suspend fun changeSite(key: String) {
        store.edit {
            val old = SiteParser.saved(it[current])
            it[current] = old.copy(sites = old.sites.map { site ->
                if (site.key == key) site.copy(enabled = !site.enabled) else site
            }).serialize()
        }
    }

    suspend fun tracks(value: TrackPreferences) {
        store.edit {
            it[videoHeight] = value.height
            it[audioLanguage] = value.audio
            it[subtitleLanguage] = value.text
        }
    }

    suspend fun automatic(enabled: Boolean) { store.edit { it[switch] = enabled } }
    suspend fun reducedMotion(enabled: Boolean) { store.edit { it[motion] = enabled } }
    suspend fun phoneRemote(enabled: Boolean) { store.edit { it[remote] = enabled } }
    internal suspend fun wallpaper(value: Wallpaper, file: String = "", imported: Boolean = false) {
        require((value == Wallpaper.DEVICE) == file.isNotEmpty())
        store.edit {
            val saved = it.photos()
            if (imported) require(privateImage.matches(file) && file !in saved)
            else require(file.isEmpty() || file in saved)
            it[gallery] = (if (imported) saved + file else saved).joinToString("\n")
            it[background] = value.id
            if (file.isEmpty()) it.remove(picture) else it[picture] = file
        }
    }
    internal suspend fun removeWallpaper(file: String) {
        store.edit {
            val saved = it.photos()
            require(file in saved)
            it[gallery] = (saved - file).joinToString("\n")
            if (file == it[picture]) {
                it.remove(picture)
                it[background] = Wallpaper.CINEMA.id
            }
        }
    }
    suspend fun removeWatchedOnExit(enabled: Boolean) { store.edit { it[cleanup] = enabled } }
    suspend fun downloadThreads(count: Int) {
        require(count in threadOptions)
        store.edit { it[threads] = count }
    }
    suspend fun downloadEpisodes(count: Int) {
        require(count in episodeOptions)
        store.edit { it[parallel] = count }
    }
    suspend fun allowHttp(enabled: Boolean) {
        store.edit { it[current] = SiteParser.saved(it[current]).copy(allowHttp = enabled).serialize() }
    }

    suspend fun clear() {
        store.edit { it.remove(current); it.remove(backup) }
    }
}

@Entity(tableName = "library")
data class Bookmark(
    @PrimaryKey val key: String,
    val siteKey: String,
    val siteName: String,
    val vodId: String,
    val title: String,
    val year: String,
    val category: String,
    val poster: String,
    val favorite: Boolean = false,
    val updated: Long = 0,
    val line: String = "",
    val label: String = "",
    val position: Long = 0,
    val duration: Long = 0,
) {
    fun film() = Film(siteKey, siteName, vodId, title, year, category, poster = poster,
        doubanId = if (siteKey.isEmpty()) vodId else "")
    fun isFinished() = duration > 0 && position > 0 && position >= duration - 3_000
    fun canResume() = position > 0 && !isFinished()
    fun positionFor(choice: Choice, matchedLine: Boolean = false): Long {
        if (choice.film.key != key || !canResume()) return 0L
        if (choice.episode.label == label) return position
        if (!matchedLine) return 0L
        // 偏好可能选中用另一种写法标记同一集的线路。只继承可唯一对应的原集进度。
        val original = restore(choice.film)
        if (original.episode.label != label || original.line == choice.line) return 0L
        return if (Matching.episodeIndex(original, choice.film, choice.track) == choice.index) position else 0L
    }

    fun restore(detail: Film): Choice {
        val index = detail.lines.indexOfFirst { it.name == line && it.episodes.any { episode -> episode.label == label } }
            .takeIf { it >= 0 } ?: detail.lines.indexOfFirst { it.episodes.any { episode -> episode.label == label } }.coerceAtLeast(0)
        return Choice(detail, index, detail.lines[index].episodes.indexOfFirst { it.label == label }.coerceAtLeast(0))
    }

    companion object {
        fun from(film: Film) = Bookmark(film.key, film.siteKey, film.siteName, film.vodId, film.title,
            film.year, film.category, film.poster)
    }
}

// A public chart card can be saved before any provider has matched it.
// Imported providers always have a non-empty key. Resolve these entries
// through the usual chart lookup when the user opens the saved title.
internal fun Subject.asFavorite() = Film("", "豆瓣", id, title, year,
    if (series) "电视剧" else "电影", doubanId = id)

internal fun Bookmark.chartSubject(): Subject? =
    if (siteKey.isEmpty() && validSubjectId(vodId)) Subject(vodId, title, "", category == "电视剧", year)
    else null

// A chart favorite and its provider's playback record have distinct keys.
// Library.all() puts the most recently watched provider first.
internal fun Subject.historyIn(marks: List<Bookmark>): Bookmark? = marks.firstOrNull {
    it.updated > 0 && it.siteKey.isNotEmpty() && it.year == year && identity(it.film()) == Identity.EXACT
}

internal fun List<Bookmark>.favoriteFor(film: Film, subject: Subject? = null): Bookmark? {
    firstOrNull { it.favorite && it.key == film.key }?.let { return it }
    return firstOrNull { mark ->
        if (!mark.favorite) return@firstOrNull false
        val chart = mark.chartSubject()
        when {
            chart != null && subject != null -> chart.id == subject.id
            chart != null -> chart.identity(film) == Identity.EXACT
            subject != null -> subject.identity(mark.film()) == Identity.EXACT
            else -> false
        }
    }
}

@Dao
abstract class Library {
    @Query("SELECT * FROM library ORDER BY updated DESC, title ASC")
    abstract fun all(): Flow<List<Bookmark>>

    @Query("SELECT * FROM library WHERE `key` = :id")
    abstract suspend fun get(id: String): Bookmark?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun save(row: Bookmark)

    @Query("DELETE FROM library WHERE favorite = 0 AND updated = 0")
    protected abstract suspend fun prune()

    @Query("SELECT COUNT(*) FROM library WHERE favorite = 1")
    protected abstract suspend fun favoriteCount(): Int

    // A record can be both a favorite and a history item. Only retire playback
    // fields, then drop records that no longer belong to either collection.
    @Query("UPDATE library SET updated = 0, position = 0, duration = 0, label = '', line = '' " +
        "WHERE `key` IN (SELECT `key` FROM library WHERE updated > 0 " +
        "ORDER BY updated DESC, rowid DESC LIMIT -1 OFFSET :keep)")
    protected abstract suspend fun clearTimes(keep: Int): Int

    @Transaction
    open suspend fun trimHistory() {
        if (clearTimes(MAX_HISTORY) > 0) prune()
    }

    @Transaction
    open suspend fun forgetHistory() {
        clearTimes(0)
        prune()
    }

    @Transaction
    open suspend fun setFavorite(film: Film, favorite: Boolean): Boolean {
        val old = get(film.key) ?: Bookmark.from(film)
        if (old.favorite == favorite) return true
        if (favorite && favoriteCount() >= MAX_FAVORITES) return false
        save(old.copy(favorite = favorite))
        if (!favorite && old.updated == 0L) prune()
        return true
    }

    @Query("UPDATE library SET updated = 0, position = 0, duration = 0, label = '', line = '' WHERE `key` = :key AND label = :episode AND updated <= :now")
    protected abstract suspend fun retire(key: String, episode: String, now: Long)

    @Transaction
    open suspend fun forget(mark: Bookmark) {
        if (mark.updated <= 0L) return
        retire(mark.key, mark.label, mark.updated)
        prune()
    }

    @Transaction
    open suspend fun removeSelected(rows: List<Bookmark>, history: Boolean) {
        for (row in rows) {
            if (history) {
                if (row.updated > 0L) retire(row.key, row.label, row.updated)
            } else {
                val active = get(row.key) ?: continue
                if (active.favorite) save(active.copy(favorite = false))
            }
        }
        prune()
    }

    @Transaction
    open suspend fun progress(choice: Choice, position: Long, duration: Long, now: Long,
                              previous: Map<String, String> = emptyMap()) {
        // Retire an earlier source only after its replacement actually reached READY.
        previous.forEach { (key, label) -> if (key != choice.film.key) retire(key, label, now) }
        if (previous.isNotEmpty()) prune()
        val old = get(choice.film.key)
        if (old != null && old.updated > now) return
        save(Bookmark.from(choice.film).copy(favorite = old?.favorite == true, updated = now,
            poster = choice.film.poster.ifBlank { old?.poster.orEmpty() },
            category = choice.film.category.ifBlank { old?.category.orEmpty() },
            line = choice.track.name, label = choice.episode.label,
            position = position.coerceAtLeast(0), duration = duration.coerceAtLeast(0)))
        // Ordinary progress ticks update an existing entry and never grow the list.
        if (old == null || old.updated == 0L) trimHistory()
    }
}

@Database(entities = [Bookmark::class], version = 1, exportSchema = true)
abstract class LibraryDb : RoomDatabase() {
    abstract fun library(): Library
}

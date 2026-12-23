package me.dearadi.yingjian.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private val punctuationInTitle = Regex("""[\p{P}\p{Z}\s]+""")
private val publicYear = Regex("""(?:19|20)[0-9]{2}""")
private val releaseSuffix = Regex("""[(（\[【]\p{Z}*((?:19|20)[0-9]{2})\p{Z}*[)）\]】]$""")
private val stillHost = Regex("""p[0-9]{1,2}\.(?:pipi\.cn|meituan\.net)""")
private val allowedTransform = Regex("""imageMogr2/(?:thumbnail/\d{1,5}x\d{1,5}(?:%3[Ee])?(?:/quality/\d{1,3})?|quality/\d{1,3})""")
private val castGap = Regex("""[,，、/|;；]""")
private fun creditKey(name: String) = normalize(name).replace(punctuationInTitle, "")
private fun cast(text: String) = text.take(320).split(castGap).map(::creditKey)
    .filter { it.length in 2..44 && it !in listOf("未知", "暂无", "不详") }.toSet()

private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
    .toHexString(0, 16)

internal fun creditIds(actors: String) = cast(actors).mapTo(mutableSetOf(), ::digest)

private fun stillUrl(text: String): String {
    val url = webUrl(text) ?: return ""
    if (!url.isHttps || url.port != 443 || !stillHost.matches(url.host) || url.fragment != null ||
        url.encodedPath.length !in 8..384) return ""
    val query = url.encodedQuery
    if (query != null && !allowedTransform.matches(query)) return ""
    return url.toString()
}

internal data class ArtSize(val width: Int, val height: Int)

/** TVs can render the app in a 1080p window on an active 4K display. Use the current
 * physical mode, not the largest supported mode or the device's density in dp. */
internal fun artSize(modeWidth: Int, modeHeight: Int, windowWidth: Int, windowHeight: Int): ArtSize? {
    val physical = modeWidth > 0 && modeHeight > 0
    val x = if (physical) modeWidth else windowWidth
    val y = if (physical) modeHeight else windowHeight
    if (x <= 0 || y <= 0) return null
    return ArtSize(maxOf(x, y), minOf(x, y))
}

internal data class Stills(val wide: String, val poster: String) {
    fun json(): String = JSONObject().put("wide", wide).put("poster", poster).toString()

    // The trailing ">" asks the service only to shrink, preserving the aspect ratio.
    fun forDisplay(size: ArtSize): Stills {
        val (long, short) = size
        fun resize(value: String, box: String): String {
            val url = webUrl(stillUrl(value)) ?: return ""
            return url.newBuilder().encodedQuery("imageMogr2/thumbnail/$box%3E/quality/80").build().toString()
        }
        return Stills(resize(wide, "${long}x$short"), resize(poster, "${short}x$long"))
    }

    companion object {
        fun checked(wide: String, poster: String): Stills? =
            Stills(stillUrl(wide), stillUrl(poster)).takeIf { it.wide.isNotEmpty() || it.poster.isNotEmpty() }
    }
}

internal data class CinemaKey(val title: String, val year: String, val series: Boolean)

internal fun cinemaTitle(film: Film?, subject: Subject? = null): CinemaTitle? {
    if (film != null && film.kind != "正片") return null
    val original = subject?.title ?: film?.title ?: return null
    val knownYear = subject?.year.orEmpty().ifBlank { film?.year.orEmpty() }
    // Providers sometimes append the release year to the display title. Split
    // it only for artwork so bookmarks, covers and playback keep their identity.
    val suffix = releaseSuffix.find(original.trimEnd())?.takeIf {
        "(（[【".indexOf(it.value.first()) == ")）]】".indexOf(it.value.last())
    }
    val name = if (suffix == null) original else original.take(suffix.range.first).trimEnd()
    val release = suffix?.groupValues?.get(1).orEmpty()
    if (name.isBlank() || (release.isNotEmpty() && knownYear.isNotBlank() && release != knownYear)) return null
    val year = knownYear.ifBlank { release }
    val series = subject?.series ?: film?.let {
        it.series || it.category.endsWith("剧") || "季" in it.title && seasonInTitle.containsMatchIn(it.title)
    } ?: return null
    return CinemaTitle(name, year, series, film?.actors.orEmpty(), subject?.castIds.orEmpty())
}

private val seasonInTitle = Regex("""第[零一二三四五六七八九十百两0-9]+季""")
internal data class VerifiedArt(val pictures: Stills, val castIds: Set<String>)

internal data class CinemaTitle(
    val title: String, val year: String, val series: Boolean, val actors: String = "",
    val publicCast: Set<String> = emptySet(),
) {
    val key = CinemaKey(creditKey(title), year, series)
    val castIds by lazy { if (actors.isBlank()) publicCast else creditIds(actors) }
    fun withDetails(subject: Subject) = copy(year = subject.year, publicCast = subject.castIds)
    val allowed get() = title.length in 1..90 && publicYear.matches(year) && creditKey(title).isNotEmpty() &&
        title.none { it.isISOControl() || it in "<>@?=&\\/" } && "://" !in title
    val url: HttpUrl get() {
        require(allowed)
        return "https://m.maoyan.com/ajax/search".toHttpUrl().newBuilder()
            .addQueryParameter("kw", title).addQueryParameter("cityId", "1")
            .addQueryParameter("stype", "-1").build()
    }

    fun match(raw: String): Stills? = select(raw)?.pictures

    fun select(raw: String): VerifiedArt? {
        if (!allowed) return null
        val list = JSONObject(raw).optJSONObject("movies")?.optJSONArray("list") ?: return null
        val expected = creditKey(title)
        val known = castIds
        val matches = mutableListOf<Pair<Int, VerifiedArt>>()
        for (i in 0 until minOf(20, list.length())) {
            val item = list.optJSONObject(i) ?: continue
            if (creditKey(item.textOrEmpty("nm")) != expected) continue
            val kind = item.textOrEmpty("movieTypeDesc")
            if (series && kind !in listOf("电视剧", "网络剧", "动画剧", "综艺", "短剧")) continue
            if (!series && kind != "电影") continue
            val date = item.textOrEmpty("rt").take(4)
            val starred = creditIds(item.textOrEmpty("star"))
            val common = known.intersect(starred).size
            if (known.isNotEmpty() && starred.isNotEmpty() && common == 0) continue
            // Local re-releases may carry the date of a new theatrical run. Require
            // two independent cast matches before accepting such a film.
            if (date != year && (series || common < 2 || !publicYear.matches(date) || date < year)) continue
            val stills = item.optJSONArray("crossPhotoUrls")
            val wide = (0 until minOf(3, stills?.length() ?: 0)).firstNotNullOfOrNull { index ->
                stillUrl(stills?.optString(index).orEmpty()).takeIf(String::isNotEmpty)
            }.orEmpty()
            val result = Stills.checked(wide, item.textOrEmpty("img")) ?: continue
            matches.add((if (date == year) 10 + common else common) to
                VerifiedArt(result, starred))
        }
        val best = matches.maxOfOrNull { it.first } ?: return null
        return matches.filter { it.first == best }.map { it.second }.distinct().singleOrNull()
    }
}

/** Share verified URLs across the catalog, bookmarks and downloads. The latter
 * often lack cast information. Keep fingerprints to reject a conflicting cast
 * without retaining names, source URLs, search responses or episode data. */
internal class CinemaArtwork(
    private val dir: File, private val search: suspend (HttpUrl) -> String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val requests = KeyedLock<CinemaKey>()
    private val failures = ConcurrentHashMap<String, Long>()
    private val lifetime = TimeUnit.DAYS.toMillis(7)
    private val expire = TimeUnit.DAYS.toMillis(30)
    @Volatile private var cooldown = 0L

    private data class Hit(val art: VerifiedArt, val updated: Long) {
        fun accepts(title: CinemaTitle): Boolean = art.castIds.isEmpty() || title.castIds.isEmpty() ||
            title.castIds.any(art.castIds::contains)
    }

    private val loaded = MutableStateFlow<Map<CinemaKey, Hit>>(emptyMap())

    private fun Map<CinemaKey, Hit>.read(title: CinemaTitle) =
        get(title.key)?.takeIf { now() - it.updated in 0..expire && it.accepts(title) }

    fun current(title: CinemaTitle) = loaded.value.read(title)?.art?.pictures
    fun fresh(title: CinemaTitle) = loaded.value.read(title)?.let { now() - it.updated <= lifetime } == true
    fun observe(title: CinemaTitle) = loaded.map { it.read(title)?.art?.pictures }.distinctUntilChanged()

    private fun publish(title: CinemaTitle, hit: Hit) {
        loaded.update { current ->
            LinkedHashMap(current).apply {
                remove(title.key)
                put(title.key, hit)
                if (size > 120) remove(keys.first())
            }
        }
    }

    suspend fun find(title: CinemaTitle, online: Boolean): Stills? = withContext(Dispatchers.IO) {
        if (!title.allowed) return@withContext null
        requests.run(title.key) {
            val key = title.key
            val token = digest("art\n${key.title}\n${key.year}\n${key.series}")
            val failure = token + title.castIds.sorted().joinToString()
            val file = File(dir, token + ".json")
            val hit = loaded.value.read(title) ?: optional {
                val source = if (file.isFile) file else {
                    // Read an existing 0.6 cache entry only for its original exact query.
                    val legacy = listOf(title.title, title.year, title.series.toString(), title.actors).joinToString("\n")
                    File(dir, digest(legacy) + ".json")
                }
                val updated = source.lastModified()
                if (!source.isFile || now() - updated !in 0..expire) return@optional null
                val obj = JSONObject(source.inputStream().use { it.readBounded(8192) })
                val pictures = Stills.checked(obj.optString("wide"), obj.optString("poster")) ?: return@optional null
                val ids = obj.optJSONArray("credits")
                val credits = if (ids == null) title.castIds else
                    (0 until ids.length()).mapTo(mutableSetOf()) { ids.getString(it) }
                Hit(VerifiedArt(pictures, credits), updated).takeIf { it.accepts(title) }?.also { publish(title, it) }
            }
            val cached = hit?.art?.pictures
            if (!online || hit != null && now() - hit.updated <= lifetime || now() < cooldown ||
                (failures[failure] ?: 0L) > now()) return@run cached
            val raw = optional { search(title.url) }
            if (raw == null) {
                cooldown = now() + 30_000
                return@run cached
            }
            val art = optional { title.select(raw) }
            if (art == null) {
                failures[failure] = now() + TimeUnit.HOURS.toMillis(6)
                return@run cached
            }
            optional {
                file.replaceAtomically(JSONObject(art.pictures.json()).put("credits", JSONArray(art.castIds)).toString())
                file.setLastModified(now())
            }
            publish(title, Hit(art, now()))
            art.pictures
        }
    }

    suspend fun clean() = withContext(Dispatchers.IO) {
        failures.entries.removeIf { it.value <= now() }
        loaded.update { map -> map.filterValues { now() - it.updated in 0..expire } }
        dir.listFiles().orEmpty().filter { it.extension == "json" }
            .sortedByDescending { it.lastModified() }.forEachIndexed { i, file ->
                if (i >= 120 || now() - file.lastModified() > expire) optional { file.delete() }
            }
    }
}

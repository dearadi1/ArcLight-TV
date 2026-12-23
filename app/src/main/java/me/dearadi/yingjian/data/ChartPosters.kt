package me.dearadi.yingjian.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** The chart image CDN may refuse external images. Use only metadata verified against a configured
 * searchable source. Never save stream URLs, cookies, synopsis text or query strings in this cache. */
class ChartPosters(
    private val dir: File,
    private val lookup: suspend (Site, String) -> List<Film>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val requests = Semaphore(2)
    private val lifetime = TimeUnit.DAYS.toMillis(5)

    private fun file(subject: Subject, site: Site): File {
        require(validSubjectId(subject.id))
        val hash = MessageDigest.getInstance("SHA-256").digest("${site.api}\n${site.key}".toByteArray())
            .take(10).joinToString("") { "%02x".format(it) }
        return File(dir, "${subject.id}-$hash.json")
    }

    private fun poster(url: String) = webUrl(url)?.takeIf { it.isHttps }?.toString().orEmpty()

    private fun read(subject: Subject, site: Site): Film? = optional {
        val file = file(subject, site)
        if (!file.isFile || now() - file.lastModified() !in 0..lifetime) return@optional null
        val obj = JSONObject(file.inputStream().use { it.readBounded(16 * 1024) })
        val film = Film(site.key, site.name, obj.getString("vod"), obj.getString("title"),
            obj.getString("year"), obj.getString("category"), poster = poster(obj.getString("poster")),
            actors = obj.getString("actors"), area = obj.getString("area"), season = obj.getString("season"),
            doubanId = obj.getString("id"), backdrop = poster(obj.optString("backdrop")))
        film.takeIf { it.poster.isNotBlank() && subject.identity(it) == Identity.EXACT }
    }

    private fun save(subject: Subject, site: Site, film: Film) {
        val url = webUrl(film.poster) ?: return
        if (!url.isHttps || url.query != null || url.fragment != null || film.vodId.any { !it.isDigit() }) return
        val obj = JSONObject().put("id", film.doubanId).put("vod", film.vodId).put("title", film.title)
            .put("year", film.year).put("category", film.category).put("actors", film.actors.take(100))
            .put("area", film.area).put("season", film.season).put("poster", url.toString())
        webUrl(film.backdrop)?.takeIf { it.isHttps && it.query == null && it.fragment == null }?.let {
            obj.put("backdrop", it.toString())
        }
        file(subject, site).replaceAtomically(obj.toString())
    }

    suspend fun resolve(subject: Subject, sites: List<Site>, online: Boolean = true): Film? = withContext(Dispatchers.IO) {
        val eligible = sites.filter { it.enabled && it.api.isHttps && it.quickSearch && it.searchable }
        val first = eligible.firstOrNull() ?: return@withContext null
        // Neighbouring mirrors often publish the same incomplete catalog. Prefer a different
        // pagination convention for the second attempt without hardcoding a site or its URL.
        val alternate = eligible.lastOrNull {
            ("pagesize" in it.api.queryParameterNames) != ("pagesize" in first.api.queryParameterNames)
        } ?: eligible.getOrNull(1)
        val providers = listOfNotNull(first, alternate)
        providers.firstNotNullOfOrNull { read(subject, it) }?.let { return@withContext it }
        if (!online) return@withContext null
        requests.withPermit {
            var fallback: Film? = null
            for (site in providers) {
                val match = optional { lookup(site, subject.term) }.orEmpty()
                    .firstOrNull { subject.identity(it) == Identity.EXACT } ?: continue
                val film = match.copy(poster = poster(match.poster), lines = emptyList(), summary = "")
                if (film.poster.isEmpty()) {
                    fallback = film
                    continue
                }
                optional { save(subject, site, film) }
                return@withPermit film
            }
            fallback
        }
    }

    suspend fun clean(clear: Boolean = false) = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty().filter { it.extension == "json" }.sortedByDescending { it.lastModified() }.forEachIndexed { i, file ->
            if (clear || i >= 144 || now() - file.lastModified() > lifetime) optional { file.delete() }
        }
    }
}

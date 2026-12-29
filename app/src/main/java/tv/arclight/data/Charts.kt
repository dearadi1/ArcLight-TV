package tv.arclight.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

private val subjectPattern = Regex("[1-9][0-9]{3,11}")
internal fun validSubjectId(value: String) = subjectPattern.matches(value)

enum class Chart(val label: String, val type: String, val tag: String) {
    ACCLAIMED("豆瓣高分电影", "movie", "豆瓣高分"),
    MOVIES("豆瓣热门电影", "movie", "热门"),
    SERIES("豆瓣热门剧集", "tv", "热门");

    val url: HttpUrl get() = chartUrl(type, tag)
}

internal fun chartUrl(type: String, tag: String, start: Int = 0): HttpUrl =
    "https://movie.douban.com/j/search_subjects".toHttpUrl().newBuilder()
        .addQueryParameter("type", type).addQueryParameter("tag", tag)
        .addQueryParameter("sort", "recommend").addQueryParameter("page_limit", "24")
        .addQueryParameter("page_start", start.toString()).build()

private val punctuation = Regex("""[\p{P}\p{Z}\s]+""")
private val gap = Regex("""(?<=[\u3400-\u9fff])\s+(?=[\u3400-\u9fff])""")
private val yearFormat = Regex("(?:19|20)[0-9]{2}")
private val filmPart = Regex("""第[零一二三四五六七八九十百两0-9]+部""")
private val seasonSuffix = Regex("""(?i)(?:第[零一二三四五六七八九十百两0-9]+季|s\d{1,2}|season\s*\d+)$""")
private val editionSuffix = Regex("""(?:[（(\[]?(?:国|粤|英|日|韩)语(?:版|配音)?[)）\]]?|[（(\[]?(?:19|20)\d\d[)）\]]?)$""")
private val unusual = Regex("""[\p{Cc}\p{Cf}<>]""")
private val scores = Regex("""(?:[1-9](?:\.[0-9])?|10(?:\.0)?)""")
private fun titleKey(text: String) = punctuation.replace(normalize(text), "")
private fun String.yearOnly() = takeIf { yearFormat.matches(it) }.orEmpty()

private fun seasonNumber(tag: String): Int? {
    val raw = normalize(tag).removePrefix("season").removePrefix("s").removePrefix("第").removeSuffix("季")
    raw.toIntOrNull()?.let { return it }
    val digit = { c: Char -> "零一二三四五六七八九".indexOf(c).takeIf { it >= 0 } }
    if (raw == "两") return 2
    if ('十' !in raw) return raw.singleOrNull()?.let(digit)
    val tens = raw.substringBefore("十")
    val ones = raw.substringAfter("十")
    val left = if (tens.isEmpty()) 1 else tens.singleOrNull()?.let(digit) ?: return null
    val right = if (ones.isEmpty()) 0 else ones.singleOrNull()?.let(digit) ?: return null
    return 10 * left + right
}

enum class Identity { EXACT, POSSIBLE, OTHER }

data class Subject(
    val id: String, val title: String, val score: String, val series: Boolean, val year: String = "",
    val castIds: Set<String> = emptySet(),
) {
    val term: String get() {
        val base = title.trim().replace(seasonSuffix, "").trim()
        return gap.replace(if (base.length >= 2) base else title, "")
    }

    /** Match only feature entries. A missing year may require a manual choice, never a guess. */
    fun identity(film: Film): Identity {
        if (film.kind != "正片" || film.doubanId.isNotEmpty() && film.doubanId != id ||
            film.year.isNotBlank() && year.isNotBlank() && film.year != year) return Identity.OTHER
        if (listOf("剪辑", "速看", "片段", "访谈", "幕后", "抢先预览").any { it in film.category || it in film.note })
            return Identity.OTHER
        val part = !series && filmPart.matches(film.season) && film.season in title && film.category.endsWith("片")
        if (!series && film.series && !part || series && !film.series && film.category.endsWith("片")) return Identity.OTHER
        val expectedSeason = seasonSuffix.find(title)?.value?.let(::seasonNumber)
        val actualSeason = seasonNumber(film.season)
        if (series && expectedSeason != null && actualSeason != null && expectedSeason != actualSeason)
            return Identity.OTHER
        val name = titleKey(title)
        val candidate = titleKey(film.title)
        if (name.isEmpty() || candidate.isEmpty()) return Identity.OTHER
        val identical = name == candidate
        if (id == film.doubanId && (identical || titleKey(film.title.replace(editionSuffix, "")) == name ||
                series && seasonSuffix.containsMatchIn(title) && titleKey(film.title) == titleKey(term))) {
            return Identity.EXACT
        }
        if (!identical || (series && film.season.isNotEmpty() && !seasonSuffix.containsMatchIn(title)))
            return Identity.OTHER
        return if (year.isNotEmpty() && year == film.year && (series == film.series || part)) Identity.EXACT else Identity.POSSIBLE
    }

    // For a selected chart entry that lacks a release year.
    val yearUrl get() = "https://movie.douban.com/j/subject_abstract".toHttpUrl().newBuilder()
        .addQueryParameter("subject_id", id).build()

    fun withYear(raw: String): Subject {
        val obj = JSONObject(raw).optJSONObject("subject") ?: return this
        if (obj.textOrEmpty("id") != id || obj.optBoolean("is_tv", series) != series) return this
        val released = obj.textOrEmpty("release_year").yearOnly().ifBlank { return this }
        val actors = obj.optJSONArray("actors")
        val names = (0 until minOf(10, actors?.length() ?: 0)).mapNotNull { actors?.opt(it) as? String }
        return copy(year = released, castIds = creditIds(names.joinToString(",")))
    }
}

internal fun encodeSubjects(items: List<Subject>) = JSONArray().apply {
    items.forEach { item ->
        put(JSONObject().put("id", item.id).put("title", item.title).put("rate", item.score)
            .put("year", item.year))
    }
}

internal fun readSubjects(array: JSONArray, series: Boolean): List<Subject> {
    val seen = hashSetOf<String>()
    val entries = buildList {
        for (index in 0 until minOf(array.length(), 64)) {
            val obj = array.optJSONObject(index) ?: continue
            val id = obj.textOrEmpty("id")
            val title = obj.textOrEmpty("title").replace(unusual, "").trim()
            if (!validSubjectId(id) || title.length !in 1..90 || obj.opt("title") !is String ||
                titleKey(title).isEmpty() || !seen.add(id)) continue
            val score = obj.textOrEmpty("rate").takeIf(scores::matches).orEmpty()
            add(Subject(id, title, score, series, obj.textOrEmpty("year").yearOnly()))
            if (size == 24) break
        }
    }
    require(entries.isNotEmpty())
    return entries
}

data class ChartRow(val chart: Chart, val items: List<Subject>) {
    fun encode() = JSONObject().put("subjects", encodeSubjects(items)).toString()

    companion object {
        fun read(chart: Chart, raw: String) =
            ChartRow(chart, readSubjects(JSONObject(raw).getJSONArray("subjects"), chart == Chart.SERIES))
    }
}

internal inline fun <T> optional(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

internal fun File.replaceAtomically(text: String) {
    val directory = requireNotNull(parentFile)
    directory.mkdirs()
    val temp = File.createTempFile("arc-", ".tmp", directory)
    try {
        temp.writeText(text)
        // Same directory, same filesystem. Android's rename replaces the old file atomically
        // even on API 24–25. Never delete a valid snapshot before the replacement succeeds.
        if (!temp.renameTo(this)) throw IOException("Could not replace cache entry")
    } finally {
        temp.delete()
    }
}

/** Use monotonic time for a short return to Home. A date change always refreshes daily picks. */
internal fun reuseCharts(elapsedMs: Long, sameDay: Boolean, hasRows: Boolean): Boolean =
    sameDay && elapsedMs in 0L until (if (hasRows) 300_000L else 15_000L)

/** First page only, when a viewer enters Home. A damaged or unavailable row leaves its own snapshot intact. */
class Charts(private val dir: File, private val get: suspend (HttpUrl) -> String) {
    private fun file(chart: Chart) = File(dir, "${chart.name}.json")

    suspend fun saved(): Map<Chart, ChartRow> = withContext(Dispatchers.IO) {
        Chart.entries.mapNotNull { chart ->
            optional { chart to ChartRow.read(chart, file(chart).inputStream().use { it.readBounded(96 * 1024) }) }
        }.toMap()
    }

    fun refresh(previous: Map<Chart, ChartRow> = emptyMap()): Flow<ChartRow> = channelFlow {
        Chart.entries.forEach { chart ->
            launch(Dispatchers.IO) {
                val row = optional { ChartRow.read(chart, get(chart.url)) } ?: return@launch
                if (previous[chart] == row) return@launch
                optional { file(chart).replaceAtomically(row.encode()) }
                send(row)
            }
        }
    }
}

package me.dearadi.yingjian.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

private const val DAILY_COUNT = 12
private const val PAGES = 8

/** One public snapshot for the device's calendar day. No history is sent or saved here. */
internal data class DailyPool(val day: LocalDate, val classics: List<Subject>, val discoveries: List<Subject>)

internal class DailyFilms(private val file: File, private val get: suspend (HttpUrl) -> String) {
    suspend fun saved(): DailyPool? = withContext(Dispatchers.IO) {
        optional {
            val data = JSONObject(file.inputStream().use { it.readBounded(96 * 1024) })
            fun group(key: String) = optional { readSubjects(data.getJSONArray(key), false) }.orEmpty()
            DailyPool(LocalDate.parse(data.getString("date")), group("classics"), group("discoveries"))
                .takeIf { it.classics.isNotEmpty() || it.discoveries.isNotEmpty() }
        }
    }

    suspend fun refresh(day: LocalDate, previous: DailyPool?): DailyPool? = withContext(Dispatchers.IO) {
        if (previous?.day == day) return@withContext previous
        val start = Math.floorMod(day.toEpochDay(), PAGES.toLong()).toInt() * 24
        suspend fun fetch(tag: String) = optional {
            val raw = get(chartUrl("movie", tag, start))
            readSubjects(JSONObject(raw).getJSONArray("subjects"), false)
        }.orEmpty()
        val classics = async { fetch("经典") }
        val gems = fetch("冷门佳片")
        val pool = DailyPool(day, classics.await(), gems)
        if (pool.classics.isEmpty() && pool.discoveries.isEmpty()) return@withContext previous
        optional {
            file.replaceAtomically(JSONObject().put("date", day.toString())
                .put("classics", encodeSubjects(pool.classics))
                .put("discoveries", encodeSubjects(pool.discoveries)).toString())
        }
        pool
    }
}

/** Keep the existing charts intact and alternate two classics with a less familiar film.
 * Rotate even when offline or a provider repeats the same page. */
internal fun dailyPicks(day: LocalDate, pool: DailyPool?, rows: List<ChartRow>, continuing: List<Bookmark>): List<Subject> {
    val seen = hashSetOf<String>()
    val names = continuing.mapTo(hashSetOf()) { normalize(cinemaTitle(it.film())?.title ?: it.title) }
    rows.forEach { row ->
        // With no daily snapshot at all, the back half of cached movie rows is the last resort.
        val reserved = if (pool == null && row.chart != Chart.SERIES) row.items.take(12) else row.items
        reserved.forEach { seen.add(it.id) }
    }
    fun group(items: List<Subject>): ArrayDeque<Subject> {
        if (items.isEmpty()) return ArrayDeque()
        val pivot = Math.floorMod(day.toEpochDay() * 7L, items.size.toLong()).toInt()
        return ArrayDeque(items.drop(pivot) + items.take(pivot))
    }
    fun reserve(chart: Chart) = rows.find { it.chart == chart }?.items.orEmpty().drop(12)
    val classics = group(pool?.classics ?: reserve(Chart.ACCLAIMED))
    val discoveries = group(pool?.discoveries ?: reserve(Chart.MOVIES))
    return buildList {
        while (size < DAILY_COUNT && (classics.isNotEmpty() || discoveries.isNotEmpty())) {
            val pick = if (classics.isEmpty() || size % 3 == 1 && discoveries.isNotEmpty())
                discoveries.removeFirst() else classics.removeFirst()
            if (pick.series || !seen.add(pick.id) || !names.add(normalize(pick.title))) continue
            add(pick)
        }
    }
}

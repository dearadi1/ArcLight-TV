package tv.arclight.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class ChartsTest {
    @get:Rule val folder = TemporaryFolder()
    private val site = Site("one", "甲", "https://vod.invalid/?token=secret".toHttpUrl(),
        mapOf("Authorization" to "private"))
    private val row = """{"subjects":[{"id":1234567,"title":"风吹过的山谷","rate":"8.9","cover":"https://non.example/cover"}]}"""
    private val subject = Subject("1234567", "风吹过的山谷", "8.9", false)
    private val film = Film(site.key, site.name, "200", subject.title, "2024", "剧情片",
        poster = "https://images.invalid/11.jpg", doubanId = subject.id)

    @Test fun onlyPublicListsNoSiteHeadersOrUserInputs() {
        for (chart in Chart.entries) {
            val url = chart.url
            assertTrue(url.isHttps)
            assertEquals("movie.douban.com", url.host)
            assertEquals(setOf("type","tag","sort","page_limit","page_start"), url.queryParameterNames)
            assertEquals(chart.tag, url.queryParameter("tag"))
            assertEquals("0", url.queryParameter("page_start"))
            assertEquals("24", url.queryParameter("page_limit"))
            assertFalse(url.toString().contains("secret"))
        }
        val network = Network { Settings(listOf(site), allowHttp = true) }
        for (url in listOf("http://movie.douban.com/test", "https://unsafe.invalid/test", "https://movie.douban.com:123/test")) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { network.chartJson(url.toHttpUrl()) } }
        }
    }

    @Test fun retainsOnlyUsableUniqueSubjectsAndRealRatings() {
        val raw = """{"subjects":[null,{"title":"BAD","id":"../x"},{"id":"1234","title":"   "},
            {"id":"1234567","title":" 风吹过的山谷 ","rate":"8.9","cover":"https://img.invalid/1.jpg"},
            {"id":"1234567","title":"重名条目"},{"id":"321001","title":"晴天","rate":""},
            {"id":"99999","title":"夏至","rate":"122","year":"2018-01"},
            {"id":"1234","title":{"name":"other"}},{"id":"10028","title":"春雨","rate":9.2,"year":"2017"}]}"""
        val parsed = ChartRow.read(Chart.ACCLAIMED, raw)
        assertEquals(subject, parsed.items.first())
        assertEquals(listOf("8.9","","","9.2"), parsed.items.map { it.score })
        assertEquals("2017", parsed.items.last().year)
        assertEquals(parsed, ChartRow.read(parsed.chart, parsed.encode()))
        assertFalse(parsed.encode().contains("img.invalid"))
        assertTrue(ChartRow.read(Chart.SERIES, row).items.single().series)
    }

    @Test fun automaticHomeRefreshReusesRecentRowsButRetriesAnEmptyCatalogSoon() {
        assertTrue(reuseCharts(299_999, sameDay = true, hasRows = true))
        assertFalse(reuseCharts(300_000, sameDay = true, hasRows = true))
        assertTrue(reuseCharts(14_999, sameDay = true, hasRows = false))
        assertFalse(reuseCharts(15_000, sameDay = true, hasRows = false))
        assertFalse(reuseCharts(1, sameDay = false, hasRows = true))
        assertFalse(reuseCharts(-1, sameDay = true, hasRows = true))
    }

    @Test fun explicitRefreshFetchesAgainAndOneBadRowDoesNotEraseOtherRows() = runBlocking {
        val directory = folder.newFolder()
        val calls = AtomicInteger()
        var cycle = 0
        val repo = Charts(directory) { url ->
            calls.incrementAndGet()
            when {
                cycle == 0 -> row
                url == Chart.MOVIES.url -> throw IOException("offline")
                url == Chart.ACCLAIMED.url -> """{"subjects":[]}"""
                else -> row.replace("风吹过的山谷", "新的剧集")
            }
        }
        assertTrue(repo.saved().isEmpty())
        assertEquals(3, repo.refresh().toList().size)
        cycle++
        assertEquals(Chart.SERIES, repo.refresh().toList().single().chart)
        val reopened = Charts(directory) { error("no network") }
        assertEquals(6, calls.get())
        assertTrue(reopened.refresh().toList().isEmpty())
        val cache = reopened.saved()
        assertEquals(3, cache.size)
        assertEquals("新的剧集", cache.getValue(Chart.SERIES).items.first().title)
        assertEquals(subject, cache.getValue(Chart.ACCLAIMED).items.first())
        directory.resolve("MOVIES.json").writeText("<html>temporarily unavailable</html>")
        assertEquals(2, reopened.saved().size)
    }

    @Test fun confirmsIdOrExactTitleAndYearAndRejectsWrongCuts() {
        val noId = film.copy(doubanId = "")
        assertEquals(Identity.EXACT, subject.identity(film))
        assertEquals(Identity.OTHER, subject.identity(film.copy(doubanId = "4219678")))
        assertEquals(Identity.POSSIBLE, subject.identity(noId))
        val resolved = subject.withYear("""{"subject":{"id":"1234567","is_tv":false,"release_year":"2024"}}""")
        assertEquals(Identity.EXACT, resolved.identity(noId))
        assertEquals(Identity.OTHER, resolved.identity(noId.copy(year = "2020")))
        assertEquals(Identity.OTHER, resolved.identity(film.copy(year = "2020")))
        assertEquals(Identity.OTHER, resolved.identity(film.copy(title = "风吹过的山谷2")))
        assertEquals(Identity.OTHER, subject.identity(film.copy(category = "电影解说")))
        assertEquals(Identity.OTHER, subject.identity(film.copy(note = "预告片")))
        assertEquals(Identity.OTHER, subject.identity(film.copy(category = "国产剧")))
        assertEquals("", subject.withYear("""{"subject":{"id":"1234579","release_year":"2024"}}""").year)
    }

    @Test fun neverDropsSeasonDuringValidation() {
        val series = Subject("3865365", "夏日，来信 第二季", "9.1", true, "2026")
        val entry = film.copy(doubanId = "", category = "国产剧", year = "2026", title = "夏日来信第二季", season = "第二季")
        assertEquals("夏日，来信", series.term)
        assertEquals(Identity.EXACT, series.identity(entry))
        assertEquals(Identity.OTHER, series.identity(entry.copy(title = "夏日来信第一季", season = "第一季")))
        assertEquals(Identity.OTHER, series.identity(entry.copy(title = "夏日来信")))
        assertEquals(Identity.OTHER, series.identity(entry.copy(title = "夏日来信第三季", doubanId = series.id)))
    }

    @Test fun parsesNumericDoubanIdButNotZeroOrPath() {
        val encoded = """{"list":[{"vod_id":12,"vod_name":"新片","vod_douban_id":5421231},
          {"vod_id":13,"vod_name":"剧集","vod_douban_id":"0"},{"vod_id":14,"vod_name":"无","vod_douban_id":"../1"}]}"""
        assertEquals(listOf("5421231", "", ""), Catalog.parse(site, encoded).map { it.doubanId })
    }

    @Test fun onlyTwoOptedInHttpsSourcesCanSupplyPreviewsAndSignedMediaIsNeverCached() = runBlocking {
        val directory = folder.newFolder()
        val calls = mutableListOf<String>()
        val sites = listOf(site.copy(key = "bad", api = "http://plain.invalid/".toHttpUrl()),
            site.copy(key = "hidden", enabled = false), site.copy(key = "skip", quickSearch = false),
            site.copy(key = "no", searchable = false), site, site.copy(key = "two"), site.copy(key = "three"))
        val store = ChartPosters(directory, { s, t ->
            assertEquals(subject.title, t)
            calls.add(s.key)
            if (s.key == "one") listOf(film.copy(doubanId = "99999"))
            else listOf(film.copy(siteKey = s.key, lines = listOf(Line("HD", listOf(Episode("正片", "private"))))))
        })
        val result = requireNotNull(store.resolve(subject, sites))
        assertEquals("two", result.siteKey)
        assertTrue(result.lines.isEmpty())
        assertEquals(listOf("one", "two"), calls)
        val file = requireNotNull(directory.listFiles()).single()
        assertFalse(file.readText().contains("secret") || file.readText().contains("private"))
        assertEquals(result, store.resolve(subject, sites, online = false))
        assertNull(store.resolve(subject, emptyList(), online = false))
        assertEquals(2, calls.size)
        store.clean(clear = true)
        val signed = ChartPosters(directory, { _, _ -> listOf(film.copy(poster = film.poster + "?secret=1")) })
        assertNotNull(signed.resolve(subject, sites))
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test fun posterRequestsAreBoundedAndCancellationPropagates() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val store = ChartPosters(folder.newFolder(), { _, _ ->
            val count = active.incrementAndGet()
            peak.updateAndGet { maxOf(count, it) }
            delay(20)
            active.decrementAndGet()
            emptyList()
        })
        (1..12).map { async { store.resolve(subject, listOf(site)) } }.awaitAll()
        assertTrue(peak.get() in 1..2)
        assertThrows(CancellationException::class.java) { optional<Unit> { throw CancellationException("leave") } }
        Unit
    }
}

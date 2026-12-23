package me.dearadi.yingjian.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.TimeUnit

class CinemaArtworkTest {
    @get:Rule val files = TemporaryFolder()
    private val wide = "https://p0.pipi.cn/cinema/frame.jpg?imageMogr2/thumbnail/2500x2500%3E"
    private val poster = "https://p1.meituan.net/movie/cover.png?imageMogr2/quality/80"
    private val film = CinemaTitle("沿岸信号！", "2026", false, "李晨风 / 高空 / 雨巷")
    private fun movie(name: String = "沿岸信号!", year: String = "2026", kind: String = "电影",
                      stars: String = "高空,雨巷", background: String = wide, image: String = poster) =
        JSONObject().put("nm", name).put("rt", "$year-05-06").put("movieTypeDesc", kind)
            .put("star", stars).put("img", image).put("crossPhotoUrls", JSONArray(listOf(background)))
    private fun json(vararg rows: JSONObject) =
        JSONObject().put("movies", JSONObject().put("list", JSONArray(rows.toList()))).toString()

    @Test fun onlyTheSelectedTitleIsSent() {
        assertEquals("m.maoyan.com", film.url.host)
        assertEquals(film.title, film.url.queryParameter("kw"))
        assertEquals(setOf("kw", "cityId", "stype"), film.url.queryParameterNames)
        assertTrue(film.url.isHttps)
        listOf("https://example.invalid/address", "x?token=secret", "line\nbreak", "a@b", " ").forEach {
            assertFalse(film.copy(title = it).allowed)
        }
    }

    @Test fun ignoresRemakesAmbiguousYearsAndDifferentSeasons() {
        val right = movie()
        val wrong = movie(year = "1997", stars = "新演员")
        assertEquals(Stills(wide, poster), film.match(json(wrong, right)))
        assertNull(film.match(json(wrong, movie(kind = "电视剧"), movie("沿岸信号幕后"))))
        assertNull(film.match(json(right, movie(image = "https://p0.pipi.cn/other/poster.jpg"))))
        val show = film.copy(title = "沿岸信号 第二季", series = true)
        assertNull(show.match(json(movie("沿岸信号 第一季", kind = "电视剧"))))
        assertNotNull(show.match(json(movie("沿岸信号第二季", kind = "网络剧"))))
    }

    @Test fun acceptsAReReleaseOnlyWithTwoCastMatches() {
        val earlier = film.copy(year = "1994")
        assertNotNull(earlier.match(json(movie())))
        assertNull(earlier.match(json(movie(stars = "高空,李白"))))
        assertNull(earlier.copy(actors = "").match(json(movie())))
        assertNull(earlier.match(json(movie(year = "1982"))))
    }

    @Test fun dailyFilmCanCheckReReleaseCastWithoutASourceOrAnotherRequest() = runBlocking {
        val dir = files.newFolder()
        val item = Subject("1292001", "沿岸信号", "9.3", false)
        val years = SubjectYears(dir, {
            """{"subject":{"id":"1292001","is_tv":false,"release_year":"1998","actors":["高空","雨巷","云河"]}}"""
        })
        val queried = years.resolve(item)
        val restored = SubjectYears(dir, { error("do not repeat lookup") }).resolve(item, false)
        assertEquals(queried, restored)
        assertFalse(dir.listFiles()!!.single().readText().contains("高空"))
        val match = requireNotNull(cinemaTitle(null, item)).withDetails(restored)
        assertNotNull(match.match(json(movie())))
        assertNull(match.match(json(movie(stars = "高空,李白"))))
        assertNull(match.match(json(movie(kind = "电视剧"))))
    }

    @Test fun rejectsUnapprovedHostsAndCredentials() {
        listOf("http://p0.pipi.cn/poster/a.jpg", "https://p0.pipi.cn.bad.invalid/a.jpg",
            "https://p0.pipi.cn:9999/poster/a.jpg", "https://user:pw@p0.pipi.cn/poster/a.jpg",
            "https://p0.pipi.cn/photo/img.jpg?token=secret", "file:///sdcard/a.png").forEach {
            assertNull(film.match(json(movie(background = it, image = it))))
            assertEquals(Stills("", poster), film.match(json(movie(background = it))))
        }
    }

    @Test fun requestsTheActivePhysicalSizeEvenWithASmallerAppWindow() {
        val art = Stills(wide, poster)
        val fhd = requireNotNull(artSize(1920, 1080, 1280, 720))
        val tv = art.forDisplay(fhd)
        val uhd = art.forDisplay(requireNotNull(artSize(3840, 2160, 1920, 1080)))
        assertTrue(uhd.wide.endsWith("?imageMogr2/thumbnail/3840x2160%3E/quality/80"))
        assertTrue(uhd.poster.endsWith("?imageMogr2/thumbnail/2160x3840%3E/quality/80"))
        assertTrue(tv.wide.endsWith("?imageMogr2/thumbnail/1920x1080%3E/quality/80"))
        assertTrue(tv.poster.endsWith("?imageMogr2/thumbnail/1080x1920%3E/quality/80"))
        val hd = requireNotNull(artSize(0, 0, 1280, 720))
        assertTrue(art.forDisplay(hd).wide.contains("/1280x720%3E/"))
        assertTrue(art.forDisplay(hd).poster.contains("/720x1280%3E/"))
        assertEquals(ArtSize(960, 540), artSize(540, 960, 720, 1280))
        assertEquals(ArtSize(2560, 1440), artSize(2560, 1440, 1080, 720))
        assertNull(artSize(0, 0, 0, 0))
        assertEquals("", Stills("https://unknown.invalid/a.jpg", "").forDisplay(fhd).wide)
        assertEquals("", Stills(wide + "&signature=private", "").forDisplay(fhd).wide)
    }

    @Test fun cacheSurvivesOfflineAndDoesNotKeepTheSearchResults() = runBlocking {
        val dir = files.newFolder()
        var now = System.currentTimeMillis()
        var requests = 0
        val catalog = CinemaArtwork(dir, {
            if (++requests > 1) throw IOException("offline")
            json(movie().put("videoUrl", "signed-private-session"))
        }) { now }
        assertNull(catalog.find(film, false))
        val rows = List(4) { async { catalog.find(film, true) } }.awaitAll()
        assertEquals(listOf(Stills(wide, poster)), rows.distinct())
        assertEquals(1, requests)
        val saved = dir.listFiles()!!.single()
        assertFalse(saved.name.contains("沿岸"))
        assertFalse(saved.readText().contains("private"))
        assertFalse(saved.readText().contains("高空"))
        assertEquals(rows.first(), catalog.find(film, false))
        now += TimeUnit.DAYS.toMillis(16)
        assertEquals(rows.first(), catalog.find(film, true))
        assertEquals(2, requests)
        now += TimeUnit.DAYS.toMillis(25)
        catalog.clean()
        assertNull(catalog.find(film, false))
    }

    @Test fun backgroundLookupDoesNotReplaceTheOriginalCover() {
        val art = Stills(wide, poster)
        val original = "https://example.invalid/original.jpg"
        val source = Film("a", "site", "f", film.title, film.year, "电影", poster = original)
        val history = Bookmark.from(source)
        val lookup = requireNotNull(cinemaTitle(source))
        assertEquals(art, lookup.match(json(movie())))
        assertEquals(original, source.poster)
        assertEquals(original, history.film().poster)
        assertTrue(art.forDisplay(ArtSize(3840, 2160)).wide.contains("/3840x2160%3E/"))
        assertTrue(art.forDisplay(ArtSize(7680, 4320)).poster.contains("/4320x7680%3E/"))
    }

    @Test fun sharesArtWithBookmarksAndDownloadsWithoutSendingTheHistory() = runBlocking {
        val dir = files.newFolder()
        var requests = 0
        val api = CinemaArtwork(dir, {
            requests++
            assertEquals(film.title, it.queryParameter("kw"))
            json(movie())
        })
        val selected = Film("s", "site", "1", film.title, film.year, category = "电影", actors = film.actors)
        val bookmark = Bookmark.from(selected).copy(position = 4600, updated = 56)
        val sparse = requireNotNull(cinemaTitle(bookmark.film()))
        val other = sparse.copy(title = "沿岸 信号!")
        assertNull(api.find(sparse, false))
        assertEquals(0, requests)
        assertEquals(Stills(wide, poster), api.find(requireNotNull(cinemaTitle(selected)), true))
        assertEquals(Stills(wide, poster), api.current(sparse))
        assertEquals(Stills(wide, poster), api.find(other, true))
        assertEquals(1, requests)
        val reopened = CinemaArtwork(dir, { error("no lookup on cold cache hit") })
        assertEquals(Stills(wide, poster), reopened.find(sparse, false))
        assertNull(reopened.find(sparse.copy(year = "2009"), false))
        assertNull(reopened.find(sparse.copy(series = true), false))
        assertNull(reopened.find(sparse.copy(actors = "张一凡"), false))
        assertNull(reopened.find(sparse.copy(title = "沿岸信号 第二季"), false))
        assertFalse(dir.listFiles()!!.single().readText().contains("高空"))
    }

    @Test fun resumeWithBracketedYearSharesVerifiedBackgroundWithTheChartInEitherOrder() = runBlocking {
        val original = "https://example.invalid/cover.jpg"
        val source = Film("demo", "样片", "1", "奥德赛（2026）", "2026", "剧情片", poster = original)
        val mark = Bookmark.from(source).copy(position = 4_600L, updated = 56L)
        val resume = requireNotNull(cinemaTitle(mark.film()))
        val chart = requireNotNull(cinemaTitle(null, Subject("123456", "奥德赛", "8.6", false, "2026")))
        assertEquals(chart.key, resume.key)
        assertEquals("奥德赛（2026）", mark.title)
        assertEquals(original, mark.film().poster)
        assertEquals(4_600L, mark.position)
        for ((first, second) in listOf(resume to chart, chart to resume)) {
            var calls = 0
            val dir = files.newFolder()
            val catalog = CinemaArtwork(dir, { url ->
                calls++
                assertEquals("奥德赛", url.queryParameter("kw"))
                json(movie("奥德赛", "1997"), movie("奥德赛"))
            })
            val images = Stills(wide, poster)
            assertEquals(images, catalog.find(first, true))
            assertEquals(images, catalog.current(second))
            assertEquals(images, catalog.find(second, true))
            assertEquals(1, calls)
            assertEquals(images, CinemaArtwork(dir, { error("offline") }).find(second, false))
        }
    }

    @Test fun onlyExplicitUnambiguousYearSuffixesAreUsedForArtwork() {
        fun lookup(name: String, year: String = "") = cinemaTitle(Film("s", "test", "1", name, year, "电影"))
        val movie = CinemaKey("奥德赛", "2026", false)
        for (name in listOf("奥德赛（2026）", "奥德赛 (2026)", "奥德赛 [2026]", "奥德赛【2026】")) {
            assertEquals(movie, lookup(name)?.key)
        }
        assertNotEquals(movie, lookup("奥德赛（1997）")?.key)
        assertNotEquals(movie, lookup("奥德赛（1997）", "2026")?.key)
        assertNotEquals(movie, lookup("奥德赛2026", "2026")?.key)
        assertNotEquals(movie, lookup("奥德赛（2026]", "2026")?.key)
        assertNotEquals(movie, lookup("奥德赛（2026）导演剪辑版", "2026")?.key)
        assertEquals("2012", lookup("2012", "2009")?.title)
        assertEquals("银翼杀手2049", lookup("银翼杀手2049", "2017")?.title)
        assertFalse(requireNotNull(lookup("奥德赛")).allowed)
        assertTrue(requireNotNull(lookup("沿岸信号 第二季（2026）")).series)
        assertNull(lookup("奥德赛 预告（2026）"))
    }

    @Test fun doesNotReuseMovieArtForCommentaryOrAnotherSeason() {
        val detail = Film("s", "site", "1", "沿岸信号 第二季", "2026")
        assertTrue(requireNotNull(cinemaTitle(detail)).series)
        assertNull(cinemaTitle(detail.copy(note = "预告")))
        assertNull(cinemaTitle(detail.copy(category = "电影解说")))
        assertFalse(requireNotNull(cinemaTitle(detail.copy(year = ""))).allowed)
        assertFalse(requireNotNull(cinemaTitle(detail, Subject("123456", "沿岸信号", "", false, "2026"))).series)
    }

    @Test fun refreshesStalePicturesOnlyWhileSelected() = runBlocking {
        val dir = files.newFolder()
        var now = System.currentTimeMillis()
        var calls = 0
        val updated = poster.replace("cover", "latest")
        val api = CinemaArtwork(dir, { json(movie(image = if (++calls == 1) poster else updated)) }) { now }
        assertEquals(poster, api.find(film, true)?.poster)
        now += TimeUnit.DAYS.toMillis(8)
        assertEquals(poster, api.find(film, false)?.poster)
        assertEquals(1, calls)
        assertEquals(updated, api.find(film, true)?.poster)
        assertEquals(updated, api.current(film.copy(actors = ""))?.poster)
        assertEquals(2, calls)
    }

    @Test fun cancellingFocusDoesNotCacheAnError() = runBlocking<Unit> {
        val dir = files.newFolder()
        var first = true
        val catalog = CinemaArtwork(dir, {
            if (first) {
                first = false
                throw CancellationException()
            }
            json(movie())
        })
        try {
            catalog.find(film, true)
            fail("cancellation swallowed")
        } catch (_: CancellationException) { }
        assertNotNull(catalog.find(film, true))
    }
}

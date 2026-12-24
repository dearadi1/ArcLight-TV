package tv.arclight.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    private val site = Site("key", "站点", "https://site.invalid/api".toHttpUrl())
    private val story = Film("a", "甲", "1", "山海 第一季", "2025", "电视剧",
        lines = listOf(Line("A", listOf(Episode("第02集", "a2"), Episode("第03集", "a3"))),
            Line("B", listOf(Episode("EP03", "b3"), Episode("EP02", "b2")))), season = "第一季")
    private val other = story.copy(siteKey = "b", siteName = "乙", vodId = "y",
        lines = listOf(Line("直连", listOf(Episode("02", "c2")))))
    private val current = Choice(story, 0, 0)

    @Test fun splitLinesAndPreserveSignedArguments() {
        val row = JSONObject().put("vod_id", 123).put("vod_name", "<em>天</em>空")
            .put("vod_pic", "/poster.jpg").put("vod_year", "2025年").put("vod_play_from", "甲\$\$\$乙")
            .put("vod_play_url", "第1集\$https://one.invalid/a?sign=a\$b%2Bc#第2集\$file:///secret\$\$\$正片\$https://two.invalid/b")
        val film = Catalog.parse(site, JSONObject().put("list", JSONArray().put(row)).toString()).single()
        assertEquals("123", film.vodId)
        assertEquals("2025", film.year)
        assertEquals("天空", film.title)
        assertEquals("https://site.invalid/poster.jpg", film.poster)
        assertEquals(listOf("甲", "乙"), film.lines.map { it.name })
        assertEquals("a\$b+c", film.lines.first().episodes.single().url.toHttpUrl().queryParameter("sign"))
    }

    @Test fun skipMissingOrUnsupportedContent() {
        val input = """{"list":[{},{"vod_id":"4","vod_name":"山","vod_play_url":"正片${'$'}javascript:bad#HD${'$'}ftp://foo/"}]}"""
        assertTrue(Catalog.parse(site, input).single().lines.isEmpty())
        assertThrows(Exception::class.java) { Catalog.parse(site, """{"error":"not a list"}""") }
    }

    @Test fun orderByLineThenOtherSitesAndNeverRepeat() {
        val options = Matching.candidates(current, listOf(other, other), emptySet())
        assertEquals(listOf("b2", "c2"), options.map { it.episode.url })
        assertTrue(Matching.candidates(current, listOf(other), setOf("b2", "c2")).isEmpty())
    }

    @Test fun refuseWrongEditionOrUncertainYear() {
        val uncertain = listOf(other.copy(year = ""), other.copy(year = "2024"), other.copy(season = "第二季"),
            other.copy(category = "电影解说"), other.copy(note = "预告片"), other.copy(note = "导演剪辑版"),
            other.copy(title = "山海 第二季"), other.copy(language = "粤语"))
        assertTrue(uncertain.none { Matching.sameVersion(story, it) })
        assertFalse(Matching.sameVersion(story.copy(year = ""), other.copy(year = "")))
    }

    @Test fun ambiguousOrMissingEpisodeIsManualOnly() {
        assertNull(Matching.episodeIndex(current, other, Line("A", listOf(Episode("第3集", "a")))))
        assertNull(Matching.episodeIndex(current, other, Line("A",
            listOf(Episode("2", "a"), Episode("第2集", "b")))))
        assertNull(Matching.episodeIndex(current, other, Line("A", listOf(Episode("第02集上", "a")))))
    }

    @Test fun featureAliasesWorkButLanguagesNeedConfirmation() {
        val film = Film("a", "甲", "3", "云", "2023", "电影",
            lines = listOf(Line("主线", listOf(Episode("HD", "a")))))
        val candidate = film.copy(siteKey = "b")
        assertEquals(0, Matching.episodeIndex(Choice(film, 0, 0), candidate, Line("B", listOf(Episode("正片", "b")))))
        assertNull(Matching.episodeIndex(Choice(film, 0, 0), candidate, Line("B", listOf(Episode("粤语版", "b")))))
    }

    @Test fun resumeOnlyTheSavedEpisode() {
        val row = Bookmark.from(story).copy(position = 320_000, duration = 900_000, line = "B", label = "EP02")
        val restored = row.restore(story)
        assertEquals("b2", restored.episode.url)
        assertEquals(320_000, row.positionFor(restored))
        assertEquals(0, row.positionFor(current))
        assertEquals(0, row.copy(position = 899_999).positionFor(restored))
    }

    @Test fun chartFavoriteUsesLatestExactHistoryOnly() {
        val subject = Subject("1234567", "山海 第一季", "", true, "2025")
        val latest = Bookmark.from(story).copy(updated = 5, position = 50_000)
        val older = Bookmark.from(other).copy(updated = 4, position = 15_000)
        val unrelated = listOf(latest.copy(year = "2024"), latest.copy(title = "山海 第二季"),
            latest.copy(category = "电影解说"), latest.copy(updated = 0), latest.copy(year = ""))
        assertNull(subject.historyIn(unrelated))
        assertNull(subject.copy(year = "").historyIn(listOf(latest, latest.copy(year = ""))))
        assertEquals(latest, subject.historyIn(unrelated + latest + older))
    }
}

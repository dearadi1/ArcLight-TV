package tv.arclight.download

import tv.arclight.data.Choice
import tv.arclight.data.Episode
import tv.arclight.data.Film
import tv.arclight.data.Line
import org.junit.Assert.*
import org.junit.Test

class LocalPlaybackTest {
    private val work = Film("one", "东", "id", "江海 第一季", "2025", category = "国产剧", season = "1",
        doubanId = "123456", lines = listOf(Line("主线", listOf(Episode("第02集", "https://example.invalid/private.ts")))))
    private val local = OfflineMeta.from(Choice(work, 0, 0))

    @Test fun thresholdIsStrictAndUnknownOrInvalidProgressCannotStart() {
        listOf(-1f, 0f, 9.999f, 10f, 100.1f, Float.POSITIVE_INFINITY, Float.NaN).forEach {
            assertFalse(readyForPlayback(it, 1024))
        }
        assertFalse(readyForPlayback(15f, 0))
        assertTrue(readyForPlayback(10.001f, 1))
        assertTrue(readyForPlayback(99.99f, 4_000))
    }

    @Test fun originalAndEquivalentEpisodeLabelsPreferOriginalLine() {
        val exact = local.playbackRank(work, "主线", "第02集")!!
        val label = local.playbackRank(work, "主线", "EP2")!!
        val alternate = local.playbackRank(work, "备用", "第2集")!!
        val other = local.playbackRank(work.copy(siteKey = "two", vodId = "south"), "主线", "第2集")!!
        assertTrue(exact < label && label < alternate && alternate < other)
        assertNull(local.playbackRank(work, "主线", "第3集"))
        assertNull(local.playbackRank(work, "主线", "预告"))
        assertNull(local.playbackRank(work, "主线", ""))
    }

    @Test fun onlyTheSameSourceLineAndEpisodeCanDescribeTheSelectedStream() {
        val choice = Choice(work, 0, 0)
        assertTrue(local.matchesLine(choice))
        assertTrue(local.copy(label = "EP2").matchesLine(choice))
        for (other in listOf(local.copy(line = "备用"), local.copy(site = "two"), local.copy(id = "2"))) {
            assertNotNull(other.downloadRank(work, "主线", "第02集", completed = true))
            assertFalse(other.matchesLine(choice))
        }
        assertFalse(local.copy(label = "第03集").matchesLine(choice))
        assertFalse(local.copy(year = "2019").matchesLine(choice))
    }

    @Test fun streamingOnlyUsesTheCurrentSourceAndNeverBeatsAFullCopy() {
        val partial = requireNotNull(local.downloadRank(work, "主线", "EP2", completed = false))
        val complete = requireNotNull(local.copy(site = "backup", id = "2", line = "备用")
            .downloadRank(work, "主线", "EP2", completed = true))
        assertTrue(complete < partial)
        assertNull(local.downloadRank(work, "备用", "第02集", completed = false))
        assertNull(local.downloadRank(work.copy(siteKey = "two"), "主线", "第02集", completed = false))
        assertNull(local.downloadRank(work, "主线", "第01集", completed = false))
        assertNull(local.downloadRank(work.copy(year = "2006"), "主线", "第02集", completed = false))
    }

    @Test fun differentYearSeasonSubjectOrKindCannotStealPlayback() {
        val other = work.copy(siteKey = "two")
        listOf(work.copy(year = "2026"), work.copy(title = "江海 第二季"),
            work.copy(doubanId = "145612"), other.copy(year = ""), other.copy(season = "2"),
            other.copy(note = "解说"), other.copy(category = "预告片"), other.copy(note = "加长版")).forEach {
            assertNull(local.playbackRank(it, "主线", "第02集"))
        }
    }

    @Test fun sameMovieMayHaveDifferentFeatureLabels() {
        val film = Film("west", "西", "2", "港湾", "2024", category = "剧情片")
        val copy = OfflineMeta("east", "东", "a", "港湾", "2024", "HD", "正片", Quality())
        assertNotNull(copy.playbackRank(film, "MP4", "蓝光"))
        assertNull(copy.playbackRank(film, "MP4", "第01集"))
        assertNull(copy.playbackRank(film.copy(category = "国产剧"), "MP4", "高清"))
    }

    @Test fun oldDownloadDataIsReadableAndCanResumeAfterAnAddressChange() {
        val data = """{"site":"one","source":"东","id":"id","title":"江海 第一季","year":"2025",
            "line":"主线","label":"第02集","height":1080,"text":"zh"}"""
        val legacy = OfflineMeta.parse(data.toByteArray())
        assertEquals(local.downloadId, legacy.downloadId)
        assertEquals(0, legacy.playbackRank(work, "主线", "第02集"))
        assertTrue(legacy.poster.isEmpty())
    }

    @Test fun posterAndStreamSecretsStayOutOfOfflineLabels() {
        fun saved(url: String) = OfflineMeta.from(Choice(work.copy(poster = url), 0, 0))
        val poster = "https://example.invalid/image.webp"
        val image = saved(poster)
        assertEquals(poster, OfflineMeta.parse(image.toBytes()).film().poster)
        assertEquals("", saved("$poster?access=private").poster)
        assertEquals("", saved("http://example.invalid/untrusted.png").poster)
        assertFalse(image.toBytes().toString(Charsets.UTF_8).contains("private"))
    }
}

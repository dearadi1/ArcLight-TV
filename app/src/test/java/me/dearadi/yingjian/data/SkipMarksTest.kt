package me.dearadi.yingjian.data

import me.dearadi.yingjian.download.OfflineMeta
import me.dearadi.yingjian.playback.dateRanges
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SkipMarksTest {
    private val show = Film("A", "来源", "11", "夏日来信", "2026", "电视剧", season = "第一季")
    private val raw = SourceMarks(2_000, 18_000, 100_000)

    @Test fun emptyOrInvalidMarksNeverTrigger() {
        assertNull(ManualMarks().resolve(SourceMarks(), 150_000).at(0, 150_000))
        for (bad in listOf(SourceMarks(-1, 10_000), SourceMarks(20_000, 10_000), SourceMarks(0, 105_000),
            SourceMarks(0, 0, 1), SourceMarks(0, 0, 151_000))) {
            assertEquals(SourceMarks(), ManualMarks().resolve(bad, 150_000))
        }
        assertEquals(SourceMarks(), ManualMarks(30_000, 25_000).resolve(SourceMarks(), 0))
        assertEquals(SourceMarks(), ManualMarks(30_000, 25_000).resolve(SourceMarks(), 42_000))
        assertEquals(SourceMarks(), SourceMarks.read(JSONObject("""{"vod_duration":42,"vod_isend":1,"vod_play_note":"片头90秒"}""")))
    }

    @Test fun markedOpeningsRespectColdOpensAndEndExactlyAtTheBoundary() {
        val marks = ManualMarks().resolve(raw, 130_000)
        assertNull(marks.at(1_999, 130_000))
        assertEquals(SkipPart.INTRO, marks.at(2_000, 130_000))
        assertEquals(SkipPart.INTRO, marks.at(17_999, 130_000))
        assertNull(marks.at(18_000, 130_000))
        assertNull(marks.at(99_999, 130_000))
        assertEquals(SkipPart.CREDITS, marks.at(100_000, 130_000))
        assertNull(marks.at(130_000, 130_000))
    }

    @Test fun localOverridesAreIndependentAndEndingUsesRemainingTime() {
        val marks = ManualMarks(15_000, 18_000)
        assertEquals(SourceMarks(0, 15_000, 112_000), marks.resolve(raw, 130_000))
        assertEquals(152_000L, marks.resolve(raw, 170_000).creditsStart)
        assertEquals(SourceMarks(2_000, 18_000, 152_000), marks.copy(intro = 0).resolve(raw, 170_000))
        assertEquals(SourceMarks(0, 15_000, 100_000), marks.copy(credits = 0).resolve(raw, 130_000))
    }

    @Test fun sameWorkKeyDoesNotLeakAcrossSeasonsYearsOrMissingDates() {
        val key = show.skipKey()
        assertEquals(key, show.copy(siteKey = "B", vodId = "44", title = "夏日 来信").skipKey())
        assertNotEquals(key, show.copy(season = "第二季").skipKey())
        assertNotEquals(key, show.copy(year = "2023").skipKey())
        assertNotEquals(key, show.copy(language = "国语").skipKey())
        assertNotEquals(show.copy(year = "").skipKey(), show.copy(year = "", siteKey = "B").skipKey())
        assertNotEquals(show.copy(doubanId = "12345").skipKey(), show.copy(doubanId = "12346").skipKey())
        assertFalse(key.contains(show.title))
    }

    @Test fun realNumberedNextOnlyNeverSkipsMissingOrAmbiguousEpisodes() {
        fun row(vararg labels: String) = Choice(show.copy(lines = listOf(Line("hls",
            labels.mapIndexed { i, label -> Episode(label, "https://example.invalid/$i") }))), 0, 0)
        assertNull(row("第01集").followingEpisode())
        assertNull(row("第01集", "第03集").followingEpisode())
        assertNull(row("第01集", "预告").followingEpisode())
        assertNull(row("第01集", "第02集", "02").followingEpisode())
        assertNull(row("正片", "花絮").followingEpisode())
        assertEquals(2, row("第01集", "花絮", "EP02").followingEpisode()?.index)
        assertEquals(1, row("第02集", "第03集").followingEpisode()?.index)
        val local = Choice(show.copy(lines = listOf(Line("HLS", listOf(
            Episode("第01集", "shared"), Episode("第02集", "shared"))))), 0, 0)
        assertNotEquals(OfflineMeta.from(local).downloadId, OfflineMeta.from(local.followingEpisode()!!).downloadId)
    }

    @Test fun explicitProviderTimesSurviveDownloadingWithoutChangingCacheIdentity() {
        val site = Site("A", "甲", "https://example.invalid".toHttpUrl())
        val json = """{"list":[{"vod_id":"1","vod_name":"夏日","vod_play_from":"HLS",
          "vod_play_url":"第01集${'$'}https://example.invalid/one.m3u8","vod_intro_start_seconds":"2",
          "vod_intro_end_ms":18000,"vod_outro_start_seconds":100}]}"""
        val film = Catalog.parse(site, json).single()
        assertEquals(raw, film.sourceMarks)
        val saved = OfflineMeta.from(Choice(film, 0, 0))
        assertEquals(raw, OfflineMeta.parse(saved.toBytes()).film().sourceMarks)
        assertEquals(saved.downloadId, saved.copy(sourceMarks = SourceMarks()).downloadId)
        assertEquals(SourceMarks(), OfflineMeta.parse(saved.copy(sourceMarks = SourceMarks()).toBytes()).sourceMarks)
    }

    @Test fun dateRangesRequireAnExplicitChapterAndMustNotTreatAdsAsIntros() {
        val origin = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val tags = listOf(
            "#EXT-X-DISCONTINUITY", "#EXT-X-START:TIME-OFFSET=70",
            """#EXT-X-DATERANGE:ID="intro",CLASS="advert",START-DATE="2026-01-01T00:00:00Z",DURATION=10""",
            """#EXT-X-DATERANGE:ID="b",CLASS="intro",SCTE35-OUT=0xFF,START-DATE="2026-01-01T00:00:00Z",DURATION=9""",
            """#EXT-X-DATERANGE:ID="b",CLASS="intro",START-DATE="invalid",DURATION=9""")
        assertEquals(SourceMarks(), dateRanges(tags, origin))
        val cues = listOf(
            """#EXT-X-DATERANGE:ID="i",CLASS="intro",START-DATE="2026-01-01T08:00:02+08:00",DURATION=16""",
            """#EXT-X-DATERANGE:ID="c",X-TITLE="片尾",START-DATE="2026-01-01T00:01:40Z""" + "\"")
        assertEquals(raw, dateRanges(tags + cues, origin))
    }
}

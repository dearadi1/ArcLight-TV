package tv.arclight.data

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import tv.arclight.download.Quality

class TrackPreferencesTest {
    private val site = Site("a", "合成样片", "https://example.invalid/".toHttpUrl())
    private val film = Film(site.key, site.name, "1", "海岸", "2026", "电影",
        lines = listOf("720p国语中字", "4K 日语 中英双字", "1080p 英语 中文字幕").mapIndexed { index, name ->
            Line(name, listOf(Episode("正片", "https://example.invalid/$index.mp4")))
        })
    private val first = Choice(film, 0, 0)
    private val options = first.sameEpisodeOptions()
    private val target = TrackPreferences(1080, "en", "zh")

    @Test fun explicitMetadataAndLabelsDoNotConfuseSpeechAndSubtitles() {
        val json = """{"list":[{"vod_id":1,"vod_name":"海岸","vod_lang":"日语中字",
            "vod_resolution":"1920x1080","vod_remarks":"正片"}]}"""
        val meta = Catalog.parse(site, json).single().advertised()
        assertEquals(MediaInfo(setOf(1080), setOf("zh"), setOf("ja")), meta)
        assertEquals(MediaInfo(setOf(720), setOf("zh"), setOf("zh")), first.advertised())
        assertEquals(MediaInfo(setOf(2160), setOf("zh", "en"), setOf("ja")), options[1].advertised())
        assertEquals("1080p · 字幕 中文 · 音轨 英语", options[2].advertised().label)
        assertEquals("合成样片  ·  720p国语中字  ·  正片", first.caption)
        assertEquals(setOf("yue", "zh"), film.copy(language = "国粤双语").advertised().audio)
        assertTrue(film.copy(subtitle = "无字幕").advertised().noSubtitles)
        assertEquals("", film.advertised().label)
        assertEquals(setOf("zh", "en", "ja", "ko"), languages("zh-Hans, eng; jpn / kor"))
        assertTrue(languages("open_range token chineseexample").isEmpty())
    }

    @Test fun alternateFieldsAndStructuredLanguagesSupplyMissingHints() {
        val json = """{"data":{"list":[{"vod_id":1,"vod_name":"海岸","vod_lang":"暂无",
            "vod_audio_lang":["普通话",{"language":"jpn"}],"vod_height":1080,
            "vod_subtitles":[{"lang":"zh-Hans","url":"https://example.invalid/en.srt"},"英语"]},
            {"vod_id":2,"vod_name":"潮汐（粤语版）","vod_state":"中英双字","vod_version":"1920 × 800"},
            {"vod_id":3,"vod_name":"国语课","vod_sub":"Chinese English","vod_remarks":"HD",
             "vod_subtitle":"https://example.invalid/zh.srt","vod_audio":{"url":"https://example.invalid/ja"}}]}}"""
        val rows = Catalog.parse(site, json).map(Film::advertised)
        assertEquals(MediaInfo(setOf(1080), setOf("zh", "en"), setOf("zh", "ja")), rows[0])
        assertEquals(MediaInfo(setOf(800), setOf("zh", "en"), setOf("yue")), rows[1])
        assertEquals(MediaInfo(), rows[2])
    }

    @Test fun explicitTrackAbsenceBeatsCatalogAndUnknownFieldsStayHidden() {
        val measured = MediaInfo(setOf(720), noSubtitles = true)
        val info = measured.withFallback(film.copy(subtitle = "中文", language = "日语").advertised())
        assertEquals("720p · 无可选字幕 · 音轨 日语", info.label)
        assertFalse(info.satisfies(TrackPreferences(text = "zh")))
        assertEquals("音轨 英语", film.copy(language = "英语").advertised().label)
        assertEquals("字幕 中文", film.copy(note = "CHS").advertised().label)
        assertEquals(setOf("zh", "en"), film.copy(subtitle = "简中 / 英文").advertised().subtitles)
        assertEquals("2160p · 字幕 中文 · 音轨 中文", film.copy(title = "海岸[4K]国语中字").advertised().label)
        assertEquals("1080p", film.copy(resolution = "1920*1080").advertised().label)
    }

    @Test fun traditionalTrackLabelsAndTitleSuffixesKeepTheirMeaning() {
        assertEquals(MediaInfo(), film.copy(title = "一起学英语").advertised())
        assertEquals(setOf("en"), film.copy(title = "海岸 英语").advertised().audio)
        assertEquals(MediaInfo(audio = setOf("yue"), subtitles = setOf("zh")),
            film.copy(title = "海岸（粵語版）", note = "繁體中文字幕").advertised())
        assertEquals(MediaInfo(audio = setOf("zh"), subtitles = setOf("en")),
            film.copy(language = "國語", note = "英語字幕").advertised())
        assertEquals(setOf("zh"), trackLanguages("簡體中文", text = false))
        assertEquals(setOf("yue"), trackLanguages("粵語", text = false))
        assertEquals(setOf("zh", "en"), trackLanguages("中英雙字", text = true))
    }

    @Test fun namedSubtitlesNeverBecomeAudioAndExplicitAbsenceWins() {
        for ((code, language) in languageNames) {
            val description = film.copy(note = "英语 ${language}字幕").advertised()
            assertEquals(setOf(code), description.subtitles)
            assertEquals(setOf("en"), description.audio)
        }
        assertEquals(setOf("zh", "en"), film.copy(note = "中英字幕").advertised().subtitles)
        val none = film.copy(language = "英语中字", subtitle = "无字幕").advertised()
        assertTrue(none.noSubtitles)
        assertTrue(none.subtitles.isEmpty())
        assertFalse(none.satisfies(TrackPreferences(text = "zh")))
    }

    @Test fun lineRowsShowOnlyNewOrContradictoryInformation() {
        val info = MediaInfo(setOf(1080, 720), setOf("zh"), setOf("ja", "en"))
        assertEquals("1080p · 音轨 英语", info.lineLabel("线路一 720p 日语 中文字幕"))
        assertEquals("", first.advertised().lineLabel(first.track.name))
        assertEquals("无可选字幕", MediaInfo(noSubtitles = true).lineLabel("中字"))
        assertEquals(info.label, info.lineLabel("线路一"))
    }

    @Test fun listingFollowsTheBestKnownLineWithoutMakingRequests() {
        assertEquals(first.advertised(), film.listingInfo(TrackPreferences()))
        assertEquals(options.last().advertised(), film.listingInfo(target))
        assertEquals(options.last(), film.listingTrack(target, Choice::advertised)?.choice)
        assertEquals(film.advertised(), film.copy(lines = emptyList()).listingInfo(target))
        val verified = MediaInfo(setOf(720, 1080), setOf("zh"), setOf("en", "ja"))
        val listing = film.listingInfo(target) { if (it.line == 1) verified else it.advertised() }
        assertEquals(verified, listing)
    }

    @Test fun restoreAndDownloadKeepOffDistinctFromUnspecified() {
        assertEquals(TrackPreferences(), TrackPreferences.restore(99999, "bad", "bad"))
        val off = TrackPreferences(720, "yue", SUBTITLES_OFF)
        assertEquals(off, TrackPreferences.restore(720, "yue", "off"))
        assertEquals("", Quality.from(off).text)
        assertEquals("auto", Quality.from(TrackPreferences()).text)
        assertFalse(TrackPreferences(text = SUBTITLES_OFF).matchesSources)
        assertTrue(Quality.from(off).description.contains("粤语"))
    }

    @Test fun exactLanguageAndHeightWinThenClosestLowerResolution() {
        val lower = MediaInfo(setOf(720), setOf("zh"), setOf("en"))
        fun score(height: Int) = lower.copy(heights = setOf(height)).score(target)
        assertTrue(score(1080) > score(720))
        assertTrue(score(720) > score(480))
        assertTrue(score(480) > score(2160))
        assertTrue(score(1440) > score(2160))
        assertTrue(MediaInfo().score(target) > MediaInfo(noSubtitles = true).score(target))
        assertTrue(options[2].advertised().satisfies(target))
    }

    @Test fun automaticAndAlreadyMatchingChoicesDoNotProbe() = runBlocking {
        val candidates = flow { emit(first); awaitCancellation() }
        withTimeout(1_000) {
            val choice = candidates.preferredSource(TrackPreferences(), { error("无需解析") }, { error("无需探测") })
            assertEquals(first, choice)
            val selected = candidates.preferredSource(TrackPreferences(height = 720), Choice::advertised, { error("无需探测") })
            assertEquals(first, selected)
        }
    }

    @Test fun ratingUsesRealTracksAndCancelsStragglers() = runBlocking {
        val closed = CompletableDeferred<Unit>()
        val stream = flow {
            try {
                emit(first)
                emit(options[1])
                awaitCancellation()
            } finally {
                closed.complete(Unit)
            }
        }
        val selected = withTimeout(1_000) {
            stream.preferredSource(target, { MediaInfo() }, { choice ->
                if (choice == first) awaitCancellation()
                MediaInfo(setOf(1080), setOf("zh"), setOf("en"))
            })
        }
        assertEquals(options[1], selected)
        assertTrue(closed.isCompleted)
    }

    @Test fun timeoutKeepsTheBestKnownChoiceAndLimitsProbes() = runBlocking {
        var probes = 0
        val stream = List(32) { options[it % 3] }.asFlow()
        val selected = stream.preferredSource(target.copy(height = 1440), Choice::advertised, {
            probes++
            awaitCancellation()
        }, waitMillis = 150)
        assertEquals(options[2], selected)
        assertEquals(6, probes)
        assertNull(emptyFlow<Choice>().preferredSource(target, Choice::advertised, Choice::advertised))
    }

    @Test fun slowSegmentsDoNotDiscardTheAlreadyParsedMaster() = runBlocking {
        val partial = mutableMapOf<Choice, MediaInfo>()
        val selected = options.take(2).asFlow().preferredSource(target, { partial[it] ?: MediaInfo() }, {
            if (it.line == 1) partial[it] = MediaInfo(setOf(1080))
            awaitCancellation()
        }, waitMillis = 150)
        assertEquals(options[1], selected)
    }

    @Test fun onlyUnambiguousEpisodesAreRankedAndCanResume() {
        fun line(name: String, vararg labels: String) = Line(name, labels.mapIndexed { index, label ->
            Episode(label, "https://example.invalid/$name/$index")
        })
        val series = film.copy(lines = listOf(line("a", "第1集", "第2集"), line("b", "E02", "E01"),
            line("c", "2", "第02集"), line("d", "预告")))
        val mark = Bookmark.from(series).copy(line = "a", label = "第2集", position = 32_000L)
        val choices = mark.restore(series).sameEpisodeOptions()
        assertEquals(listOf(Choice(series, 0, 1), Choice(series, 1, 0)), choices)
        assertEquals(32_000L, mark.positionFor(choices[1], matchedLine = true))
        assertEquals(0L, mark.positionFor(Choice(series, 2, 0), matchedLine = true))
        assertEquals(0L, mark.positionFor(Choice(series, 1, 1), matchedLine = true))
    }

    @Test fun laterVerifiedFilmBeatsPreviewButWrongYearCannotWin() = runBlocking {
        val subject = Subject("1234567", film.title, "", false, year = film.year)
        val preview = film.copy(lines = listOf(film.lines.first()))
        val best = film.copy(vodId = "other", lines = listOf(film.lines.last()))
        val wrong = best.copy(vodId = "wrong")
        val resolver = SubjectLookup({ flowOf(ResponsePage(site, listOf(wrong, best))) },
            { it }, { if (it == wrong) it.copy(year = "1990") else it })
        val result = resolver.resolve(subject, preview) { verified ->
            verified.map { Choice(it, 0, 0) }.preferredSource(target, Choice::advertised, { it.advertised() })?.film
        }
        assertEquals(best, result.selected)
    }
}

package tv.arclight.playback

import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.*
import tv.arclight.data.*
import tv.arclight.download.OfflineMeta
import tv.arclight.download.Quality
import tv.arclight.download.SavedItem
import tv.arclight.download.prepareDownload
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TrackSelectionInstrumentedTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ArcLightApp
    private val base = "http://127.0.0.1:18758"
    private val tracks = TrackPreferences(720, "en", "zh")

    private fun film(): Film {
        val id = UUID.randomUUID().toString()
        fun line(name: String, path: String) = Line(name, (1..2).map { index ->
            Episode("第${index}集", "$base/$path?test=$id&episode=$index")
        })
        return Film("alpha", "本机样片", id, "合成信号", "2026", "电视剧",
            lines = listOf(line("一", "clip/index.m3u8"), line("二", "multi/levels.m3u8")))
    }

    private suspend fun setTracks(value: TrackPreferences) {
        app.sources.tracks(value)
        withTimeout(4_000) { app.sources.state.filterNotNull().first { it.tracks == value } }
    }

    private suspend fun Playback.ready() = withTimeout(12_000) {
        while (player.playbackState != Player.STATE_READY || selectedInfo.heights.isEmpty()) {
            check(failure.isBlank()) { failure }
            delay(40)
        }
    }

    private suspend fun checkPlayback(vm: Theater, choice: Choice) = coroutineScope {
        val playback = Playback(vm, Viewing(choice), this)
        try {
            playback.start()
            playback.ready()
            assertEquals(MediaInfo(setOf(720), setOf("zh"), setOf("en")), playback.selectedInfo)
            playback.selectTrack(C.TRACK_TYPE_TEXT, null, 0)
            withTimeout(4_000) { while (!playback.selectedInfo.noSubtitles) delay(40) }
            playback.selectTrack(C.TRACK_TYPE_VIDEO, null, 0)
            assertFalse(playback.player.trackSelectionParameters.forceHighestSupportedBitrate)
            playback.choose(choice.copy(index = 1), keep = false)
            playback.ready()
            assertEquals(MediaInfo(setOf(720), setOf("zh"), setOf("en")), playback.selectedInfo)
            setTracks(TrackPreferences(480, "zh", SUBTITLES_OFF))
            playback.choose(choice, keep = false)
            playback.ready()
            assertEquals(MediaInfo(setOf(360), audio = setOf("zh"), noSubtitles = true), playback.selectedInfo)
        } finally {
            playback.release()
        }
    }

    private suspend fun checkOffline(vm: Theater, choice: Choice, request: DownloadRequest) {
        val store = vm.offline
        store.snapshot()
        try {
            store.manager.addDownload(request)
            val completed = withTimeout(25_000) {
                store.entries.first { all -> all.any { it.request.id == request.id && it.completed } }
            }.single { it.request.id == request.id }
            assertEquals(Quality.from(tracks), completed.meta.quality)
            assertEquals(MediaInfo(setOf(720), setOf("zh"), setOf("en")), completed.meta.selectedTracks)
            playCopy(vm, choice, completed)
        } finally {
            store.manager.removeDownload(request.id)
            withTimeout(10_000) { store.entries.first { rows -> rows.none { it.request.id == request.id } } }
        }
    }

    private suspend fun playCopy(vm: Theater, choice: Choice, copy: SavedItem) = coroutineScope {
        val viewing = Viewing(choice, saved = copy, downloadsOnly = true)
        val playback = Playback(vm, viewing, this)
        try {
            playback.start()
            playback.ready()
            assertEquals(MediaInfo(setOf(720), setOf("zh"), setOf("en")), playback.selectedInfo)
        } finally {
            playback.release()
        }
    }

    private suspend fun checkSelection(vm: Theater, film: Film) = withContext(Dispatchers.Main) {
        val choice = vm.preferredChoice(film, null)
        assertEquals(1, choice.line)
        val info = vm.inspector.inspect(choice)
        assertEquals(MediaInfo(setOf(360, 720), setOf("zh"), setOf("zh", "en")), info)
        assertEquals(info, vm.inspector.known(choice))
        val saved = app.prepareDownload(choice, Quality.from(tracks))
        assertEquals(setOf(0 to 1, 1 to 1, 2 to 0), saved.streamKeys.map { it.groupIndex to it.streamIndex }.toSet())
        val lower = app.prepareDownload(choice, Quality(480, "zh", ""))
        val actual = OfflineMeta.parse(lower.data).selectedTracks
        assertEquals(MediaInfo(setOf(360), audio = setOf("zh"), noSubtitles = true), actual)
        checkOffline(vm, choice, saved)
        checkPlayback(vm, choice)
    }

    @Test fun inspectSelectPlayAndDownloadUsingDevicePreferences() = withFixtures { vm, film ->
        checkSelection(vm, film)
    }

    @Test fun namesWithoutLanguageTagsGuidePlaybackAndDownload() = withFixtures { vm, film ->
        val episode = Episode("正片", "$base/probe/names.m3u8?test=${film.vodId}")
        val choice = Choice(film.copy(lines = listOf(Line("轨道名称", listOf(episode)))), 0, 0)
        assertTrue(vm.inspector.inspect(choice).satisfies(tracks))
        val expected = MediaInfo(setOf(720), setOf("zh"), setOf("en"))
        val request = app.prepareDownload(choice, Quality.from(tracks))
        assertEquals(expected, OfflineMeta.parse(request.data).selectedTracks)
        val off = app.prepareDownload(choice, Quality(720, "zh", ""))
        assertEquals(MediaInfo(setOf(720), audio = setOf("zh"), noSubtitles = true),
            OfflineMeta.parse(off.data).selectedTracks)
        checkOffline(vm, choice, request)
        coroutineScope {
            val playback = Playback(vm, Viewing(choice), this)
            try {
                playback.start()
                playback.ready()
                assertEquals(expected, playback.selectedInfo)
                playback.selectTrack(C.TRACK_TYPE_TEXT, null, 0)
                val sound = playback.tracks.groups.first { it.type == C.TRACK_TYPE_AUDIO &&
                    it.getTrackFormat(0).label == "Mandarin" }
                playback.selectTrack(C.TRACK_TYPE_AUDIO, sound, 0)
                withTimeout(4_000) {
                    while (playback.selectedInfo.audio != setOf("zh") || !playback.selectedInfo.noSubtitles) delay(40)
                }
                assertEquals("字幕关闭", playback.playingSubtitles)
                assertEquals("音轨 中文", playback.playingAudio)
            } finally {
                playback.release()
            }
        }
    }

    @Test fun singleUntaggedAudioShowsOnlyAnUnambiguousCatalogLanguage() = withFixtures { vm, film ->
        suspend fun verify(language: String, expected: String) = coroutineScope {
            val choice = Choice(film.copy(language = language), 0, 0)
            val playback = Playback(vm, Viewing(choice), this)
            try {
                playback.start()
                playback.ready()
                assertTrue(playback.selectedInfo.audio.isEmpty())
                assertEquals(expected, playback.playingAudio)
            } finally {
                playback.release()
            }
        }
        verify("日语", "音轨 日语（片源标注）")
        verify("日语/英语", "音轨 未标注")
    }

    @Test fun searchWithoutPlayUrlsCanInspectOneDetail() = withFixtures { vm, film ->
        val listing = film.copy(title = "轨道选择", vodId = "tracks", lines = emptyList())
        val actual = vm.inspectListing(listing)
        assertEquals(MediaInfo(setOf(360), setOf("zh"), setOf("zh", "en")), actual)
        assertEquals(actual, vm.listingInfo(app.network.details(listing)))
    }

    @Test fun selectionUsesMasterBeforeSlowChildPlaylistReturns() = withFixtures { vm, film ->
        fun line(name: String, path: String) =
            Line(name, listOf(Episode("第1集", "$base/probe/$path.m3u8?test=${film.vodId}")))
        val candidate = film.copy(lines = listOf(line("标清 360p", "missing"), line("高清", "slow")))
        val selected = withTimeout(2_400) { vm.preferredChoice(candidate, null) }
        assertEquals(1, selected.line)
    }

    @Test fun partialPlaylistsAndMediaHeadersRecoverMissingMetadata() = withFixtures { vm, film ->
        suspend fun inspect(path: String): MediaInfo {
            val episode = Episode("正片", "$base/$path?test=${film.vodId}")
            val candidate = film.copy(language = "日语", lines = listOf(Line("直连", listOf(episode))))
            val choice = Choice(candidate, 0, 0)
            val info = vm.inspector.inspect(choice)
            assertEquals(info, vm.inspector.known(choice))
            return info
        }
        assertEquals(MediaInfo(setOf(1080), setOf("zh"), setOf("en")), inspect("probe/master.m3u8"))
        assertEquals(MediaInfo(setOf(720), audio = setOf("ja")), inspect("probe/partial.m3u8"))
        for (path in listOf("clip/index.m3u8", "probe/header.m3u8", "index.mpd", "short.mp4")) {
            val info = inspect(path)
            assertEquals(path, setOf(360), info.heights)
            assertEquals(path, setOf("ja"), info.audio)
        }
    }

    private fun withFixtures(check: suspend (Theater, Film) -> Unit) = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("arcFixtures") == "true")
        val original = app.sources.state.filterNotNull().first()
        assumeTrue(!original.canUndo && original.sites.all { it.api.host == "127.0.0.1" })
        val demo = app.network.importFrom("$base/sources.json", true)
        val film = film()
        app.sources.replace(demo, true)
        try {
            setTracks(tracks)
            withTimeout(4_000) { app.sources.state.filterNotNull().first { it.active.any { site -> site.key == "alpha" } } }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: Theater
                scenario.onActivity {
                    vm = ViewModelProvider(it)[Theater::class.java]
                    vm.open(Page.SITES)
                }
                withContext(Dispatchers.Main) { check(vm, film) }
            }
        } finally {
            app.sources.undo()
            setTracks(original.tracks)
            withTimeout(4_000) { app.sources.state.filterNotNull().first { it == original } }
            app.library.get(film.key)?.let { app.library.forget(it) }
        }
    }
}

package tv.arclight.download

import tv.arclight.data.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OfflineMetaTest {
    private val season = Film("one", "站点", "film", "同集", "2025", lines = listOf(
        Line("主线", listOf(Episode("第01集", "https://media.invalid/file.mp4?token=one"),
            Episode("第02集", "https://media.invalid/file.mp4?token=one")))))
    private val item = OfflineMeta.from(Choice(season, 0, 0), Quality(720, "zh", "en"))

    @Test fun dataHasTrackPreferencesButNoSignedAddress() {
        assertEquals(item, OfflineMeta.parse(item.toBytes()))
        assertFalse(item.toBytes().toString(Charsets.UTF_8).contains("token"))
    }

    @Test fun actualTracksRoundTripIndependentlyOfRequestedQualityAndIdentity() {
        val info = MediaInfo(setOf(360, 480), audio = setOf("zh", "en"), noSubtitles = true)
        val recorded = item.copy(selectedTracks = info)
        val restored = OfflineMeta.parse(recorded.toBytes())
        assertEquals(info, restored.selectedTracks)
        assertEquals(720, restored.quality.height)
        assertEquals(item.downloadId, restored.downloadId)
        assertNull(OfflineMeta.parse(item.toBytes()).selectedTracks)
    }

    @Test fun refreshingUrlsKeepsIdentityButChangingEpisodeChangesIt() {
        val fresh = season.copy(lines = listOf(Line("主线", listOf(Episode("第01集", "https://media.invalid/fresh.mp4")))))
        val selection = requireNotNull(item.refreshed(fresh))
        assertEquals("https://media.invalid/fresh.mp4", selection.episode.url)
        assertEquals(item.downloadId, OfflineMeta.from(selection).downloadId)
        assertNotEquals(item.downloadId, OfflineMeta.from(Choice(season, 0, 1)).downloadId)
    }

    @Test fun refreshNeverPicksAnUncertainLineOrAnUnrelatedWork() {
        assertNull(item.refreshed(season.copy(year = "2024")))
        assertNull(item.refreshed(season.copy(title = "新片名")))
        assertNull(item.refreshed(season.copy(lines = season.lines + season.lines)))
        assertNull(item.refreshed(season.copy(lines = listOf(Line("备用线", season.lines.single().episodes)))))
    }

    @Test fun parserKeepsDistinctEpisodesWithSharedMedia() {
        val site = Site("one", "站点", "https://site.invalid".toHttpUrl())
        val row = JSONObject().put("vod_id", 1).put("vod_name", "云")
            .put("vod_play_url", "第1集\$https://media.invalid/a.m3u8#第2集\$https://media.invalid/a.m3u8")
        val parsed = Catalog.parse(site, JSONObject().put("list", JSONArray().put(row)).toString())
        assertEquals(listOf(1, 2), parsed.single().lines.single().episodes.map { it.number })
    }
}

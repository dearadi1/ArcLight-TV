package tv.arclight.download

import tv.arclight.data.Bookmark
import tv.arclight.data.Choice
import tv.arclight.data.Episode
import tv.arclight.data.Film
import tv.arclight.data.Line
import tv.arclight.data.SourceMarks
import tv.arclight.data.webUrl
import tv.arclight.data.MediaInfo
import tv.arclight.data.TrackPreferences
import tv.arclight.data.SUBTITLES_OFF
import tv.arclight.data.languageNames
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Quality(val height: Int = 1080, val audio: String = "", val text: String = "zh") {
    val description: String get() = listOf(
        if (height == 0) "最高画质" else "最高 ${height}p",
        when (text) {
            "" -> "关闭字幕"
            "auto" -> "自动字幕"
            else -> "字幕 ${languageNames[text] ?: text}"
        },
        "音轨 ${languageNames[audio] ?: "默认"}",
    ).joinToString("  ·  ")

    companion object {
        fun from(tracks: TrackPreferences) = Quality(tracks.height, tracks.audio, when (tracks.text) {
            SUBTITLES_OFF -> ""
            "" -> "auto"
            else -> tracks.text
        })
    }
}

// 下载目标用于重试与修复，实际轨道单独保存。旧版本没有轨道信息时仍能正常读取。
private fun MediaInfo.toJson() = JSONObject()
    .put("heights", JSONArray(heights)).put("subtitles", JSONArray(subtitles))
    .put("audio", JSONArray(audio)).put("noSubtitles", noSubtitles)

private fun JSONObject.values(key: String): Set<String> {
    val items = optJSONArray(key) ?: return emptySet()
    return (0 until items.length()).mapTo(linkedSetOf()) { items.optString(it) }
}

private fun JSONObject.readTracks() = MediaInfo(
    values("heights").mapNotNullTo(linkedSetOf()) { it.toIntOrNull() },
    values("subtitles"), values("audio"), optBoolean("noSubtitles"),
)

data class OfflineMeta(
    val site: String, val source: String, val id: String, val title: String, val year: String,
    val line: String, val label: String, val quality: Quality,
    val category: String = "", val season: String = "", val subject: String = "",
    val kind: String = "", val edition: String = "",
    val poster: String = "",
    val sourceMarks: SourceMarks = SourceMarks(),
    val selectedTracks: MediaInfo? = null,
) {
    // 同一批下载记录会被片库和播放器反复比对，避免每次匹配都重新规范化标题。
    internal val normalizedTitle by lazy(LazyThreadSafetyMode.PUBLICATION) { tv.arclight.data.normalize(title) }

    // 签名地址会过期，重新获取地址时必须保留原下载标识。
    val downloadId: String get() {
        val encoded = listOf(site, id, line, label).joinToString("") { "${it.length}:$it" }
        return UUID.nameUUIDFromBytes(encoded.toByteArray()).toString()
    }
    fun toBytes(): ByteArray = JSONObject().put("site", site).put("source", source).put("id", id)
        .put("title", title).put("year", year).put("line", line).put("label", label)
        .put("category", category).put("season", season).put("subject", subject)
        .put("kind", kind).put("edition", edition)
        .put("poster", poster).put("selectedTracks", selectedTracks?.toJson())
        .put("height", quality.height).put("audio", quality.audio).put("text", quality.text)
        .also { sourceMarks.writeTo(it) }
        .toString().toByteArray()

    fun film() = Film(site, source, id, title, year, category, poster = poster, season = season, doubanId = subject,
        sourceMarks = sourceMarks)
    fun matches(mark: Bookmark) = site == mark.siteKey && id == mark.vodId &&
        title == mark.title && year == mark.year && line == mark.line && label == mark.label
    fun choice(url: String) = Choice(film().copy(lines = listOf(Line(line, listOf(Episode(label, url))))), 0, 0)

    fun refreshed(detail: Film): Choice? {
        if (detail.siteKey != site || detail.vodId != id || detail.title != title ||
            year.isNotBlank() && detail.year != year) return null
        val track = detail.lines.indices.singleOrNull { detail.lines[it].name == line } ?: return null
        val episodes = detail.lines[track].episodes
        val index = episodes.indices.singleOrNull { episodes[it].label == label } ?: return null
        return Choice(detail, track, index)
    }

    companion object {
        fun from(choice: Choice, quality: Quality = Quality()) = with(choice) {
            OfflineMeta(film.siteKey, film.siteName, film.vodId, film.title, film.year, track.name,
                episode.label, quality, film.category, film.season, film.doubanId, film.kind, film.edition,
                webUrl(film.poster)?.takeIf { it.isHttps && it.query == null && it.fragment == null }?.toString().orEmpty(),
                film.sourceMarks)
        }

        fun parse(data: ByteArray): OfflineMeta = with(JSONObject(data.toString(Charsets.UTF_8))) {
            OfflineMeta(getString("site"), getString("source"), getString("id"), getString("title"),
                optString("year"), getString("line"), getString("label"),
                Quality(optInt("height", 1080), optString("audio"), optString("text", "zh")),
                optString("category"), optString("season"), optString("subject"),
                optString("kind"), optString("edition"), optString("poster"), SourceMarks.read(this),
                optJSONObject("selectedTracks")?.readTracks())
        }
    }
}

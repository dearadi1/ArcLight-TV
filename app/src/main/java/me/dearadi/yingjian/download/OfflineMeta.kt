package me.dearadi.yingjian.download

import me.dearadi.yingjian.data.Bookmark
import me.dearadi.yingjian.data.Choice
import me.dearadi.yingjian.data.Episode
import me.dearadi.yingjian.data.Film
import me.dearadi.yingjian.data.Line
import me.dearadi.yingjian.data.SourceMarks
import me.dearadi.yingjian.data.webUrl
import org.json.JSONObject
import java.util.UUID

data class Quality(val height: Int = 1080, val audio: String = "", val text: String = "zh") {
    val description: String get() = listOf(
        if (height == 0) "最高画质" else "最高 ${height}p",
        when (audio) { "zh" -> "中文音轨"; "en" -> "英语音轨"; "ja" -> "日语音轨"; else -> "默认音轨" },
        when (text) { "zh" -> "中文字幕"; "en" -> "英文字幕"; else -> "无外挂字幕" }
    ).joinToString("  ·  ")
}

data class OfflineMeta(
    val site: String, val source: String, val id: String, val title: String, val year: String,
    val line: String, val label: String, val quality: Quality,
    val category: String = "", val season: String = "", val subject: String = "",
    val kind: String = "", val edition: String = "",
    val poster: String = "",
    val sourceMarks: SourceMarks = SourceMarks(),
) {
    // Signed media URLs rotate. A download's identity must be stable across address refreshes.
    val downloadId: String get() {
        val encoded = listOf(site, id, line, label).joinToString("") { "${it.length}:$it" }
        return UUID.nameUUIDFromBytes(encoded.toByteArray()).toString()
    }
    fun toBytes(): ByteArray = JSONObject().put("site", site).put("source", source).put("id", id)
        .put("title", title).put("year", year).put("line", line).put("label", label)
        .put("category", category).put("season", season).put("subject", subject)
        .put("kind", kind).put("edition", edition)
        .put("poster", poster)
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
                optString("kind"), optString("edition"), optString("poster"), SourceMarks.read(this))
        }
    }
}

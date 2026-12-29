package tv.arclight.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

data class Episode(val label: String, val url: String) {
    internal val normalizedLabel by lazy(LazyThreadSafetyMode.PUBLICATION) { normalize(label) }
    val number: Int? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        episodeNumber.matchEntire(normalizedLabel)?.groupValues?.get(1)?.toIntOrNull()
    }
    val isFeature: Boolean get() = normalizedLabel in featureLabels
    override fun toString() = "Episode($label)"
}

private val episodeNumber = Regex("""(?:第|ep|e)?0*(\d{1,4})(?:集|话|期)?""")
private val featureLabels = setOf("正片", "电影", "高清", "蓝光", "4k", "hd", "bd", "1080p", "720p", "超清", "全集")
private val spaces = Regex("""[\s\p{Z}]+""")
private val yearPattern = Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)""")
private val tags = Regex("<[^>]{0,512}>")
private val seasonPattern = Regex("""(?:第[零一二三四五六七八九十百两0-9]+[季部]|s\d{1,2}(?!\d)|season\d+)""")

fun normalize(value: String): String = spaces.replace(
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(), ""
)

data class Line(val name: String, val episodes: List<Episode>)

const val MAX_SEARCH_RESULTS = 500

data class Film(
    val siteKey: String,
    val siteName: String,
    val vodId: String,
    val title: String,
    val year: String = "",
    val category: String = "",
    val note: String = "",
    val poster: String = "",
    val summary: String = "",
    val actors: String = "",
    val area: String = "",
    val lines: List<Line> = emptyList(),
    val season: String = "",
    val language: String = "",
    val doubanId: String = "",
    val backdrop: String = "",
    val sourceMarks: SourceMarks = SourceMarks(),
    val resolution: String = "",
    val subtitle: String = "",
    val trackHints: String = "",
) {
    val key: String = "${siteKey.length}:$siteKey$vodId"
    internal val normalizedTitle by lazy(LazyThreadSafetyMode.PUBLICATION) { normalize(title) }
    val kind: String get() {
        val info = title + category + note
        return when {
            "解说" in info || "影评" in info -> "解说"
            "预告" in info || "花絮" in info || "片花" in info -> "预告"
            else -> "正片"
        }
    }
    val edition: String get() = listOf("导演剪辑", "加长", "重制", "修复", "国语", "粤语", "删减", "剧场版")
        .filter { it in title + note + language }.joinToString()
    val series: Boolean get() = season.isNotBlank() || lines.any { it.episodes.size > 1 } ||
        listOf("连续剧", "国产剧", "日剧", "韩剧", "美剧", "欧美剧", "港台剧", "电视剧", "短剧", "综艺")
            .any { it in category }
    val description: String get() = listOf(year, area, category, note).filter { it.isNotBlank() }.distinct().joinToString("  ·  ")
}

data class Choice(val film: Film, val line: Int, val index: Int) {
    val track get() = film.lines[line]
    val episode get() = track.episodes[index]
    val sourceName get() = listOf(film.siteName, track.name).filter(String::isNotBlank).distinct().joinToString("  ·  ")
    val caption get() = "$sourceName  ·  ${episode.label}"
}

object Catalog {
    fun parse(site: Site, raw: String): List<Film> {
        val obj = JSONObject(raw.removePrefix("\uFEFF"))
        val list = obj.optJSONArray("list") ?: obj.optJSONObject("data")?.optJSONArray("list")
            ?: error("片源返回的内容不是点播列表")
        return buildList {
            for (i in 0 until list.length().coerceAtMost(500)) {
                val item = list.optJSONObject(i) ?: continue
                val title = clean(item.textOrEmpty("vod_name")).take(180)
                val id = item.textOrEmpty("vod_id")
                if (title.isBlank() || id.isBlank() || id.length > 256) continue
                val year = yearPattern.find(item.textOrEmpty("vod_year"))?.value
                    ?: yearPattern.find(item.textOrEmpty("vod_pubdate"))?.value.orEmpty()
                val season = item.textOrEmpty("vod_season").takeIf { it.isNotBlank() && it != "0" }
                    ?: seasonPattern.find(normalize(title))?.value.orEmpty()
                val image = item.textOrEmpty("vod_pic")
                val backdrop = listOf("vod_pic_slide", "vod_pic_banner").firstNotNullOfOrNull { key ->
                    val imageUrl = item.textOrEmpty(key).takeIf { it.isNotBlank() } ?: return@firstNotNullOfOrNull null
                    site.api.resolve(imageUrl)?.let { webUrl(it.toString()) }?.takeIf { it.isHttps }?.toString()
                }.orEmpty()
                add(Film(site.key, site.name, id, title, year,
                    category = clean(item.textOrEmpty("type_name")).take(50),
                    note = clean(item.textOrEmpty("vod_remarks")).take(100),
                    poster = if (image.isBlank()) "" else site.api.resolve(image)?.let { webUrl(it.toString()) }?.toString().orEmpty(),
                    summary = clean(item.textOrEmpty("vod_content").ifBlank { item.textOrEmpty("vod_blurb") }).take(2000),
                    actors = clean(item.textOrEmpty("vod_actor")).take(240),
                    area = clean(item.textOrEmpty("vod_area")).take(40),
                    lines = lines(item.textOrEmpty("vod_play_from"), item.textOrEmpty("vod_play_url")),
                    season = season, language = item.trackField("vod_lang", "vod_language", "vod_audio_lang",
                        "vod_audio_language", "audio_language", "vod_audio"),
                    backdrop = backdrop,
                    sourceMarks = SourceMarks.read(item),
                    resolution = item.trackField("vod_resolution", "vod_height", "resolution", "vod_quality", "quality"),
                    // vod_sub 是影片别名，不能当成字幕语言。
                    subtitle = item.trackField("vod_subtitle_lang", "vod_subtitle_language", "vod_subtitle",
                        "vod_subtitles", "subtitle_language", "subtitles"),
                    trackHints = listOf("vod_version", "vod_state").joinToString(" ") { item.trackField(it) }.trim(),
                    doubanId = item.textOrEmpty("vod_douban_id").takeIf(::validSubjectId).orEmpty()))
            }
        }.distinctBy { it.key }
    }

    private fun JSONObject.trackField(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
        val value = opt(key)
        val labels = if (value is JSONArray) {
            (0 until minOf(value.length(), 12)).mapNotNull { trackLabel(value.opt(it)) }.joinToString(" / ")
        } else trackLabel(value)
        labels?.take(160)?.takeIf(String::isNotBlank)
    }.orEmpty()

    private fun trackLabel(value: Any?): String? = when (value) {
        is JSONObject -> listOf("language", "lang", "label", "name").firstNotNullOfOrNull {
            (value.opt(it) as? String)?.let(::trackLabel)
        }
        is String, is Number -> clean(value.toString().take(160)).takeUnless {
            it.isBlank() || "://" in it || it.lowercase() in setOf("未知", "暂无", "不详", "und", "null", "0")
        }
        else -> null
    }

    private fun clean(text: String): String = spaces.replace(tags.replace(text, "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&#39;", "'")
        .replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">"), " ").trim()

    private fun lines(from: String, urls: String): List<Line> {
        val names = from.split("$$$")
        return urls.split("$$$").take(32).mapIndexedNotNull { line, entries ->
            val parts = entries.split("#").filter { it.isNotBlank() }
            val episodes = parts.take(4000).mapIndexedNotNull part@{ i, entry ->
                val split = entry.indexOf('$')
                val labeled = split >= 0 && !entry.trimStart().startsWith("http", ignoreCase = true)
                val url = webUrl(if (labeled) entry.substring(split + 1) else entry)
                    ?: return@part null
                val name = if (labeled) clean(entry.substring(0, split)).take(100) else ""
                Episode(name.ifBlank { if (parts.size == 1) "正片" else "第${i + 1}集" }, url.toString())
            }.distinctBy { it.label to it.url }
            episodes.takeIf { it.isNotEmpty() }?.let {
                Line(names.getOrNull(line)?.trim().orEmpty().ifBlank { "线路 ${line + 1}" }, it)
            }
        }
    }
}

/** A cross-site jump must be unambiguous. Missing metadata stays available for manual selection. */
object Matching {
    fun sameVersion(base: Film, candidate: Film): Boolean {
        if (base.key == candidate.key) return true
        return base.normalizedTitle == candidate.normalizedTitle &&
            base.year.isNotEmpty() && base.year == candidate.year &&
            base.kind == candidate.kind && base.kind == "正片" &&
            base.season == candidate.season && base.edition == candidate.edition &&
            base.series == candidate.series &&
            (base.area.isBlank() || candidate.area.isBlank() || normalize(base.area) == normalize(candidate.area))
    }

    fun episodeIndex(current: Choice, film: Film, line: Line): Int? {
        val base = current.episode
        if (!sameVersion(current.film, film)) return null
        val number = base.number
        return line.episodes.indices.singleOrNull { i ->
            val other = line.episodes[i]
            when {
                number != null -> other.number == number
                current.film.key == film.key && base.normalizedLabel == other.normalizedLabel -> true
                else -> !film.series && base.isFeature && other.isFeature && line.episodes.size == 1
            }
        }
    }

    fun candidates(current: Choice, others: List<Film>, tried: Set<String>): List<Choice> =
        (listOf(current.film) + others).distinctBy { it.key }.flatMap { film ->
            film.lines.mapIndexedNotNull { i, line ->
                episodeIndex(current, film, line)?.let { Choice(film, i, it) }
            }
        }.filterNot { it.episode.url == current.episode.url || it.episode.url in tried }.distinctBy { it.episode.url }
}

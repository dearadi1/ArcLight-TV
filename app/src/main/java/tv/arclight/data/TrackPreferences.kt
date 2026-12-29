package tv.arclight.data

internal val videoHeights = listOf(0, 2160, 1440, 1080, 720, 480)
internal val languageNames = linkedMapOf(
    "zh" to "中文", "yue" to "粤语", "en" to "英语", "ja" to "日语", "ko" to "韩语",
    "fr" to "法语", "de" to "德语", "es" to "西班牙语", "th" to "泰语",
)
internal const val SUBTITLES_OFF = "off"

data class TrackPreferences(val height: Int = 0, val audio: String = "", val text: String = "") {
    val matchesSources get() = height > 0 || audio.isNotEmpty() || text.isNotEmpty() && text != SUBTITLES_OFF
    val qualityName get() = if (height == 0) "自动" else "${height}p"
    val audioName get() = languageNames[audio] ?: "自动"
    val subtitleName get() = if (text == SUBTITLES_OFF) "关闭" else languageNames[text] ?: "自动"
    val description get() = "画质 $qualityName · 字幕 $subtitleName · 音轨 $audioName"

    companion object {
        fun restore(height: Int?, audio: String?, text: String?) = TrackPreferences(
            height?.takeIf { it in videoHeights } ?: 0,
            audio?.takeIf(languageNames::containsKey).orEmpty(),
            text?.takeIf { it == SUBTITLES_OFF || it in languageNames }.orEmpty(),
        )
    }
}

private val languageAliases = mapOf(
    "zh" to listOf("中文", "国语", "普通话", "汉语", "国配", "简中", "繁中", "中字", "zh", "zho", "chi", "cmn", "chinese", "mandarin"),
    "yue" to listOf("粤语", "粤配", "广东话", "yue", "cantonese"),
    "en" to listOf("英语", "英文", "英配", "en", "eng", "english"),
    "ja" to listOf("日语", "日文", "日配", "ja", "jpn", "japanese"),
    "ko" to listOf("韩语", "韩文", "韩配", "ko", "kor", "korean"),
    "fr" to listOf("法语", "法文", "fr", "fra", "fre", "french"),
    "de" to listOf("德语", "德文", "de", "deu", "ger", "german"),
    "es" to listOf("西班牙语", "西语", "es", "spa", "spanish"),
    "th" to listOf("泰语", "泰文", "th", "tha", "thai"),
)
private val languageTokens = languageAliases.flatMap { (code, names) -> names.map { it to code } }.toMap()
private val languagePattern = Regex(languageTokens.keys.sortedByDescending { it.length }.joinToString("|") {
    if (it.first() in 'a'..'z') "(?<![a-z])$it(?![a-z])" else it
}, RegexOption.IGNORE_CASE)
private val resolutionPattern = Regex("""(?i)(?<!\d)(?:(\d{3,4})\s*p(?![a-z0-9])|\d{3,5}\s*[×x*]\s*(\d{3,4})(?!\d)|([248])k(?![a-z0-9]))""")
private val titleTags = Regex("""[【\[（(]([^】\]）)]{1,50})[】\]）)]""")
private val titleSuffix = Regex(
    """(?:普通话|国语|粤语|日语|英语|韩语|国粤双语|国配|粤配)(?:版|中字|字幕)$|(?:国粤双语|中英双字|中字)$|[\s._-](?:普通话|国语|粤语|日语|英语|韩语|国配|粤配)$"""
)
// “英语 法语字幕”中的法语只描述字幕，不能给英语原声误加一条法语音轨。
private val subtitlePattern = Regex(
    """中英(?:双语字幕|双字|字幕)|(?:西班牙语|广东话|国语|[中粤英日韩法德西泰][文语])字幕|简体中文|繁体中文|[中英日韩]字|简中|繁中|简繁字幕|(?i)(?<![a-z])ch[st](?![a-z])"""
)
private val noSubtitlePattern = Regex("""无字幕|无字版|无字$""")

// 站点和轨道名称可能混用简繁体，沿用同一份语种表，避免把“英語字幕”当成英语音轨。
private fun String.trackText() = replace('語', '语').replace('國', '国').replace('粵', '粤')
    .replace('話', '话').replace('廣', '广').replace('東', '东').replace('韓', '韩')
    .replace('簡', '简').replace('體', '体').replace('雙', '双').replace('無', '无')

internal fun languages(value: String): Set<String> =
    languagePattern.findAll(value).mapNotNull { languageTokens[it.value.lowercase()] }.toSet()

private fun subtitleCodes(value: String) = subtitlePattern.findAll(value).flatMap {
    when {
        it.value.startsWith("中英") -> listOf("zh", "en")
        it.value == "简繁字幕" || it.value.lowercase() in setOf("chs", "cht") -> listOf("zh")
        it.value == "英字" -> listOf("en")
        it.value == "日字" -> listOf("ja")
        it.value == "韩字" -> listOf("ko")
        else -> languages(it.value)
    }
}.toSet()

private fun audioCodes(value: String): Set<String> {
    val track = subtitlePattern.replace(value, "")
    return if ("国粤" in track) languages(track) + setOf("zh", "yue") else languages(track)
}

internal fun trackLanguages(label: String, text: Boolean): Set<String> {
    val normalized = label.trackText()
    val codes = if (text) subtitleCodes(normalized) else audioCodes(normalized)
    return codes.ifEmpty { languages(normalized) }
}

private fun heights(value: String) = resolutionPattern.findAll(value).mapNotNull { match ->
    val (height, dimensions, scale) = match.destructured
    when (scale) {
        "8" -> 4320
        "4" -> 2160
        "2" -> 1440
        else -> (height.ifEmpty { dimensions }).toIntOrNull()?.takeIf { it in 120..8640 }
    }
}.toSet()

data class MediaInfo(
    val heights: Set<Int> = emptySet(),
    val subtitles: Set<String> = emptySet(),
    val audio: Set<String> = emptySet(),
    val noSubtitles: Boolean = false,
) {
    fun withFallback(other: MediaInfo) = MediaInfo(
        heights.ifEmpty { other.heights },
        if (noSubtitles) emptySet() else subtitles.ifEmpty { other.subtitles },
        audio.ifEmpty { other.audio },
        noSubtitles || subtitles.isEmpty() && other.noSubtitles,
    )

    private fun names(values: Set<String>) = values.joinToString("/") { languageNames[it] ?: it }.ifEmpty { "未标注" }
    val videoName get() = heights.sortedDescending().joinToString("/") { "${it}p" }.ifEmpty { "画质未标注" }
    val textName get() = if (noSubtitles) "无可选字幕" else "字幕 ${names(subtitles)}"
    val audioName get() = "音轨 ${names(audio)}"
    val label get() = listOfNotNull(
        videoName.takeIf { heights.isNotEmpty() },
        textName.takeIf { subtitles.isNotEmpty() || noSubtitles },
        audioName.takeIf { audio.isNotEmpty() },
    ).joinToString(" · ")

    // 先比较明确命中的条件。相同命中数下，画质优先不超过目标的最高档，未知语种优于明确不符。
    fun score(preferences: TrackPreferences): Int {
        val height = preferences.height
        val video = when {
            height == 0 || heights.isEmpty() -> 0
            height in heights -> EXACT
            else -> heights.filter { it < height }.maxOrNull()?.let { 1_000 + it }
                ?: -heights.min().coerceAtMost(4_320)
        }
        val text = preferences.text.takeUnless { it == SUBTITLES_OFF }.orEmpty()
        return video + languageScore(preferences.audio, audio) + languageScore(text, subtitles, noSubtitles)
    }

    fun satisfies(preferences: TrackPreferences) =
        (preferences.height == 0 || preferences.height in heights) &&
            (preferences.audio.isEmpty() || preferences.audio in audio) &&
            (preferences.text.isEmpty() || preferences.text == SUBTITLES_OFF || preferences.text in subtitles)

    private fun languageScore(code: String, available: Set<String>, absent: Boolean = false) = when {
        code.isEmpty() -> 0
        code in available -> EXACT
        available.isNotEmpty() || absent -> -4_500
        else -> 0
    }

    private companion object { const val EXACT = 20_000 }
}

internal fun Film.advertised(): MediaInfo {
    val stated = resolution.toIntOrNull()?.takeIf { it in 120..8640 }
    // 片名正文可能只是提到一种语言，只读显式版本标记和片尾的配音说明。
    val name = title.trackText()
    val tags = titleTags.findAll(name).joinToString(" ") { it.groupValues[1] }
    val suffix = titleSuffix.find(name)?.value.orEmpty()
    val summary = "$note $resolution $trackHints $tags $suffix".trim().trackText()
    val speech = language.trackText()
    val none = subtitle.trim().trackText().lowercase() in setOf("无", "无字幕", "none") ||
        subtitle.isBlank() && noSubtitlePattern.containsMatchIn(summary)
    val declared = if (none) emptySet() else subtitle.split('/', ',', '，', '、', ';')
        .flatMapTo(linkedSetOf()) { trackLanguages(it, text = true) }
        .ifEmpty { subtitleCodes("$speech $summary") }
    return MediaInfo(
        if (stated != null) setOf(stated) else heights(summary),
        declared, audioCodes(speech).ifEmpty { audioCodes(summary) }, none,
    )
}

internal data class ListingTrack(val choice: Choice, val info: MediaInfo)

// 列表显示和焦点停留后的补查必须指向同一候选，不能总去请求第一条线路。
internal fun Film.listingTrack(preferences: TrackPreferences, known: (Choice) -> MediaInfo): ListingTrack? {
    if (lines.firstOrNull()?.episodes.isNullOrEmpty()) return null
    val first = Choice(this, 0, 0)
    val initial = ListingTrack(first, known(first))
    if (!preferences.matchesSources || lines.size == 1 || initial.info.satisfies(preferences)) return initial
    val others = Matching.candidates(first, emptyList(), emptySet()).asSequence().map { ListingTrack(it, known(it)) }
    return (sequenceOf(initial) + others).maxBy { it.info.score(preferences) }
}

internal fun Film.listingInfo(preferences: TrackPreferences, known: (Choice) -> MediaInfo = Choice::advertised) =
    listingTrack(preferences, known)?.info ?: advertised()

private fun trackHints(value: String): MediaInfo {
    val description = value.trackText()
    val noSubtitles = noSubtitlePattern.containsMatchIn(description)
    val text = if (noSubtitles) emptySet() else subtitleCodes(description)
    return MediaInfo(heights(description), text, audioCodes(description), noSubtitles)
}

internal fun Choice.advertised(): MediaInfo =
    trackHints("${track.name.take(160)} ${episode.label}").withFallback(film.advertised())

// 保留站点原有的线路名。只有额外发现的规格或与名称不符的实测值才需要另起一行。
internal fun MediaInfo.lineLabel(name: String): String {
    val shown = trackHints(name.take(160))
    return copy(
        heights = heights - shown.heights,
        subtitles = subtitles - shown.subtitles,
        audio = audio - shown.audio,
        noSubtitles = noSubtitles && !shown.noSubtitles,
    ).label
}

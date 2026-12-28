package tv.arclight.data

private val notesBody = Regex("""<div\b[^<>]*\bdata-test-selector="body-content"[^<>]*>""")
private val container = Regex("""</?div\b[^<>]*>""")
private val tags = Regex("""<(/?[\w-]+)\b[^<>]*>""")
private val whitespace = Regex("""[\s\p{Z}]+""")
private val entity = Regex("""&(#x[0-9a-fA-F]{1,6}|#\d{1,7}|[a-z]{2,8});""")
private val named = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")
private val checksum = Regex("""(?i)(?:APK\s+)?SHA-?256\s*[:：]?\s*(?:[a-f0-9]{64})?|[a-f0-9]{64}""")
private const val MAX_NOTE_CHARS = 12_000
private const val MAX_PARAGRAPHS = 160

// 只读取发版正文。嵌套的图片、提示框也可能带 div，不能在第一个结束标签处截断。
private fun releaseBody(page: String): String? {
    val start = notesBody.find(page)?.range?.last?.plus(1) ?: return null
    var depth = 1
    for (tag in container.findAll(page, start)) {
        depth += if (tag.value.startsWith("</")) -1 else 1
        if (depth == 0) return page.substring(start, tag.range.first)
    }
    return null
}

private fun decodeEntity(match: MatchResult): String {
    val key = match.groupValues[1]
    named[key]?.let { return it }
    val code = if (key.startsWith("#x")) key.drop(2).toIntOrNull(16) else key.removePrefix("#").toIntOrNull()
    if (code == null || code !in 32..0x10FFFF || code in 0xD800..0xDFFF) return match.value
    return String(Character.toChars(code))
}

private fun paragraphBreak(tag: MatchResult): String = when (tag.groupValues[1]) {
    "li" -> "\n• "
    "br", "/p", "/li", "/div", "/h1", "/h2", "/h3", "/h4", "/h5", "/h6", "/tr", "/pre" -> "\n"
    "/td", "/th" -> "  "
    else -> ""
}

// 说明区按段排版。限制正文长度和段落数，避免大量短行同时占用电视的布局资源。
private fun Sequence<String>.boundedNotes(): String? {
    val text = joinToString("\n", limit = MAX_PARAGRAPHS, truncated = "…")
    if (text.isBlank()) return null
    if (text.length <= MAX_NOTE_CHARS) return text
    val end = if (text[MAX_NOTE_CHARS - 1].isHighSurrogate()) MAX_NOTE_CHARS - 1 else MAX_NOTE_CHARS
    return text.take(end).trimEnd() + "…"
}

// 安装包已在本机，省去仓库惯用的下载引导和校验串。链接只显示文字，不加载外部资源。
internal fun Release.notesFromPage(page: String): String? {
    val body = releaseBody(page) ?: return null
    val plain = tags.replace(body, ::paragraphBreak)
    return plain.lineSequence().map { whitespace.replace(entity.replace(it, ::decodeEntity), " ").trim() }
        .filterNot { it.isBlank() || it == "•" || it.startsWith("下载 ArcLight-TV-$tag.apk") || checksum.matches(it) }
        .boundedNotes()
}

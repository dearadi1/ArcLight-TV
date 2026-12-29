package tv.arclight.remote

import android.os.SystemClock
import tv.arclight.data.Film
import tv.arclight.data.KeyedLock

// The catalog may contain signed URLs, private hosts or provider paths. Accept only
// known public image formats, rejecting even a query, fragment or nonstandard port.
private val publicPosters = buildMap {
    put("image.tmdb.org", Regex("""/t/p/(?:original|w[0-9]{2,4})/[A-Za-z0-9]{16,40}\.(?:jpg|png|webp)"""))
    val douban = Regex("""/view/photo/(?:s_ratio_poster|m_ratio_poster|l_ratio_poster|photo_s|photo_m|photo_l)/public/p[0-9]{5,13}\.(?:jpg|webp)""")
    for (n in 1..9) put("img$n.doubanio.com", douban)
    val movie = Regex("""/movie/[a-fA-F0-9]{32}(?:[0-9]{1,10})?\.(?:jpg|jpeg|png|webp)""")
    for (n in 0..3) put("p$n.meituan.net", movie)
}
internal val posterOrigins = publicPosters.keys.joinToString(" ") { "https://$it" }

internal fun Film.publicPoster(): String? {
    val value = poster.ifBlank { backdrop }
    if (value.length !in 24..180 || !value.startsWith("https://")) return null
    val end = value.indexOf('/', 8)
    if (end < 0) return null
    val host = value.substring(8, end)
    val path = value.substring(end)
    if (publicPosters[host]?.matches(path) != true) return null
    // Request the phone-sized variant instead of a full resolution still.
    return when {
        host == "image.tmdb.org" -> {
            val width = path.removePrefix("/t/p/w").substringBefore('/').toIntOrNull()
            if (width != null && width <= 342) value else "https://image.tmdb.org/t/p/w342/" + path.substringAfterLast('/')
        }
        host.endsWith(".doubanio.com") && "_ratio_poster/" in path ->
            "https://$host/view/photo/s_ratio_poster/public/" + path.substringAfterLast('/')
        else -> value
    }
}

/** Accessed on the UI dispatcher after a peer has resolved its own item ID.
 * Concurrent requests for one address share a JPEG, never an authorization result. */
internal class PosterCache(
    private val budget: Int,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private class Entry(val data: ByteArray, val time: Long)
    private val entries = LinkedHashMap<String, Entry>(16, .75f, true)
    private val requests = KeyedLock<String>()
    private var bytes = 0

    suspend fun get(address: String, load: suspend () -> ByteArray?): ByteArray? = requests.run(address) {
        entries[address]?.let {
            if (now() - it.time in 0L until 60_000L) return@run it.data
            entries.remove(address)
            bytes -= it.data.size
        }
        val data = load() ?: return@run null
        if (data.size in 1..budget) {
            while (bytes + data.size > budget || entries.size >= 64) {
                bytes -= entries.remove(entries.keys.first())!!.data.size
            }
            entries[address] = Entry(data, now())
            bytes += data.size
        }
        data
    }
}

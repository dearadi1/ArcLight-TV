package tv.arclight.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

const val CONFIG_LIMIT = 2 * 1024 * 1024
private const val MAX_SITES = 128

fun InputStream.readBounded(limit: Int = CONFIG_LIMIT): String {
    val output = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (true) {
        val count = read(buf)
        if (count == -1) break
        require(output.size() + count <= limit) { "文件过大" }
        output.write(buf, 0, count)
    }
    return output.toString("UTF-8").removePrefix("\uFEFF")
}

fun webUrl(value: String): HttpUrl? = value.trim().takeIf {
    it.length in 8..8192 && it.none { c -> c.code < 32 || c == '\\' }
}?.toHttpUrlOrNull()?.takeIf {
    it.username.isEmpty() && it.password.isEmpty() && it.host.isNotBlank()
}

internal fun JSONObject.textOrEmpty(key: String): String =
    if (isNull(key)) "" else optString(key).trim()

private fun JSONObject.flag(key: String): Boolean = when (textOrEmpty(key).lowercase()) {
    "0", "false", "no" -> false
    else -> true
}

data class Site(
    val key: String,
    val name: String,
    val api: HttpUrl,
    val headers: Map<String, String> = emptyMap(),
    val searchable: Boolean = true,
    val quickSearch: Boolean = true,
    val changeable: Boolean = true,
    val timeout: Int = 15,
    val enabled: Boolean = true,
) {
    // Don't let config headers or signed query strings escape through logs or exceptions.
    override fun toString() = "Site(key=$key)"
    fun json(): JSONObject = JSONObject()
        .put("key", key).put("name", name).put("api", api.toString()).put("type", 1)
        .put("header", JSONObject(headers)).put("searchable", searchable)
        .put("quickSearch", quickSearch).put("changeable", changeable)
        .put("timeout", timeout).put("enabled", enabled)
}

data class Preview(
    val sites: List<Site>,
    val ignored: Int = 0,
    val duplicate: Int = 0,
) {
    val plainCount = sites.count { !it.api.isHttps }
    fun accepted(allowHttp: Boolean) = sites.filter { it.api.isHttps || allowHttp }
}

/** Stable keys keep the saved choice independent of order, translations and resource IDs. */
enum class Wallpaper(val id: String) {
    CINEMA("cinema"), ORBIT("orbit"), FOREST("forest"), DAWN("dawn"), RAIN("rain"), DEVICE("device");

    companion object {
        fun restore(id: String?) = entries.firstOrNull { it.id == id } ?: CINEMA
    }
}

data class Settings(
    val sites: List<Site> = emptyList(),
    val allowHttp: Boolean = false,
    val canUndo: Boolean = false,
    val automatic: Boolean = true,
    val reducedMotion: Boolean = false,
    val downloadThreads: Int = tv.arclight.download.DEFAULT_THREADS,
    val downloadEpisodes: Int = tv.arclight.download.DEFAULT_EPISODES,
    val removeWatchedOnExit: Boolean = true,
    val wallpaper: Wallpaper = Wallpaper.CINEMA,
    val wallpaperFile: String = "",
    val phoneRemote: Boolean = false,
    val wallpaperFiles: List<String> = emptyList(),
    val tracks: TrackPreferences = TrackPreferences(),
) {
    val active = sites.filter { it.enabled && (allowHttp || it.api.isHttps) }
    private fun sourceList() = JSONObject()
        .put("sites", JSONArray().apply { sites.forEach { put(it.json()) } })

    fun serialize(): String = sourceList().put("http", allowHttp).toString()

    // Only the configured sites travel. The receiving device must grant HTTP access itself.
    internal fun exportSites(): ByteArray {
        require(sites.isNotEmpty())
        val bytes = sourceList().toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= CONFIG_LIMIT)
        return bytes
    }
}

object SiteParser {
    private val transportHeaders = setOf("connection", "content-length", "transfer-encoding",
        "accept-encoding", "range", "proxy-authorization", "upgrade", "te", "trailer")
    private val token = Regex("[a-zA-Z0-9!#$%&'*+.^_`|~-]{1,80}")

    private fun headers(raw: Any?, api: HttpUrl): Map<String, String> {
        val obj = when (raw) {
            is JSONObject -> raw
            is String -> if (raw.isBlank()) return emptyMap() else JSONObject(raw)
            else -> return emptyMap()
        }
        require(obj.length() <= 32)
        return buildMap {
            for (name in obj.keys()) {
                val value = obj.textOrEmpty(name)
                if (!name.matches(token) || name.lowercase() in transportHeaders ||
                    value.isBlank() || value.length > 4096 || value.any { it.code !in 32..126 }
                ) continue
                if (name.equals("Host", true)) {
                    val target = webUrl("${api.scheme}://$value/") ?: continue
                    if (target.host.trimEnd('.') != api.host.trimEnd('.') || target.port != api.port ||
                        value.any { it in "/?#@" }) continue
                }
                put(name, value)
            }
        }
    }

    private fun parseSite(obj: JSONObject): Site? {
        if (obj.optInt("type", -1) != 1) return null
        val key = obj.textOrEmpty("key")
        val name = obj.textOrEmpty("name")
        if (key.isBlank() || name.isBlank() || key.length > 128 || name.length > 100 ||
            (key + name).any { it.code < 32 }) return null
        val api = webUrl(obj.textOrEmpty("api"))?.newBuilder()?.fragment(null)?.build() ?: return null
        return Site(key, name, api, headers(obj.opt("header"), api),
            obj.flag("searchable"), obj.flag("quickSearch"), obj.flag("changeable"),
            obj.optInt("timeout", 15).coerceIn(1, 60), obj.flag("enabled"))
    }

    fun preview(raw: String): Preview {
        require(raw.toByteArray().size <= CONFIG_LIMIT)
        return parse(JSONObject(raw.removePrefix("\uFEFF")).getJSONArray("sites"))
    }

    private fun parse(array: JSONArray): Preview {
        require(array.length() <= 2048)
        val keys = mutableSetOf<String>()
        val apis = mutableSetOf<HttpUrl>()
        var ignored = 0
        var duplicate = 0
        val sites = buildList {
            for (i in 0 until array.length()) {
                val site = runCatching { parseSite(array.getJSONObject(i)) }.getOrNull()
                when {
                    site == null || size >= MAX_SITES -> ignored++
                    site.key in keys || site.api in apis -> duplicate++
                    else -> {
                        keys += site.key
                        apis += site.api
                        add(site)
                    }
                }
            }
        }
        return Preview(sites, ignored, duplicate)
    }

    // The permission comes from local preferences only, never from an imported document.
    fun saved(raw: String?, canUndo: Boolean = false, automatic: Boolean = true): Settings {
        if (raw.isNullOrBlank()) return Settings(canUndo = canUndo, automatic = automatic)
        // Locally normalized JSON may exceed the import size limit after escaping and adding defaults.
        val obj = JSONObject(raw)
        return Settings(parse(obj.getJSONArray("sites")).sites, obj.optBoolean("http"), canUndo, automatic)
    }
}

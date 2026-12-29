package tv.arclight.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

internal const val API_RELEASES = "https://api.github.com/repos/dearadi1/ArcLight-TV/releases"
private val digestText = Regex("""sha256:([a-fA-F0-9]{64})\b""")

internal fun JSONObject.officialRelease(): Release? {
    if (opt("draft") != false || opt("prerelease") != false) return null
    return Release.parse(optString("tag_name"))?.takeIf { it.page == optString("html_url") }
}

internal data class ReleaseAsset(
    val release: Release,
    val digest: String,
    val apiId: Long? = null,
    val size: Long? = null,
) {
    val url get() = apkUrl(release)
    // 无论从哪个官方入口获取，同一版本和摘要都复用同一份断点。
    val name get() = "${release.tag}-$digest"

    companion object {
        private fun apkUrl(release: Release) =
            "$RELEASES/download/${release.tag}/ArcLight-TV-${release.tag}.apk"

        // 仅在对应 APK 的列表项中取摘要。页面其他附件的摘要不能拿来校验本包。
        fun parse(release: Release, html: String): ReleaseAsset? {
            val path = apkUrl(release).toHttpUrl().encodedPath
            val row = html.substringAfter("href=\"$path\"", "").substringBefore("</li>").substringBefore("<li")
            val hash = digestText.find(row)?.groupValues?.get(1) ?: return null
            return ReleaseAsset(release, hash.lowercase())
        }

        // 不跟随 JSON 中的任意链接。核对仓库、版本和文件名后只用数字 ID 重建官方地址。
        fun fromApi(release: Release, json: JSONObject): ReleaseAsset? {
            if (json.officialRelease() != release) return null
            val assets = json.optJSONArray("assets") ?: return null
            for (index in 0 until assets.length()) {
                val row = assets.optJSONObject(index) ?: continue
                if (row.optString("name") != "ArcLight-TV-${release.tag}.apk") continue
                val id = row.optLong("id")
                val size = row.optLong("size")
                if (id <= 0 || size !in 1..MAX_APK_BYTES || row.optString("state") != "uploaded" ||
                    row.optString("url") != "$API_RELEASES/assets/$id" ||
                    row.optString("browser_download_url") != apkUrl(release)) return null
                val hash = digestText.matchEntire(row.optString("digest")) ?: return null
                return ReleaseAsset(release, hash.groupValues[1].lowercase(), id, size)
            }
            return null
        }
    }
}

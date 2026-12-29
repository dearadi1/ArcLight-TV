package tv.arclight.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.coroutineContext

internal const val MAX_APK_BYTES = 96L * 1024 * 1024
private const val DISK_RESERVE = 32L * 1024 * 1024
private val digestText = Regex("""sha256:([a-fA-F0-9]{64})\b""")
private val rangeText = Regex("""bytes (\d+)-(\d+)/(\d+)""")
private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com",
    "github-releases.githubusercontent.com")

internal class UpdateProblem(message: String, val incompatible: Boolean = false) : IOException(message)

internal data class ReleaseAsset(val release: Release, val digest: String) {
    val url get() = apkUrl(release)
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
    }
}

private fun HttpUrl.isReleaseAssetHost() = isHttps && port == 443 && host in assetHosts &&
    username.isEmpty() && password.isEmpty()

internal class UpdateTransfer(base: OkHttpClient, private val availableBytes: (File) -> Long) {
    // 片源客户端可能携带用户请求头。下载只复用匿名连接池，且先核对跳转目标再发请求。
    private val client = base.newBuilder().followRedirects(false).build()

    // 用 GET 兼容不支持 HEAD 的网络，仅查看 Location，不跟随跳转或读取发版网页。
    suspend fun latest(): Release? {
        val request = Request.Builder().url("$RELEASES/latest").header("Cache-Control", "no-cache").build()
        val web = withTimeoutOrNull(6_000L) {
            optional {
                read(request) { response ->
                    if (response.isRedirect) Release.redirect(response.header("Location")) else null
                }
            }
        }
        if (web != null) return web

        // 网页不可达时使用 GitHub 的独立 API 域名。只接受同一仓库的正式版，不采用外部下载地址。
        val api = request.newBuilder().url("https://api.github.com/repos/dearadi1/ArcLight-TV/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        return withTimeoutOrNull(6_000L) {
            optional {
                read(api) { response ->
                    if (response.code != 200) return@read null
                    val json = JSONObject(response.body.byteStream().readBounded(256 * 1024))
                    if (json.get("draft") != false || json.get("prerelease") != false) return@read null
                    Release.parse(json.getString("tag_name"))?.takeIf { it.page == json.getString("html_url") }
                }
            }
        }
    }

    // 更新说明是可选内容，独立限时，不让发版网页的加载速度影响安装。
    suspend fun notes(release: Release): String? = withTimeoutOrNull(6_000L) {
        read(Request.Builder().url(release.page).build()) { response ->
            if (response.code != 200) return@read null
            release.notesFromPage(response.body.byteStream().readBounded(512 * 1024))
        }
    }

    suspend fun asset(release: Release): ReleaseAsset {
        val request = Request.Builder().url("$RELEASES/expanded_assets/${release.tag}").build()
        return read(request) { response ->
            if (!response.isSuccessful) throw IOException()
            val html = response.body.byteStream().readBounded(256 * 1024)
            ReleaseAsset.parse(release, html) ?: throw UpdateProblem("暂未找到可校验的正式版安装包")
        }
    }

    suspend fun download(asset: ReleaseAsset, partial: File, progress: (Int) -> Unit) {
        val offset = partial.length().takeIf { it in 1 until MAX_APK_BYTES } ?: 0L
        val builder = Request.Builder().url(asset.url).header("Accept-Encoding", "identity")
        if (offset > 0L) builder.header("Range", "bytes=$offset-")
        val redirect = read(builder.build()) { response ->
            if (response.isRedirect) response.assetLocation()
            else {
                response.save(partial, offset, progress)
                null
            }
        }
        if (redirect != null) read(builder.url(redirect).build()) { it.save(partial, offset, progress) }
    }

    private suspend fun Response.save(file: File, offset: Long, progress: (Int) -> Unit) {
        if (code == 416) file.delete()
        if (!header("Content-Encoding").orEmpty().ifBlank { "identity" }.equals("identity", true)) throw IOException()
        val length = remaining(offset)
        val start = if (code == 206) offset else 0L
        val total = start + length
        val free = availableBytes(requireNotNull(file.parentFile))
        if (free < length + maxOf(DISK_RESERVE, 2 * total)) throw UpdateProblem("存储空间不足，请清理后重试")
        FileOutputStream(file, start > 0L).use { copyApk(it, start, total, progress) }
    }

    private fun Response.assetLocation(): HttpUrl {
        val location = header("Location") ?: throw IOException()
        return request.url.resolve(location)?.takeIf { it.isReleaseAssetHost() } ?: throw IOException()
    }

    private suspend fun <T> read(request: Request, block: suspend (Response) -> T): T = supervisorScope {
        val call = client.newCall(request)
        // 主动取消连接引起的 SocketException 不能覆盖调用方的取消信号，否则播放结束后要等半小时。
        val worker = async(Dispatchers.IO) { call.execute().use { block(it) } }
        // 进入播放页时也要打断阻塞中的网络读取。等写入退出后才能让下一次续传打开同一个文件。
        try {
            worker.await()
        } finally {
            if (!worker.isCompleted) call.cancel()
        }
    }
}

private fun Response.remaining(offset: Long): Long {
    val length = body.contentLength()
    if (code == 200 && length in 1..MAX_APK_BYTES) return length
    val range = rangeText.matchEntire(header("Content-Range").orEmpty())?.groupValues
    val total = range?.get(3)?.toLongOrNull() ?: throw IOException()
    if (code != 206 || offset == 0L || total !in (offset + 1)..MAX_APK_BYTES ||
        range[1].toLongOrNull() != offset || range[2].toLongOrNull() != total - 1 ||
        length != total - offset) throw IOException()
    return length
}

private suspend fun Response.copyApk(output: OutputStream, start: Long, total: Long, progress: (Int) -> Unit) {
    var written = start
    val input = body.byteStream()
    val buffer = ByteArray(64 * 1024)
    while (written < total) {
        coroutineContext.ensureActive()
        val size = input.read(buffer)
        if (size < 0 || written + size > total) throw IOException()
        output.write(buffer, 0, size)
        written += size
        progress((written * 100 / total).toInt())
    }
}

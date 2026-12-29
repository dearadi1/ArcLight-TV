package tv.arclight.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import tv.arclight.BuildConfig
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

internal const val MAX_APK_BYTES = 96L * 1024 * 1024
private const val DISK_RESERVE = 32L * 1024 * 1024
private val rangeText = Regex("""bytes (\d+)-(\d+)/(\d+)""")
private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com",
    "github-releases.githubusercontent.com")

internal class UpdateProblem(
    message: String,
    val incompatible: Boolean = false,
    val temporary: Boolean = false,
) : IOException(message)

private fun HttpUrl.isReleaseAssetHost() = isHttps && port == 443 && host in assetHosts &&
    username.isEmpty() && password.isEmpty()

private class WebDownloadUnavailable : IOException()

internal class UpdateTransfer(
    base: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
    private val availableBytes: (File) -> Long,
) {
    // 片源客户端可能携带用户请求头。下载只复用匿名连接池，且先核对跳转目标再发请求。
    private val client = base.newBuilder().followRedirects(false).build()
    private val latestAsset = AtomicReference<ReleaseAsset?>()
    private val limitedUntil = ConcurrentHashMap<String, Long>()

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
        val api = request.newBuilder().url("$API_RELEASES/latest")
            .header("Accept", "application/vnd.github+json").build()
        return withTimeoutOrNull(6_000L) {
            optional {
                read(api) { response ->
                    if (response.code != 200) return@read null
                    val json = JSONObject(response.body.byteStream().readBounded(256 * 1024))
                    val release = json.officialRelease() ?: return@read null
                    latestAsset.set(ReleaseAsset.fromApi(release, json))
                    release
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
        latestAsset.getAndSet(null)?.takeIf { it.release == release }?.let { return it }
        val request = Request.Builder().url("$RELEASES/expanded_assets/${release.tag}").build()
        // 网页可用时不消耗匿名 API 配额。页面超时或布局变化时再按标签查正式版。
        val web = try {
            withTimeoutOrNull(7_000L) {
                read(request) { response ->
                    if (response.code != 200) return@read null
                    ReleaseAsset.parse(release, response.body.byteStream().readBounded(256 * 1024))
                }
            }
        } catch (e: UpdateProblem) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        return web ?: apiAsset(release)
    }

    private suspend fun apiAsset(release: Release): ReleaseAsset {
        val request = Request.Builder().url("$API_RELEASES/tags/${release.tag}")
            .header("Accept", "application/vnd.github+json").build()
        return withTimeoutOrNull(8_000L) {
            read(request) { response ->
                if (response.code != 200) throw UpdateProblem("无法获取 GitHub 附件信息（${response.code}）", temporary = true)
                optional {
                    val json = JSONObject(response.body.byteStream().readBounded(256 * 1024))
                    ReleaseAsset.fromApi(release, json)
                } ?: throw UpdateProblem("暂未找到可校验的正式版安装包")
            }
        } ?: throw SocketTimeoutException()
    }

    suspend fun download(asset: ReleaseAsset, partial: File, progress: (Int) -> Unit) {
        try {
            downloadOnce(asset, partial, progress)
        } catch (error: IOException) {
            coroutineContext.ensureActive()
            if (error is WebDownloadUnavailable) {
                val alternate = apiAsset(asset.release)
                if (asset.digest != alternate.digest) throw UpdateProblem("安装包摘要已变更，请重新检查更新")
                return downloadOnce(alternate, partial, progress)
            }
            // 只给断网、超时或传输提前结束一次续传机会。拒绝访问、校验或存储错误直接上报。
            if (error !is SocketException && error !is SocketTimeoutException && error !is EOFException) throw error
            delay(800)
            downloadOnce(asset, partial, progress)
        }
    }

    private suspend fun downloadOnce(asset: ReleaseAsset, partial: File, progress: (Int) -> Unit) {
        val offset = partial.length().takeIf { it in 1 until MAX_APK_BYTES } ?: 0L
        val builder = Request.Builder().url(asset.url).header("Accept-Encoding", "identity")
        if (asset.apiId != null) builder.url("$API_RELEASES/assets/${asset.apiId}")
            .header("Accept", "application/octet-stream")
        if (offset > 0L) builder.header("Range", "bytes=$offset-")
        var request = builder.build()
        repeat(3) { hop ->
            val redirect = read(request) { response ->
                if (hop == 0 && asset.apiId == null && (response.code == 404 || response.code in 500..599)) {
                    throw WebDownloadUnavailable()
                }
                if (response.isRedirect) response.assetLocation()
                else {
                    response.save(partial, offset, asset.size, progress)
                    null
                }
            }
            if (redirect == null) return
            if (hop == 2) throw UpdateProblem("GitHub 下载跳转次数过多，请稍后重试", temporary = true)
            request = builder.url(redirect).build()
        }
    }

    private suspend fun Response.save(file: File, offset: Long, expected: Long?, progress: (Int) -> Unit) {
        if (code == 416) file.delete()
        if (code != 200 && code != 206) throw UpdateProblem("GitHub 安装包下载失败（$code），请重试", temporary = true)
        if (!header("Content-Encoding").orEmpty().ifBlank { "identity" }.equals("identity", true)) throw IOException()
        if (body.contentType()?.type == "text" || body.contentType()?.subtype == "json") {
            throw UpdateProblem("GitHub 未返回安装包，请检查网络后重试", temporary = true)
        }
        val start = if (code == 206) offset else 0L
        val total = totalBytes(offset) ?: expected
        if (expected != null && total != expected) throw UpdateProblem("安装包大小不匹配，请重新检查更新")
        val free = availableBytes(requireNotNull(file.parentFile))
        checkSpace(free, start, total ?: 1L)
        FileOutputStream(file, start > 0L).use { copyApk(it, start, total, free, progress) }
    }

    private fun Response.assetLocation(): HttpUrl {
        return header("Location")?.let { request.url.resolve(it) }?.takeIf { it.isReleaseAssetHost() }
            ?: throw UpdateProblem("下载地址不属于 GitHub 官方附件服务，已停止更新")
    }

    private suspend fun <T> read(request: Request, block: suspend (Response) -> T): T = supervisorScope {
        val host = request.url.host
        checkLimit(host)
        val call = client.newCall(request.newBuilder().header("User-Agent", "ArcLight-TV/${BuildConfig.VERSION_NAME}").build())
        // 主动取消连接引起的 SocketException 不能覆盖调用方的取消信号，否则播放结束后要等半小时。
        val worker = async(Dispatchers.IO) {
            call.execute().use { response ->
                if (response.code == 429 || response.code == 403) handleRefusal(host, response)
                block(response)
            }
        }
        // 进入播放页时也要打断阻塞中的网络读取。等写入退出后才能让下一次续传打开同一个文件。
        try {
            worker.await()
        } finally {
            if (!worker.isCompleted) call.cancel()
        }
    }

    private fun handleRefusal(host: String, response: Response): Nothing {
        val exhausted = response.header("X-RateLimit-Remaining") == "0"
        val retry = response.header("Retry-After")?.toLongOrNull()
        if (response.code == 403 && !exhausted && retry == null && host != "api.github.com") {
            throw UpdateProblem("GitHub 拒绝访问（403），请稍后重试", temporary = true)
        }
        val reset = if (exhausted) response.header("X-RateLimit-Reset")?.toLongOrNull() else null
        val serverNow = response.headers.getDate("Date")?.time ?: now()
        val wait = maxOf(60L, retry ?: 0L, (reset ?: 0L) - serverNow / 1000).coerceAtMost(86_400L)
        limitedUntil[host] = now() + wait * 1000
        throw limited(wait * 1000)
    }

    private fun checkLimit(host: String) {
        val remaining = (limitedUntil[host] ?: return) - now()
        if (remaining > 0) throw limited(remaining)
    }

    private fun limited(millis: Long) =
        UpdateProblem("GitHub 请求受限，请在 ${(millis + 59_999) / 60_000} 分钟后重试", temporary = true)
}

private fun Response.totalBytes(offset: Long): Long? {
    val length = body.contentLength()
    if (code == 200) {
        if (length == -1L) return null
        if (length !in 1..MAX_APK_BYTES) throw UpdateProblem("安装包大小异常，已停止下载")
        return length
    }
    val range = rangeText.matchEntire(header("Content-Range").orEmpty())?.groupValues
    val total = range?.get(3)?.toLongOrNull() ?: throw IOException()
    if (code != 206 || offset == 0L || total !in (offset + 1)..MAX_APK_BYTES ||
        range[1].toLongOrNull() != offset || range[2].toLongOrNull() != total - 1 ||
        length != -1L && length != total - offset) throw IOException()
    return total
}

private fun checkSpace(free: Long, start: Long, total: Long) {
    if (free < total - start + maxOf(DISK_RESERVE, 2 * total)) throw UpdateProblem("存储空间不足，请清理后重试")
}

private suspend fun Response.copyApk(
    output: OutputStream, start: Long, total: Long?, free: Long, progress: (Int) -> Unit,
) {
    var written = start
    var reported = -1
    val input = body.byteStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        coroutineContext.ensureActive()
        val size = try {
            input.read(buffer)
        } catch (e: ProtocolException) {
            // OkHttp 对固定长度响应的中途断开抛出 ProtocolException。
            if (total == null || written >= total) throw e
            throw EOFException().apply { initCause(e) }
        }
        if (size < 0) {
            if (written == 0L || total != null && written < total) throw EOFException()
            return
        }
        if (written + size > (total ?: MAX_APK_BYTES)) throw UpdateProblem("安装包大小异常，已停止下载")
        // 无 Content-Length 时边读边检查上限，只有最终 SHA-256 和签名都通过才可安装。
        if (total == null) checkSpace(free, start, written + size)
        output.write(buffer, 0, size)
        written += size
        if (total != null) {
            val percent = (written * 100 / total).toInt()
            if (reported != percent) progress(percent)
            reported = percent
        }
    }
}

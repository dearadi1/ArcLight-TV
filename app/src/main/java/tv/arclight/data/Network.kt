package tv.arclight.data

import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private fun HttpUrl.sameOrigin(other: HttpUrl) =
    scheme == other.scheme && host == other.host && port == other.port

/** Runs on every hop, including redirects and HLS child requests. Only this interceptor sets site headers. */
class OriginPolicy(
    private val site: Site?,
    private val allowPlain: () -> Boolean,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (!req.url.isHttps && !allowPlain()) throw IOException("未允许 HTTP 明文连接")
        val builder = req.newBuilder()
        if (site != null && site.api.sameOrigin(req.url)) {
            site.headers.forEach { (name, value) -> builder.header(name, value) }
        } else if (site != null) {
            for (key in site.headers.keys) {
                if (!key.equals("Host", true) && !key.equals("User-Agent", true)) builder.removeHeader(key)
            }
        }
        return chain.proceed(builder.build())
    }
}

fun Site.queryUrl(term: String? = null, id: String? = null, page: Int = 1): HttpUrl {
    require((term == null) != (id == null))
    val builder = api.newBuilder()
    listOf("ac", "wd", "ids", "pg").forEach { builder.removeAllQueryParameters(it) }
    if (term != null) {
        builder.addQueryParameter("ac", "videolist")
            .addQueryParameter("wd", term.trim()).addQueryParameter("pg", page.toString())
    } else {
        builder.addQueryParameter("ac", "detail").addQueryParameter("ids", id)
    }
    return builder.build()
}

data class ResponsePage(val site: Site, val films: List<Film>, val failed: Boolean = false)

enum class SearchMode { MANUAL, FALLBACK }

fun Settings.searchSites(mode: SearchMode): List<Site> = active.filter {
    it.searchable && (mode == SearchMode.MANUAL || it.changeable && it.quickSearch)
}

class Network(private val settings: () -> Settings) {
    private val base = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()
    private val requests = Semaphore(6)
    internal val updateTransfer by lazy {
        // 自动下载只用设备当前可用的空间，不为给更新腾位置而请求系统逐出其他应用的缓存。
        UpdateTransfer(base) { StatFs(it.path).availableBytes }
    }

    fun client(site: Site? = null, permit: () -> Boolean = { settings().allowHttp }): OkHttpClient {
        val seconds = (site?.timeout ?: 15).toLong()
        return base.newBuilder()
            .connectTimeout(minOf(seconds, 8), TimeUnit.SECONDS)
            .readTimeout(seconds, TimeUnit.SECONDS)
            .addNetworkInterceptor(OriginPolicy(site, permit))
            .build()
    }

    private suspend fun get(
        url: HttpUrl, site: Site?, limit: Int, timeout: Int = site?.timeout ?: 15,
        follow: Boolean = true, permit: () -> Boolean = { settings().allowHttp },
    ): String = requests.withPermit {
        if (!url.isHttps && !permit()) throw IOException("请先允许 HTTP")
        val call = client(site, permit).newBuilder().callTimeout(timeout.toLong(), TimeUnit.SECONDS)
            .followRedirects(follow)
            .build().newCall(Request.Builder().url(url).get().build())
        call.readResponse {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body.byteStream().readBounded(limit)
        }
    }

    private suspend fun <T> Call.readResponse(read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use(read) })
                }
            })
        }

    internal suspend fun latestRelease(): Release? {
        // 只取跳转响应头，避免匿名 API 限流和下载整个发版页面，也不带任何片源凭据。
        val client = base.newBuilder().followRedirects(false).callTimeout(8, TimeUnit.SECONDS).build()
        val request = Request.Builder().url("$RELEASES/latest").head().build()
        return client.newCall(request).readResponse {
            if (it.isRedirect) Release.redirect(it.header("Location")) else null
        }
    }

    suspend fun importFrom(url: String, allowHttp: Boolean): Preview = withContext(Dispatchers.IO) {
        SiteParser.preview(get(requireNotNull(webUrl(url)), null, CONFIG_LIMIT) { allowHttp })
    }

    // A chart request never inherits a configured site's cookies, parameters, headers or HTTP grant.
    internal suspend fun chartJson(url: HttpUrl): String {
        require(url.isHttps && url.host == "movie.douban.com" && url.port == 443)
        return get(url, null, 192 * 1024, timeout = 6, follow = false) { false }
    }

    // Each request contains a title only, without source headers, account or playback position.
    internal suspend fun stillJson(url: HttpUrl): String {
        require(url.isHttps && url.host == "m.maoyan.com" && url.port == 443 &&
            url.encodedPath == "/ajax/search")
        return get(url, null, 384 * 1024, timeout = 5, follow = false) { false }
    }

    internal suspend fun previewFilms(site: Site, term: String): List<Film> = withContext(Dispatchers.IO) {
        require(site.api.isHttps && site.quickSearch && site.searchable && site in settings().active)
        val raw = get(site.queryUrl(term = term), site, 2 * 1024 * 1024,
            timeout = minOf(4, site.timeout)) { false }
        Catalog.parse(site, raw)
    }

    fun search(term: String, mode: SearchMode = SearchMode.MANUAL, page: Int = 1, skip: String? = null): Flow<ResponsePage> =
        channelFlow {
            settings().searchSites(mode).filterNot { it.key == skip }.forEach { site ->
                launch(Dispatchers.IO) {
                    val result = try {
                        ResponsePage(site, Catalog.parse(site, get(site.queryUrl(term = term, page = page), site, MAX_PAGE)))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        ResponsePage(site, emptyList(), failed = true)
                    }
                    send(result)
                }
            }
        }

    suspend fun details(film: Film, force: Boolean = false): Film = withContext(Dispatchers.IO) {
        val site = settings().active.firstOrNull { it.key == film.siteKey } ?: error("片源未启用")
        if (!force && film.lines.isNotEmpty()) return@withContext film
        val rows = Catalog.parse(site, get(site.queryUrl(id = film.vodId), site, MAX_PAGE))
        val detail = rows.firstOrNull { it.vodId == film.vodId } ?: error("找不到原影片")
        require(detail.lines.isNotEmpty()) { "没有可用的点播线路" }
        require(normalize(film.title) == normalize(detail.title) && (film.year.isEmpty() || detail.year.isEmpty() ||
            detail.year == film.year)) { "影片编号已变化" }
        // 有些站点把规格放在搜索结果中，详情只返回剧集。核对条目身份后才能沿用这些标记。
        detail.copy(
            language = detail.language.ifBlank { film.language },
            resolution = detail.resolution.ifBlank { film.resolution },
            subtitle = detail.subtitle.ifBlank { film.subtitle },
            trackHints = detail.trackHints.ifBlank { film.trackHints },
        )
    }

    companion object { private const val MAX_PAGE = 8 * 1024 * 1024 }
}

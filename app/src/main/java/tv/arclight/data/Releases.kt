package tv.arclight.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal const val RELEASES = "https://github.com/dearadi1/ArcLight-TV/releases"
internal const val CHECK_INTERVAL = 12 * 60 * 60_000L
private const val RETRY_INTERVAL = 30 * 60_000L
private val stableTag = Regex("""[vV]?(\d{1,8})\.(\d{1,8})\.(\d{1,8})""")

@ConsistentCopyVisibility
internal data class Release private constructor(val tag: String, private val parts: List<Int>) : Comparable<Release> {
    val page get() = "$RELEASES/tag/$tag"
    val version get() = parts.joinToString(".")

    override fun compareTo(other: Release): Int {
        for (index in parts.indices) {
            val result = parts[index].compareTo(other.parts[index])
            if (result != 0) return result
        }
        return 0
    }

    companion object {
        fun installed(version: String) = parse(version.substringBefore('-').substringBefore('+'))

        fun parse(tag: String): Release? {
            val match = stableTag.matchEntire(tag) ?: return null
            return Release(tag, match.groupValues.drop(1).map(String::toInt))
        }

        // 只读取本项目最新正式版的跳转目标，发版地址始终由固定仓库与版本号重建。
        fun redirect(location: String?): Release? {
            val target = "$RELEASES/latest".toHttpUrl().resolve(location ?: return null) ?: return null
            val tag = target.pathSegments.last()
            return parse(tag)?.takeIf { target.toString() == it.page }
        }
    }
}

internal class ReleaseCheck(
    installed: String,
    private val now: () -> Long,
    private val packages: UpdateSource,
    private val fetch: suspend () -> Release?,
) {
    private val current = Release.installed(installed)
    private var prepared by mutableStateOf<Release?>(null)
    private var retryAt = 0L
    // null 表示尚未读完，空串表示本轮没有可显示的说明，避免反复请求。
    var notes by mutableStateOf<String?>(null)
        private set
    var requested by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(-1)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var nextCheck by mutableLongStateOf(0L)
        private set
    private var acknowledged by mutableStateOf("")
    var checking by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var latest by mutableStateOf<Release?>(null)
        private set
    val update get() = latest?.takeIf { current != null && it > current }
    val pending get() = update?.takeUnless { it.tag == acknowledged }
    val ready get() = prepared?.takeIf { it == update }
    val retryDelay get() = (retryAt - now()).coerceAtLeast(0L)
    val delayMillis get() = (nextCheck - now()).coerceAtLeast(1_000L)

    fun dismiss(release: Release) { acknowledged = release.tag }

    suspend fun check(force: Boolean = false) {
        if (checking || !force && now() < nextCheck) return
        checking = true
        try {
            val found = if (current == null) null else optional { fetch() }
            failed = found == null
            if (force && notes == "") notes = null
            if (found != null) select(found)
            else if (current != null && latest == null) restore(current)
            nextCheck = now() + if (failed) RETRY_INTERVAL else CHECK_INTERVAL
        } finally {
            checking = false
        }
    }

    private fun select(release: Release) {
        if (latest == release) return
        latest = release
        notes = null
        prepared = null
        problem = null
        retryAt = 0L
        requested = false
    }

    // 在上次点过“稍后”的电视暂时断网时，仍可安装已校验的本地版本。
    private suspend fun restore(installed: Release) {
        val cached = optional { packages.restore(installed) } ?: return
        select(cached)
        prepared = cached
    }

    suspend fun loadNotes(release: Release) {
        if (update != release || notes != null) return
        val text = optional { packages.notes(release) }
        // 手动检查可能在请求期间发现下一版，不能让迟到的说明覆盖新版本。
        if (update == release) notes = text.orEmpty()
    }

    fun requestDownload() {
        if (update == null || ready != null || progress >= 0) return
        retryAt = 0L
        requested = true
    }

    suspend fun prepareWhenDue(release: Release) {
        while (release == update && ready == null) {
            delay(retryDelay)
            if (release != update) return
            prepare()
            if (retryDelay == 0L) return
        }
    }

    suspend fun prepare() {
        val release = update ?: return
        if (ready != null || progress >= 0 || retryDelay > 0L) return
        progress = 0
        problem = null
        try {
            packages.prepare(release, requested) { progress = it }
            if (release == update) prepared = release
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (release != update) return
            problem = when (error) {
                is UpdateProblem -> error.message
                is UnknownHostException -> "无法解析 GitHub 下载地址，请检查网络后重试"
                is SocketTimeoutException -> "连接 GitHub 超时，请重试"
                is SSLException -> "无法验证 GitHub 安全连接，请检查系统时间和网络"
                else -> "下载失败，请稍后重试"
            }
            retryAt = now() + if (error is UpdateProblem && !error.temporary) CHECK_INTERVAL else RETRY_INTERVAL
        } finally {
            progress = -1
            requested = false
        }
    }

    suspend fun forInstall(release: Release): File? {
        if (release != ready) return null
        val file = optional { packages.forInstall(release) }
        if (release != ready) return null
        if (file == null) {
            prepared = null
            problem = "安装包已失效，请重新下载"
        }
        return file
    }
}

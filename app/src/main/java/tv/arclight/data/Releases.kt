package tv.arclight.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.HttpUrl.Companion.toHttpUrl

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
        fun parse(tag: String): Release? {
            val match = stableTag.matchEntire(tag) ?: return null
            return Release(tag, match.groupValues.drop(1).map(String::toInt))
        }

        // 只读取本项目最新正式版的跳转目标，展示和扫码地址始终由固定仓库与版本号重建。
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
    private val fetch: suspend () -> Release?,
) {
    private val current = Release.parse(installed.substringBefore('-').substringBefore('+'))
    private var nextCheck = 0L
    private var acknowledged by mutableStateOf("")
    var checking by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var latest by mutableStateOf<Release?>(null)
        private set
    val update get() = latest?.takeIf { current != null && it > current }
    val pending get() = update?.takeUnless { it.tag == acknowledged }
    val delayMillis get() = (nextCheck - now()).coerceAtLeast(1_000L)

    fun dismiss(release: Release) { acknowledged = release.tag }

    suspend fun check(force: Boolean = false) {
        if (checking || !force && now() < nextCheck) return
        checking = true
        try {
            val found = if (current == null) null else optional { fetch() }
            failed = found == null
            if (found != null) latest = found
            nextCheck = now() + if (failed) RETRY_INTERVAL else CHECK_INTERVAL
        } finally {
            checking = false
        }
    }
}

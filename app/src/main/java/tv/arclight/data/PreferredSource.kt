package tv.arclight.data

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val PROBE_LIMIT = 6
private data class RankedSource(val order: Int, val choice: Choice, val info: MediaInfo, val pending: Boolean)

// 先保留已经验证的候选，再给慢站点一个短窗口。没有偏好时完全沿用首个精确匹配的速度。
internal suspend fun Flow<Choice>.preferredSource(
    preferences: TrackPreferences,
    known: (Choice) -> MediaInfo,
    inspect: suspend (Choice) -> MediaInfo,
    waitMillis: Long = 1_500L,
): Choice? {
    if (!preferences.matchesSources) return firstOrNull()
    return coroutineScope {
        val updates = channelFlow {
            var sequence = 0
            this@preferredSource.collect { choice ->
                val info = known(choice)
                val pending = sequence < PROBE_LIMIT && !info.satisfies(preferences)
                val row = RankedSource(sequence++, choice, info, pending)
                send(row)
                if (pending) {
                    launch { send(row.copy(info = inspect(choice), pending = false)) }
                }
            }
        }.produceIn(this)
        try {
            val first = updates.receiveCatching().getOrNull() ?: return@coroutineScope null
            if (first.info.satisfies(preferences)) return@coroutineScope first.choice
            val options = linkedMapOf(first.order to first)
            withTimeoutOrNull(waitMillis) {
                for (row in updates) {
                    options[row.order] = row
                    if (row.info.satisfies(preferences)) break
                }
            }
            // 比较窗口短于单条探测的上限，取消前再取一次已读到的主清单，不等待慢分片。
            options.values.maxByOrNull {
                val info = if (it.pending) known(it.choice) else it.info
                info.score(preferences)
            }?.choice
        } finally {
            updates.cancel()
        }
    }
}

internal fun Choice.sameEpisodeOptions(): List<Choice> =
    listOf(this) + Matching.candidates(this, emptyList(), emptySet())

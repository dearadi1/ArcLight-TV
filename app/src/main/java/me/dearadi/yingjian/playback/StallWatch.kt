package me.dearadi.yingjian.playback

enum class Trigger(val description: String) {
    STARTUP("起播等待已达 15 秒"),
    STALL("连续缓冲已达 12 秒"),
    FREQUENT("一分钟内多次缓冲"),
    ERROR("播放出错"),
}

enum class Phase { PLAYING, BUFFERING, PAUSED, SEEKING }

/**
 * Input times are elapsedRealtime milliseconds. Startup is separate from playback stalls.
 * A new attempt clears the rolling window but preserves session totals for diagnostics.
 */
class StallWatch {
    private data class Interval(val start: Long, val end: Long)
    private val history = ArrayDeque<Interval>()
    private var waiting: Long? = null
    private var started = false
    private var seekPending = false
    private var signalled = false
    private var elapsed = 0L
    var count = 0
        private set

    fun reset(now: Long, newEpisode: Boolean = false) {
        finish(now)
        started = false
        seekPending = false
        signalled = false
        history.clear()
        if (newEpisode) {
            count = 0
            elapsed = 0L
        }
    }

    fun waitingMs(now: Long): Long = waiting?.let { (now - it).coerceAtLeast(0L) } ?: 0L
    fun totalMs(now: Long): Long = elapsed + if (started) waitingMs(now) else 0L

    private fun finish(now: Long) {
        val start = waiting ?: return
        if (started && now > start) {
            elapsed += now - start
            history.addLast(Interval(start, now))
        }
        waiting = null
    }

    fun sample(now: Long, phase: Phase): Trigger? {
        if (signalled) return null
        when (phase) {
            Phase.PAUSED, Phase.SEEKING -> {
                finish(now)
                if (phase == Phase.SEEKING) seekPending = true
                return null
            }
            Phase.BUFFERING -> {
                if (seekPending) return null
                if (waiting == null) {
                    waiting = now
                    if (started) count++
                }
            }
            Phase.PLAYING -> {
                seekPending = false
                val trigger = if (waiting != null) threshold(now) else null
                finish(now)
                started = true
                if (trigger != null) signalled = true
                return trigger
            }
        }
        val trigger = threshold(now)
        if (trigger != null) {
            finish(now)
            signalled = true
        }
        return trigger
    }

    private fun threshold(now: Long): Trigger? {
        val current = waitingMs(now)
        if (!started) return if (current >= 15_000) Trigger.STARTUP else null
        if (current >= 12_000) return Trigger.STALL
        val window = now - 60_000
        while (history.isNotEmpty() && history.first().end <= window) history.removeFirst()
        if (history.count { it.start >= window } + 1 >= 3 &&
            history.sumOf { it.end - maxOf(it.start, window) } + current > 15_000
        ) return Trigger.FREQUENT
        return null
    }
}

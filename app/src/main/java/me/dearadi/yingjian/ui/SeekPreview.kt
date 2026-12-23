package me.dearadi.yingjian.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToLong

internal fun seekLimit(duration: Long) =
    if (duration <= 0) Long.MAX_VALUE else (duration - 500).coerceAtLeast(0)

internal fun seekStep(heldMs: Long) = when {
    heldMs >= 2600 -> 60_000L
    heldMs >= 1000 -> 30_000L
    else -> 10_000L
}

/** Move the on-screen thumb on repeats, then submit one seek to the decoder.
 * This avoids starting and cancelling a media request for every key repeat. */
internal class SeekPreview {
    var target by mutableStateOf<Long?>(null)
        private set
    private var direction = 0
    private var last = 0L

    fun arrow(sign: Int, heldMs: Long, current: Long, length: Long) {
        if (sign == direction && heldMs > 0 && heldMs - last < 165) return
        direction = sign
        last = heldMs
        val start = target ?: current
        target = (start + sign * seekStep(heldMs)).coerceIn(0L, seekLimit(length))
    }

    fun drag(fraction: Float, length: Long) {
        if (length <= 0 || !fraction.isFinite()) return
        direction = 0
        target = (fraction.coerceIn(0f, 1f).toDouble() * length).roundToLong().coerceAtMost(seekLimit(length))
    }

    fun finish(sign: Int = 0): Long? {
        if (direction != sign) return null
        val value = target
        cancel()
        return value
    }

    fun cancel() {
        target = null
        direction = 0
        last = 0L
    }
}

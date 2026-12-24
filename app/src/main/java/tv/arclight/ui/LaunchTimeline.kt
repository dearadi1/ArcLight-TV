package tv.arclight.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.atan2
import kotlin.math.min

internal const val INTRO_HOME_MS = 900
internal const val INTRO_MOVE_MS = 1080
internal const val INTRO_TRAVEL_MS = 820
internal const val INTRO_MS = INTRO_MOVE_MS + INTRO_TRAVEL_MS
private const val NANOS_PER_MS = 1_000_000L
private const val SHUTTER_MS = 19f

internal fun launchWidth(screen: Size) =
    min(screen.width * if (screen.height > screen.width) .58f else .335f, screen.height * .60f)

internal data class LaunchPose(
    val translation: Offset = Offset.Zero,
    val scale: Float = 1f,
    val veil: Float = 1f,
    val speed: Float = 0f,
    val heading: Float = 0f,
    val trail: Offset = Offset.Zero,
) {
    // Work in the direction of travel, not the horizontal/vertical screen axes.
    val along get() = 1f + .32f * speed * speed
    val across get() = 1f - .16f * speed * speed
}

internal fun Float.part(start: Float, end: Float): Float {
    val t = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

/** Quintic easing. Both speed and acceleration vanish at the two endpoints. */
private fun glide(t: Float): Float {
    val x = min(t, 1f - t)
    val p = x * x * x * (10f + x * (6f * x - 15f))
    return if (t < .5f) p else 1f - p
}

internal class LaunchPath(screen: Size, target: Rect) {
    private val offset = target.center - Offset(screen.width / 2, screen.height / 2)
    private val ratio = min(target.width, target.height * 3.1f) / launchWidth(screen)
    private val heading = Math.toDegrees(atan2(offset.y, offset.x).toDouble()).toFloat()

    fun pose(time: Float): LaunchPose {
        if (time <= 0f) return LaunchPose()
        if (time >= 1f) return LaunchPose(offset, ratio, veil = 0f)
        val position = glide(time)
        // The derivative of glide is 30 t² (1-t)², peaking at 1.875.
        // Project a fixed exposure backwards so the blur doesn't depend on fps.
        val u = time * (1f - time)
        val speed = if (offset == Offset.Zero) 0f else 16f * u * u
        val trail = if (speed == 0f) Offset.Zero else offset * (-1.875f * speed * SHUTTER_MS / INTRO_TRAVEL_MS)
        // Start once the mark is moving, then reveal the home layer on the same frame clock.
        return LaunchPose(offset * position, 1f + (ratio - 1f) * position, veil = 1f - time.part(.2f, 1f),
            speed = speed, heading = heading, trail = trail)
    }
}

/** Ignore background time and never make up a stall by jumping ahead.
 * Limit individual time steps, while allowing normal 30/60/90/120 Hz timing. */
internal class LaunchTimeline {
    private var last: Long? = null
    private var elapsed = 0L
    val revealMs get() = elapsed.coerceAtMost(INTRO_HOME_MS * NANOS_PER_MS).toFloat() / NANOS_PER_MS
    val prepareHome get() = elapsed >= INTRO_HOME_MS * NANOS_PER_MS
    val moving get() = elapsed >= INTRO_MOVE_MS * NANOS_PER_MS
    val finished get() = elapsed >= INTRO_MS * NANOS_PER_MS
    val travel get() = (elapsed - INTRO_MOVE_MS * NANOS_PER_MS).coerceAtLeast(0L).toFloat() /
        (INTRO_TRAVEL_MS * NANOS_PER_MS)

    fun resume() { last = null }

    fun frame(now: Long, path: LaunchPath?) {
        val step = (now - (last ?: now)).coerceIn(0L, 34 * NANOS_PER_MS)
        last = now
        if (!moving) {
            elapsed = (elapsed + step).coerceAtMost(INTRO_MOVE_MS * NANOS_PER_MS)
        } else if (path != null) {
            elapsed = (elapsed + step).coerceAtMost(INTRO_MS * NANOS_PER_MS)
        }
    }
}

package tv.arclight

import android.app.ActivityManager
import android.content.Context
import tv.arclight.data.ArtSize
import tv.arclight.data.Settings
import tv.arclight.download.DEFAULT_THREADS
import kotlin.math.roundToInt

/** Stable per process. Free RAM fluctuates during playback and must never change a running queue. */
internal enum class DeviceProfile(
    private val cacheMiB: Int,
    private val artWidth: Int,
    val bufferMiB: Int?,
) {
    STANDARD(32, Int.MAX_VALUE, null),
    LIMITED(12, 1280, 16),
    SMALL(4, 960, 6);

    val limited get() = this != STANDARD
    val defaults get() = if (limited) Settings(reducedMotion = true, downloadEpisodes = 1, downloadThreads = 3)
        else Settings()

    fun imageCacheBytes(heap: Long) = minOf(cacheMiB * MIB, heap / 8)

    fun artwork(size: ArtSize): ArtSize {
        if (size.width <= artWidth) return size
        val height = (size.height.toDouble() * artWidth / size.width).roundToInt().coerceAtLeast(1)
        return ArtSize(artWidth, height)
    }

    fun playbackThreads(configured: Int) = if (limited) minOf(3, configured) else DEFAULT_THREADS

    companion object {
        private const val MIB = 1024L * 1024

        fun detect(context: Context): DeviceProfile {
            val manager = context.getSystemService(ActivityManager::class.java)
            val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
            return select(manager.isLowRamDevice, Runtime.getRuntime().maxMemory() / MIB, memory.totalMem / MIB)
        }

        fun select(lowRam: Boolean, heapMiB: Long, ramMiB: Long) = when {
            heapMiB in 1..96 || ramMiB in 1..1024 -> SMALL
            lowRam || heapMiB in 1..128 || ramMiB in 1..2048 -> LIMITED
            else -> STANDARD
        }
    }
}

package tv.arclight

import tv.arclight.data.ArtSize
import tv.arclight.data.Settings
import org.junit.Assert.*
import org.junit.Test

class DeviceProfileTest {
    @Test fun limitsDependOnRamAndHeapRatherThanOsOrScreenSize() {
        assertEquals(DeviceProfile.SMALL, DeviceProfile.select(false, 48, 4096))
        assertEquals(DeviceProfile.SMALL, DeviceProfile.select(false, 256, 1024))
        assertEquals(DeviceProfile.LIMITED, DeviceProfile.select(false, 128, 4096))
        assertEquals(DeviceProfile.LIMITED, DeviceProfile.select(false, 256, 2048))
        assertEquals(DeviceProfile.LIMITED, DeviceProfile.select(true, 256, 4096))
        assertEquals(DeviceProfile.STANDARD, DeviceProfile.select(false, 256, 4096))
        assertEquals(DeviceProfile.STANDARD, DeviceProfile.select(false, 256, 0))
    }

    @Test fun boundsDecodedPixelsAndCacheWithoutUpscaling() {
        val uhd = ArtSize(3840, 2160)
        val sd = ArtSize(854, 480)
        val mib = 1024L * 1024
        assertEquals(uhd, DeviceProfile.STANDARD.artwork(uhd))
        assertEquals(ArtSize(1280, 720), DeviceProfile.LIMITED.artwork(uhd))
        assertEquals(ArtSize(960, 540), DeviceProfile.SMALL.artwork(uhd))
        assertEquals(ArtSize(960, 480), DeviceProfile.SMALL.artwork(ArtSize(2000, 1000)))
        assertEquals(sd, DeviceProfile.SMALL.artwork(sd))
        assertEquals(4 * mib, DeviceProfile.SMALL.imageCacheBytes(48 * mib))
        assertEquals(2 * mib, DeviceProfile.SMALL.imageCacheBytes(16 * mib))
        assertEquals(12 * mib, DeviceProfile.LIMITED.imageCacheBytes(192 * mib))
        assertEquals(32 * mib, DeviceProfile.STANDARD.imageCacheBytes(512 * mib))
    }

    @Test fun conservativeDefaultsKeepTheSingleThreadChoiceDuringPlayback() {
        assertEquals(Settings(), DeviceProfile.STANDARD.defaults)
        assertEquals(8, DeviceProfile.STANDARD.playbackThreads(12))
        for (profile in listOf(DeviceProfile.LIMITED, DeviceProfile.SMALL)) {
            assertTrue(profile.defaults.reducedMotion)
            assertEquals(1, profile.defaults.downloadEpisodes)
            assertEquals(3, profile.defaults.downloadThreads)
            assertEquals(3, profile.playbackThreads(12))
            assertEquals(1, profile.playbackThreads(1))
            assertTrue(requireNotNull(profile.bufferMiB) <= 16)
        }
    }
}

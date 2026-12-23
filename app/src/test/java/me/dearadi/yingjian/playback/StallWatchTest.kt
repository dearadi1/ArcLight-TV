package me.dearadi.yingjian.playback

import me.dearadi.yingjian.playback.Phase.*
import org.junit.Assert.*
import org.junit.Test

class StallWatchTest {
    private val watch = StallWatch()

    @Test fun startupIsNotARebuffer() {
        assertNull(watch.sample(100, BUFFERING))
        assertNull(watch.sample(15_099, BUFFERING))
        assertEquals(Trigger.STARTUP, watch.sample(15_100, BUFFERING))
        assertNull(watch.sample(25_100, BUFFERING))
        assertEquals(0, watch.count)
        assertEquals(0L, watch.totalMs(25_100))
    }

    @Test fun minuteFiveDoesNotLoseWatchdogAfterReady() {
        watch.sample(0, BUFFERING)
        watch.sample(800, PLAYING)
        watch.sample(300_000, BUFFERING)
        assertNull(watch.sample(311_999, BUFFERING))
        assertEquals(Trigger.STALL, watch.sample(312_000, BUFFERING))
        assertEquals(1, watch.count)
        assertEquals(12_000L, watch.totalMs(320_000))
        watch.reset(320_000)
        assertNull(watch.sample(324_000, PLAYING))
        assertEquals(1, watch.count)
        watch.reset(325_000, newEpisode = true)
        assertEquals(0, watch.count)
    }

    @Test fun frequentRequiresStrictlyOverFifteenSeconds() {
        watch.sample(0, PLAYING)
        for (i in listOf(1000L, 11_000L)) {
            watch.sample(i, BUFFERING)
            assertNull(watch.sample(i + 5000, PLAYING))
        }
        watch.sample(21_000, BUFFERING)
        assertNull(watch.sample(26_000, BUFFERING))
        assertEquals(Trigger.FREQUENT, watch.sample(26_001, BUFFERING))
        assertEquals(3, watch.count)
    }

    @Test fun oldWaitsAgeOutAndTwoLongWaitsDoNotTriggerFrequent() {
        watch.sample(0, PLAYING)
        watch.sample(1000, BUFFERING)
        watch.sample(9000, PLAYING)
        watch.sample(12_000, BUFFERING)
        assertNull(watch.sample(22_000, PLAYING))
        watch.sample(72_000, BUFFERING)
        assertNull(watch.sample(82_000, BUFFERING))
    }

    @Test fun pauseAndSeekExcludeIntentionalWait() {
        watch.sample(0, PLAYING)
        watch.sample(20, BUFFERING)
        watch.sample(520, PAUSED)
        assertNull(watch.sample(40_000, PAUSED))
        assertNull(watch.sample(50_000, SEEKING))
        assertNull(watch.sample(95_000, BUFFERING))
        assertNull(watch.sample(101_000, PLAYING))
        assertEquals(500, watch.totalMs(120_000))
        watch.sample(120_001, BUFFERING)
        assertEquals(Trigger.STALL, watch.sample(132_002, PLAYING))
    }

    @Test fun resetAndNewAttemptsDontInheritWindow() {
        watch.sample(0, PLAYING)
        watch.sample(10, BUFFERING)
        watch.sample(10_000, PLAYING)
        watch.sample(13_000, BUFFERING)
        watch.reset(21_000)
        watch.sample(23_000, BUFFERING)
        assertNull(watch.sample(36_000, PLAYING))
        watch.sample(37_000, BUFFERING)
        assertNull(watch.sample(45_000, PLAYING))
    }
}

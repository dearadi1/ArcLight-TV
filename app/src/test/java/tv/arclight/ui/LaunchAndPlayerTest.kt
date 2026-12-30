package tv.arclight.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.*
import org.junit.Test

class LaunchAndPlayerTest {
    @Test fun playerExitRequiresTwoPressesInsideTheSameTwoSeconds() {
        val exit = PlayerExitConfirmation()
        assertFalse(exit.press(0))
        assertEquals(2_000L, exit.deadline)
        assertTrue(exit.press(1_999))
        assertEquals(0L, exit.deadline)
        assertFalse(exit.press(2_001))
        assertFalse(exit.press(4_001))
        assertEquals(6_001L, exit.deadline)
        assertTrue(exit.press(4_400))
        assertFalse(exit.press(7_500))
        exit.clear()
        assertFalse(exit.press(7_600))
        assertFalse(exit.press(20_000))
        assertTrue(exit.press(20_450))
    }

    private val display = Size(1920f, 1080f)
    private val anchor = Rect(92f, 51f, 286f, 115f)
    private val path = LaunchPath(display, anchor)

    @Test fun travelStartsCenteredAndEndsAtTheRealWordmarkOnEveryDisplay() {
        for (factor in listOf(.5f, .75f, 1f, 1.5f, 2f)) {
            val size = display * factor
            val bounds = Rect(anchor.topLeft * factor, anchor.bottomRight * factor)
            val route = LaunchPath(size, bounds)
            assertEquals(LaunchPose(), route.pose(0f))
            val end = route.pose(2f)
            assertEquals(route.pose(1f).translation, end.translation)
            assertEquals(bounds.center, Offset(size.width / 2, size.height / 2) + end.translation)
            assertEquals(bounds.width, end.scale * launchWidth(size), .001f)
            assertTrue(end.scale * launchWidth(size) / 3.1f <= bounds.height)
            assertEquals(0f, end.veil)
        }
    }

    @Test fun maximumStretchAndBackwardExposureCoincideWithPeakSpeed() {
        val mid = path.pose(.5f)
        val distance = anchor.center - Offset(960f, 540f)
        assertEquals(distance / 2f, mid.translation)
        assertEquals(1f, mid.speed)
        assertEquals(1.32f, mid.along, .0001f)
        assertEquals(.84f, mid.across, .0001f)
        assertTrue(mid.heading in -151f..-148f)
        assertTrue(mid.trail.getDistance() in 37f..41f)
        assertTrue(mid.trail.x > 0f && mid.trail.y > 0f)
        for (i in 0..100) {
            val t = i / 100f
            val at = path.pose(t)
            assertEquals(at.speed, path.pose(1f - t).speed, .0001f)
            assertTrue(at.along in 1f..mid.along && at.across in mid.across..1f)
            assertTrue(at.trail.getDistance() <= mid.trail.getDistance())
            assertEquals(0f, at.trail.x * distance.y - at.trail.y * distance.x, .005f)
            if (i != 0 && i != 100) {
                // Compare exposure with the speed measured from neighbouring poses.
                val velocity = (path.pose(t + .001f).translation - path.pose(t - .001f).translation) /
                    (.002f * INTRO_TRAVEL_MS)
                assertTrue((velocity * 19f + at.trail).getDistance() < .01f)
            }
        }
    }

    @Test fun bothEndpointsAreSharpAndHomeFadesInDuringTravel() {
        for (t in listOf(-.1f, 0f, 1f, 1.05f, 2f)) {
            val at = path.pose(t)
            assertEquals(Offset.Zero, at.trail)
            assertEquals(1f, at.along)
            assertEquals(1f, at.across)
        }
        assertEquals(1f, path.pose(.2f).veil)
        assertEquals(.5f, path.pose(.6f).veil, .001f)
        assertTrue(path.pose(.6f).translation != path.pose(1f).translation)
        assertTrue(path.pose(.95f).veil < .02f)
        assertEquals(0f, path.pose(1f).veil)
        assertEquals(0f, path.pose(1.25f).veil)
        val stay = LaunchPath(display, Rect(863f, 508f, 1057f, 572f)).pose(.5f)
        assertEquals(Offset.Zero, stay.trail)
        assertEquals(1f, stay.along)
    }

    @Test fun terminalSpeedIsZeroAndTheCenterDoesNotBounce() {
        val poses = (0..50).map { path.pose(it / 50f) }
        val steps = poses.zipWithNext { a, b ->
            assertTrue(a.translation.x >= b.translation.x && a.translation.y >= b.translation.y)
            assertTrue(a.scale >= b.scale && a.veil >= b.veil)
            (b.translation - a.translation).getDistance()
        }
        assertTrue(steps.first() < .1f && steps.last() < .1f)
        assertTrue(steps.max() in 32f..35f)
        assertTrue(steps.take(25).zipWithNext().all { (a, b) -> b >= a })
        assertTrue(steps.takeLast(25).zipWithNext().all { (a, b) -> b <= a })
    }

    @Test fun theTrailAndStretchScaleWithTheWindowAndNeverMissTheTarget() {
        val sizes = listOf(Size(1280f, 720f), display, Size(3840f, 2160f), Size(2048f, 872f), Size(1024f, 768f))
        for (size in sizes) {
            val factor = minOf(size.width / 1920f, size.height / 1080f)
            val bounds = Rect(anchor.topLeft * factor, anchor.bottomRight * factor)
            val route = LaunchPath(size, bounds)
            val start = Offset(size.width / 2, size.height / 2)
            val direction = (bounds.center - start) / (bounds.center - start).getDistance()
            for (i in 0..100) {
                val at = route.pose(i * .01f)
                val half = launchWidth(size) * .5f * at.scale
                for (x in listOf(-half, half)) for (y in listOf(-half / 3.1f, half / 3.1f)) {
                    val projected = direction * (direction.x * x + direction.y * y)
                    val point = start + at.translation + projected * at.along + (Offset(x, y) - projected) * at.across
                    for (p in listOf(point, point + at.trail)) {
                        assertTrue(p.x in 0f..size.width && p.y in 0f..size.height)
                    }
                }
            }
            assertTrue((bounds.center - (start + route.pose(1f).translation)).getDistance() < .001f)
            assertEquals(path.pose(.5f).trail.getDistance() / (anchor.center - Offset(960f, 540f)).getDistance(),
                route.pose(.5f).trail.getDistance() / (bounds.center - start).getDistance(), .0001f)
        }
    }

    @Test fun repeatedLateFramesStillShowTheWholeFlightAndFade() {
        val clock = LaunchTimeline()
        var old = LaunchPose()
        var glint = launchGlint(0f)
        var flights = 0
        var overlapping = 0
        for (i in 0..90) {
            clock.frame(i * 250_000_000L, path)
            val at = path.pose(clock.travel)
            if (at.speed > 0f) flights++
            if (at.veil > 0f && at.veil < 1f && at.speed > 0f) overlapping++
            assertTrue((old.translation - at.translation).getDistance() < 70f)
            assertTrue(old.veil - at.veil in 0f..0.15f)
            val light = launchGlint(clock.revealMs)
            assertTrue((light - glint).getDistance() * launchWidth(display) / 310f <= 19f)
            glint = light
            old = at
        }
        assertTrue(clock.finished)
        assertTrue(flights >= 24)
        assertTrue(overlapping >= 18)
        assertEquals(0f, old.veil)
        assertEquals(path.pose(1f).translation, old.translation)
        assertEquals(path.pose(2f), old)
    }

    @Test fun aSlowFirstLayoutKeepsTheStaticLogoThenStartsTheEntireReveal() {
        val clock = LaunchTimeline()
        fun frame(ms: Long, route: LaunchPath? = null) = clock.frame(ms * 1_000_000, route)
        repeat(200) { frame(it * 250L) }
        assertEquals(-INTRO_BLEND_MS.toFloat(), clock.revealMs)
        assertFalse(clock.moving)
        frame(55_000, path)
        assertEquals(-INTRO_BLEND_MS.toFloat(), clock.revealMs)
        for (i in 1..12) frame(55_000 + i * 10L, path)
        assertEquals(0f, clock.revealMs)
        frame(59_000, path)
        assertEquals(34f, clock.revealMs)
        assertEquals(0f, clock.travel)
    }

    @Test fun losingFocusOrLayoutDuringFlightDoesNotAdvanceTheClock() {
        val clock = LaunchTimeline()
        fun frame(ms: Long, route: LaunchPath? = path) = clock.frame(ms * 1_000_000, route)
        for (i in 0..INTRO_MOVE_MS / 10) frame(i * 10L)
        assertTrue(clock.moving)
        clock.resume()
        frame(30_000)
        assertEquals(0f, clock.travel)
        frame(30_010)
        frame(30_020, null)
        frame(35_000)
        assertEquals(10f / INTRO_TRAVEL_MS, clock.travel, .0001f)
        assertFalse(clock.finished)
        for (n in 1..410) frame(35_000L + n * 10)
        assertTrue(clock.finished)
    }

    @Test fun revealAndFlightTimingDoesNotDependOnFrameRate() {
        assertTrue(INTRO_MS in 1800..2300)
        assertTrue(INTRO_TRAVEL_MS in 700..900)
        for (rate in listOf(30, 60, 90, 120)) {
            val clock = LaunchTimeline()
            for (i in 0..rate * 7) {
                val now = i * 1_000_000_000L / rate
                clock.frame(now, path)
                if (now < INTRO_BLEND_MS * 1_000_000L) assertTrue(clock.revealMs < 0f)
                else assertTrue(clock.revealMs >= 0f)
                if (now <= INTRO_MOVE_MS * 1_000_000L) assertEquals(LaunchPose(), path.pose(clock.travel))
                if (clock.finished) {
                    assertTrue(now / 1_000_000 in INTRO_MS.toLong()..INTRO_MS + 60L)
                    break
                }
            }
            assertTrue(clock.finished)
        }
    }

    @Test fun heldRemoteKeyAcceleratesAndCommitsOnlyOnMatchingRelease() {
        val seek = SeekPreview()
        seek.arrow(1, 0, 15_000, 500_000)
        assertEquals(25_000L, seek.target)
        seek.arrow(1, 50, 15_050, 500_000)
        assertEquals(25_000L, seek.target)
        seek.arrow(1, 1100, 16_100, 500_000)
        seek.arrow(1, 2900, 17_900, 500_000)
        assertNull(seek.finish(-1))
        assertEquals(115_000L, seek.finish(1))
        assertNull(seek.finish(1))
        assertNull(seek.target)
    }

    @Test fun directionsClampAndCancelledSeekNeverCommits() {
        val seek = SeekPreview()
        seek.arrow(-1, 0, 2900, 8000)
        assertEquals(0L, seek.finish(-1))
        seek.arrow(1, 0, 7990, 8000)
        assertEquals(7500L, seek.finish(1))
        seek.arrow(1, 0, 25, 350)
        assertEquals(0L, seek.finish(1))
        seek.arrow(-1, 0, 15_000, 60_000)
        seek.cancel()
        assertNull(seek.finish(-1))
    }

    @Test fun pointerPreviewStaysInMediaAndRequiresKnownLength() {
        val seek = SeekPreview()
        seek.drag(.6f, 0L)
        seek.drag(Float.NaN, 2000L)
        assertNull(seek.target)
        seek.drag(.4f, 25000L)
        assertEquals(10000L, seek.finish())
        seek.drag(1.3f, 25000L)
        assertEquals(24500L, seek.finish())
        seek.drag(-1.5f, 25000L)
        assertEquals(0L, seek.finish())
    }

    @Test fun speedLabelsHaveNoRedundantZeroes() {
        assertEquals(listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "1.75×", "2×"), playSpeeds.map(::speedName))
    }
}

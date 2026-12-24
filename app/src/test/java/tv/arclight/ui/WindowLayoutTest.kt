package tv.arclight.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class WindowLayoutTest {
    @Test fun pauseCardFitsAboveSingleAndSplitControlsWithoutTakingTheTitleSpaceOnPhones() {
        for ((width, height) in listOf(480 to 320, 720 to 320, 640 to 480, 960 to 540, 1280 to 720)) {
            val layout = WindowLayout(width.dp, height.dp)
            assertTrue(layout.codeBesideTitle)
            assertTrue(layout.pauseCodeInset + layout.pauseCodeSize + 46.dp <= layout.height)
            assertTrue(layout.contentWidth - layout.pauseCodeSize - 28.dp >= 240.dp)
        }
        for ((width, height) in listOf(320 to 480, 360 to 800, 412 to 915)) {
            val layout = WindowLayout(width.dp, height.dp)
            assertFalse(layout.codeBesideTitle)
            assertTrue(layout.pauseCodeSize >= 96.dp)
            assertTrue(layout.pauseCodeSize + 16.dp <= layout.width * .35f)
            assertTrue(layout.pauseCodeInset + 64.dp + layout.pauseCodeSize + 46.dp <= layout.height)
        }
    }

    @Test fun narrowWindowsKeepPairingInTheSettingsHeader() {
        assertTrue(WindowLayout(320.dp, 720.dp).headerQr)
        assertTrue(WindowLayout(960.dp, 540.dp).headerQr)
        assertFalse(WindowLayout(560.dp, 320.dp).headerQr)
        assertFalse(WindowLayout(260.dp, 640.dp).headerQr)
    }

    @Test fun reducedMotionOnlyRepositionsWhenTheFocusedCardLeavesTheUsableWidth() {
        assertNull(shelfStart(0, false, 6, 7))
        assertEquals(1, shelfStart(0, false, 7, 7))
        assertEquals(4, shelfStart(1, false, 10, 7))
        assertNull(shelfStart(4, false, 4, 7))
        assertEquals(4, shelfStart(4, true, 4, 7))
        assertEquals(0, shelfStart(4, false, 0, 7))
        assertEquals(3, shelfStart(2, false, 3, 1))
    }

    @Test fun theWindowSelectsACompositionAcrossRotationSplitScreenAndSquareDisplays() {
        for ((size, expected) in listOf(
            (0 to 0) to WallpaperFormat.WIDE,
            (67 to 100) to WallpaperFormat.TALL,
            (68 to 100) to WallpaperFormat.TABLET,
            (149 to 100) to WallpaperFormat.TABLET,
            (150 to 100) to WallpaperFormat.WIDE,
            (199 to 100) to WallpaperFormat.WIDE,
            (200 to 100) to WallpaperFormat.SCOPE,
            (720 to 1600) to WallpaperFormat.TALL,
            (1080 to 1920) to WallpaperFormat.TALL,
            (1200 to 1920) to WallpaperFormat.TALL,
            (1536 to 2048) to WallpaperFormat.TABLET,
            (1080 to 1080) to WallpaperFormat.TABLET,
            (2048 to 1536) to WallpaperFormat.TABLET,
            (1920 to 1200) to WallpaperFormat.WIDE,
            (3840 to 2160) to WallpaperFormat.WIDE,
            (2160 to 1080) to WallpaperFormat.SCOPE,
            (2560 to 1080) to WallpaperFormat.SCOPE,
        )) assertEquals(size.toString(), expected, wallpaperFormat(size.first, size.second))
    }

    @Test fun handsetsAndPortraitTabletsReserveTheHeaderAndDock() {
        for ((w, h) in listOf(320 to 480, 360 to 800, 412 to 915, 600 to 960, 768 to 1024)) {
            val window = WindowLayout(w.dp, h.dp)
            assertTrue(window.portrait)
            assertTrue(window.bottomBar >= 66.dp)
            assertTrue(window.heroHeight - window.header - window.featureHeight >= 85.dp)
            assertTrue(window.heroHeight + window.shelfHeight + window.bottomBar <= h.dp)
            assertTrue(window.heroHeight + window.bottomBar < h.dp)
            assertTrue(window.previewTop >= 50.dp)
            assertTrue(window.previewHeight > 120.dp)
            assertTrue(window.previewTop + window.previewHeight <= window.detailHeight - 75.dp)
            assertTrue(window.detailHeight + 50.dp + 130.dp <= h.dp)
            assertTrue(window.posters >= 2)
            if (w < 600) {
                assertEquals(1, window.folders)
                assertTrue(window.splitControls)
            }
        }
    }

    @Test fun shortLandscapeKeepsBothFeatureAndShelfBelowTheHeader() {
        for (w in listOf(480, 568, 720, 854)) {
            val window = WindowLayout(w.dp, 320.dp)
            assertTrue(window.short)
            assertFalse(window.portrait)
            assertEquals(0.dp, window.bottomBar)
            assertTrue(window.header + window.shelfViewport + window.featureHeight + 10.dp <= window.height)
            assertTrue(window.tabWidth * 5 + 47.dp <= window.contentWidth)
            assertEquals(w <= 720, window.splitControls)
        }
    }

    @Test fun timerQueueAndQrLeaveFocusSpaceAcrossTheSingleRowThreshold() {
        for (width in 480..960) {
            val layout = WindowLayout(width.dp, 360.dp)
            val left = 183.dp + layout.controlGap * 3
            val right = 200.dp + layout.controlGap * 4
            val required = if (layout.splitControls) left + right + 10.dp else 268.dp + (maxOf(left, right) + 11.dp) * 2
            assertTrue("$width", layout.contentWidth >= required)
        }
        for (width in 320..450) {
            val phone = WindowLayout(width.dp, 800.dp)
            assertTrue(phone.stackedOptions)
            assertTrue(phone.optionsHeight >= 90.dp)
        }
    }

    @Test fun tvAndLargeTabletKeepSingleRowTransportAndScaleUpTheGrid() {
        val tv = WindowLayout(960.dp, 540.dp)
        assertFalse(tv.compact)
        assertFalse(tv.splitControls)
        assertEquals(2, tv.folders)
        assertEquals(6, tv.posters)
        val tablet = WindowLayout(1280.dp, 800.dp)
        assertTrue(tablet.folders > tv.folders)
        assertTrue(tablet.posters > tv.posters)
        assertTrue(tablet.shelfViewport > tv.shelfViewport)
    }
}

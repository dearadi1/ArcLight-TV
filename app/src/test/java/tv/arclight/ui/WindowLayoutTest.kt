package tv.arclight.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class WindowLayoutTest {
    @Test fun reducedMotionOnlyRepositionsWhenTheFocusedCardLeavesTheUsableWidth() {
        assertNull(shelfStart(0, false, 6, 7))
        assertEquals(1, shelfStart(0, false, 7, 7))
        assertEquals(4, shelfStart(1, false, 10, 7))
        assertNull(shelfStart(4, false, 4, 7))
        assertEquals(4, shelfStart(4, true, 4, 7))
        assertEquals(0, shelfStart(4, false, 0, 7))
        assertEquals(3, shelfStart(2, false, 3, 1))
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
            assertEquals(w < 700, window.splitControls)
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

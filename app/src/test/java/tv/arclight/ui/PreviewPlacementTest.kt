package tv.arclight.ui

import org.junit.Assert.*
import org.junit.Test

class PreviewPlacementTest {
    private val panel = (16f / 9f) / .765f

    @Test fun widescreenAndClassicVideoFillTheOpenSideWithoutStretching() {
        for (aspect in listOf(16f / 9f, 4f / 3f, 2f)) {
            val (left, width) = previewPlacement(panel, aspect)
            assertEquals(aspect, width * panel, .0001f)
            if (aspect >= 16f / 9f) assertEquals(1f, left + width, .001f)
            assertTrue(left >= 0f && left < .5f)
        }
    }

    @Test fun portraitIsCenteredInTheOpenAreaAndScopeIsCroppedEqually() {
        val (left, width) = previewPlacement(panel, 9f / 16)
        assertEquals(.70f, left + width / 2, .0001f)
        assertEquals(9f / 16, width * panel, .0001f)
        val (start, span) = previewPlacement(panel, 2.50f)
        assertTrue(start < 0)
        assertEquals(1f, start + span + start, .0001f)
    }

    @Test fun invalidInitialVideoSizeDoesNotDistortCoordinates() {
        assertEquals(0f to 1f, previewPlacement(panel, Float.NaN))
        assertEquals(0f to 1f, previewPlacement(0f, 1.85f))
        assertTrue(PREVIEW_DELAY_MS in 1000..2000)
    }

    @Test fun phoneVideoIsCenteredOverTheTitleWhateverTheStreamShape() {
        for (aspect in listOf(9f / 16, 4f / 3, 16f / 9, 2.4f)) {
            val (left, width) = previewPlacement(16f / 9, aspect, portrait = true)
            assertEquals(.5f, left + width / 2, .0001f)
            assertEquals(aspect, width * 16 / 9, .0001f)
        }
    }
}

package tv.arclight.ui

import org.junit.Assert.*
import org.junit.Test
import tv.arclight.data.Bookmark
import tv.arclight.data.Film

class PosterCardTest {
    private val fresh = Bookmark.from(Film("site", "片源", "1", "湖畔来信")).copy(favorite = true)
    private val watched = fresh.copy(updated = 1, line = "线路", label = "第02集", position = 75_000, duration = 300_000)

    @Test fun unplayedFavoriteHasNoTimestampOrResumeAction() {
        assertNull(fresh.posterProgress())
        assertNull(watched.copy(position = 0).posterProgress())
        assertFalse(fresh.canResume())
    }

    @Test fun historyAndFavoritesShareElapsedTimeAndResumeFraction() {
        val expected = PosterProgress("第02集", "01:15", .25f)
        assertEquals(expected, watched.posterProgress())
        assertEquals(expected, watched.copy(favorite = false).posterProgress())
        assertTrue(watched.canResume())
    }

    @Test fun unknownLengthAndMissingEpisodeDoNotHideElapsedTime() {
        val unknown = watched.copy(label = "", duration = 0, position = 3_720_000)
        assertEquals(PosterProgress("", "1:02:00", null), unknown.posterProgress())
        assertTrue(unknown.canResume())
        assertEquals(.25f, watched.copy(label = "").posterProgress()?.fraction)
    }

    @Test fun endThresholdHidesBarAndPreventsImmediateReplay() {
        assertTrue(watched.copy(position = 296_999).canResume())
        for (position in listOf(297_000L, 300_000L, 305_000L)) {
            val finished = watched.copy(position = position)
            assertEquals(PosterProgress("第02集", "已看完", null), finished.posterProgress())
            assertFalse(finished.canResume())
        }
    }
}

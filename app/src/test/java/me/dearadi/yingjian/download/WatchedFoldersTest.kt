package me.dearadi.yingjian.download

import org.junit.Assert.*
import org.junit.Test

class WatchedFoldersTest {
    private val show = OfflineMeta("one", "样片", "1", "远山", "2024", "A", "第1集", Quality())
    private fun copy(meta: OfflineMeta, start: Long = 100L, complete: Boolean = true) =
        OfflineCopy(meta, meta.downloadId, start, complete)
    private val first = copy(show)
    private val last = copy(show.copy(label = "第2集"), 200)
    private val movie = copy(show.copy(id = "M", title = "归途", label = "正片"), 300)
    private fun finished(vararg rows: OfflineCopy) = rows.associate { it.id to it.startedAt }

    @Test fun lastEpisodeIsNotProofOfWatchingTheWholeFolder() {
        val all = listOf(first, last, movie)
        val eligible = watchedFolders(all, finished(last, movie))
        assertEquals("归途", eligible.single().title)
        assertEquals(finished(movie), eligible.single().copies)
        assertTrue(watchedFolders(all, emptyMap<String, Long>()).isEmpty())
    }

    @Test fun wholeCopiesMustFinishIndependentlyEvenAcrossSources() {
        val alternate = copy(show.copy(site = "two", line = "备用"), 301)
        val rows = listOf(first, last, alternate)
        assertTrue(watchedFolders(rows, finished(first, last)).isEmpty())
        val watched = finished(first, last, alternate)
        assertEquals(watched, watchedFolders(rows, watched).single().copies)
        assertTrue(watchedFolders(rows, watched, setOf(show.folderKey())).isEmpty())
    }

    @Test fun incompleteDamagedOrUnidentifiedEpisodesProtectEverySibling() {
        val watched = finished(first, last)
        for (blocked in listOf(first.copy(complete = false), first.copy(startedAt = 0),
            first.copy(id = "unknown"), first.copy(startedAt = first.startedAt + 1))) {
            assertTrue(watchedFolders(listOf(blocked, last), watched).isEmpty())
        }
        assertTrue(watchedFolders(listOf(first, first, last), watched).isEmpty())
    }

    @Test fun amendedFoldersCannotMatchTheExitConfirmation() {
        val before = watchedFolders(listOf(first, last), finished(first, last)).single()
        val replacement = first.copy(startedAt = 500)
        val extra = copy(show.copy(label = "番外"))
        for (changed in listOf(listOf(first), listOf(first, last, extra), listOf(last, replacement))) {
            assertNotEquals(before, watchedFolders(changed, finished(*changed.toTypedArray())).single())
        }
    }

    @Test fun sameNameRemakesAndSeasonsAreSeparateAndOrderDoesNotMatter() {
        val remake = copy(show.copy(id = "2", year = "2020"))
        val sequel = copy(show.copy(id = "3", title = "远山 第二季"))
        val rows = listOf(first, last, remake, sequel)
        val before = watchedFolders(rows, finished(first, last)).single()
        assertEquals(finished(first, last), before.copies)
        assertEquals(before, watchedFolders(rows.reversed(), finished(first, last)).single())
    }
}

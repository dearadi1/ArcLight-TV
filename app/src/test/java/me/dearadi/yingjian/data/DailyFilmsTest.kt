package me.dearadi.yingjian.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

class DailyFilmsTest {
    @get:Rule val dir = TemporaryFolder()
    private val day = LocalDate.of(2026, 12, 21)
    private fun film(i: Int) = Subject((100000 + i).toString(), "电影$i", "8.6", false)
    private fun group(start: Int) = (start until start + 24).map(::film)
    private fun json(i: Int) = ChartRow(Chart.MOVIES, group(i)).encode()

    @Test fun dailyGuestFetchOncePerLocalDateAndRotationSurvivesRelaunch() = runBlocking {
        val file = dir.newFolder().resolve("daily.json")
        val count = AtomicInteger()
        val repo = DailyFilms(file) { url ->
            assertEquals("https", url.scheme)
            assertEquals("movie.douban.com", url.host)
            assertEquals("movie", url.queryParameter("type"))
            assertEquals("recommend", url.queryParameter("sort"))
            assertEquals("24", url.queryParameter("page_limit"))
            assertEquals(if (count.incrementAndGet() <= 2) "0" else "24", url.queryParameter("page_start"))
            when (url.queryParameter("tag")) {
                "经典" -> json(0)
                "冷门佳片" -> json(100)
                else -> throw AssertionError("Only fixed public tags are allowed")
            }
        }
        assertNull(repo.saved())
        val batch = requireNotNull(repo.refresh(day, null))
        assertEquals(2, count.get())
        val restarted = DailyFilms(file) { error("must not access the network again today") }
        assertEquals(batch, restarted.refresh(day, restarted.saved()))
        val picks = dailyPicks(day, batch, emptyList(), emptyList())
        assertEquals(12, picks.size)
        assertEquals(8, picks.count { it in batch.classics })
        assertEquals(picks, dailyPicks(day, restarted.saved(), emptyList(), emptyList()))
        val next = day.plusDays(1)
        val updated = repo.refresh(next, batch)
        assertEquals(next, updated?.day)
        assertEquals(4, count.get())
        assertNotEquals(picks.first(), dailyPicks(next, updated, emptyList(), emptyList()).first())
        assertEquals(updated, repo.saved())
    }

    @Test fun excludesExistingRanksAndContinuingFilmsWithoutSendingViewerData() {
        val pool = DailyPool(day, group(0), listOf(film(1), film(90).copy(title = "电影2")) + group(80))
        val rows = listOf(ChartRow(Chart.ACCLAIMED, group(4)), ChartRow(Chart.MOVIES, listOf(film(0))))
        val mark = Bookmark.from(Film("one", "片源", "X", "电影1（2026）", "2026", "剧情片"))
        val picks = dailyPicks(day, pool, rows, listOf(mark))
        assertEquals(12, picks.size)
        assertEquals(picks.size, picks.distinctBy { it.id }.size)
        assertEquals(picks.size, picks.distinctBy { it.title }.size)
        assertTrue(picks.none { it.title == "电影1" || rows.any { row -> it in row.items } })
        assertEquals(group(4), rows.first().items)
    }

    @Test fun noSnapshotFallsBackToLowerRankedMoviesNeverSeriesOrTopCards() {
        val top = group(0)
        val rows = listOf(ChartRow(Chart.ACCLAIMED, top), ChartRow(Chart.SERIES, group(40)))
        val fallback = dailyPicks(day, null, rows, emptyList())
        assertEquals(top.drop(12).toSet(), fallback.toSet())
        assertTrue(dailyPicks(day, null, rows.takeLast(1), emptyList()).isEmpty())
        assertTrue(dailyPicks(day, null, emptyList(), emptyList()).isEmpty())
    }

    @Test fun partialAndBadRepliesRetainGoodDataAndRespectCancellation() = runBlocking {
        val file = dir.newFolder().resolve("daily.json")
        file.writeText("<html/>")
        val repo = DailyFilms(file) { if (it.queryParameter("tag") == "经典") json(0) else "bad" }
        assertNull(repo.saved())
        val good = requireNotNull(repo.refresh(day, null))
        assertEquals(24, good.classics.size)
        assertTrue(good.discoveries.isEmpty())
        val down = DailyFilms(file) { throw IOException() }
        val tomorrow = day.plusDays(1)
        assertEquals(good, down.refresh(tomorrow, down.saved()))
        assertEquals(good, down.saved())
        assertNotEquals(dailyPicks(day, good, emptyList(), emptyList()), dailyPicks(tomorrow, good, emptyList(), emptyList()))
        assertThrows(CancellationException::class.java) {
            runBlocking { DailyFilms(file) { throw CancellationException() }.refresh(tomorrow, good) }
        }
        Unit
    }
}

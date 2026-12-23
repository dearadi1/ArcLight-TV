package tv.arclight.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

class HomePreloadTest {
    @get:Rule val folder = TemporaryFolder()
    private fun entry(i: Int) = Subject((10100 + i).toString(), "群山$i", "8.5", false)
    private fun card(i: Int) = HomeItem(subject = entry(i))

    @Test fun limitedPreloadFollowsFocusWithoutUnrelatedShelvesOrExtraDecodes() {
        val rows = listOf((0..23).map(::card), (24..47).map(::card))
        val plan = homePlan(rows, 1, 5, limited = true)
        assertEquals(((29..36).toList() + listOf(28, 27, 26)).map(::card), plan.cards)
        assertTrue(plan.visibleOnly)
        assertTrue(plan.backgrounds.isEmpty())
        assertEquals(plan.near, plan.cards.map { it.key }.toSet())
        assertEquals((0..7).map(::card), homePlan(rows, 0, 0, limited = true).cards)
        assertTrue(homePlan(emptyList(), 0, 0, limited = true).cards.isEmpty())
    }

    @Test fun touchCanScrollOffTheFocusedRowWithoutStarvingVisibleCovers() {
        val rows = listOf((0..23).map(::card), (24..47).map(::card))
        val focus = homePlan(rows, 0, 0, limited = true)
        val scroll = focus.withVisible(listOf(card(32), card(33), card(0)))
        assertEquals(listOf(32, 33, 0).map(::card), scroll.cards.take(3))
        assertEquals(10, scroll.near.size)
        assertTrue(scroll.visibleOnly && scroll.backgrounds.isEmpty())
        assertFalse(card(32).key in focus.near)
    }

    @Test fun openingRestoresOnlyFirstScreenThenExpandsQueueWithoutRepeatingCovers() = runBlocking {
        val rows = listOf((0..19).map(::card), (20..35).map(::card))
        val intro = homePlan(rows, 0, 0, opening = true)
        assertEquals((0..7).map(::card), intro.cards)
        assertEquals(intro.cards.map { it.key }.toSet(), intro.near)
        assertTrue(intro.visibleOnly && intro.backgrounds.isEmpty())
        assertTrue(homePlan(emptyList(), 0, 0, opening = true).cards.isEmpty())
        assertEquals(listOf(card(34), card(35)), homePlan(rows, 1, 14, opening = true).cards)
        val jobs = PreloadQueue()
        jobs.submit(intro.cards)
        val first = List(8) { jobs.next() }
        val full = homePlan(rows, 0, 0)
        assertFalse(full.visibleOnly)
        assertTrue(full.backgrounds.isNotEmpty())
        jobs.submit(full.cards)
        val remaining = withTimeout(1000) { List(28) { jobs.next() } }
        assertEquals(full.cards, first + remaining)
    }

    @Test fun coversAllShelvesAndKeepsUhdFilesNearTheFocus() {
        val rows = (0..2).map { j -> (0..23).map { card(j * 24 + it) } }
        val plan = homePlan(rows, 1, 6)
        assertEquals(72, plan.cards.size)
        assertEquals(listOf(card(30), card(31), card(29), card(32)), plan.cards.take(4))
        assertEquals(listOf(card(31), card(29), card(32), card(0), card(48)), plan.backgrounds)
        assertTrue(plan.backgrounds.size < 9)
        assertTrue(card(70) !in plan.backgrounds)
        assertTrue(homePlan(emptyList(), 0, 0).cards.isEmpty())
    }

    @Test fun rankingChangesMoveWorkWithoutRepeatingClaimsOrChangingTheCardIdentity() = runBlocking {
        val first = homePlan(listOf(listOf(card(1), card(2)), listOf(card(3))), 0, 0)
        val jobs = PreloadQueue()
        jobs.submit(first.cards)
        assertEquals(card(1), jobs.next())
        val scored = HomeItem(subject = entry(1).copy(score = "9.2"))
        val changed = homePlan(listOf(listOf(card(3), card(1)), listOf(scored, card(4), card(2))), 0, 0)
        assertEquals(4, changed.cards.size)
        jobs.submit(changed.cards)
        assertEquals(card(3), jobs.next())
        assertEquals(card(4), jobs.next())
        assertEquals(card(2), jobs.next())
        jobs.submit(changed.cards)
        val suspended = async { jobs.next() }
        jobs.submit(changed.cards + card(8))
        assertEquals(card(8), withTimeout(1000) { suspended.await() })
    }

    @Test fun unchangedChartsDoNotRepublishOrRewriteFiles() = runBlocking {
        val dir = folder.newFolder()
        val hits = AtomicInteger()
        val charts = Charts(dir) {
            hits.incrementAndGet()
            """{"subjects":[{"id":"99999","title":"回声","year":"2024"}]}"""
        }
        assertEquals(3, charts.refresh().toList().size)
        val existing = charts.saved()
        dir.listFiles()!!.forEach { assertTrue(it.setLastModified(125000L)) }
        assertTrue(charts.refresh(existing).toList().isEmpty())
        assertTrue(dir.listFiles()!!.all { it.lastModified() == 125000L })
        assertEquals(6, hits.get())
    }

    @Test fun neighbourAndFocusedCardShareOneYearLookupAcrossRestart() = runBlocking {
        val dir = folder.newFolder()
        val calls = AtomicInteger()
        val years = SubjectYears(dir, { url ->
            calls.incrementAndGet()
            """{"subject":{"id":"${url.queryParameter("subject_id")}","release_year":"2024","is_tv":false}}"""
        })
        val item = entry(2)
        val results = List(8) { async { years.resolve(item) } }.awaitAll()
        assertTrue(results.all { it.year == "2024" })
        assertEquals(1, calls.get())
        val cold = SubjectYears(dir, { error("cached ID") })
        assertEquals("2024", cold.resolve(item.copy(score = "8.1"), false).year)
        assertEquals("", cold.resolve(item.copy(series = true), false).year)
        assertEquals("", cold.resolve(item.copy(id = "../"), true).year)
    }

    @Test fun blockedPrefetchDoesNotBlockAnotherTitleAndCancellationReleasesItsKey() = runBlocking {
        val mutex = KeyedLock<Int>()
        val start = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        val slow = async { mutex.run(1) { start.complete(Unit); hold.await() } }
        start.await()
        val waiting = async { mutex.run(1) { 2 } }
        assertEquals(3, withTimeout(1000) { mutex.run(3) { 3 } })
        slow.cancelAndJoin()
        assertEquals(2, withTimeout(1000) { waiting.await() })
    }
}

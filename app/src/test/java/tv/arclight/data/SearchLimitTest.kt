package tv.arclight.data

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import tv.arclight.SearchState
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class SearchLimitTest {
    private val site = Site("a", "甲", "https://catalog.invalid/".toHttpUrl())
    private val original = Film(site.key, site.name, "1", "长风", "2026", "电影")
    private fun rows(ids: IntRange) = ids.map { original.copy(vodId = it.toString()) }

    @Test fun combineSourcesAndPagesAfterRemovingDuplicates() {
        val first = SearchState("长风", expected = 2).append(ResponsePage(site, rows(1..230)), 0)
        val second = first.append(ResponsePage(site, rows(220..495)), 0)
        assertEquals(495, second.results.size)
        assertFalse(second.running || second.exhausted)
        val next = SearchState("长风", second.results, expected = 10, page = 2)
        val full = next.append(ResponsePage(site, rows(490..499) + original.copy(siteKey = "b") + rows(500..514)), 495)
        assertEquals(500, full.results.size)
        assertEquals(500, full.results.map(Film::key).distinct().size)
        assertEquals("b", full.results.last().siteKey)
        assertTrue(full.full && full.exhausted)
        assertFalse(full.running)
        assertSame(full, full.append(ResponsePage(site, rows(1..700)), 495))
    }

    @Test fun noGrowthOnlyStopsPaginationAfterAllSourcesReply() {
        val first = SearchState("长风", rows(1..2), expected = 2, page = 2)
            .append(ResponsePage(site, rows(1..2)), 2)
        assertTrue(first.running)
        assertSame(first.results, first.append(ResponsePage(site, rows(1..2)), 2).results)
        assertFalse(first.exhausted)
        val final = first.append(ResponsePage(site, emptyList(), failed = true), 2)
        assertSame(first.results, final.results)
        assertTrue(final.exhausted)
        assertEquals(1, final.failed)
    }

    @Test fun chartChoicesAreBoundedWithoutDiscardingLateExactMatches() = runBlocking {
        val title = Subject("3214567", original.title, "8.8", false)
        val perfect = original.copy(vodId = "best", doubanId = title.id,
            lines = listOf(Line("A", listOf(Episode("正片", "https://media.invalid/clip.mp4")))))
        fun lookup(extra: List<Film>) = SubjectLookup({
            flowOf(ResponsePage(site, rows(1..500)), ResponsePage(site, rows(499..508) + extra))
        }, { it }, { it })
        assertEquals(500, lookup(emptyList()).resolve(title, null).choices.size)
        assertEquals(perfect, lookup(listOf(perfect)).resolve(title, null).selected)
    }
}

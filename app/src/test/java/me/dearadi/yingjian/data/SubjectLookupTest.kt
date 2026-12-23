package me.dearadi.yingjian.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SubjectLookupTest {
    private val site = Site("a", "甲", "https://movie.invalid/".toHttpUrl())
    private val entry = Subject("1234567", "春风和海", "8.8", false)
    private val original = Film("a", "甲", "23", entry.title, "2023", "电影",
        lines = listOf(Line("A", listOf(Episode("正片", "https://vod.invalid/a.mp4")))), doubanId = entry.id)

    @Test fun confirmedPreviewNeedsOnlyDetail() = runBlocking {
        var count = 0
        val resolver = SubjectLookup({ error("unexpected network fanout") },
            { throw AssertionError("no extra metadata") }, { count++; original })
        assertEquals(original, resolver.resolve(entry, original.copy(lines = emptyList())).selected)
        assertEquals(1, count)
    }

    @Test fun wrongDetailAndUnrelatedExtrasAreRejectedBeforeNextValidCandidate() = runBlocking {
        val good = original.copy(vodId = "another")
        val resolver = SubjectLookup({ flowOf(ResponsePage(site, listOf(
            original.copy(category = "电影解说"), original, original.copy(vodId = "preview", note = "预告"),
            original.copy(vodId = "other", doubanId = "456780"), good))) },
            { throw IOException("unavailable") }, { if (it == original) it.copy(doubanId = "999999") else it })
        assertEquals(good, resolver.resolve(entry, null).selected)
    }

    @Test fun yearCanResolveEarlierPartialResultsWithoutWaitingForStalledSource() = runBlocking {
        val matching = original.copy(doubanId = "")
        val resolver = SubjectLookup({
            flow {
                emit(ResponsePage(site, listOf(matching.copy(vodId = "old", year = "2005"), matching)))
                awaitCancellation()
            }
        }, { delay(80); it.copy(year = "2023") }, { it })
        val result = withTimeout(2_000) { resolver.resolve(entry, null) }
        assertEquals(matching, result.selected)
        assertTrue(result.choices.isEmpty())
    }

    @Test fun interruptedRequestCancelsAllSources() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val resolver = SubjectLookup({ flow {
            try { started.complete(Unit); awaitCancellation() }
            finally { stopped.complete(Unit) }
        } }, { awaitCancellation() }, { it })
        val call = async { resolver.resolve(entry, null) }
        withTimeout(2_000) { started.await() }
        call.cancelAndJoin()
        assertTrue(stopped.isCompleted)
    }

    @Test fun uncertainYearRequiresManualSelectionAndIgnoresConflictingIds() = runBlocking {
        val blank = original.copy(doubanId = "", year = "")
        val resolver = SubjectLookup({ flowOf(ResponsePage(site, listOf(blank,
            original.copy(vodId = "other", doubanId = "1234999"))), ResponsePage(site, emptyList(), true)) },
            { it.copy(year = "2023") }, { throw AssertionError("must not open detail") })
        val result = resolver.resolve(entry, null)
        assertNull(result.selected)
        assertEquals(listOf(blank), result.choices)
        assertEquals(2, result.received)
        assertEquals(1, result.failed)
    }

    @Test fun distinguishMoviePartsAndConflictingSeasonFields() {
        val second = entry.copy(title = "春风和海 第二部")
        val movie = Catalog.parse(site, """{"list":[{"vod_name":"春风和海第二部","type_name":"动画片",
            "vod_douban_id":"1234567","vod_id":1}]}""").single()
        assertEquals("春风和海第二部", second.term)
        assertEquals(Identity.EXACT, second.identity(movie))
        val show = entry.copy(title = "春风和海 第十二季", series = true)
        val wrong = original.copy(title = show.title, category = "国产剧", season = "2")
        assertEquals(Identity.OTHER, show.identity(wrong))
        assertEquals(Identity.EXACT, show.identity(wrong.copy(season = "12")))
    }
}

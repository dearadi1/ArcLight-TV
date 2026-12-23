package me.dearadi.yingjian

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.dearadi.yingjian.data.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, LibraryDb::class.java).build()
    private val store = db.library()
    private val a = Film("a", "源甲", "v1", "云", "2026",
        lines = listOf(Line("线路一", listOf(Episode("第1集", "x"), Episode("第2集", "y")))))
    private val b = a.copy(siteKey = "b", siteName = "源乙", vodId = "v2")

    @After fun close() = db.close()

    @Test fun singleHistoryDeletionDoesNotRemoveAnotherEpisodeOrAFavorite() = runBlocking {
        store.setFavorite(a, true)
        store.setFavorite(a, true)
        store.progress(Choice(a, 0, 0), 100, 90_000, 10)
        val original = store.get(a.key)!!
        store.progress(Choice(a, 0, 1), 2500, 90_000, 12)
        store.progress(Choice(b, 0, 1), 1800, 90_000, 13)
        store.forget(original)
        val current = store.get(a.key)!!
        assertEquals(2500, current.position)
        store.forget(current)
        assertTrue(store.get(a.key)!!.favorite)
        assertEquals(0, store.get(a.key)!!.updated)
        assertEquals("", store.get(a.key)!!.line)
        assertEquals(1800, store.get(b.key)!!.position)
        store.setFavorite(a, false)
        store.setFavorite(a, false)
        assertNull(store.get(a.key))
        store.setFavorite(b, true)
        store.setFavorite(b, false)
        assertEquals(1800, store.get(b.key)!!.position)
        store.forget(store.get(b.key)!!)
        assertTrue(store.all().first().isEmpty())
    }

    @Test fun publicFavoriteCanPrecedeProviderResolutionAndStillBeRemoved() = runBlocking {
        val chart = Subject("12345678", "湖畔来信", "", false, "2026")
        val movie = Film("a", "测试", "42", chart.title, chart.year, "电影", doubanId = chart.id)
        val card = chart.asFavorite()
        store.setFavorite(card, true)
        val rows = store.all().first()
        assertEquals(chart, rows.single().chartSubject())
        assertEquals(rows.single(), rows.favoriteFor(movie))
        assertEquals(rows.single(), rows.favoriteFor(movie, chart))
        assertNull(rows.favoriteFor(movie.copy(year = "2016")))
        assertNull(rows.favoriteFor(movie.copy(doubanId = "12345679")))
        store.setFavorite(rows.single().film(), false)
        assertTrue(store.all().first().isEmpty())
        store.setFavorite(movie, true)
        assertEquals(movie.key, store.all().first().favoriteFor(card, chart)?.key)
    }

    @Test fun historyKeepsFiveHundredMostRecentAndRetainsFavoritePosters() = runBlocking {
        val first = a.copy(vodId = "1", poster = "https://fixture.invalid/cover.jpg")
        assertTrue(store.setFavorite(first, true))
        for (i in 1..500) {
            store.progress(Choice(a.copy(vodId = i.toString()), 0, 0), 40, 9000, i.toLong())
        }
        val replay = a.copy(vodId = "2")
        store.progress(Choice(replay, 0, 0), 88, 9000, 600)
        for (i in 501..502) {
            store.progress(Choice(a.copy(vodId = i.toString()), 0, 0), 45, 9000, i.toLong())
        }
        val marks = store.all().first()
        assertEquals(500, marks.count { it.updated > 0 })
        assertEquals(replay.key, marks.first().key)
        assertEquals(88, marks.first().position)
        assertNull(store.get(a.copy(vodId = "3").key))
        val kept = marks.single { it.favorite }
        assertEquals(first.poster, kept.poster)
        assertEquals(0, kept.updated)
        assertEquals(0, kept.position)
        assertEquals("", kept.label)
    }

    @Test fun favoritesAtCapacityNeedManualRemovalEvenWithConcurrentAdds() = runBlocking {
        for (i in 1..499) assertTrue(store.setFavorite(a.copy(vodId = "saved$i"), true))
        val contenders = listOf(a, b)
        store.progress(Choice(a, 0, 0), 1234, 9900, 700)
        val results = contenders.map { async { store.setFavorite(it, true) } }.awaitAll()
        assertEquals(1, results.count { it })
        val winner = contenders[results.indexOf(true)]
        val other = contenders[results.indexOf(false)]
        assertFalse(store.setFavorite(other, true))
        assertEquals(500, store.all().first().count { it.favorite })
        assertTrue(store.setFavorite(winner, false))
        assertTrue(store.setFavorite(other, true))
        assertEquals(500, store.all().first().count { it.favorite })
        assertEquals(1234, store.get(a.key)!!.position)
    }

    @Test fun upgradingAnOversizedLibraryTrimsOnlyHistory() = runBlocking {
        val sql = db.openHelper.writableDatabase
        sql.beginTransaction()
        try {
            for (i in 1..504) sql.execSQL("INSERT INTO library VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                arrayOf<Any>("f$i", "a", "甲", "$i", "样片", "2026", "电影", "", 1, i, "A", "正片", i, 9000))
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
        store.trimHistory()
        val rows = store.all().first()
        assertEquals(504, rows.count { it.favorite })
        assertEquals(500, rows.count { it.updated > 0 })
        assertEquals(5L, rows.filter { it.updated > 0 }.minOf { it.updated })
        assertFalse(store.setFavorite(a, true))
        store.forgetHistory()
        assertEquals(504, store.all().first().count { it.favorite })
        assertTrue(store.all().first().none { it.position > 0 })
    }

    @Test fun successfulSwitchTransfersProgressAndKeepsTheFavorite() = runBlocking {
        store.setFavorite(a, true)
        store.progress(Choice(a, 0, 0), 299_862, 940_000, 1)
        store.progress(Choice(b, 0, 0), 299_877, 940_000, 2, mapOf(a.key to "第1集"))
        val rows = store.all().first()
        assertEquals(2, rows.size)
        assertEquals(b.key, rows.single { it.updated > 0 }.key)
        assertEquals(299_877, store.get(b.key)!!.position)
        assertTrue(store.get(a.key)!!.favorite)
        assertEquals(0, store.get(a.key)!!.position)
    }

    @Test fun olderWritesCannotOverwriteMoreRecentEpisode() = runBlocking {
        store.progress(Choice(a, 0, 1), 9876, 60_000, 20)
        store.progress(Choice(a, 0, 0), 209, 60_000, 15)
        store.progress(Choice(b, 0, 0), 500, 60_000, 16, mapOf(a.key to "第1集"))
        val mark = store.get(a.key)!!
        assertEquals(1, mark.restore(a).index)
        assertEquals(9876, mark.position)
    }

    @Test fun forgettingPlaybackDoesNotEraseFavorites() = runBlocking {
        store.progress(Choice(a, 0, 0), 500, 30_000, 10)
        store.progress(Choice(b, 0, 0), 1500, 30_000, 15)
        store.setFavorite(b, true)
        store.forgetHistory()
        val result = store.all().first().single()
        assertEquals(b.key, result.key)
        assertEquals(0, result.position)
        assertTrue(result.favorite)
        store.setFavorite(b, false)
        assertTrue(store.all().first().isEmpty())
    }

    @Test fun offlineProgressPreservesArtworkAndFinishingRestartsAtZero() = runBlocking {
        val art = a.copy(poster = "https://fixture.invalid/cover.jpg", category = "剧集")
        store.setFavorite(art, true)
        val next = Choice(a, 0, 1)
        val meta = me.dearadi.yingjian.download.OfflineMeta.from(next)
        store.progress(next, 30_000, 30_000, 20)
        val row = store.get(art.key)!!
        assertEquals(art.poster, row.poster)
        assertEquals(art.category, row.category)
        assertTrue(row.isFinished())
        assertEquals(0L, row.positionFor(next))
        assertTrue(meta.matches(row))
        assertFalse(meta.matches(row.copy(label = "第1集")))
        assertFalse(meta.matches(row.copy(year = "2020")))
    }

    @Test fun platformJsonSupportsFlagsAndBom() {
        val sample = "\uFEFF" + """{"sites":[{"key":"1","name":"样片","api":"https://fixture.invalid/a","type":1,"header":{"X-ID":"value"},"quickSearch":0}]}"""
        val p = SiteParser.preview(sample)
        assertEquals(p.sites, SiteParser.saved(Settings(p.sites).serialize()).sites)
        assertFalse(p.sites.first().quickSearch)
        assertEquals("value", p.sites.first().headers["X-ID"])
    }
}

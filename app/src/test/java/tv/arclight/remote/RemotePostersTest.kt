package tv.arclight.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import tv.arclight.data.Film

class RemotePostersTest {
    private val poster = "https://image.tmdb.org/t/p/original/0123456789abcdefghijk.jpg"
    private val film = Film("source", "样片", "1", "山", poster = poster)

    @Test fun phoneReceivesOnlyKnownPublicImageFormats() {
        assertEquals(poster.replace("original", "w342"), film.publicPoster())
        val cover = "https://img3.doubanio.com/view/photo/l_ratio_poster/public/p1234567890.webp"
        assertEquals(cover.replace("l_ratio", "s_ratio"), film.copy(poster = cover).publicPoster())
        val art = "https://p0.meituan.net/movie/" + "b".repeat(32) + ".jpg"
        assertEquals(art, film.copy(poster = "", backdrop = art).publicPoster())
        assertNull(film.copy(poster = "https://example.invalid/1.jpg", backdrop = art).publicPoster())
        for (url in listOf(poster + "?token=secret", poster + "#query", poster.replace("https:", "http:"),
            poster.replace("org/", "org:8443/"), poster.replace("image.", "user:pass@image."),
            poster.replace("org/", "org.example.invalid/"), poster.replace("image.tmdb.org", "127.0.0.1"),
            poster.replace("original", "../original"), poster.replace("original", "%2fsecret"),
            poster.replace(".jpg", ".m3u8"), cover.replace("public", "private"), art + "?sig=1")) {
            assertNull(url, film.copy(poster = url).publicPoster())
        }
    }

    @Test fun concurrentPhonesShareSuccessfulJpegOnlyUntilExpiry() = runBlocking {
        var time = 100L
        val cache = PosterCache(8) { time }
        val ready = CompletableDeferred<Unit>()
        val first = async { cache.get("a") { ready.await(); byteArrayOf(4) } }
        val second = async { cache.get("a") { error("duplicate encode") } }
        kotlinx.coroutines.yield()
        ready.complete(Unit)
        assertSame(first.await(), second.await())
        time += 60_000
        assertNull(cache.get("a") { null })
        assertArrayEquals(byteArrayOf(5), cache.get("a") { byteArrayOf(5) })
    }

    @Test fun evictionRespectsByteLimitAndRecentlyUsedPosters() = runBlocking {
        val cache = PosterCache(4) { 0L }
        val first = cache.get("a") { ByteArray(2) }
        cache.get("b") { ByteArray(2) }
        assertSame(first, cache.get("a") { error("miss") })
        cache.get("c") { ByteArray(2) }
        cache.get("large") { ByteArray(5) }
        assertSame(first, cache.get("a") { error("miss") })
        assertNull(cache.get("b") { null })
        assertNull(cache.get("large") { null })
    }
}

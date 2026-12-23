package tv.arclight.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import tv.arclight.data.ArtSize
import tv.arclight.data.Film
import tv.arclight.data.Stills
import tv.arclight.data.Wallpaper
import org.junit.Assert.*
import org.junit.Test

class BackdropRequestTest {
    private val film = Film("a", "样片", "42", "航标", poster = "https://source.invalid/card.jpg",
        backdrop = "https://source.invalid/banner.jpg")
    private val images = Stills("https://p0.pipi.cn/frame/scene.jpg", "https://p1.meituan.net/poster/hq.jpg")
    private val display = ArtSize(3840, 2160)
    private fun home(art: CinemaArt, item: Film? = film) =
        backdropRequest(item, art, display, detail = false, home = true)

    @Test fun singleStepsAreImmediateAndLongPressesDelayOnlyTheHeavyFrame() {
        val input = Travel()
        input.moved(1000, false)
        assertEquals(0, input.remaining(1000))
        input.moved(1200, false)
        assertTrue(input.remaining(1200) > 0L)
        assertEquals(0, input.remaining(1600))
        input.moved(2000, true)
        assertTrue(input.remaining(2000) > 0L)
        input.moved(3000, false)
        assertEquals(0, input.remaining(3000))
    }

    @Test fun lookupHoldsTheFrameEvenWhenCardAndBannerAlreadyExist() {
        assertNull(home(CinemaArt.Pending))
        assertNull(home(CinemaArt.Pending, null))
        assertNull(home(CinemaArt.Pending, film.copy(poster = "new")))
    }

    @Test fun homeNeverReadsACardEvenAfterAMiss() {
        val missing = CinemaArt.Missing
        assertEquals(listOf(BackdropImage(film.backdrop, false)), home(missing)!!.images)
        assertTrue(home(missing, film.copy(backdrop = film.poster))!!.images.isEmpty())
        assertTrue(home(missing, film.copy(backdrop = ""))!!.images.isEmpty())
        assertTrue(home(missing, null)!!.images.isEmpty())
    }

    @Test fun browseAndDetailNeverLoadAStandInWhileLookingUpTheFilm() {
        for (detail in listOf(false, true)) {
            assertNull(backdropRequest(film, CinemaArt.Pending, display, detail, home = false))
        }
        val cardOnly = film.copy(backdrop = film.poster)
        for (state in listOf(CinemaArt.Missing, CinemaArt.Found(images))) {
            val request = backdropRequest(cardOnly, state, display, detail = false, home = false)!!
            assertFalse(request.images.any { it.url == cardOnly.poster })
            assertEquals(state == CinemaArt.Missing, request.images.isEmpty())
        }
    }

    @Test fun savedWallpaperUsesStableIdentifiersAndDefaultsToTheProjectionBooth() {
        for (value in Wallpaper.entries) assertEquals(value, Wallpaper.restore(value.id))
        for (obsolete in listOf(null, "", "missing", "0")) {
            assertEquals(Wallpaper.CINEMA, Wallpaper.restore(obsolete))
        }
    }

    @Test fun thePhysicalDisplayDeterminesBothHdChoicesBeforeAnyBanner() {
        val ready = CinemaArt.Found(images)
        val request = home(ready)!!
        val sized = images.forDisplay(display)
        assertEquals(listOf(BackdropImage(sized.wide, false), BackdropImage(sized.poster, true),
            BackdropImage(film.backdrop, false)), request.images)
        assertTrue(request.images[0].url.contains("3840x2160"))
        assertEquals(request, home(ready, film.copy(poster = "new")))
    }

    @Test fun portraitPrefersTheMatchedPosterAndRotationReframesEvenASingleStill() {
        val ready = CinemaArt.Found(images)
        fun vertical(art: CinemaArt) = backdropRequest(film, art, display, detail = false, home = true, portrait = true)
        val sized = images.forDisplay(display)
        assertEquals(listOf(BackdropImage(sized.poster, true), BackdropImage(sized.wide, false),
            BackdropImage(film.backdrop, false)), vertical(ready)!!.images)
        assertNotEquals(home(CinemaArt.Missing), vertical(CinemaArt.Missing))
        assertEquals(listOf(BackdropImage(film.backdrop, false)), vertical(CinemaArt.Missing)!!.images)
    }

    @Test fun aSlowDecodeNeverPublishesAnIntermediateImage() = runBlocking {
        val decoded = CompletableDeferred<String>()
        val changes = mutableListOf("previous")
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            home(CinemaArt.Found(images))!!.load { decoded.await() }?.let(changes::add)
        }
        assertEquals(listOf("previous"), changes)
        decoded.complete("ready")
        task.join()
        assertEquals(listOf("previous", "ready"), changes)
    }

    @Test fun fastScrollingCancelsLateDecodersAndTheirFallbacks() = runBlocking {
        val decoded = CompletableDeferred<Unit>()
        val changes = mutableListOf("previous")
        val reads = mutableListOf<BackdropImage>()
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            home(CinemaArt.Found(images))!!.load {
                reads.add(it)
                withContext(NonCancellable) { decoded.await() }
                if (!it.portrait) null else "outdated"
            }?.let(changes::add)
        }
        task.cancel()
        changes.add("latest")
        decoded.complete(Unit)
        task.join()
        assertEquals(1, reads.size)
        assertEquals(listOf("previous", "latest"), changes)
    }

    @Test fun failedWideImageLoadsOnlyTheVerifiedPortraitNext() = runBlocking {
        val calls = mutableListOf<BackdropImage>()
        val result = home(CinemaArt.Found(images))!!.load {
            calls.add(it)
            it.url.takeIf { _ -> it.portrait }
        }
        assertEquals(2, calls.size)
        assertEquals(images.forDisplay(display).poster, result)
        assertFalse(calls.any { it.url == film.poster })
    }

    @Test fun detailKeepsItsSourceFallback() {
        val request = backdropRequest(film, CinemaArt.Missing, display, detail = true, home = false)
        assertEquals(BackdropImage(film.poster, true), request!!.images.last())
    }
}

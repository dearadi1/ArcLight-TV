package tv.arclight.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.BlackholeDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tv.arclight.Theater
import tv.arclight.data.HomeItem
import tv.arclight.data.PreloadQueue
import tv.arclight.data.Settings
import tv.arclight.data.cinemaTitle
import tv.arclight.data.homePlan
import tv.arclight.data.optional

/** Reprioritise on focus without cancelling downloads on every D-pad repeat.
 * All background work belongs to the visible, resumed Home screen. */
@Composable
@OptIn(ExperimentalCoilApi::class)
internal fun PreloadHome(
    vm: Theater, rows: List<List<HomeItem>>, row: Int, index: Int, settings: Settings, downloading: Boolean,
    opening: Boolean, visibleCards: Map<String, HomeItem>,
) {
    if (!LocalFront.current) return
    val display = LocalArtSize.current ?: return
    val owner = LocalLifecycleOwner.current
    val input = LocalTravel.current
    val layout = LocalLayout.current
    val width = with(LocalDensity.current) { layout.cardWidth.roundToPx() }
    val height = with(LocalDensity.current) { layout.cardHeight.roundToPx() }
    val limited = vm.app.profile.limited
    val tv = LocalTvBrowsing.current
    val plan by rememberUpdatedState(remember(rows, row, index, opening, limited) {
        homePlan(rows, row, index, opening, limited)
    })
    val busy by rememberUpdatedState(downloading)
    val app = vm.app
    LaunchedEffect(vm, owner, display, width, height, layout.portrait, settings.sites, settings.allowHttp) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val cards = PreloadQueue()
            val backdrops = PreloadQueue()
            val loader = SingletonImageLoader.get(app)
            val fetched = mutableSetOf<String>()
            suspend fun fetch(url: String, decodeCard: Boolean) {
                if (!url.startsWith("https://") || !fetched.add(url)) return
                val request = ImageRequest.Builder(app).data(url).apply {
                    if (!app.online) networkCachePolicy(CachePolicy.DISABLED)
                    if (decodeCard) {
                        size(width, height)
                        scale(Scale.FILL)
                        precision(Precision.INEXACT)
                    } else {
                        // Populate Coil's normal disk entry without allocating a UHD bitmap.
                        memoryCachePolicy(CachePolicy.DISABLED)
                        decoderFactory(BlackholeDecoder.Factory())
                    }
                }.build()
                optional { loader.execute(request) }
            }
            var current = plan
            launch {
                snapshotFlow { if (limited) plan.withVisible(visibleCards.values) else plan }.collect {
                    current = it
                    cards.submit(it.cards)
                    backdrops.submit(it.backgrounds)
                }
            }
            repeat(if (limited) 1 else 2) {
                launch {
                    while (isActive) {
                        val item = cards.next()
                        if (limited || tv) while (input.rapid()) delay(160)
                        if (limited) {
                            if (busy) delay(400)
                            if (item.key !in current.near) {
                                cards.release(item)
                                continue
                            }
                        }
                        val nearby = item.key in current.near
                        if (!nearby) delay(if (busy) 1250 else 360)
                        val film = item.film ?: item.subject?.let { vm.loadArtwork(it) }
                        // While the logo is moving, visible cards already request
                        // their covers as soon as their cache entries are restored.
                        if (film != null && !plan.visibleOnly) fetch(film.poster, nearby)
                    }
                }
            }
            if (!limited) launch {
                while (isActive) {
                    delay(if (busy) 1800 else 720)
                    while (input.rapid()) delay(200)
                    val item = backdrops.next()
                    if (item !in plan.backgrounds) {
                        backdrops.release(item)
                        continue
                    }
                    val subject = item.subject
                    val film = item.film ?: subject?.let { vm.loadArtwork(it) }
                    val base = cinemaTitle(film, subject) ?: continue
                    val title = if (base.year.isBlank() && subject != null) {
                        base.withDetails(app.years.resolve(subject, app.online))
                    } else base
                    if (!title.allowed) continue
                    if (item !in plan.backgrounds) {
                        backdrops.release(item)
                        continue
                    }
                    val pictures = app.cinema.find(title, online = app.online)?.forDisplay(display) ?: continue
                    val url = if (layout.portrait) pictures.poster.ifEmpty { pictures.wide }
                        else pictures.wide.ifEmpty { pictures.poster }
                    if (item in plan.backgrounds) fetch(url, false)
                    else backdrops.release(item)
                }
            }
        }
    }
}

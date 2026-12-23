package me.dearadi.yingjian.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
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
import me.dearadi.yingjian.Theater
import me.dearadi.yingjian.data.HomeItem
import me.dearadi.yingjian.data.PreloadQueue
import me.dearadi.yingjian.data.Settings
import me.dearadi.yingjian.data.cinemaTitle
import me.dearadi.yingjian.data.homePlan
import me.dearadi.yingjian.data.optional

/** Reprioritise on focus without cancelling downloads on every D-pad repeat.
 * All background work belongs to the visible, resumed Home screen. */
@Composable
@OptIn(ExperimentalCoilApi::class)
internal fun PreloadHome(
    vm: Theater, rows: List<List<HomeItem>>, row: Int, index: Int, settings: Settings, downloading: Boolean,
    opening: Boolean,
) {
    if (!LocalFront.current) return
    val display = LocalArtSize.current ?: return
    val owner = LocalLifecycleOwner.current
    val input = LocalTravel.current
    val width = with(LocalDensity.current) { 111.dp.roundToPx() }
    val height = with(LocalDensity.current) { 145.dp.roundToPx() }
    val plan by rememberUpdatedState(remember(rows, row, index, opening) { homePlan(rows, row, index, opening) })
    val busy by rememberUpdatedState(downloading)
    val app = vm.app
    LaunchedEffect(vm, owner, display, width, height, settings.sites, settings.allowHttp) {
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
            launch {
                snapshotFlow { plan }.collect {
                    cards.submit(it.cards)
                    backdrops.submit(it.backgrounds)
                }
            }
            repeat(2) {
                launch {
                    while (isActive) {
                        val item = cards.next()
                        val nearby = item.key in plan.near
                        if (!nearby) delay(if (busy) 1250 else 360)
                        val film = item.film ?: item.subject?.let { vm.loadArtwork(it) }
                        // While the logo is moving, visible cards already request
                        // their covers as soon as their cache entries are restored.
                        if (film != null && !plan.visibleOnly) fetch(film.poster, nearby)
                    }
                }
            }
            launch {
                while (isActive) {
                    delay(if (busy) 1800 else 720)
                    while (input.rapid()) delay(200)
                    val item = backdrops.next()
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
                    if (item in plan.backgrounds) fetch(pictures.wide.ifEmpty { pictures.poster }, false)
                    else backdrops.release(item)
                }
            }
        }
    }
}

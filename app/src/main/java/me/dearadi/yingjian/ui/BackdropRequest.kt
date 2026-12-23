package me.dearadi.yingjian.ui

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.dearadi.yingjian.data.ArtSize
import me.dearadi.yingjian.data.Film
import me.dearadi.yingjian.data.Stills

internal sealed interface CinemaArt {
    data object Pending : CinemaArt
    data object Missing : CinemaArt
    data class Found(val stills: Stills) : CinemaArt
}

internal data class BackdropImage(val url: String, val portrait: Boolean)

internal data class BackdropRequest(
    val images: List<BackdropImage>, val display: ArtSize, val detail: Boolean,
) {
    // Cancellation can arrive while an image decoder is finishing a non-suspending operation.
    suspend fun <T : Any> load(read: suspend (BackdropImage) -> T?): T? {
        for (image in images) {
            val frame = read(image)
            currentCoroutineContext().ensureActive()
            if (frame != null) return frame
        }
        return null
    }
}

/** A pending lookup leaves the current frame alone. An empty list reveals the
 * local wallpaper. Only details accept a cover after other options fail. */
internal fun backdropRequest(
    film: Film?, art: CinemaArt, display: ArtSize, detail: Boolean, home: Boolean,
): BackdropRequest? {
    if (art == CinemaArt.Pending) return null
    val allowSourcePoster = detail && !home
    val stills = (art as? CinemaArt.Found)?.stills?.forDisplay(display)
    val images = buildList {
        fun image(url: String?, portrait: Boolean = false) {
            if (url.isNullOrBlank() || !allowSourcePoster && url == film?.poster) return
            add(BackdropImage(url, portrait))
        }
        image(stills?.wide)
        image(stills?.poster, portrait = true)
        image(film?.backdrop)
        if (allowSourcePoster) image(film?.poster, portrait = true)
    }.distinctBy { it.url }
    return BackdropRequest(images, display, detail)
}

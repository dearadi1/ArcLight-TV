package tv.arclight.ui

import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale
import coil3.SingletonImageLoader
import coil3.BitmapImage
import coil3.asImage
import coil3.memory.MemoryCache
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.roundToInt
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.CachePolicy
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import tv.arclight.ArcLightApp
import tv.arclight.R
import tv.arclight.data.Film
import tv.arclight.data.ArtSize
import tv.arclight.data.artSize
import tv.arclight.data.Subject
import tv.arclight.data.cinemaTitle

internal val LocalArtSize = compositionLocalOf<ArtSize?> { null }
internal val LocalWallpaperCovered = staticCompositionLocalOf<MutableState<Boolean>?> { null }

/** Focused artwork and its neighbours share the same verified stills.
 * Card images keep the catalog URL independently of focus and lookup results. */
@Composable
internal fun rememberCinemaArt(
    film: Film?, subject: Subject? = null, settleMs: Long = 480,
): CinemaArt {
    val app = LocalContext.current.applicationContext as ArcLightApp
    val cinema = app.cinema
    val active = LocalFront.current
    val base = remember(film, subject) { cinemaTitle(film, subject) } ?: return CinemaArt.Missing
    var extra by remember(subject?.id) {
        mutableStateOf(subject?.takeIf { it.year.isBlank() }?.let(app.years::known))
    }
    if (base.year.isBlank() && subject != null && extra == null) {
        LaunchedEffect(subject.id, active) {
            if (!active) return@LaunchedEffect
            val cached = app.years.resolve(subject, online = false)
            extra = if (cached.year.isNotEmpty() || !app.online) cached else {
                delay(650)
                app.years.resolve(subject)
            }
        }
        return CinemaArt.Pending
    }
    val title = remember(base, extra) {
        if (base.year.isBlank()) extra?.let(base::withDetails) ?: base else base
    }
    if (!title.allowed) return CinemaArt.Missing
    val images = remember(cinema, title) { cinema.observe(title) }
    val art by key(title) { images.collectAsStateWithLifecycle(initialValue = cinema.current(title)) }
    var missing by remember(cinema, title) { mutableStateOf(false) }
    LaunchedEffect(cinema, title, active) {
        val cached = cinema.current(title) ?: cinema.find(title, online = false)
        if (!active || cinema.fresh(title)) return@LaunchedEffect
        missing = if (app.online) {
            if (extra == null) delay(settleMs)
            cinema.find(title, online = true) == null
        } else cached == null
    }
    return art?.let { CinemaArt.Found(it) } ?: if (missing) CinemaArt.Missing else CinemaArt.Pending
}

/** A card accepts only its original URL. A failed load reveals the same local
 * placeholder regardless of what the background resolver finds. */
@Composable
internal fun OriginalPoster(
    url: String, modifier: Modifier, localOnly: Boolean = false,
    alignment: Alignment = Alignment.Center,
) {
    if (url.isEmpty()) return
    val context = LocalContext.current
    val request = remember(context, url, localOnly) {
        ImageRequest.Builder(context).data(url)
            .apply { if (localOnly) networkCachePolicy(CachePolicy.DISABLED) }
            .build()
    }
    AsyncImage(request, null, modifier, contentScale = ContentScale.Crop, alignment = alignment)
}

@Composable
internal fun Cover(
    film: Film, modifier: Modifier, showTitle: Boolean = true, localOnly: Boolean = false,
    alignment: Alignment = Alignment.Center,
) {
    val palette = listOf(0xFF315A79, 0xFF624F7B, 0xFF376055, 0xFF865145, 0xFF505687, 0xFF70475D)
    val color = Color(palette[Math.floorMod(film.title.hashCode(), palette.size)])
    Box(modifier.background(color), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.thumb_cinema), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            alignment = BiasAlignment(.69f, 0f))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            listOf(color.copy(.16f), color.copy(.55f), Color(0xEE08090D)))))
        if (showTitle) {
            Label(film.title, size = 17, color = Ink, bold = true, lines = 3,
                modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp))
        }
        OriginalPoster(film.poster, Modifier.matchParentSize(), localOnly = localOnly, alignment = alignment)
    }
}

private class Highlight(val film: Film?, val subject: Subject?)
private val LocalHighlight = staticCompositionLocalOf<MutableState<Highlight?>?> { null }

@Composable
internal fun HighlightFilm(film: Film?, selected: Boolean, subject: Subject? = null) {
    val target = LocalHighlight.current ?: return
    if (selected && LocalFront.current) {
        val input = LocalTravel.current
        val tv = LocalTvBrowsing.current
        val item = remember(film, subject) { Highlight(film, subject) }
        LaunchedEffect(target, item, tv) {
            if (tv) delay(input.remaining(SystemClock.uptimeMillis()))
            target.value = item
        }
        DisposableEffect(target, item) {
            onDispose { if (target.value === item) target.value = null }
        }
    }
}

/** One backdrop per browser page, even when a grid has hundreds of results. */
@Composable
internal fun BrowseSurface(content: @Composable () -> Unit) {
    val focus = remember { mutableStateOf<Highlight?>(null) }
    Box(Modifier.fillMaxSize()) {
        val item = focus.value
        if (item != null) {
            val art = rememberCinemaArt(item.film, item.subject)
            key(item.subject?.id ?: item.film?.key) {
                Backdrop(item.film, Modifier.matchParentSize(), art = art)
            }
        }
        // Keep contrast constant while metadata or a photograph is still in flight.
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
            Color(0x4D06080D), Color(0x8206080D), Night))))
        CompositionLocalProvider(LocalHighlight provides focus) { content() }
    }
}

@Composable
internal fun displayArtSize(): ArtSize? {
    val view = LocalView.current
    val window = LocalWindowInfo.current.containerSize
    var mode by remember(view) { mutableStateOf(view.display?.mode) }
    DisposableEffect(view) {
        val manager = view.context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) { mode = view.display?.mode }
            override fun onDisplayRemoved(displayId: Int) { mode = view.display?.mode }
            override fun onDisplayChanged(displayId: Int) {
                if (view.display?.displayId == displayId) mode = view.display?.mode
            }
        }
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        mode = view.display?.mode
        onDispose { manager.unregisterDisplayListener(listener) }
    }
    val profile = (view.context.applicationContext as ArcLightApp).profile
    return artSize(mode?.physicalWidth ?: 0, mode?.physicalHeight ?: 0, window.width, window.height)
        ?.let(profile::artwork)
}

private data class Art(
    val key: BackdropRequest, val pixels: ImageBitmap, val shaded: Boolean,
    val portraitFocus: Float? = null,
)

// Locate the first sustained patch of central contrast. Bias toward the top of a figure,
// ignoring isolated lettering. Limit the movement so sequential posters feel consistent.
private fun focalHeight(sample: android.graphics.Bitmap): Float {
    var consecutive = 0
    var silhouette = 0
    fun light(c: Int) = ((c shr 16 and 255) + 2 * (c shr 8 and 255) + (c and 255)) / 4
    fun difference(a: Int, b: Int): Int = kotlin.math.abs((a shr 16 and 255) - (b shr 16 and 255)) +
        kotlin.math.abs((a shr 8 and 255) - (b shr 8 and 255)) + kotlin.math.abs((a and 255) - (b and 255))
    for (y in 2..17) {
        var contrast = 0
        var dark = 0
        for (x in 18..36 step 2) {
            val middle = sample[x, y]
            val left = sample[x - 12, y]
            val right = sample[x + 12, y]
            if (minOf(difference(middle, left), difference(middle, right)) > 145) contrast++
            if (x in 20..32 && light(middle) < 86 && minOf(light(left), light(right)) > light(middle) + 58) dark++
        }
        silhouette = if (dark >= 2) silhouette + 1 else 0
        if (silhouette >= 2 && y <= 12) return (y / 60f).coerceIn(.155f, .21f)
        consecutive = if (contrast >= 3) consecutive + 1 else 0
        if (consecutive == 3) return (.114f + (y - 2) / 60f).coerceIn(.255f, .325f)
    }
    return .274f
}

/** Compose a single opaque widescreen texture off the UI thread. Portrait art keeps its
 * aspect ratio, fills the right edge and fades into a soft sample from the same artwork. */
private fun cinemaFrame(photo: ImageBitmap, detail: Boolean, width: Int): ImageBitmap {
    val input = photo.asAndroidBitmap()
    val height = width * 9 / 16
    // The opaque base below covers the whole frame. Mark it as such so the
    // renderer can skip blending it against the window during card movement.
    val result = createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
    val canvas = android.graphics.Canvas(result)
    val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    val rect = android.graphics.Rect(0, 0, width, height)
    val clamp = android.graphics.Shader.TileMode.CLAMP
    val w = width.toFloat()
    val h = height.toFloat()
    val ratio = input.width.toFloat() / input.height
    val vertical = ratio < 1.36f
    canvas.drawColor(0xFF08090D.toInt())
    val startX = if (vertical) .315f * w else 0f
    val sample = if (vertical) input.scale(54, 60) else null
    if (sample != null) canvas.drawBitmap(sample.scale(8, 8), null, rect, paint)
    // The shelf hides the lower part of the image. Keep the full width of cinemascope
    // stills instead of enlarging them again just to paint behind opaque cards.
    val visibleHeight = h * if (detail) .735f else .815f
    val scale = maxOf((w - startX) / input.width, (if (vertical) h else visibleHeight) / input.height)
    val x = (w - input.width * scale) * if (vertical) 1f else .5f
    // Keep the upper middle of a poster in the visible band above the shelf, outside the
    // navigation bar. Widescreen artwork is shown edge to edge with minimal cropping.
    val y = if (sample != null) {
        (h * .315f - input.height * scale * focalHeight(sample)).coerceIn(minOf(0f, h - input.height * scale), 0f)
    } else ((visibleHeight - input.height * scale) * (if (ratio < 1.65f) .10f else .39f)).coerceAtMost(0f)
    val matrix = android.graphics.Matrix().apply { setScale(scale, scale); postTranslate(x, y) }
    val picture = android.graphics.BitmapShader(input, clamp, clamp).apply { setLocalMatrix(matrix) }
    paint.shader = if (vertical) {
        val fade = android.graphics.LinearGradient(startX, 0f, w * .60f, 0f,
            intArrayOf(0, 0x30000000, 0xD7000000.toInt(), 0xFF000000.toInt()),
            floatArrayOf(0f, .24f, .74f, 1f), clamp)
        android.graphics.ComposeShader(picture, fade, android.graphics.PorterDuff.Mode.DST_IN)
    } else picture
    canvas.drawPaint(paint)
    paint.shader = android.graphics.LinearGradient(0f, 0f, w, 0f, intArrayOf(
        0xDE05060A.toInt(), 0xBD05060A.toInt(), 0x8005060A.toInt(), 0x1905060A, 0x0005060A),
        floatArrayOf(0f, .235f, .46f, .63f, .82f), clamp)
    canvas.drawPaint(paint)
    paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, intArrayOf(
        0x9E050609.toInt(), 0x21050609, 0x00050609, 0x0A08090C, 0x7008090C,
        0xF508090C.toInt(), Night.toArgb()),
        floatArrayOf(0f, .17f, .32f, .44f, if (detail) .54f else .60f, if (detail) .73f else .814f, 1f), clamp)
    canvas.drawPaint(paint)
    return result.asImageBitmap()
}

private fun DrawScope.photo(art: Art, opacity: Float, zoom: Float) {
    val w = size.width.roundToInt()
    val h = size.height.roundToInt()
    val photo = art.pixels
    if (h > w && !art.shaded) {
        // The portrait hero occupies the top portion of the scrolling page.
        val scale = maxOf(w.toFloat() / photo.width, h * .68f / photo.height) * zoom
        val rw = (photo.width * scale).roundToInt()
        val rh = (photo.height * scale).roundToInt()
        val y = ((h * .68f - rh) * .24f).roundToInt()
        drawImage(photo, srcOffset = IntOffset.Zero, srcSize = IntSize(photo.width, photo.height),
            dstOffset = IntOffset((w - rw) / 2, y), dstSize = IntSize(rw, rh), alpha = opacity, filterQuality = FilterQuality.Low)
        return
    }
    if (art.shaded && photo.width == w && photo.height == h && zoom == 1f) {
        drawImage(photo, alpha = opacity)
        return
    }
    if (!art.shaded) {
        // Keep only the source texture at UHD. Rendering the crop directly avoids a
        // second 32 MiB canvas per frame, including during a crossfade.
        val focus = art.portraitFocus
        val scale = maxOf((if (focus != null) .685f else 1f) * w / photo.width,
            (if (focus != null) 1f else .815f) * h / photo.height) * zoom
        val rw = (photo.width * scale).roundToInt()
        val rh = (photo.height * scale).roundToInt()
        val x = if (focus != null) w - rw else (w - rw) / 2
        val y = if (focus != null) (h * .315f - rh * focus).roundToInt().coerceIn(minOf(0, h - rh), 0)
            else ((.815f * h - rh) * (if (photo.width < photo.height * 1.65f) .10f else .39f)).roundToInt()
        drawImage(photo, srcOffset = IntOffset.Zero, srcSize = IntSize(photo.width, photo.height),
            dstOffset = IntOffset(x, y), dstSize = IntSize(rw, rh), alpha = opacity, filterQuality = FilterQuality.Low)
        return
    }
    val scale = maxOf(w.toFloat() / photo.width, h.toFloat() / photo.height) * zoom
    val rw = (w / scale).roundToInt().coerceIn(1, photo.width)
    val rh = (h / scale).roundToInt().coerceIn(1, photo.height)
    val x = ((photo.width - rw) * .66f).roundToInt()
    val y = ((photo.height - rh) * .34f).roundToInt()
    drawImage(photo, srcOffset = IntOffset(x, y), srcSize = IntSize(rw, rh),
        dstSize = IntSize(w, h), alpha = opacity, filterQuality = FilterQuality.Medium)
}

@Composable
internal fun Backdrop(
    film: Film?, modifier: Modifier, detail: Boolean = false, art: CinemaArt = CinemaArt.Missing,
    home: Boolean = false,
) {
    val context = LocalContext.current
    val motion = LocalMotion.current
    val display = LocalArtSize.current ?: return
    val width = display.width
    val limited = (context.applicationContext as ArcLightApp).profile.limited
    val phone = LocalLayout.current.portrait
    val direct = width > 1920 || display.height > 1080 || phone
    val input = LocalTravel.current
    val request = remember(film?.poster, film?.backdrop, art, display, detail, home, phone) {
        backdropRequest(film, art, display, detail, home, phone)
    }
    var visible by remember { mutableStateOf<Art?>(null) }
    var previous by remember { mutableStateOf<Art?>(null) }
    val amount = remember { Animatable(1f) }
    LaunchedEffect(request, direct) {
        if (request == null || visible?.key == request ||
            (visible == null && request.images.isEmpty())) return@LaunchedEffect
        if (visible != null) {
            val gap = if (request.images.isEmpty()) 340L else if (motion) 75L else 0L
            // While the remote repeats, move focus immediately and decode only
            // the landing image. A single deliberate step still responds quickly.
            delay(if (home) maxOf(gap, input.remaining(SystemClock.uptimeMillis())) else gap)
        }
        // Finish the current blend before decoding another full-size frame. A new
        // selection can cancel this wait without touching either visible texture.
        snapshotFlow { previous == null && amount.value == 1f }.first { it }
        val loader = SingletonImageLoader.get(context)
        suspend fun read(model: String, portrait: Boolean): ImageBitmap? {
            val short = display.height
            val source = ImageRequest.Builder(context).data(model)
                .allowHardware(direct && !portrait)
                .size(if (portrait) short else width, if (portrait) width else short)
                .scale(Scale.FIT)
                .precision(if (limited) Precision.EXACT else Precision.INEXACT)
                .memoryCacheKey("cinema-${width}x$short:$model")
                .apply { if (!direct) memoryCachePolicy(CachePolicy.READ_ONLY) }.build()
            val result = loader.execute(source) as? SuccessResult
            return (result?.image as? BitmapImage)?.bitmap?.asImageBitmap()
        }
        suspend fun frame(image: BackdropImage): Art? {
            // Store the finished frame instead of a second, unshaded FHD image.
            // Reversing direction can now reuse the crop and gradients as well.
            val key = MemoryCache.Key("frame-${width}x${display.height}-$detail:${image.url}")
            val memory = if (direct) null else loader.memoryCache
            val hit = (memory?.get(key)?.image as? BitmapImage)?.bitmap
            if (hit != null) return Art(request, hit.asImageBitmap(), true)
            val pixels = read(image.url, image.portrait) ?: return null
            if (!direct) {
                val result = withContext(Dispatchers.Default) { cinemaFrame(pixels, detail, width) }
                memory?.set(key, MemoryCache.Value(result.asAndroidBitmap().asImage()))
                return Art(request, result, true)
            }
            val focus = if (pixels.width >= pixels.height * 1.36f) null else withContext(Dispatchers.Default) {
                val bmp = pixels.asAndroidBitmap()
                if (android.os.Build.VERSION.SDK_INT >= 26 && bmp.config == android.graphics.Bitmap.Config.HARDWARE)
                    .274f else focalHeight(bmp.scale(54, 60))
            }
            return Art(request, pixels, false, portraitFocus = focus)
        }
        val next = request.load(::frame)
        coroutineContext.ensureActive()
        val old = visible
        if (motion && old?.pixels?.asAndroidBitmap() !== next?.pixels?.asAndroidBitmap()) {
            amount.snapTo(0f)
            previous = old
        }
        visible = next
    }
    // Only a completely decoded and framed image starts a transition. Looking
    // up the next title must not cancel a fade that has already started.
    LaunchedEffect(visible, motion) {
        if (amount.value == 1f && previous == null) return@LaunchedEffect
        if (motion) amount.animateTo(1f, tween(390, easing = LinearOutSlowInEasing)) else amount.snapTo(1f)
        previous = null
    }
    // TV Home never moves as a whole. Skip the wallpaper under a fully opaque
    // frame, including a blend of two pre-shaded images. Observe only the boundary.
    val opaque by remember {
        derivedStateOf { visible?.shaded == true && (previous?.shaded == true || amount.value == 1f) }
    }
    if (home && (!motion || LocalTvBrowsing.current) && LocalFront.current && opaque) {
        val covered = LocalWallpaperCovered.current
        DisposableEffect(covered) {
            covered?.value = true
            onDispose { covered?.value = false }
        }
    }
    // Transparent while unresolved. The selected local scene stays anchored
    // under this layer, even if the display size or page changes.
    Box(modifier.drawWithCache {
        val scene = if (phone) Brush.horizontalGradient(listOf(Color(0x4D05060A), Color.Transparent)) else sceneShade()
        val portrait = if (phone) scene else Brush.horizontalGradient(0f to Night, .325f to Night,
            .47f to Color(0xB308090D), .65f to Color.Transparent)
        val lower = if (phone) Brush.verticalGradient(0f to Color(0x5E08090C), .2f to Color.Transparent,
            .39f to Color(0x9A08090C), .63f to Night) else lowerShade(detail)
        onDrawBehind {
            val a = previous
            val b = visible
            if (a == null && b == null) return@onDrawBehind
            val t = amount.value
            val sameMask = a != null && b != null && !a.shaded && !b.shaded &&
                (a.portraitFocus == null) == (b.portraitFocus == null)
            if (a != null) {
                val opacity = if (b == null) 1f - t else 1f
                photo(a, opacity, 1f)
                if (!a.shaded && !sameMask) {
                    drawRect(if (a.portraitFocus != null) portrait else scene, alpha = opacity)
                    drawRect(lower, alpha = opacity)
                }
            }
            if (b != null) photo(b, t, if (home) 1f else 1f + (1f - t) * .032f)
            if (b != null && !b.shaded) {
                val opacity = if (sameMask) 1f else t
                drawRect(if (b.portraitFocus != null) portrait else scene, alpha = opacity)
                drawRect(lower, alpha = opacity)
            }
        }
    })
}

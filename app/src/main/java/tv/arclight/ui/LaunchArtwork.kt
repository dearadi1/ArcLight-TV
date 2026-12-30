package tv.arclight.ui

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.roundToInt
import tv.arclight.R

/** Owned by one activity launch. Never start again on a resume or tab change. */
internal class LaunchIntro {
    var active by mutableStateOf(false)
    var prepareHome by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var target by mutableStateOf(Rect.Zero)
    var pose by mutableStateOf(LaunchPose())
    val homeAlpha by derivedStateOf { if (playing) 1f - pose.veil else 1f }
    val homeVisible by derivedStateOf { !playing || pose.veil < 1f }
    private var skipping = KeyEvent.KEYCODE_UNKNOWN

    fun intercept(event: KeyEvent): Boolean {
        val key = event.keyCode
        if (key == skipping && key != KeyEvent.KEYCODE_UNKNOWN) {
            if (event.action == KeyEvent.ACTION_UP) {
                skipping = KeyEvent.KEYCODE_UNKNOWN
                return true
            }
            if (event.repeatCount > 0) return true
            skipping = KeyEvent.KEYCODE_UNKNOWN
        }
        if (!active) return false
        // When leaving touch mode Android can consume a directional DOWN for
        // focus acquisition and deliver only its UP to the activity.
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled &&
            key in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) {
            active = false
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        when (key) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_TV_CONTENTS_MENU, KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU -> {
                // A held launcher key can arrive here as repeats without its
                // original down event. Only a fresh press is a request to skip.
                if (event.repeatCount != 0) return true
                // Consume the matching release as well. Skipping must not play
                // the auto-focused movie or open its long-press menu.
                skipping = key
                active = false
                return true
            }
        }
        return false
    }
}

internal fun launchGlint(t: Float): Offset {
    val u = t.part(88f, 696f)
    val v = 1f - u
    return Offset(
        6f * v*v*v + 90f * v*v*u + 192f * v*u*u + 96f * u*u*u,
        86f * v*v*v + 186f * v*v*u + 144f * v*u*u + 44f * u*u*u
    )
}

private data class LogoPart(val path: Path, val paint: Brush, val offset: Offset)

/** The same paths and gradients as the navigation mark, at native canvas
 * resolution throughout the reveal. Only the group translations are non-zero. */
private fun ImageVector.strokes(): List<LogoPart> = buildList {
    fun read(group: VectorGroup, parent: Offset) {
        val at = parent + Offset(group.translationX, group.translationY)
        for (node in group) when (node) {
            is VectorGroup -> read(node, at)
            is VectorPath -> add(LogoPart(node.pathData.toPath(), node.fill ?: SolidColor(Color.White), at))
        }
    }
    read(root, Offset.Zero)
}

/** Rasterise just the logo once. The trail reuses this small texture on every
 * supported Android version. The surrounding screen never gets blurred. */
@Composable
private fun rememberFlightImage(strokes: List<LogoPart>, viewport: Size): ImageBitmap? {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val width = launchWidth(viewport).roundToInt()
    return remember(strokes, width, density, direction) {
        if (width < 1) return@remember null
        val height = ceil(width / 3.1f).toInt()
        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(density, direction, androidx.compose.ui.graphics.Canvas(image),
            Size(width.toFloat(), height.toFloat())) {
            scale(width / 310f, height / 100f, Offset.Zero) {
                for (part in strokes) translate(part.offset.x, part.offset.y) {
                    drawPath(part.path, part.paint)
                }
            }
        }
        image.prepareToDraw()
        image
    }
}

private const val EXPOSURE_SAMPLES = 18

private fun DrawScope.drawFlight(image: ImageBitmap, pose: LaunchPose) {
    // Rotate the axes, stretch along the flight path and undo the rotation.
    // The moving layer already owns the translation and the uniform scale.
    withTransform({
        rotate(pose.heading, center)
        scale(pose.along, pose.across, center)
        rotate(-pose.heading, center)
    }) {
        val origin = center - Offset(image.width * .5f, image.height * .5f)
        val exposure = .54f * pose.speed
        drawImage(image, origin, alpha = 1f - exposure)
        // The decreasing weights add up to the light taken from the sharp
        // image. Convert screen distance back through the two applied scales.
        val step = pose.trail / (pose.scale * pose.along * EXPOSURE_SAMPLES)
        val weight = exposure * 2f / (EXPOSURE_SAMPLES * (EXPOSURE_SAMPLES + 1))
        for (i in 1..EXPOSURE_SAMPLES) {
            val alpha = weight * (EXPOSURE_SAMPLES + 1 - i)
            if (alpha < .5f / 255f) break
            drawImage(image, origin + step * i.toFloat(), alpha = alpha, blendMode = BlendMode.Plus)
        }
    }
}

private fun DrawScope.drawLaunchLight(logo: Painter, light: Painter, time: Float) {
    val blend = time.part(-INTRO_BLEND_MS.toFloat(), 0f)
    if (blend < 1f) {
        val bounds = logo.intrinsicSize
        translate(center.x - bounds.width / 2, center.y - bounds.height / 2) {
            with(logo) { draw(bounds, alpha = 1f - blend) }
        }
    }
    if (blend == 0f) return
    val disappear = time.part(0f, 224f)
    val side = 288.dp.toPx()
    scale(1f - .16f * disappear, center) {
        translate(center.x - side / 2f, center.y - side / 2f) {
            with(light) { draw(Size(side, side), alpha = blend * (1f - disappear)) }
        }
    }
}

@Composable
internal fun LaunchArtwork(intro: LaunchIntro, modifier: Modifier) {
    val vector = ImageVector.vectorResource(R.drawable.wordmark)
    val logo = painterResource(R.drawable.wordmark)
    val seed = painterResource(R.drawable.launch_light)
    val strokes = remember(vector) { vector.strokes() }
    val timeline = remember(intro) { LaunchTimeline() }
    var viewport by remember { mutableStateOf(Size.Zero) }
    val flightImage = rememberFlightImage(strokes, viewport)
    val target = intro.target
    val path by rememberUpdatedState(remember(viewport, target) {
        if (viewport.isEmpty() || target.isEmpty) null else LaunchPath(viewport, target)
    })
    var revealMs by remember(intro) { mutableFloatStateOf(timeline.revealMs) }
    val focused = LocalWindowInfo.current.isWindowFocused
    DisposableEffect(intro) { onDispose { intro.active = false } }
    val halo = remember { Brush.radialGradient(listOf(Color(0x482771AE), Color(0x152A538F), Color.Transparent),
        center = Offset(0f, 0f), radius = 235f) }
    val light = remember { Brush.radialGradient(listOf(Color.White, Color(0xA786DBFF),
        Color(0x265174FE), Color.Transparent), center = Offset.Zero, radius = 19f) }
    val ready = path != null && flightImage != null
    LaunchedEffect(intro, intro.prepareHome, ready, focused) {
        if (!intro.prepareHome || !focused) return@LaunchedEffect
        if (!ready) {
            // 极小窗口无法测出落点时直接交还首页，不能一直盖住操作界面。
            delay(2_000L)
            intro.active = false
            return@LaunchedEffect
        }
        // 给首屏焦点、卡片和图片队列一次完整的绘制机会，等待时间不推进星光。
        if (!intro.playing) {
            repeat(2) { withFrameNanos { } }
            intro.playing = true
        }
        timeline.resume()
        while (!timeline.finished) {
            withFrameNanos { time ->
                val route = path
                timeline.frame(time, route)
                revealMs = timeline.revealMs
                if (timeline.moving && route != null) intro.pose = route.pose(timeline.travel)
            }
        }
        // Show the exact target once before the real navigation mark takes over.
        withFrameNanos { }
        intro.active = false
    }
    Box(modifier.onSizeChanged { viewport = it.toSize() }.drawBehind {
        if (!intro.playing) drawRect(Night)
    }
        .pointerInput(intro) { detectTapGestures { intro.active = false } }) {
        // At rest the original vector stays sharp, including the hand-off
        // from the moving artwork to the real navigation bar.
        Canvas(Modifier.matchParentSize().graphicsLayer {
            val at = intro.pose
            translationX = at.translation.x
            translationY = at.translation.y
            scaleX = at.scale
            scaleY = at.scale
        }) {
            val pose = intro.pose
            if (pose.speed > 0f && flightImage != null) {
                drawFlight(flightImage, pose)
                return@Canvas
            }
            val t = revealMs
            if (t < 224f) drawLaunchLight(logo, seed, t)
            if (t < 0f) return@Canvas
            withTransform({
                translate(center.x, center.y)
                val factor = launchWidth(size) / 310f
                scale(factor, factor, Offset.Zero)
            }) {
                scale(1f, .52f, Offset.Zero) {
                    drawCircle(halo, 235f, Offset.Zero, t.part(0f, 560f) * (1f - t.part(728f, 896f)))
                }
                translate(-155f, -50f) {
                    fun render(index: Int, alpha: Float, lift: Float = 0f) {
                        if (alpha <= 0f) return
                        val part = strokes[index]
                        translate(part.offset.x, part.offset.y + lift) { drawPath(part.path, part.paint, alpha) }
                    }
                    // Blue beams rise from a common baseline and the glint follows
                    // the leading cubic curve of the white ribbon in wordmark.xml.
                    for (index in 0..1) {
                        val reveal = t.part(32f + 102f * index, 464f + 99f * index)
                        scale(1f, .62f + .38f * reveal, Offset(30f, 86f)) { render(index, reveal) }
                    }
                    val (x, y) = launchGlint(t)
                    clipRect(0f, 0f, x, 100f) { render(2, 1f) }
                    val glow = t.part(82f, 240f) * (1f - t.part(550f, 712f))
                    if (glow > 0f) translate(x, y) {
                        drawCircle(light, 19f, Offset.Zero, glow)
                        drawCircle(Color.White, 1.65f, Offset.Zero, glow)
                    }
                    // A short stagger separates the two characters. The star in
                    // 光 is part of the glyph, even after its light has faded.
                    for (index in 3..4) {
                        val start = 278f + (index - 3) * 152f
                        val reveal = t.part(start, start + 410f)
                        render(index, reveal, 3f * (1f - reveal))
                    }
                    val star = t.part(634f, 760f) * (1f - t.part(760f, 896f))
                    if (star > 0f) translate(293f, 17f) {
                        scale(3.5f, .115f, Offset.Zero) { drawCircle(light, 19f, Offset.Zero, star) }
                        drawCircle(light, 19f, Offset.Zero, .78f * star)
                        drawLine(Color.White, Offset(-30f * star, 0f), Offset(32f * star, 0f), .64f, alpha = star)
                    }
                }
            }
        }
    }
}

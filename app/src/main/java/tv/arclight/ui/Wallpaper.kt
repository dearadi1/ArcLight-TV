package tv.arclight.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import tv.arclight.ArcLightApp
import tv.arclight.R
import tv.arclight.data.artSize
import tv.arclight.data.Wallpaper
import java.io.File

internal val LocalDeviceWallpaper = staticCompositionLocalOf<File?> { null }

private class Scene(val name: String, @DrawableRes val wide: Int, @DrawableRes val thumb: Int)

private val scenes = mapOf(
    Wallpaper.CINEMA to Scene("放映厅", R.drawable.topic_cinema, R.drawable.thumb_cinema),
    Wallpaper.ORBIT to Scene("星际晨光", R.drawable.topic_orbit, R.drawable.thumb_orbit),
    Wallpaper.FOREST to Scene("林间列车", R.drawable.topic_forest, R.drawable.thumb_forest),
    Wallpaper.DAWN to Scene("山间云海", R.drawable.topic_dawn, R.drawable.thumb_dawn),
    Wallpaper.RAIN to Scene("雨夜窗边", R.drawable.topic_rain, R.drawable.thumb_rain),
    Wallpaper.DEVICE to Scene("从设备选择", R.drawable.topic_cinema, R.drawable.thumb_cinema),
)

internal fun sceneShade() = Brush.horizontalGradient(
    0f to Color(0xDE05060A), .235f to Color(0xBD05060A), .46f to Color(0x8005060A),
    .63f to Color(0x1905060A), .82f to Color.Transparent,
)

internal fun lowerShade(detail: Boolean = false) = Brush.verticalGradient(
    0f to Color(0x9E050609), .17f to Color(0x21050609), .32f to Color.Transparent,
    .44f to Color(0x0A08090C), (if (detail) .54f else .60f) to Color(0x7008090C),
    (if (detail) .73f else .814f) to Color(0xF508090C), 1f to Night,
)

/** Lives below page transitions. A synchronous local thumbnail has exactly the
 * same composition while Coil decodes the selected wide resource off thread. */
@Composable
internal fun WallpaperSurface(wallpaper: Wallpaper, modifier: Modifier = Modifier) {
    val scene = scenes.getValue(wallpaper)
    val thumb = painterResource(scene.thumb)
    val model = if (wallpaper == Wallpaper.DEVICE) LocalDeviceWallpaper.current ?: scene.wide else scene.wide
    val layout = LocalLayout.current
    val portrait = layout.height > layout.width
    val context = LocalContext.current
    // An asynchronously discovered physical display mode must never replace the
    // wallpaper bitmap underneath an in-flight poster. Only the actual window matters.
    val window = LocalWindowInfo.current.containerSize
    val request = remember(context, model, window) {
        val profile = (context.applicationContext as ArcLightApp).profile
        val size = artSize(0, 0, window.width, window.height)?.let(profile::artwork)
        if (size == null || !profile.limited) model
        else ImageRequest.Builder(context).data(model)
            .size(if (window.height > window.width) size.height else size.width,
                if (window.height > window.width) size.width else size.height)
            .scale(Scale.FIT).precision(Precision.EXACT).build()
    }
    AsyncImage(request, null, modifier.drawWithCache {
        val side = if (portrait) Brush.horizontalGradient(listOf(Color(0x5105060A), Color.Transparent)) else sceneShade()
        val bottom = if (portrait) Brush.verticalGradient(0f to Color(0x8E050609), .17f to Color.Transparent,
            .30f to Color(0x2F08090C), .49f to Color(0xBC08090C), .78f to Night) else lowerShade()
        onDrawWithContent {
            drawContent()
            drawRect(side)
            drawRect(bottom)
        }
    }, placeholder = thumb, error = thumb, contentScale = ContentScale.Crop)
}

@Composable
private fun SceneThumbnail(item: Wallpaper, modifier: Modifier) {
    val thumb = painterResource(scenes.getValue(item).thumb)
    if (item == Wallpaper.DEVICE) AsyncImage(LocalDeviceWallpaper.current, null, modifier,
        placeholder = thumb, error = thumb, contentScale = ContentScale.Crop)
    else Image(thumb, null, modifier, contentScale = ContentScale.Crop)
}

@Composable
internal fun WallpaperSetting(wallpaper: Wallpaper, open: () -> Unit) {
    val scene = scenes.getValue(wallpaper)
    Tile(Modifier.fillMaxWidth(), 13.dp, Color(0xFF222329), Ink, outline = false, zoom = 1.025f,
        click = open) { focused ->
        val color = if (focused) OnLight else Ink
        Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Label("默认背景", 15, color, true, modifier = Modifier.weight(1f))
            SceneThumbnail(wallpaper, Modifier.size(52.dp, 29.dp).clip(RoundedCornerShape(5.dp)))
            Label(if (wallpaper == Wallpaper.DEVICE) "设备图片" else scene.name, 13, if (focused) OnLight else Secondary)
            Symbol(Mark.CHEVRON, color, 14.dp)
        }
    }
}

/** Focus is a reversible preview. Back leaves the preference untouched. */
@Composable
internal fun WallpaperPicker(current: Wallpaper, close: () -> Unit, choose: (Wallpaper) -> Unit) {
    Dialog(onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        RemoteInput()
        CompositionLocalProvider(LocalAutoFocus provides true) {
            val initial = rememberInitialFocus()
            val layout = LocalLayout.current
            val stacked = layout.portrait || layout.narrow && !layout.short
            val spacing = if (layout.compact) 10.dp else 15.dp
            var preview by remember { mutableStateOf(current) }
            val motion = LocalMotion.current
            Box(Modifier.fillMaxSize().background(Night)) {
                Crossfade(preview, Modifier.matchParentSize(), animationSpec = tween(if (motion) 235 else 0),
                    label = "wallpaper preview") { image ->
                    val target = if (image == Wallpaper.DEVICE && LocalDeviceWallpaper.current == null) current else image
                    WallpaperSurface(target, Modifier.fillMaxSize())
                }
                Column(Modifier.align(Alignment.BottomStart).safeDrawingPadding()
                    .padding(horizontal = Edge).padding(bottom = if (layout.compact) 20.dp else 40.dp)
                    .widthIn(max = if (stacked) 610.dp else 1250.dp).fillMaxWidth()) {
                    Label("默认背景", 15, Secondary, true)
                    Label(scenes.getValue(preview).name, if (layout.short) 23 else 34, bold = true)
                    for (group in scenes.entries.chunked(if (stacked) 3 else 6)) {
                        Spacer(Modifier.height(spacing))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                            for ((item, scene) in group) {
                                val applied = item == current
                                Tile(Modifier.weight(1f).aspectRatio(if (stacked) 1.25f else 16f / 9).focusAt(initial, applied)
                                    .onFocusChanged { if (it.isFocused) preview = item }
                                    .semantics { contentDescription = scene.name; selected = applied },
                                    radius = 12.dp, zoom = 1.055f, click = { choose(item) }) {
                                    if (item != Wallpaper.DEVICE || applied) SceneThumbnail(item, Modifier.matchParentSize())
                                    if (item == Wallpaper.DEVICE) {
                                        Box(Modifier.matchParentSize().glass(12.dp, GlassCardFill), Alignment.Center) {
                                            Symbol(Mark.FOLDER, Ink, 30.dp)
                                        }
                                    }
                                    if (applied) {
                                        Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(22.dp)
                                            .background(Ink, Pill), Alignment.Center) {
                                            Symbol(Mark.CHECK, OnLight, 15.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

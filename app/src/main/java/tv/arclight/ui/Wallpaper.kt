package tv.arclight.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntSize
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
import tv.arclight.data.Settings
import tv.arclight.data.Wallpaper
import java.io.File

internal val LocalDeviceWallpaper = staticCompositionLocalOf<File?> { null }

internal enum class WallpaperFormat { TALL, TABLET, WIDE, SCOPE }

// Select by the edge-to-edge window (including cutouts), not orientation or device model.
internal fun wallpaperFormat(width: Int, height: Int): WallpaperFormat {
    if (width <= 0 || height <= 0) return WallpaperFormat.WIDE
    val ratio = width.toFloat() / height
    return when {
        ratio < .68f -> WallpaperFormat.TALL
        ratio < 1.5f -> WallpaperFormat.TABLET
        ratio < 2f -> WallpaperFormat.WIDE
        else -> WallpaperFormat.SCOPE
    }
}

internal data class SceneImage(@DrawableRes val full: Int, @DrawableRes val thumb: Int)

private data class Scene(
    val name: String, val wide: SceneImage, val tall: SceneImage, val tablet: SceneImage, val scope: SceneImage,
)

internal fun Wallpaper.sceneImage(window: IntSize): SceneImage {
    val scene = scenes.getValue(this)
    return when (wallpaperFormat(window.width, window.height)) {
        WallpaperFormat.TALL -> scene.tall
        WallpaperFormat.TABLET -> scene.tablet
        WallpaperFormat.WIDE -> scene.wide
        WallpaperFormat.SCOPE -> scene.scope
    }
}

private val cinema = Scene("放映厅",
    SceneImage(R.drawable.topic_cinema, R.drawable.thumb_cinema),
    SceneImage(R.drawable.topic_cinema_tall, R.drawable.thumb_cinema_tall),
    SceneImage(R.drawable.topic_cinema_tablet, R.drawable.thumb_cinema_tablet),
    SceneImage(R.drawable.topic_cinema_scope, R.drawable.thumb_cinema_scope),
)
private val orbit = Scene("星际晨光",
    SceneImage(R.drawable.topic_orbit, R.drawable.thumb_orbit),
    SceneImage(R.drawable.topic_orbit_tall, R.drawable.thumb_orbit_tall),
    SceneImage(R.drawable.topic_orbit_tablet, R.drawable.thumb_orbit_tablet),
    SceneImage(R.drawable.topic_orbit_scope, R.drawable.thumb_orbit_scope),
)
private val forest = Scene("林间列车",
    SceneImage(R.drawable.topic_forest, R.drawable.thumb_forest),
    SceneImage(R.drawable.topic_forest_tall, R.drawable.thumb_forest_tall),
    SceneImage(R.drawable.topic_forest_tablet, R.drawable.thumb_forest_tablet),
    SceneImage(R.drawable.topic_forest_scope, R.drawable.thumb_forest_scope),
)
private val dawn = Scene("山间云海",
    SceneImage(R.drawable.topic_dawn, R.drawable.thumb_dawn),
    SceneImage(R.drawable.topic_dawn_tall, R.drawable.thumb_dawn_tall),
    SceneImage(R.drawable.topic_dawn_tablet, R.drawable.thumb_dawn_tablet),
    SceneImage(R.drawable.topic_dawn_scope, R.drawable.thumb_dawn_scope),
)
private val rain = Scene("雨夜窗边",
    SceneImage(R.drawable.topic_rain, R.drawable.thumb_rain),
    SceneImage(R.drawable.topic_rain_tall, R.drawable.thumb_rain_tall),
    SceneImage(R.drawable.topic_rain_tablet, R.drawable.thumb_rain_tablet),
    SceneImage(R.drawable.topic_rain_scope, R.drawable.thumb_rain_scope),
)

private val scenes = mapOf(
    Wallpaper.CINEMA to cinema,
    Wallpaper.ORBIT to orbit,
    Wallpaper.FOREST to forest,
    Wallpaper.DAWN to dawn,
    Wallpaper.RAIN to rain,
    Wallpaper.DEVICE to cinema.copy(name = "从设备选择"),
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
 * same composition while Coil decodes just the current variant off thread. */
@Composable
internal fun WallpaperSurface(wallpaper: Wallpaper, modifier: Modifier = Modifier) {
    // An asynchronously discovered physical display mode must never replace the
    // wallpaper bitmap underneath an in-flight poster. Only the actual window matters.
    val window = LocalWindowInfo.current.containerSize
    val image = wallpaper.sceneImage(window)
    val thumb = painterResource(image.thumb)
    val model = if (wallpaper == Wallpaper.DEVICE) LocalDeviceWallpaper.current ?: image.full else image.full
    val layout = LocalLayout.current
    val portrait = layout.height > layout.width
    val context = LocalContext.current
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
    }, placeholder = thumb, error = thumb, contentScale = ContentScale.Crop,
        alignment = if (wallpaper == Wallpaper.DEVICE) Alignment.Center else BiasAlignment(.38f, -.35f))
}

@Composable
private fun SceneThumbnail(item: Wallpaper, modifier: Modifier) {
    val thumb = painterResource(item.sceneImage(LocalWindowInfo.current.containerSize).thumb)
    if (item == Wallpaper.DEVICE) AsyncImage(LocalDeviceWallpaper.current, null, modifier,
        placeholder = thumb, error = thumb, contentScale = ContentScale.Crop)
    else Image(thumb, null, modifier, alignment = BiasAlignment(.38f, -.45f), contentScale = ContentScale.Crop)
}

@Composable
internal fun WallpaperSetting(wallpaper: Wallpaper, open: () -> Unit) {
    val scene = scenes.getValue(wallpaper)
    SettingTile(Modifier, open) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Label("默认背景", size = 15, color = Ink, bold = true, modifier = Modifier.weight(1f))
            SceneThumbnail(wallpaper, Modifier.size(52.dp, 29.dp).clip(RoundedCornerShape(5.dp)))
            Label(if (wallpaper == Wallpaper.DEVICE) "设备图片" else scene.name, size = 13, color = Secondary)
            Symbol(Mark.CHEVRON, Ink, 14.dp)
        }
    }
}

private data class WallpaperOption(val theme: Wallpaper, val file: String = "") {
    val add get() = theme == Wallpaper.DEVICE && file.isEmpty()
}

@Composable
private fun WallpaperCard(
    image: WallpaperOption, label: String, applied: Boolean, deleting: Boolean,
    modifier: Modifier, focus: () -> Unit, select: () -> Unit,
) {
    Tile(modifier.onFocusChanged { if (it.isFocused) focus() }
        .semantics { contentDescription = if (deleting) "删除$label" else label; selected = applied },
        radius = 12.dp, zoom = 1.055f, click = select) {
        if (image.add) {
            Box(Modifier.matchParentSize().glass(12.dp, GlassCardFill), Alignment.Center) {
                Symbol(Mark.FOLDER, Ink, 30.dp)
            }
        } else {
            val files = (LocalContext.current.applicationContext as ArcLightApp).wallpaper
            CompositionLocalProvider(LocalDeviceWallpaper provides files.file(image.file)) {
                SceneThumbnail(image.theme, Modifier.matchParentSize())
            }
        }
        if (applied || deleting) {
            Box(Modifier.align(Alignment.BottomEnd).padding(7.dp).size(23.dp)
                .background(if (deleting) Color(0xE7AE2C40) else Ink, Pill), Alignment.Center) {
                if (deleting) Symbol(Mark.TRASH, Ink, 14.dp) else Symbol(Mark.CHECK, OnLight, 15.dp)
            }
        }
    }
}

/** Focus is a reversible preview. Back leaves the preference untouched. */
@Composable
internal fun WallpaperPicker(
    settings: Settings, close: () -> Unit, remove: (String) -> Unit, choose: (Wallpaper, String) -> Unit,
) {
    val focusOnOpen = directionalInput()
    val current = WallpaperOption(settings.wallpaper, settings.wallpaperFile)
    val photos = remember(settings.wallpaperFiles) { settings.wallpaperFiles.reversed() }
    var managing by remember(photos.isEmpty()) { mutableStateOf(false) }
    var pending by remember(photos) { mutableStateOf<String?>(null) }
    val back = { if (managing) managing = false else close() }
    Dialog(onDismissRequest = back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        RemoteInput(force = focusOnOpen)
        if (pending == null) BindPhoneKeys(dismiss = back)
        CompositionLocalProvider(LocalAutoFocus provides true) {
            val initial = rememberInitialFocus(current, photos)
            val layout = LocalLayout.current
            val stacked = layout.portrait || layout.narrow && !layout.short
            val spacing = if (layout.compact) 10.dp else 15.dp
            var preview by remember(current, photos) { mutableStateOf(current) }
            val motion = LocalMotion.current
            val files = (LocalContext.current.applicationContext as ArcLightApp).wallpaper
            Box(Modifier.fillMaxSize().background(Night)) {
                Crossfade(if (preview.add) current else preview, Modifier.matchParentSize(),
                    animationSpec = tween(if (motion) 235 else 0), label = "wallpaper preview") { image ->
                    CompositionLocalProvider(LocalDeviceWallpaper provides files.file(image.file)) {
                        WallpaperSurface(image.theme, Modifier.fillMaxSize())
                    }
                }
                Column(Modifier.align(Alignment.BottomStart).safeDrawingPadding()
                    .widthIn(max = if (stacked) 610.dp else 1250.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Edge, vertical = if (layout.compact) 14.dp else 30.dp)) {
                    val caption = if (preview.file.isEmpty()) scenes.getValue(preview.theme).name
                        else "自选背景 ${photos.size - photos.indexOf(preview.file)}"
                    if (!layout.short) Label("默认背景", size = 15, color = Secondary, bold = true)
                    Label(caption, size = if (layout.short) 23 else 34, bold = true)
                    for (group in scenes.entries.chunked(if (stacked) 3 else 6)) {
                        Spacer(Modifier.height(spacing))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                            for ((item, scene) in group) {
                                val image = WallpaperOption(item)
                                WallpaperCard(image, scene.name, image == current, false,
                                    Modifier.weight(1f).aspectRatio(if (stacked) 1.25f else 16f / 9)
                                        .focusAt(initial, image == current),
                                    { preview = image }) { choose(item, "") }
                            }
                        }
                    }
                    if (photos.isNotEmpty()) {
                        val manager = remember { FocusRequester() }
                        var lastPhoto by remember(current, photos) { mutableStateOf(FocusRequester.Default) }
                        Spacer(Modifier.height(spacing))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Label(if (managing) "选择要删除的背景" else "我的背景  ·  ${photos.size}",
                                size = 15, color = Ink, bold = true, modifier = Modifier.weight(1f))
                            Action(if (managing) "完成" else "管理图片", small = true, chosen = managing,
                                modifier = Modifier.focusRequester(manager).focusProperties { down = lastPhoto }) {
                                managing = !managing
                            }
                        }
                        key(photos, current) {
                            val start = photos.indexOf(current.file).coerceAtLeast(0)
                            LazyRow(state = rememberLazyListState(start), contentPadding = PaddingValues(7.dp),
                                horizontalArrangement = Arrangement.spacedBy(spacing)) {
                                itemsIndexed(photos, key = { _, file -> file }) { index, file ->
                                    val image = WallpaperOption(Wallpaper.DEVICE, file)
                                    val focus = remember { FocusRequester() }
                                    WallpaperCard(image, "自选背景 ${photos.size - index}", image == current, managing,
                                        Modifier.width(if (layout.compact) 118.dp else 160.dp)
                                            .aspectRatio(16f / 9).focusAt(initial, image == current)
                                            .focusRequester(focus).focusProperties { up = manager },
                                        { preview = image; lastPhoto = focus }) {
                                        if (managing) pending = file else choose(image.theme, file)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            pending?.let { file ->
                val fallback = if (file == current.file) "当前背景会切回「放映厅」。" else ""
                Confirm("删除自选背景？", "${fallback}只删除弧光保存的副本，原图不受影响。", "删除", { pending = null }) {
                    remove(file)
                }
            }
        }
    }
}

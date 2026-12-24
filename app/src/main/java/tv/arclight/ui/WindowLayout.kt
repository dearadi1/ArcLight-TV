package tv.arclight.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.PowerManager
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/** The width of a phone in landscape can be close to a TV's, but its height is often just 320 dp. */
internal data class WindowLayout(val width: Dp, val height: Dp) {
    val narrow = width < 600.dp
    val short = height < 480.dp
    val portrait = height > width && !short
    val compact = narrow || short || portrait || width < 760.dp
    val edge = when {
        narrow -> 16.dp
        compact -> 22.dp
        else -> 46.dp
    }
    val header = when {
        portrait -> if (height < 600.dp) 52.dp else 56.dp
        short -> 60.dp
        else -> 83.dp
    }
    val bottomBar = if (!portrait) 0.dp else if (height < 600.dp) 76.dp else 88.dp
    val tabWidth = ((width - edge * 2 - 47.dp) / 5).coerceIn(36.dp, 51.dp)
    val contentWidth = (width - edge * 2).coerceAtLeast(0.dp)
    val headerQr = if (portrait) contentWidth >= 248.dp else width >= 615.dp
    // Reserve both sides of the centered transport, including queue and sleep controls.
    val splitControls = contentWidth < 722.dp
    val stackedOptions = contentWidth < 422.dp && height >= 420.dp
    val controlGap = if (contentWidth < 764.dp) 4.dp else 9.dp
    val transportHeight = if (splitControls) 56.dp else 58.dp
    val optionsHeight = if (stackedOptions) 96.dp else if (splitControls) 50.dp else 0.dp
    val controlsPadding = if (short) 10.dp else 22.dp
    val pauseCodeSize = minOf((height * .23f).coerceIn(96.dp, 168.dp), width * .30f,
        (contentWidth / 2 - 16.dp).coerceAtLeast(0.dp))
    // Keep space for the poster, title and quality badge. Narrow portrait screens stack the code above them.
    val codeBesideTitle = short || contentWidth >= pauseCodeSize + 268.dp
    val pauseCodeInset = controlsPadding + transportHeight + optionsHeight + 8.dp + 31.dp + 9.dp
    val posters = ((contentWidth.value + 4) / 140).toInt().coerceIn(1, 10)
    val folders = (contentWidth.value / 340).toInt().coerceIn(1, 4)
    val smallCards = short || portrait && height < 600.dp
    val cardWidth = if (smallCards) 84.dp else 111.dp
    val cardHeight = if (smallCards) 110.dp else 145.dp
    val shelfHeight = if (smallCards) 150.dp else 201.dp
    val shelfViewport = (height - 350.dp).coerceIn(shelfHeight, shelfHeight * 2)
    val heroHeight = (height * .51f).coerceIn(240.dp, 540.dp)
    val detailHeight = when {
        short -> (height - 180.dp).coerceIn(98.dp, 195.dp)
        portrait -> (height * .54f).coerceIn(246.dp, 560.dp)
        else -> 272.dp
    }
    // Place the moving picture between the 50 dp header and the title. A very
    // tall screen shares spare space above and below the picture.
    private val previewRoom = (detailHeight - if (smallCards) 125.dp else 172.dp).coerceAtLeast(1.dp)
    val previewHeight = minOf(width * (9f / 16f), previewRoom)
    val previewTop = 50.dp + (previewRoom - previewHeight) / 2
    // Reserve the action row, its top gap and the space below it even on a 320 × 480 phone.
    val featureHeight = if (portrait) (heroHeight - header - 46.dp - 15.dp - 24.dp).coerceIn(0.dp, 160.dp)
        else (height - header - shelfViewport - if (short) 14.dp else 29.dp)
            .coerceIn(0.dp, if (short) 112.dp else 160.dp)
}

internal val LocalLayout = staticCompositionLocalOf { WindowLayout(960.dp, 540.dp) }
internal val LocalRichMotion = staticCompositionLocalOf { false }

@Composable
internal fun phoneMotion(enabled: Boolean): Boolean {
    val config = LocalConfiguration.current
    if (!enabled || config.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH ||
        config.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION) return false
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var saving by remember(power) { mutableStateOf(power.isPowerSaveMode) }
    DisposableEffect(context, power) {
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { saving = power.isPowerSaveMode }
        }
        ContextCompat.registerReceiver(context, listener, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(listener) }
    }
    return !saving
}

/** Size classes stay stable when the IME opens. Compose applies safeDrawing only to the
 * foreground controls, leaving video, posters and wallpaper edge to edge. */
@Composable
internal fun windowLayout(): WindowLayout {
    val size = LocalWindowInfo.current.containerSize
    val cutout = WindowInsets.displayCutout
    val direction = LocalLayoutDirection.current
    return with(LocalDensity.current) {
        WindowLayout(
            (size.width - cutout.getLeft(this, direction) - cutout.getRight(this, direction)).coerceAtLeast(0).toDp(),
            (size.height - cutout.getTop(this) - cutout.getBottom(this)).coerceAtLeast(0).toDp(),
        )
    }
}

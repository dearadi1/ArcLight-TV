package tv.arclight.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import tv.arclight.data.Bookmark

private val PosterShade = Brush.verticalGradient(0f to Color.Transparent,
    .55f to Color.Transparent, .91f to Color(0xD0000105), 1f to Color(0xEB000105))

internal data class PosterProgress(val episode: String, val time: String, val fraction: Float?)

internal fun Bookmark.posterProgress(): PosterProgress? {
    if (position <= 0) return null
    if (isFinished()) return PosterProgress(label, "已看完", null)
    return PosterProgress(label, duration(position), if (duration > 0) position.toFloat() / duration else null)
}

/** Home shelves and the library grid size the tile independently but share the same overlay. */
@Composable
internal fun PosterCard(
    title: String, mark: Bookmark?, modifier: Modifier, options: () -> List<CardOption>, click: () -> Unit,
    cacheCard: Boolean = false, artwork: @Composable BoxScope.(picture: Modifier, focused: Boolean) -> Unit,
) {
    Tile(modifier, radius = 10.dp, zoom = 1.065f, cacheCard = cacheCard, options = options, click = click) { focused ->
        val picture = if (!LocalMotion.current || LocalTvBrowsing.current) Modifier.matchParentSize() else {
            val travel = LocalTravel.current
            val quick = remember(focused) { travel.rapid() }
            val depth = animateFloatAsState(if (focused) 1.046f else 1f,
                if (quick) snap() else spring(.82f, 245f), label = "art depth")
            Modifier.matchParentSize().graphicsLayer { scaleX = depth.value; scaleY = depth.value }
        }
        artwork(picture, focused)
        Box(Modifier.matchParentSize().background(PosterShade))
        val progress = remember(mark) { mark?.posterProgress() }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(8.dp)) {
            Label(title, size = if (LocalLayout.current.smallCards || title.length == 7) 13 else 14, color = Color.White,
                bold = true,
                lines = if (progress == null) 2 else 1)
            if (progress != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (progress.episode.isNotBlank()) {
                        Label(progress.episode, size = 12, color = Secondary, modifier = Modifier.weight(1f, fill = false))
                        Label("  ·  ", size = 12, color = Secondary)
                    }
                    Label(progress.time, size = 12, color = Secondary)
                }
                progress.fraction?.let { fraction ->
                    Spacer(Modifier.height(5.dp))
                    Progress(fraction, Modifier.height(3.dp).progressSemantics(fraction))
                }
            }
        }
    }
}

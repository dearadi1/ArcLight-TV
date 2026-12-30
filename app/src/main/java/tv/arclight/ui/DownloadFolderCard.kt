package tv.arclight.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.offline.Download
import tv.arclight.download.DownloadFolder
import tv.arclight.download.SavedItem

private val colors = listOf(
    Color(0xFF6AC4FF), Color(0xFFB59AFF), Color(0xFF62D7CA),
    Color(0xFFFFAC75), Color(0xFF8CA8FF), Color(0xFFFF95B9),
)

/** Local fallback for the folder when no poster is available. */
@Composable
private fun FolderArt(tint: Color, focused: Boolean) {
    val motion = LocalMotion.current
    val lift = animateFloatAsState(if (focused && motion) 1f else 0f,
        if (motion) spring(.76f, 355f) else snap(), label = "folder sheets")
    val back = remember {
        Path().apply {
            moveTo(4f, 17f)
            quadraticTo(4f, 9f, 12f, 9f)
            lineTo(32f, 9f)
            cubicTo(40f, 9f, 40f, 18f, 48f, 18f)
            lineTo(84f, 18f)
            quadraticTo(92f, 18f, 92f, 26f)
            lineTo(92f, 68f)
            quadraticTo(92f, 76f, 84f, 76f)
            lineTo(12f, 76f)
            quadraticTo(4f, 76f, 4f, 68f)
            close()
        }
    }
    val play = remember {
        Path().apply {
            moveTo(42f, 44f)
            quadraticTo(42f, 41f, 45f, 42.6f)
            lineTo(60f, 51f)
            quadraticTo(62.3f, 52.5f, 60f, 54f)
            lineTo(45f, 62.4f)
            quadraticTo(42f, 64f, 42f, 61f)
            close()
        }
    }
    Canvas(Modifier.size(84.dp, 70.dp)) {
        scale(size.width / 96f, pivot = Offset.Zero) {
            val open = lift.value
            drawPath(back, tint)
            drawPath(back, Brush.verticalGradient(listOf(Color.Black.copy(.18f), Color.Black.copy(.55f)), 8f, 65f))
            drawRoundRect(tint, Offset(13f, 20f - 12f * open), Size(70f, 38f), CornerRadius(5f))
            drawRoundRect(Color.White.copy(.46f), Offset(13f, 20f - 12f * open), Size(70f, 38f), CornerRadius(5f))
            drawRoundRect(Ink, Offset(9f, 24f - 6f * open), Size(78f, 39f), CornerRadius(5f))
            val top = Offset(2f, 28f + 2f * open)
            val face = Size(92f, 48f - 2f * open)
            val radius = CornerRadius(8f)
            drawRoundRect(tint, top, face, radius)
            drawRoundRect(Brush.linearGradient(listOf(Color.White.copy(.24f), Color.Transparent,
                Color(0x48002365)), top, Offset(55f, 79f)), top, face, radius)
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(.60f), Color.White.copy(.10f)),
                top.y, 67f), top, face, radius, style = Stroke(.9f))
            drawPath(play, Color(0x40042247))
        }
    }
}

@Composable
internal fun DownloadFolderCard(
    folder: DownloadFolder, rows: List<SavedItem>, modifier: Modifier, open: () -> Unit, options: () -> List<CardOption>,
) {
    val narrow = LocalLayout.current.narrow
    val completed = rows.count { it.completed }
    val total = rows.size
    val running = rows.filter { it.state == Download.STATE_DOWNLOADING }
    val active = running.firstOrNull()
    val speed = running.sumOf { it.speed }
    val issue = rows.firstOrNull { it.damaged || it.state == Download.STATE_FAILED }
    val paused = rows.firstOrNull { it.state == Download.STATE_STOPPED }
    val queued = rows.firstOrNull { it.state == Download.STATE_QUEUED }
    val current = active ?: issue ?: queued ?: paused ?: rows.firstOrNull { it.busy }
    val detail = listOfNotNull(
        folder.year.ifBlank { rows.first().meta.source }.takeIf(String::isNotBlank),
        if (completed != total && total > 1) "已下载 $completed/$total" else null,
        bytes(rows.sumOf { it.bytes }),
    ).joinToString("  ·  ")
    val tint = colors[Math.floorMod(folder.key.hashCode(), colors.size)]
    val status = when {
        running.size > 1 -> "${running.size} 集下载中" + (if (speed > 0) "   ${bytes(speed)}/s" else "")
        active != null -> listOfNotNull(active.meta.label.takeIf { total > 1 }, active.status,
            if (active.speed > 0) "${bytes(active.speed)}/s" else null).joinToString("  ")
        current != null -> current.status
        total == 1 -> "已下载"
        folder.numbered -> "已下载 $total 集"
        else -> "已下载 $total 项"
    }
    val mark = when {
        active != null -> Mark.SAVE
        issue != null -> Mark.INFO
        queued != null -> Mark.CLOCK
        paused != null -> Mark.PAUSE
        current != null -> Mark.REFRESH
        else -> Mark.CHECK
    }
    val accent = when {
        active != null -> Accent
        issue != null -> Warn
        current != null -> Secondary
        else -> tint
    }
    Tile(modifier.fillMaxWidth().height(111.dp).semantics { contentDescription = "${folder.title}，下载文件夹" },
        radius = 18.dp, color = GlassCardFill, focusColor = GlassCardFocus,
        zoom = 1.025f, reflective = true, options = options, click = open) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = if (narrow) 10.dp else 17.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 9.dp else 16.dp)) {
            val film = rows.first().meta.film()
            HighlightFilm(film, focused)
            Box(Modifier.size(if (narrow) 62.dp else 84.dp, 85.dp), contentAlignment = Alignment.Center) {
                if (film.poster.isEmpty()) {
                    FolderArt(tint, focused)
                } else {
                    Box(Modifier.size(60.dp, 85.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(.25f)),
                        contentAlignment = Alignment.Center) {
                        Symbol(Mark.FOLDER, tint, 28.dp)
                        OriginalPoster(film.poster, Modifier.matchParentSize())
                    }
                    Box(Modifier.align(Alignment.BottomEnd).size(27.dp).glass(fill = Color(0xF011141E)),
                        contentAlignment = Alignment.Center) { Symbol(Mark.FOLDER, Ink, 15.dp) }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Label(folder.title, size = 18, bold = true)
                Label(detail, size = 13, color = Secondary)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Symbol(mark, accent, 15.dp)
                    Label(status, size = 13, color = accent, bold = true)
                }
                if (active != null && running.all { it.percent >= 0f }) {
                    val percent = if (running.size == 1) active.percent else
                        (100f * completed + running.sumOf { it.percent.toDouble() }.toFloat()) / total
                    Progress(percent / 100f, Modifier.height(3.dp), Accent)
                }
            }
            if (!narrow) Symbol(Mark.CHEVRON, if (focused) Ink else Muted, 17.dp)
        }
    }
}

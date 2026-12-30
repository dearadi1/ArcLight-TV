package tv.arclight.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import tv.arclight.playback.Playback

@Composable
internal fun PausedPicture(position: Long, length: Long, modifier: Modifier = Modifier) {
    val fraction = if (length > 0L) (position.toFloat() / length).coerceIn(0f, 1f) else 0f
    Box(modifier) {
        Box(Modifier.align(Alignment.Center).size(62.dp)
            .background(Color(0x6607090D), Pill).border(.7.dp, Ink.copy(.19f), Pill)
            .clearAndSetSemantics { contentDescription = "已暂停" }, Alignment.Center) {
            Symbol(Mark.PAUSE, Ink.copy(.93f), 39.dp)
        }
        if (length > 0L) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(31.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x4D000000))))
                .padding(horizontal = 16.dp, vertical = 7.dp), Alignment.BottomStart) {
                Box(Modifier.fillMaxWidth().height(2.dp).background(Ink.copy(.22f), Pill)
                    .clearAndSetSemantics {
                        contentDescription = "暂停进度"
                        stateDescription = "${duration(position)} / ${duration(length)}"
                        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    }) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Ink.copy(.67f), Pill))
                }
            }
        }
    }
}

@Composable
internal fun PauseClock(modifier: Modifier) {
    val time = wallTime()
    Row(modifier.clearAndSetSemantics { contentDescription = "当前时间 $time" }
        .background(Color(0x9E08090E), Pill).padding(horizontal = 11.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Symbol(Mark.CLOCK, Ink, 14.dp)
        Label(time, size = 14, color = Ink, bold = true, spacing = .45f)
    }
}

internal fun speedName(speed: Float): String = speed.toString().removeSuffix(".0") + "×"

@Composable
private fun TransportButton(
    name: String, symbol: Mark?, modifier: Modifier = Modifier, primary: Boolean = false, reversed: Boolean = false,
    selected: Boolean = false, action: () -> Unit,
) {
    val diameter = if (primary) 52.dp else 40.dp
    val width = if (symbol == null) 63.dp else diameter
    val fill = if (selected) Color(0xA0456387) else if (primary) Color(0x6E757A86) else Color(0x38272B34)
    Tile(modifier.size(width, diameter).semantics {
        contentDescription = name
        if (selected) this.selected = true
    },
        radius = diameter / 2, color = fill, focusColor = Ink, outline = false, reflective = true,
        zoom = if (primary) 1.07f else 1.105f, click = action) { focused ->
        val tint = if (focused) OnLight else if (selected) Accent else Ink
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when (symbol) {
                null -> Label(name.substringAfterLast(' '), size = 14, color = tint, bold = true,
                    modifier = Modifier.clearAndSetSemantics { })
                Mark.REWIND, Mark.FORWARD -> SkipTen(symbol == Mark.FORWARD, tint)
                else -> Box(Modifier.graphicsLayer { if (reversed) scaleX = -1f }) {
                    Symbol(symbol, tint, if (primary) 25.dp else 19.dp)
                }
            }
        }
    }
}

@Composable
private fun SkipTen(forward: Boolean, tint: Color) {
    Canvas(Modifier.size(24.dp).graphicsLayer { scaleX = if (forward) 1f else -1f }) {
        val k = size.width / 24
        val stroke = Stroke(1.65f * k, cap = StrokeCap.Round)
        drawArc(tint, -90f, -304f, false, Offset(3f * k, 3.6f * k), Size(18f * k, 18f * k), style = stroke)
        val tip = Offset(14.7f * k, 3.6f * k)
        drawLine(tint, Offset(11.2f * k, .95f * k), tip, stroke.width, StrokeCap.Round)
        drawLine(tint, Offset(11.2f * k, 6.3f * k), tip, stroke.width, StrokeCap.Round)
    }
    Label("10", size = 9, color = tint, bold = true, modifier = Modifier.padding(top = 1.dp).clearAndSetSemantics { })
}

@Composable
private fun NowPlaying(c: Playback, modifier: Modifier) {
    val choice = c.choice
    val local = c.saved
    val film = choice.film
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        if (!c.initial.demo && film.poster.isNotBlank()) {
            OriginalPoster(film.poster, Modifier.size(36.dp, 51.dp).clip(RoundedCornerShape(5.dp)), localOnly = local != null)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(film.title, size = if (LocalLayout.current.compact) 19 else 25, color = Ink, bold = true)
            val source = when {
                local?.completed == true -> "离线"
                local != null -> local.status.replace("下载中", "边下边播")
                else -> film.siteName
            }
            val meta = listOf(choice.episode.label, source, local?.meta?.line ?: choice.track.name)
            Label(meta.filter { it.isNotBlank() }.distinct().joinToString("   ·   "), size = 14, color = Secondary, bold = true)
        }
        val height = c.player.videoSize.height
        if (c.size.isNotEmpty() && height >= 720) {
            val quality = when {
                height >= 2160 -> "4K"
                height >= 1080 -> "1080p"
                else -> "HD"
            }
            Label(quality, size = 12, color = Ink, bold = true,
                modifier = Modifier.border(.8.dp, Ink.copy(.48f), RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

@Composable
internal fun PlayerControls(
    c: Playback, seeker: SeekPreview, active: Boolean, modifier: Modifier,
    open: (PlayerPane) -> Unit, toggle: () -> Unit, interact: () -> Unit, exit: () -> Unit,
    remote: (() -> Unit)? = null, reserveCorner: Boolean = false,
) {
    val failed = c.failure.isNotBlank()
    val first = rememberInitialFocus(failed, active, c.choice)
    val episode = c.choice
    val last = episode.track.episodes.lastIndex
    val layout = LocalLayout.current
    val split = layout.splitControls
    val spacing = layout.controlGap
    // Up and Down dismiss the bar. Link the ends of the two rows so a remote
    // can still walk from Exit through the transport controls to Settings.
    val (navEnd, transportStart, transportEnd, optionsStart) = remember { FocusRequester.createRefs() }
    val navEdge = if (split) Modifier.focusRequester(navEnd).focusProperties { right = transportStart } else Modifier
    val leftEdge = if (split) Modifier.focusRequester(transportStart).focusProperties { left = navEnd } else Modifier
    val rightEdge = if (split) Modifier.focusRequester(transportEnd).focusProperties { right = optionsStart } else Modifier
    val settingsEdge = if (split) Modifier.focusRequester(optionsStart).focusProperties { left = transportEnd } else Modifier
    val scroll = if (layout.height < 270.dp) Modifier.verticalScroll(rememberScrollState()) else Modifier
    Column(modifier.fillMaxWidth()
        .background(Brush.verticalGradient(0f to Color.Transparent, .32f to Color(0x8B030409), 1f to Color(0xF805060A)))
        .safeDrawingPadding().then(scroll)
        .padding(horizontal = Edge).padding(top = if (layout.short) 12.dp else 48.dp, bottom = layout.controlsPadding)) {
        NowPlaying(c, Modifier.padding(end = if (reserveCorner) layout.pauseCodeSize + 28.dp else 0.dp))
        Spacer(Modifier.height(5.dp))
        Timeline(c, seeker)
        Spacer(Modifier.height(8.dp))
        val navigation: @Composable (Modifier) -> Unit = { placement ->
            Row(placement, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing)) {
                TransportButton("退出", Mark.BACK, action = exit)
                if (!failed) TransportButton("播放速度 ${speedName(c.speed)}", null) { open(PlayerPane.SPEED) }
                if (last > 0) TransportButton("选集", Mark.LIST) { open(PlayerPane.EPISODES) }
                TransportButton("睡眠定时", Mark.CLOCK, navEdge, selected = c.plan.minutes != 0) { open(PlayerPane.TIMER) }
            }
        }
        val transport: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (split) 9.dp else 14.dp)) {
                val previous = episode.index > 0
                val next = episode.index < last
                if (!failed) {
                    if (previous) TransportButton("上一集", Mark.NEXT, leftEdge, reversed = true) { c.adjacent(-1) }
                    else if (next) Spacer(Modifier.width(40.dp))
                    TransportButton("后退 10 秒", Mark.REWIND, if (previous) Modifier else leftEdge) { interact(); c.seek(-10_000) }
                }
                val action = when {
                    failed -> "重试" to Mark.REFRESH
                    c.ended -> "重播" to Mark.REFRESH
                    c.playing -> "暂停" to Mark.PAUSE
                    else -> "播放" to Mark.PLAY
                }
                val center = if (failed && split) Modifier.focusRequester(transportStart).focusRequester(transportEnd)
                    .focusProperties { left = navEnd; right = optionsStart } else Modifier
                TransportButton(action.first, action.second, center.focusRequester(first), primary = true) {
                    interact()
                    if (failed) c.retry() else toggle()
                }
                if (!failed) {
                    TransportButton("前进 10 秒", Mark.FORWARD, if (next) Modifier else rightEdge) { interact(); c.seek(10_000) }
                    if (next) TransportButton("下一集", Mark.NEXT, rightEdge) { c.adjacent(1) }
                    else if (previous) Spacer(Modifier.width(40.dp))
                }
            }
        }
        val settings: @Composable (Modifier) -> Unit = { placement ->
            Row(placement, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing)) {
                if (c.canSwitch) {
                    TransportButton("换源", Mark.SWAP, settingsEdge) { open(PlayerPane.SOURCES) }
                    TransportButton("下载", Mark.SAVE) { open(PlayerPane.DOWNLOAD) }
                }
                TransportButton("播放设置", Mark.ADJUST, if (c.canSwitch) Modifier else settingsEdge) { open(PlayerPane.SETTINGS) }
                TransportButton("待播列表", Mark.QUEUE, selected = c.plan.items.isNotEmpty()) { open(PlayerPane.QUEUE) }
                if (remote != null) TransportButton("手机遥控", Mark.QR, action = remote)
            }
        }
        if (split) {
            Box(Modifier.fillMaxWidth().height(layout.transportHeight), contentAlignment = Alignment.Center) { transport() }
            if (layout.stackedOptions) {
                Column(Modifier.fillMaxWidth().height(layout.optionsHeight), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceAround) {
                    navigation(Modifier)
                    settings(Modifier)
                }
            } else {
                val overflow = if (layout.contentWidth < 422.dp) Modifier.horizontalScroll(rememberScrollState()) else Modifier
                Row(Modifier.fillMaxWidth().then(overflow).height(layout.optionsHeight), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    navigation(Modifier)
                    settings(Modifier)
                }
            }
        } else {
            Box(Modifier.fillMaxWidth().height(layout.transportHeight), contentAlignment = Alignment.Center) {
                navigation(Modifier.align(Alignment.CenterStart))
                transport()
                settings(Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

@Composable
internal fun Timeline(c: Playback, seeker: SeekPreview, modifier: Modifier = Modifier) {
    val length = c.length
    val target = seeker.target
    val elapsed = (target ?: c.progress).coerceAtLeast(0)
    fun fraction(ms: Long) = if (length > 0) (ms / length.toFloat()).coerceIn(0f, 1f) else 0f
    val motion = LocalMotion.current
    val progress = animateFloatAsState(fraction(elapsed),
        if (motion && target == null && c.playing) tween(230, easing = LinearEasing) else snap(), label = "playhead")
    val engaged = target != null
    val strength = animateFloatAsState(if (engaged) 1f else 0f, if (motion) tween(130) else snap(), label = "scrub")
    Row(modifier.fillMaxWidth()
        .height(31.dp).semantics(mergeDescendants = true) {
            contentDescription = "播放进度"
            stateDescription = if (length > 0) "${duration(elapsed)} / ${duration(length)}" else duration(elapsed)
            progressBarRangeInfo = ProgressBarRangeInfo(fraction(elapsed), 0f..1f)
            if (length > 0) setProgress { c.seekTo((length * it.coerceIn(0f, 1f)).toLong()); true }
        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        Label(duration(elapsed), size = 14, color = if (engaged) Accent else Ink, bold = true)
        Box(Modifier.weight(1f).fillMaxHeight().pointerInput(c, length, seeker) {
            if (length <= 0) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                try {
                    seeker.drag(down.position.x / size.width, length)
                    do {
                        val point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        point.consume()
                        seeker.drag(point.position.x / size.width, length)
                    } while (point.pressed)
                    seeker.finish()?.let(c::seekTo)
                } finally {
                    seeker.cancel()
                }
            }
        }) {
            Canvas(Modifier.fillMaxSize()) {
                val width = size.width
                val height = (3.5f + 2.25f * strength.value).dp.toPx()
                val played = progress.value * width
                fun segment(color: Color, end: Float) {
                    drawLine(color, Offset(0f, center.y), Offset(end, center.y), height, StrokeCap.Round)
                }
                segment(Color.White.copy(.22f), width)
                segment(Color.White.copy(.34f), width * fraction(c.buffered))
                segment(if (engaged) Accent else Ink, played)
                val radius = (4.3f + 3.15f * strength.value).dp.toPx()
                val at = Offset(played, center.y)
                if (engaged) drawCircle(Accent.copy(.21f), radius + 5.dp.toPx(), at)
                drawCircle(Ink, radius, at)
            }
            if (target != null) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val width = 86.dp
                    val left = (maxWidth * fraction(target) - width / 2f)
                        .coerceIn(0.dp, (maxWidth - width).coerceAtLeast(0.dp))
                    Box(Modifier.offset(x = left, y = (-28).dp).width(width)
                        .background(Ink, Pill).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Label(duration(target), size = 14, color = OnLight, bold = true)
                    }
                }
            }
        }
        Label(if (length > 0) duration(length) else "--:--", size = 14, color = Secondary, bold = true)
    }
}

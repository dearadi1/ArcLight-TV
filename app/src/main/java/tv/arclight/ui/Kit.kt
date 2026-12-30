package tv.arclight.ui

import android.content.res.Configuration
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import java.util.Locale


val Night = Color(0xFF08090C)
val Panel = Color(0xFF191A20)
val Raised = Color(0xFF303137)
internal val GlassCardFill = Color(0x9C12151F)
internal val GlassCardFocus = Color(0xD6303541)
// Dialogs sit on top of readable text, so the outer layer needs a denser tint than a card.
internal val GlassSheetFill = GlassCardFill.copy(alpha = .95f)
val Ink = Color(0xFFFAFAFC)
val Secondary = Color(0xFFCCCDD3)
val Muted = Color(0xFFA1A3AC)
val Accent = Color(0xFF99D5FF)
val OnLight = Color(0xFF101015)
val Warn = Color(0xFFFFAE9A)
val Edge: Dp @Composable get() = LocalLayout.current.edge
val Pill = RoundedCornerShape(50)
internal val LocalTvBrowsing = staticCompositionLocalOf { false }
val LocalMotion = staticCompositionLocalOf { true }
val LocalTop = compositionLocalOf<FocusRequester?> { null }
val LocalFront = compositionLocalOf { true }
internal val LocalAutoFocus = compositionLocalOf { true }

// Only a TV or a non-touch device needs to override the window's initial input
// mode. On phones and tablets Android switches modes as the user changes input.
@Composable
internal fun remoteScreen(): Boolean {
    val config = LocalConfiguration.current
    return config.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH ||
        config.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
}

@Composable
internal fun directionalInput() = remoteScreen() || LocalInputModeManager.current.inputMode == InputMode.Keyboard

@Composable
internal fun RemoteInput(force: Boolean = false) {
    if (!force && !remoteScreen()) return
    val input = LocalInputModeManager.current
    LaunchedEffect(input) { input.requestInputMode(InputMode.Keyboard) }
}

// Read once on focus entry. Never invalidate the whole tree for a button press.
class Travel(var x: Int = 0, var y: Int = 0) {
    private var lastMove = -1L
    private var settlingUntil = 0L

    internal fun moved(at: Long, repeat: Boolean) {
        val rapid = repeat || lastMove >= 0 && at - lastMove in 0..380
        settlingUntil = if (rapid) at + 370 else 0
        lastMove = at
    }

    internal fun remaining(now: Long) = (settlingUntil - now).coerceIn(0, 370)
    internal fun rapid() = remaining(android.os.SystemClock.uptimeMillis()) > 0
}
val LocalTravel = staticCompositionLocalOf { Travel() }

fun Modifier.trackTravel(input: Travel) = onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown) {
        when (event.key) {
            Key.DirectionLeft -> { input.x = -1; input.y = 0 }
            Key.DirectionRight -> { input.x = 1; input.y = 0 }
            Key.DirectionDown -> { input.x = 0; input.y = 1 }
            Key.DirectionUp -> { input.x = 0; input.y = -1 }
            else -> { input.x = 0; input.y = 0 }
        }
        if (input.x != 0 || input.y != 0) {
            input.moved(event.nativeKeyEvent.eventTime, event.nativeKeyEvent.repeatCount > 0)
        }
    }
    false
}

@Composable fun Modifier.upToTabs(): Modifier {
    val tab = LocalTop.current ?: return this
    return focusProperties { up = tab }
}

@Composable
fun Label(
    value: String, modifier: Modifier = Modifier, size: Int = 15, color: Color = Ink,
    bold: Boolean = false, lines: Int = 1, spacing: Float = 0f,
) {
    Text(value, modifier, color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        maxLines = lines, overflow = TextOverflow.Ellipsis, letterSpacing = spacing.sp, lineHeight = (size * 1.36f).sp)
}

@Composable
fun rememberInitialFocus(vararg keys: Any?): FocusRequester {
    val target = remember { FocusRequester() }
    val front = LocalFront.current
    // Sample at entry only. Moving down from the tabs must not re-run initial focus.
    val autoFocus = LocalAutoFocus.current
    LaunchedEffect(*keys, front) {
        if (!front || !autoFocus) return@LaunchedEffect
        repeat(5) {
            withFrameNanos { }
            if (runCatching { target.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    return target
}

fun Modifier.focusAt(target: FocusRequester?, active: Boolean = true): Modifier =
    if (active && target != null) focusRequester(target) else this

/** The rim follows the incident light. No full screen background sampling on the TV GPU. */
fun Modifier.glass(radius: Dp = 30.dp, fill: Color = GlassCardFill, shine: Float = .8f): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape).background(fill)
        .background(Brush.linearGradient(listOf(Color.White.copy(.115f * shine),
            Color.White.copy(.034f * shine), Color.White.copy(.075f * shine))))
        .border(.8.dp, Brush.linearGradient(listOf(Color.White.copy(.35f * shine),
            Color.White.copy(.09f * shine), Color.White.copy(.19f * shine))), shape)
}

@Composable
internal fun Tile(
    modifier: Modifier = Modifier,
    radius: Dp = 14.dp,
    color: Color = Panel,
    focusColor: Color = Raised,
    outline: Boolean = true,
    zoom: Float = 1.045f,
    reflective: Boolean = false,
    cacheCard: Boolean = false,
    options: (() -> List<CardOption>)? = null,
    click: () -> Unit,
    content: @Composable BoxScope.(Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val motion = LocalMotion.current
    val shape = RoundedCornerShape(radius)
    val interactions = if (motion) remember { MutableInteractionSource() } else null
    val gesture = if (options == null) Modifier.clickable(interactionSource = interactions, indication = null, onClick = click)
        else Modifier.cardOptions(interactions, click, options)
    if (!motion && cacheCard) {
        // Focus only changes the rim. Avoid recomposing the poster or keeping
        // a separate offscreen texture for each card when nothing animates.
        Box(modifier.onFocusChanged { focused = it.isFocused }
            .drawWithContent {
                drawContent()
                if (focused && outline) {
                    val stroke = 2.2.dp.toPx()
                    val inset = stroke / 2
                    drawRoundRect(Ink, Offset(inset, inset), Size(size.width - stroke, size.height - stroke),
                        CornerRadius((radius.toPx() - inset).coerceAtLeast(0f)), style = Stroke(stroke))
                }
            }
            .clip(shape).background(color).then(gesture)) { content(false) }
        return
    }
    val surface = if (reflective && !focused) Modifier.glass(radius, color)
        else Modifier.clip(shape).background(if (focused) focusColor else color)
    val frame = Modifier.onFocusChanged { focused = it.isFocused }
        .then(if (focused && outline) Modifier.border(2.2.dp, Ink, shape) else Modifier)
        .then(surface)
    if (interactions == null) {
        Box(modifier.then(frame).then(gesture)) {
            content(focused)
        }
        return
    }
    val pressed by interactions.collectIsPressedAsState()
    val rich = LocalRichMotion.current
    val travel = LocalTravel.current
    val face = remember { Animatable(0f) }
    var dx by remember { mutableIntStateOf(0) }
    var dy by remember { mutableIntStateOf(0) }
    // Sample once per focus change. Held arrows still get a focus ring and a
    // lift, without starting a 3-D tilt and moving highlight on each tile.
    val quick = remember(focused) { travel.rapid() }
    val tv = LocalTvBrowsing.current
    val lively = zoom > 1f && outline && !quick && !tv
    val target = when {
        pressed -> if (rich) .935f else .973f
        focused -> zoom
        else -> 1f
    }
    val size = animateFloatAsState(target, if (quick || tv) tween(if (quick) 110 else 155) else spring(
        dampingRatio = if (pressed) .92f else if (rich) .62f else .76f,
        stiffness = if (pressed) 1050f else 470f), label = "focus lift")
    if (!tv) LaunchedEffect(focused, lively) {
        if (focused && lively) {
            dx = travel.x
            dy = travel.y
            face.snapTo(1f)
            face.animateTo(0f, tween(370, easing = FastOutSlowInEasing))
        } else face.snapTo(0f)
    }
    Box(modifier.zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            // Reuse the static poster, shading and type as one texture while
            // the row moves. Draw the enlarged tile at its final resolution.
            if (cacheCard && !focused) compositingStrategy = CompositingStrategy.Offscreen
            val scale = size.value
            scaleX = scale
            scaleY = scale
            if (lively) {
                cameraDistance = 96f * density
                rotationY = dx * -1.45f * face.value
                rotationX = dy * .95f * face.value
                translationY = -1.7.dp.toPx() * ((scale - 1f) / (zoom - 1f)).coerceIn(0f, 1f)
                this.shape = shape
                shadowElevation = if (focused) 10.dp.toPx() else 0f
            }
        }
        .then(frame)
        .drawWithContent {
            drawContent()
            if (lively && focused && face.value > .008f) {
                val glint = face.value
                val x = this.size.width * (if (dx < 0) glint else 1f - glint)
                drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .17f * glint), Color.Transparent),
                    center = Offset(x, 0f), radius = this.size.maxDimension * .78f))
            }
        }
        .then(gesture)
    ) { content(focused) }
}

enum class Mark { HOME, SEARCH, HEART, LIKED, SAVE, SITES, PLAY, PAUSE, PLUS, CHECK, MOVIE, TRASH, BACK, REFRESH, FOLDER, AUDIO, LIST, SWAP, NEXT, REWIND, FORWARD, CLOSE, LAYERS, CHEVRON, TUNE, MORE, ARROW, INFO, LIBRARY, CLOCK, LINK, ALL, GLOBE, SCREEN, EXIT, ADJUST, QR, EXPORT, SHARE, QUEUE, TOP }

@Composable
fun Symbol(kind: Mark, color: Color, size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val w = 1.85f
        val stroke = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(a: Int, b: Int, c: Int, d: Int) = drawLine(color, Offset(a.toFloat(), b.toFloat()),
            Offset(c.toFloat(), d.toFloat()), w, StrokeCap.Round)
        fun outline(path: Path) = drawPath(path, color, style = stroke)
        fun rect(x: Int, y: Int, dx: Int, dy: Int) = drawRoundRect(color, Offset(x.toFloat(), y.toFloat()),
            Size(dx.toFloat(), dy.toFloat()), CornerRadius(2.1f), style = stroke)
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            when (kind) {
                Mark.HOME -> outline(Path().apply {
                    moveTo(3f, 10f); lineTo(12f, 3f); lineTo(21f, 10f); lineTo(21f, 21f)
                    lineTo(15f, 21f); lineTo(15f, 15f); lineTo(9f, 15f); lineTo(9f, 21f); lineTo(3f, 21f); close()
                })
                Mark.QR -> {
                    rect(3, 3, 6, 6); rect(15, 3, 6, 6); rect(3, 15, 6, 6)
                    line(14, 14, 16, 14); line(16, 14, 16, 17); line(21, 14, 21, 16)
                    line(14, 21, 17, 21); line(21, 20, 21, 21)
                }
                Mark.SEARCH -> { drawCircle(color, 7.2f, Offset(10.5f, 10.5f), style = stroke); line(16, 16, 21, 21) }
                Mark.HEART, Mark.LIKED -> {
                    val heart = Path().apply {
                        moveTo(12f, 21f); cubicTo(-7f, 10f, 6f, -1f, 12f, 7f); cubicTo(18f, -1f, 31f, 10f, 12f, 21f); close()
                    }
                    if (kind == Mark.LIKED) drawPath(heart, color) else outline(heart)
                }
                Mark.SAVE -> {
                    line(12, 3, 12, 15); line(7, 10, 12, 15); line(12, 15, 17, 10)
                    line(3, 16, 3, 20); line(3, 20, 21, 20); line(21, 20, 21, 16)
                }
                Mark.EXPORT -> {
                    line(12, 15, 12, 3); line(7, 8, 12, 3); line(12, 3, 17, 8)
                    line(3, 14, 3, 20); line(3, 20, 21, 20); line(21, 20, 21, 14)
                }
                Mark.SHARE -> {
                    line(8, 11, 16, 6); line(8, 13, 16, 18)
                    for (center in listOf(Offset(5f, 12f), Offset(18f, 5f), Offset(18f, 19f)))
                        drawCircle(color, 2.7f, center, style = stroke)
                }
                Mark.SITES -> {
                    line(3, 6, 21, 6); line(3, 12, 21, 12); line(3, 18, 21, 18)
                    drawCircle(color, 2.5f, Offset(8f, 6f)); drawCircle(color, 2.5f, Offset(16f, 12f))
                    drawCircle(color, 2.5f, Offset(9f, 18f))
                }
                Mark.PLAY, Mark.NEXT -> {
                    drawPath(Path().apply { moveTo(6f, 3f); lineTo(20f, 12f); lineTo(6f, 21f); close() }, color)
                    if (kind == Mark.NEXT) line(21, 4, 21, 20)
                }
                Mark.PAUSE -> { drawRect(color, Offset(6f, 4f), Size(4f, 16f)); drawRect(color, Offset(14f, 4f), Size(4f, 16f)) }
                Mark.PLUS -> { line(4, 12, 20, 12); line(12, 4, 12, 20) }
                Mark.CHECK -> { line(4, 12, 10, 18); line(10, 18, 21, 6) }
                Mark.MOVIE -> { rect(2, 4, 20, 16); line(3, 10, 21, 10); line(11, 4, 7, 10); line(18, 4, 14, 10) }
                Mark.TRASH -> { rect(6, 6, 12, 15); line(3, 6, 21, 6); line(9, 3, 15, 3); line(10, 10, 10, 17); line(14, 10, 14, 17) }
                Mark.BACK -> { line(4, 12, 20, 12); line(4, 12, 11, 5); line(4, 12, 11, 19) }
                Mark.REFRESH -> {
                    drawArc(color, -46f, 300f, false, Offset(4f, 4f), Size(16f, 16f), style = stroke)
                    line(18, 2, 18, 7); line(18, 7, 13, 7)
                }
                Mark.FOLDER -> { rect(2, 7, 20, 13); line(3, 4, 10, 4); line(10, 4, 13, 7) }
                Mark.AUDIO -> { line(3, 10, 3, 14); line(8, 6, 8, 18); line(13, 3, 13, 21); line(18, 8, 18, 16); line(22, 10, 22, 14) }
                Mark.LIST -> for (n in 5..19 step 7) { line(3, n, 5, n); line(10, n, 21, n) }
                Mark.QUEUE -> {
                    line(3, 5, 20, 5); line(3, 12, 11, 12); line(3, 19, 11, 19)
                    drawPath(Path().apply {
                        moveTo(15f, 10.2f); lineTo(22f, 15.2f); lineTo(15f, 20.2f); close()
                    }, color)
                }
                Mark.TOP -> {
                    line(4, 4, 20, 4); line(12, 8, 12, 21); line(6, 14, 12, 8); line(18, 14, 12, 8)
                }
                Mark.SWAP -> { line(3, 8, 20, 8); line(16, 4, 20, 8); line(4, 16, 21, 16); line(4, 16, 8, 20) }
                Mark.FORWARD, Mark.REWIND -> {
                    val d = if (kind == Mark.FORWARD) 6 else -6
                    for (x in listOf(8 - d / 2, 16 - d / 2)) { line(x, 5, x + d, 12); line(x + d, 12, x, 19) }
                }
                Mark.LAYERS -> {
                    outline(Path().apply { moveTo(2f, 7f); lineTo(12f, 2f); lineTo(22f, 7f); lineTo(12f, 12f); close() })
                    line(2, 12, 12, 17); line(12, 17, 22, 12); line(2, 17, 12, 22); line(12, 22, 22, 17)
                }
                Mark.CHEVRON -> { line(9, 5, 16, 12); line(16, 12, 9, 19) }
                Mark.ARROW -> { line(5, 12, 19, 12); line(12, 5, 19, 12); line(19, 12, 12, 19) }
                Mark.INFO -> { drawCircle(color, 10f, Offset(12f, 12f), style = stroke); line(12, 11, 12, 16); drawCircle(color, 1.2f, Offset(12f, 7f)) }
                Mark.TUNE -> { line(3, 6, 21, 6); line(6, 12, 18, 12); line(9, 18, 15, 18) }
                Mark.MORE -> for (x in 5..19 step 7) drawCircle(color, 2f, Offset(x.toFloat(),12f))
                Mark.LIBRARY -> {
                    rect(2, 3, 4, 18); rect(9, 3, 4, 18)
                    outline(Path().apply { moveTo(15f, 5f); lineTo(19f, 4f); lineTo(22f, 20f)
                        lineTo(18f, 21f); close() })
                }
                Mark.CLOCK -> {
                    drawCircle(color, 9.6f, Offset(12f, 12f), style = stroke)
                    line(12, 6, 12, 12); line(12, 12, 16, 14)
                }
                Mark.LINK -> {
                    outline(Path().apply { moveTo(10f, 6f); lineTo(12f, 4f); cubicTo(18f, -2f, 26f, 6f, 20f, 12f); lineTo(17f, 15f) })
                    outline(Path().apply { moveTo(14f, 18f); lineTo(12f, 20f); cubicTo(6f, 26f, -2f, 18f, 4f, 12f); lineTo(7f, 9f) })
                    line(8, 16, 16, 8)
                }
                Mark.ALL -> { rect(2, 6, 16, 16); line(6, 2, 22, 2); line(22, 2, 22, 18); line(6, 14, 9, 17); line(9, 17, 14, 11) }
                Mark.GLOBE -> {
                    drawCircle(color, 9.6f, Offset(12f, 12f), style = stroke)
                    drawOval(color, Offset(8f, 2.4f), Size(8f, 19.2f), style = stroke)
                    line(3, 12, 21, 12)
                }
                Mark.SCREEN -> {
                    rect(2, 4, 20, 14); line(8, 21, 16, 21)
                    drawPath(Path().apply { moveTo(10f, 7f); lineTo(16f, 11f); lineTo(10f, 15f); close() }, color)
                }
                Mark.EXIT -> {
                    outline(Path().apply { moveTo(11f, 3f); lineTo(3f, 3f); lineTo(3f, 21f); lineTo(11f, 21f) })
                    line(9, 12, 22, 12); line(17, 7, 22, 12); line(17, 17, 22, 12)
                }
                Mark.ADJUST -> { line(5, 3, 5, 21); line(12, 3, 12, 21); line(19, 3, 19, 21)
                    drawCircle(color, 2.5f, Offset(5f, 8f)); drawCircle(color, 2.5f, Offset(12f, 16f))
                    drawCircle(color, 2.5f, Offset(19f, 9f)) }
                Mark.CLOSE -> { line(5, 5, 19, 19); line(5, 19, 19, 5) }
            }
        }
    }
}



/** Commands collapse to a symbol. Values (episodes, tracks, safety decisions) stay readable. */
@Composable
internal fun Action(
    title: String, modifier: Modifier = Modifier, mark: Mark? = null, primary: Boolean = false,
    chosen: Boolean = false, small: Boolean = false, caution: Boolean = false, keepLabel: Boolean = false,
    iconOnly: Boolean = false, options: (() -> List<CardOption>)? = null,
    onClick: () -> Unit,
) {
    val compact = LocalLayout.current.compact
    val height = if (small) (if (compact) 40.dp else 36.dp) else 45.dp
    val bg = when {
        chosen -> Color(0x9C456387)
        primary -> Color(0x9C394A60)
        else -> GlassCardFill
    }
    val motion = LocalMotion.current
    val icon = mark != null && !keepLabel
    Tile(modifier.height(height).widthIn(min = height).semantics { contentDescription = title },
        radius = height / 2, color = bg, focusColor = Ink, zoom = if (icon) 1.063f else 1.035f,
        outline = false, reflective = true, options = options, click = onClick) { focused ->
        val tint = when {
            mark == Mark.LIKED -> if (focused) Color(0xFFE32B4D) else Color(0xFFFF506D)
            focused -> if (caution) Color(0xFF982713) else OnLight
            caution -> Warn
            else -> Ink
        }
        if (iconOnly && mark != null) {
            Box(Modifier.size(height), contentAlignment = Alignment.Center) {
                Symbol(mark, tint, if (small) 17.dp else 21.dp)
            }
            return@Tile
        }
        val expanded = !icon || focused
        val padding = if (compact) 9.dp else if (expanded) (if (small) 13.dp else 19.dp) else if (small) 9.dp else 11.dp
        val expandOnFocus = icon && motion
        val pad = if (expandOnFocus) animateDpAsState(padding, tween(175), label = "button padding").value else padding
        Row(Modifier.fillMaxHeight().align(Alignment.Center).padding(horizontal = pad),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (mark != null) Symbol(mark, tint, if (small) 17.dp else 21.dp)
            val label: @Composable () -> Unit = {
                Label(title, size = if (small) 14 else 16, color = tint, bold = true,
                    modifier = Modifier.padding(start = if (mark == null) 0.dp else 7.dp)
                    .clearAndSetSemantics { })
            }
            if (expandOnFocus) AnimatedVisibility(visible = expanded,
                enter = expandHorizontally(tween(182), expandFrom = Alignment.Start) + fadeIn(tween(125, 55)),
                exit = shrinkHorizontally(tween(182), shrinkTowards = Alignment.Start) + fadeOut(tween(75))
            ) { label() }
            else if (expanded) label()
        }
    }
}

@Composable
fun IconAction(title: String, mark: Mark, modifier: Modifier = Modifier, primary: Boolean = false,
               small: Boolean = false, onClick: () -> Unit) =
    Action(title, mark = mark, modifier = modifier, primary = primary, small = small, iconOnly = true, onClick = onClick)

@Composable
fun Chip(text: String, color: Color = Secondary, bg: Color = Raised) {
    Label(text, size = 12, color = color, bold = true, modifier = Modifier.background(bg, RoundedCornerShape(6.dp))
        .padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
fun Progress(fraction: Float, modifier: Modifier = Modifier, color: Color = Ink) {
    Box(modifier.fillMaxWidth().clip(Pill).background(Ink.copy(alpha = .24f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color))
    }
}

// 翻页时保留按钮焦点和少量上下文，左右键仍可选择操作。
@Composable
internal fun Modifier.pageText(scroll: ScrollState): Modifier {
    val scope = rememberCoroutineScope()
    return onPreviewKeyEvent { event ->
        val direction = when (event.key) {
            Key.DirectionUp -> -1
            Key.DirectionDown -> 1
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) scope.launch { scroll.scrollBy(scroll.viewportSize * .8f * direction) }
        true
    }
}

@Composable
fun Sheet(title: String, close: () -> Unit, width: Dp = 540.dp,
          header: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val motion = LocalMotion.current
    val layout = LocalLayout.current
    val focusOnOpen = directionalInput()
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        RemoteInput(force = focusOnOpen)
        BindPhoneKeys(dismiss = close)
        val reveal = remember { Animatable(if (motion) 0f else 1f) }
        LaunchedEffect(Unit) { if (motion) reveal.animateTo(1f, spring(dampingRatio = .86f, stiffness = 430f)) }
        Column(Modifier.safeDrawingPadding().padding(if (layout.compact) 10.dp else 0.dp)
            .width(width).heightIn(max = if (layout.portrait) 660.dp else 465.dp).graphicsLayer {
            val t = reveal.value
            scaleX = .948f + t * .052f
            scaleY = scaleX
            translationY = (1f - t) * 24.dp.toPx()
            alpha = (.2f + t * .8f).coerceAtMost(1f)
        }.glass(25.dp, GlassSheetFill).padding(if (layout.compact) 14.dp else 26.dp),
            verticalArrangement = Arrangement.spacedBy(if (layout.short) 8.dp else 15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(title, size = 23, bold = true, modifier = Modifier.weight(1f))
                header?.invoke(this)
            }
            CompositionLocalProvider(LocalAutoFocus provides true) { content() }
        }
    }
}

@Composable
fun Confirm(title: String, details: String, confirm: String, close: () -> Unit, action: () -> Unit) {
    Sheet(title, close) {
        if (details.isNotBlank()) Label(details, size = 15, color = Secondary, lines = 5)
        val first = rememberInitialFocus()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action("取消", modifier = Modifier.focusRequester(first), onClick = close)
            Action(confirm, caution = true) { close(); action() }
        }
    }
}

fun duration(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60)
}

fun bytes(value: Long): String = when {
    value >= 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f GB", value / 1073741824.0)
    value >= 1024L * 1024 -> String.format(Locale.ROOT, "%.1f MB", value / 1048576.0)
    else -> "${value.coerceAtLeast(0) / 1024} KB"
}

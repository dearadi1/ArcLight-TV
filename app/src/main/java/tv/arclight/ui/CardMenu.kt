package tv.arclight.ui

import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.*
import kotlin.math.roundToInt

internal class CardOption(
    val title: String, val mark: Mark, val danger: Boolean = false,
    val confirmation: String? = null, val action: () -> Unit,
)

internal fun Theater.onlineOption(film: Film, subject: Subject? = null, history: Bookmark? = null) =
    CardOption("查看在线页面", Mark.GLOBE) { onlineDetails(film, subject, history) }

internal fun Theater.filmOptions(film: Film, subject: Subject? = null, history: Bookmark? = null) = buildList {
    if (app.online && page != Page.SEARCH) add(onlineOption(film, subject, history))
    val saved = library.value.favoriteFor(film, subject)
    if (saved == null) add(CardOption("收藏", Mark.HEART) { favorite(film, true) })
    else add(CardOption("取消收藏", Mark.HEART) { favorite(saved.film(), false) })
    add(CardOption("加入待播列表", Mark.QUEUE) { addToQueue(film, subject, history) })
    if (history != null && history.updated > 0) {
        add(CardOption("删除观看记录", Mark.TRASH, danger = true) { forget(history) })
    }
}

internal val LocalCardMenu = staticCompositionLocalOf<CardMenuState> { error("No card menu host") }

private fun Int.confirmKey() = this == KeyEvent.KEYCODE_DPAD_CENTER ||
    this == KeyEvent.KEYCODE_ENTER || this == KeyEvent.KEYCODE_NUMPAD_ENTER

// Keep the real focus on the card so a LazyRow never scrolls to the overlay.
// A fresh down/up pair is required after the long press, also on remotes
// which keep sending repeat events while the centre key is held.
internal class CardMenuState(private val scope: CoroutineScope) {
    var options by mutableStateOf(emptyList<CardOption>())
        private set
    var index by mutableIntStateOf(0)
        private set
    var anchor by mutableStateOf(Rect.Zero)
        private set
    private var owner: Any? = null
    private var timer: Job? = null
    private var held = 0
    private var armed = 0
    val showing get() = options.isNotEmpty()

    fun dismiss() {
        timer?.cancel()
        timer = null
        held = 0
        armed = 0
        owner = null
        index = 0
        options = emptyList()
    }

    fun detach(card: Any) {
        if (owner === card) dismiss()
    }

    fun placed(card: Any, coordinates: LayoutCoordinates) {
        if (owner === card && showing) anchor = coordinates.boundsInRoot()
    }

    fun touch(card: Any, bounds: Rect, choices: List<CardOption>) {
        if (bounds.isEmpty || choices.isEmpty()) return
        dismiss()
        owner = card
        anchor = bounds
        options = choices
    }

    fun press(
        card: Any, key: KeyEvent, bounds: () -> Rect?, click: () -> Unit, choices: () -> List<CardOption>,
    ): Boolean {
        val code = key.keyCode
        if (!code.confirmKey()) return false
        val timeout = ViewConfiguration.getLongPressTimeout().toLong()
        fun reveal() {
            if (owner !== card || showing) return
            timer?.cancel()
            timer = null
            val rect = bounds()
            if (rect == null || rect.isEmpty) return dismiss()
            anchor = rect
            options = choices()
            if (!showing) dismiss()
        }
        if (key.action == KeyEvent.ACTION_DOWN) {
            if (key.repeatCount == 0 && owner == null) {
                owner = card
                held = code
                timer = scope.launch { delay(timeout); reveal() }
            }
            if (held == code && (key.isLongPress || key.eventTime - key.downTime >= timeout)) reveal()
        } else if (key.action == KeyEvent.ACTION_UP && owner === card && held == code) {
            if (key.isCanceled) dismiss()
            else if (key.eventTime - key.downTime >= timeout) {
                reveal()
                held = 0
            } else {
                dismiss()
                click()
            }
        }
        return true
    }

    fun select(option: CardOption) {
        if (option !in options || held != 0) return
        val confirm = option.confirmation
        if (confirm != null) {
            index = 0
            options = listOf(CardOption("取消", Mark.CLOSE) {},
                CardOption(confirm, Mark.TRASH, danger = true, action = option.action))
        } else {
            dismiss()
            option.action()
        }
    }

    fun intercept(key: KeyEvent): Boolean {
        val code = key.keyCode
        val down = key.action == KeyEvent.ACTION_DOWN
        if (!showing) {
            if (held != 0 && down && code != held) dismiss()
            return false
        }
        when {
            code == KeyEvent.KEYCODE_BACK -> return false // The activity BackHandler closes just the menu.
            code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_TV_CONTENTS_MENU ||
                code == KeyEvent.KEYCODE_TV_MEDIA_CONTEXT_MENU -> {
                dismiss()
                return false
            }
            code.confirmKey() -> {
                if (down && key.repeatCount == 0 && held == 0) armed = code
                if (key.action == KeyEvent.ACTION_UP) {
                    if (held == code) {
                        held = 0
                        if (key.isCanceled) dismiss()
                    }
                    else if (armed == code) {
                        armed = 0
                        if (!key.isCanceled) select(options[index])
                    }
                }
            }
            down && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) -> {
                armed = 0
                index = (index + if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1).coerceIn(options.indices)
            }
            down && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) -> dismiss()
            else -> return code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
        }
        return true
    }
}

private class CardAnchor { var coordinates: LayoutCoordinates? = null }

@Composable
internal fun Modifier.cardOptions(
    interactions: MutableInteractionSource?, click: () -> Unit, choices: () -> List<CardOption>,
): Modifier {
    val menu = LocalCardMenu.current
    val card = remember { CardAnchor() }
    val latest by rememberUpdatedState(choices)
    DisposableEffect(menu, card) { onDispose { menu.detach(card) } }
    return onGloballyPositioned {
        card.coordinates = it
        menu.placed(card, it)
    }.onFocusChanged { if (!it.isFocused) menu.detach(card) }
        .onPreviewKeyEvent { event ->
            menu.press(card, event.nativeKeyEvent, {
                card.coordinates?.takeIf { it.isAttached }?.boundsInRoot()
            }, click) { latest() }
        }
        // A single recognizer owns touch, including cancellation when a shelf scrolls.
        // Key events are still captured above so a held centre key never selects a command.
        .combinedClickable(interactionSource = interactions, indication = null, onClick = click,
            onLongClickLabel = "更多选项", onLongClick = {
                card.coordinates?.takeIf { it.isAttached }?.let { menu.touch(card, it.boundsInRoot(), latest()) }
            })
}

@Composable
internal fun CardMenuOverlay(menu: CardMenuState) {
    if (!menu.showing) return
    val motion = LocalMotion.current
    val reveal = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(Unit) { if (motion) reveal.animateTo(1f, tween(145, easing = LinearOutSlowInEasing)) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().pointerInput(menu) { detectTapGestures { menu.dismiss() } })
        val rect = menu.anchor
        val width = 158.dp
        val height = 10.dp + 40.dp * menu.options.size + 2.dp * (menu.options.size - 1)
        val gap = 13.dp
        val right = with(LocalDensity.current) {
            rect.right + (gap + width + 8.dp).toPx() <= constraints.maxWidth
        }
        Column(Modifier.offset {
            val x = if (right) rect.right + gap.toPx() else rect.left - gap.toPx() - width.toPx()
            val y = rect.center.y - height.toPx() / 2
            val edge = 8.dp.roundToPx()
            IntOffset(x.roundToInt().coerceIn(edge, (constraints.maxWidth - width.roundToPx() - edge).coerceAtLeast(edge)),
                y.roundToInt().coerceIn(edge, (constraints.maxHeight - height.roundToPx() - edge).coerceAtLeast(edge)))
        }.width(width).graphicsLayer {
            alpha = reveal.value
            scaleX = .92f + .08f * reveal.value
            scaleY = scaleX
            transformOrigin = TransformOrigin(if (right) 0f else 1f, .5f)
            shadowElevation = 14.dp.toPx()
            shape = RoundedCornerShape(17.dp)
        }.glass(17.dp, Color(0xF614161D)).padding(5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            menu.options.forEachIndexed { i, option ->
                val active = menu.index == i
                val tint = when {
                    option.danger -> if (active) Color(0xFFAC2D22) else Warn
                    active -> OnLight
                    else -> Ink
                }
                Row(Modifier.fillMaxWidth().height(40.dp)
                    .background(if (active) Ink else Color.Transparent, RoundedCornerShape(12.dp))
                    .semantics { selected = active }.focusProperties { canFocus = false }
                    .clickable { menu.select(option) }.padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Symbol(option.mark, tint, 18.dp)
                    Label(option.title, size = 15, color = tint, bold = true)
                }
            }
        }
    }
}

package me.dearadi.yingjian.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.offline.Download
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import android.view.KeyEvent as NativeKey
import me.dearadi.yingjian.Page
import me.dearadi.yingjian.R
import me.dearadi.yingjian.Theater
import me.dearadi.yingjian.download.SavedItem
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val tabs = listOf(Page.HOME to Mark.HOME, Page.SEARCH to Mark.SEARCH, Page.LIBRARY to Mark.LIBRARY,
    Page.SAVED to Mark.SAVE, Page.SITES to Mark.SITES)

/** A shortcut operates on the current tab, even inside a download folder whose
 * regular Up key leads to its own controls. It never reopens the page. */
internal class TabNavigation {
    private val requesters = tabs.associate { it.first to FocusRequester() }
    fun tab(page: Page) = requesters.getValue(page)
    val homeCard = FocusRequester()
    var homeReady by mutableStateOf(false)
    val jumps = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    var focused by mutableStateOf<Page?>(null)
        private set

    fun focusChanged(page: Page, hasFocus: Boolean) {
        if (hasFocus) focused = page else if (focused == page) focused = null
    }

    // Automatic focus recovery (for example, opening a folder) is not a tab change.
    fun move(current: Page, direction: Int, request: (Page) -> Boolean, open: (Page) -> Unit) {
        val index = tabs.indexOfFirst { it.first == current }
        if (index < 0) return
        val target = tabs.getOrNull(index + direction)?.first ?: return
        if (request(target)) open(target)
    }

    fun shouldEnterContent(page: Page) = focused != page
}

internal val LocalTabs = staticCompositionLocalOf<TabNavigation> { error("Missing tab navigation") }

internal fun Page.handlesMenu(code: Int, repeats: Int = 0) = tabs.any { it.first == this } &&
    (code == NativeKey.KEYCODE_MENU || code == NativeKey.KEYCODE_TV_CONTENTS_MENU ||
        code == NativeKey.KEYCODE_TV_MEDIA_CONTEXT_MENU ||
        // Some projectors consume MENU before Android dispatches it to the app.
        code == NativeKey.KEYCODE_DPAD_UP && repeats > 0)

@Composable
internal fun Modifier.tabShortcut(page: Page): Modifier {
    val nav = LocalTabs.current
    val keyboard = LocalSoftwareKeyboardController.current
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (!page.handlesMenu(key.keyCode, key.repeatCount)) return@onPreviewKeyEvent false
        val trigger = if (key.keyCode == NativeKey.KEYCODE_DPAD_UP) 1 else 0
        if (key.action == NativeKey.ACTION_DOWN && key.repeatCount == trigger) {
            keyboard?.hide()
            nav.tab(page).requestFocus()
            nav.jumps.tryEmit(Unit)
        }
        true
    }
}

@Composable
internal fun OnJumpToTop(reset: suspend () -> Unit) {
    val nav = LocalTabs.current
    val front = LocalFront.current
    val latest by rememberUpdatedState(reset)
    LaunchedEffect(nav, front) {
        if (front) nav.jumps.collect { latest() }
    }
}

@Composable
internal fun Wordmark(modifier: Modifier = Modifier, intro: LaunchIntro? = null) {
    Box(modifier) {
        val anchor = if (intro == null) Modifier else Modifier.onGloballyPositioned {
            intro.target = it.boundsInRoot()
        }.graphicsLayer { alpha = 0f }
        Image(painterResource(R.drawable.wordmark), "弧光", Modifier.size(97.dp, 32.dp).then(anchor))
    }
}

@Composable
internal fun wallTime(): String {
    val now by produceState(LocalTime.now()) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L)
            value = LocalTime.now()
        }
    }
    val clock = remember { DateTimeFormatter.ofPattern("HH:mm") }
    return now.format(clock)
}

@Composable
internal fun Navigation(vm: Theater, items: List<SavedItem>, intro: LaunchIntro? = null) {
    val nav = LocalTabs.current
    val home = vm.page == Page.HOME
    val motion = LocalMotion.current
    val manager = LocalFocusManager.current
    val current = tabs.indexOfFirst { it.first == vm.page }.coerceAtLeast(0)
    val offset = animateFloatAsState(current.toFloat(),
        animationSpec = if (motion) spring(.86f, 600f) else snap(), label = "active tab")
    val width = 51.dp
    val room = 39.dp
    val color by animateColorAsState(if (nav.focused == vm.page) Ink else Color(0x47FFFFFF),
        if (motion) tween(105) else snap(), label = "focus material")
    Row(Modifier.fillMaxWidth().height(83.dp).padding(horizontal = Edge), verticalAlignment = Alignment.CenterVertically) {
        Wordmark(Modifier.weight(1f), intro)
        Box(Modifier.glass(fill = Color(0xA614161D)).padding(4.dp).height(38.dp)) {
            Box(Modifier.width(width + room).fillMaxHeight().graphicsLayer {
                translationX = width.toPx() * offset.value
            }.clip(Pill).background(color))
            Row(Modifier.onPreviewKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) {
                    nav.move(vm.page, step, { nav.tab(it).requestFocus() }, vm::open)
                }
                true
            }.focusGroup()) {
                tabs.forEachIndexed { i, (page, mark) ->
                    val active = current == i
                    val source = remember { MutableInteractionSource() }
                    val pressed by source.collectIsPressedAsState()
                    val tint by animateColorAsState(when {
                        nav.focused == page -> OnLight
                        active -> Ink
                        else -> Color(0xE4EFF0F6)
                    }, if (motion) tween(120) else snap(), label = "tab text")
                    val size = animateFloatAsState(if (pressed && motion) .9f else 1f, spring(.78f, 680f), label = "tab push")
                    val expansion by animateDpAsState(if (active) room else 0.dp,
                        if (motion) tween(175) else snap(), label = "tab label")
                    Row(Modifier.width(width + expansion).fillMaxHeight().focusRequester(nav.tab(page))
                        .focusProperties {
                            canFocus = active || nav.focused != null
                            if (home) down = if (nav.homeReady) nav.homeCard else FocusRequester.Cancel
                        }
                        .onFocusChanged { nav.focusChanged(page, it.isFocused) }
                        .semantics { contentDescription = page.label; selected = active }
                        .graphicsLayer { scaleX = size.value; scaleY = size.value }
                        .clickable(interactionSource = source, indication = null) {
                            if (vm.page == page) {
                                if (page == Page.HOME) vm.refreshCharts()
                                if (page == Page.SAVED && vm.downloadFolder != null) vm.leaveFolder()
                                else manager.moveFocus(FocusDirection.Down)
                            } else vm.open(page)
                        }, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Symbol(mark, tint, 19.dp)
                        if (active && expansion > 14.dp) {
                            val alpha = ((expansion.value - 14f) / 25f).coerceIn(0f, 1f)
                            Box(Modifier.width(expansion).graphicsLayer { this.alpha = alpha }, Alignment.CenterEnd) {
                                Label(page.label, 15, tint, true, modifier = Modifier.requiredWidth(31.dp).clearAndSetSemantics { })
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (items.any { it.state == Download.STATE_DOWNLOADING }) {
                Symbol(Mark.SAVE, Ink, 17.dp)
                Spacer(Modifier.width(15.dp))
            }
            Label(wallTime(), 17, Ink, true, spacing = .45f)
        }
    }
}

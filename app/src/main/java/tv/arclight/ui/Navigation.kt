package tv.arclight.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.offline.Download
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import android.view.KeyEvent as NativeKey
import tv.arclight.Page
import tv.arclight.R
import tv.arclight.Theater
import tv.arclight.download.SavedItem
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.sign

private val tabs = listOf(Page.HOME to Mark.HOME, Page.SEARCH to Mark.SEARCH, Page.LIBRARY to Mark.LIBRARY,
    Page.SAVED to Mark.SAVE, Page.SITES to Mark.SITES)

private val Page.tabSlot get() = tabs.indexOfFirst { it.first == this }
internal fun tabDirection(from: Page, to: Page): Int =
    if (from.tabSlot < 0 || to.tabSlot < 0) 0 else to.tabSlot.compareTo(from.tabSlot)

internal fun <T> tabSlide() = tween<T>(280, easing = FastOutSlowInEasing)

@Composable
internal fun browseTransition(page: Page, slidingTabs: Boolean): Transition<Page> {
    val state = remember { MutableTransitionState(page) }
    // Keep two adjacent edges on screen. If more tabs are tapped mid-slide, only the
    // latest destination should enter after this pair settles.
    LaunchedEffect(page, slidingTabs) {
        if (slidingTabs && tabDirection(state.targetState, page) != 0) {
            snapshotFlow { state.isIdle }.first { it }
        }
        state.targetState = page
    }
    return rememberTransition(state, label = "browse pages")
}

/** TV pages share the wallpaper. Dispose the old tree immediately, including its
 * focus handlers and image work. Only the incoming layer moves, without alpha buffers. */
@Composable
internal fun TvPage(page: Page, motion: Boolean, content: @Composable (Page, Modifier) -> Unit) {
    // Commit the focus change first. Building the destination on the same frame
    // delays the first visible feedback, especially for the settings controls.
    var displayed by remember { mutableStateOf(page) }
    var direction by remember { mutableIntStateOf(0) }
    LaunchedEffect(page) {
        direction = if (page == Page.HOME) 0 else tabDirection(displayed, page)
        displayed = page
    }
    key(displayed) {
        val start = direction
        val entry = if (!motion || start == 0) Modifier else {
            val shift = remember { Animatable(start.toFloat()) }
            LaunchedEffect(Unit) { shift.animateTo(0f, tween(155, easing = LinearOutSlowInEasing)) }
            Modifier.graphicsLayer { translationX = 10.dp.toPx() * shift.value }
        }
        content(displayed, entry)
    }
}

/** A shortcut operates on the current tab, even inside a download folder whose
 * regular Up key leads to its own controls. It never reopens the page. */
internal class TabNavigation {
    private val requesters = tabs.associate { it.first to FocusRequester() }
    fun tab(page: Page) = requesters.getValue(page)
    val homeCard = FocusRequester()
    var homeReady by mutableStateOf(false)
    val jumps = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    // A menu command can arrive while the first shelf is still awaiting layout.
    var jumpNumber = 0L
        private set
    fun jumpToTop() {
        jumpNumber++
        jumps.tryEmit(Unit)
    }

    fun enterHomeShelf(since: Long, waitingForFirstCard: Boolean) =
        since == jumpNumber && (waitingForFirstCard || shouldEnterContent(Page.HOME))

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
    val input = LocalInputModeManager.current
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (!page.handlesMenu(key.keyCode, key.repeatCount)) return@onPreviewKeyEvent false
        val trigger = if (key.keyCode == NativeKey.KEYCODE_DPAD_UP) 1 else 0
        if (key.action == NativeKey.ACTION_DOWN && key.repeatCount == trigger) {
            keyboard?.hide()
            // Some menu keys do not switch a touchscreen out of touch mode.
            if (input.inputMode != InputMode.Keyboard) input.requestInputMode(InputMode.Keyboard)
            nav.tab(page).requestFocus()
            nav.jumpToTop()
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
internal fun Navigation(vm: Theater, items: List<SavedItem>, pages: Transition<Page>?, intro: LaunchIntro? = null) {
    val nav = LocalTabs.current
    val home = vm.page == Page.HOME
    val motion = LocalMotion.current
    val manager = LocalFocusManager.current
    val layout = LocalLayout.current
    if (layout.portrait) {
        val offset = requireNotNull(pages).animateFloat(transitionSpec = {
            if (motion && tabDirection(initialState, targetState) != 0) tabSlide() else snap()
        }, label = "phone tab position") { it.tabSlot.coerceAtLeast(0).toFloat() }
        PhoneNavigation(vm, items.any { it.state == Download.STATE_DOWNLOADING }, intro, offset)
        return
    }
    val tv = LocalTvBrowsing.current
    val current = vm.page.tabSlot.coerceAtLeast(0)
    val offset = if (!motion) rememberUpdatedState(current.toFloat()) else animateFloatAsState(current.toFloat(),
        animationSpec = if (tv) spring(1f, 460f) else spring(.86f, 600f), label = "active tab")
    val width = layout.tabWidth
    val room = 39.dp
    val phone = remember { FocusRequester() }
    val queue = remember { FocusRequester() }
    val showPhone = vm.app.online && layout.headerQr
    val showClock = !layout.headerQr || layout.contentWidth >= 628.dp
    val focused = if (tv) nav.focused != null else nav.focused == vm.page
    val color = animateColorAsState(if (focused) Ink else Color(0x47FFFFFF),
        if (motion) tween(105) else snap(), label = "focus material")
    val interactions = remember { tabs.map { MutableInteractionSource() } }
    Box(Modifier.fillMaxWidth().safeDrawingPadding().height(layout.header).padding(horizontal = Edge)) {
        Row(Modifier.fillMaxSize().graphicsLayer { alpha = if (layout.width < 515.dp) 0f else 1f }, verticalAlignment = Alignment.CenterVertically) {
            Wordmark(Modifier.weight(1f), intro)
            if (layout.contentWidth >= 692.dp && items.any { it.state == Download.STATE_DOWNLOADING }) {
                Symbol(Mark.SAVE, Ink, 17.dp)
                Spacer(Modifier.width(12.dp))
            }
            if (layout.headerQr) {
                // Android can query the outgoing focus tree after the player has become vm.page.
                val returnTab = nav.tab(tabs[current].first)
                if (showPhone) {
                    RemoteQrAction(vm.remote, Modifier.focusRequester(phone).focusProperties { left = returnTab; right = queue })
                    Spacer(Modifier.width(9.dp))
                }
                QueueAction(vm, Modifier.focusRequester(queue).focusProperties {
                    left = if (showPhone) phone else returnTab
                    right = FocusRequester.Cancel
                })
                if (showClock) Spacer(Modifier.width(12.dp))
            }
            if (showClock) Label(wallTime(), size = 17, color = Ink, bold = true, spacing = .45f)
        }
        Box(Modifier.align(Alignment.Center)
            .glass(fill = Color(0xA614161D)).padding(4.dp).height(if (layout.narrow) 42.dp else 38.dp)) {
            val marker = Modifier.width(width + room).fillMaxHeight().graphicsLayer {
                val stride = if (tv) width.roundToPx().toFloat() else width.toPx()
                translationX = stride * offset.value
            }.clip(Pill).drawBehind { drawRect(color.value) }
            if (tv) TvTabMarker(marker, offset, room, focused, interactions[current])
            else Box(marker)
            Row(Modifier.onPreviewKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) {
                    if (layout.headerQr && step == 1 && vm.page == Page.SITES) (if (showPhone) phone else queue).requestFocus()
                    else nav.move(vm.page, step, { nav.tab(it).requestFocus() }, vm::open)
                }
                true
            }.focusGroup()) {
                tabs.forEachIndexed { i, (page, mark) ->
                    val active = current == i
                    val source = interactions[i]
                    val pressed by source.collectIsPressedAsState()
                    val size = animateFloatAsState(if (pressed && motion) .9f else 1f, spring(.78f, 680f), label = "tab push")
                    val extra = if (active) room else 0.dp
                    val expansion = if (tv || !motion) extra else animateDpAsState(extra, tween(175), label = "tab label").value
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
                        if (tv) TvTabIcon(i, current, mark, offset, room)
                        else TouchTabFace(mark, page.label, active, nav.focused == page, expansion)
                    }
                }
            }
        }
    }
}

// 两个相邻栏目的权重始终相加为 1。连按和反向都只取当前画面的位置。
internal fun tabWeight(index: Int, position: Float): Float {
    val weight = (.5f + (.5f - abs(index - position)) / .7f).coerceIn(0f, 1f)
    return weight * weight * (3f - 2f * weight)
}

@Composable
internal fun TvTabMarker(
    modifier: Modifier, position: State<Float>, room: Dp, focused: Boolean, source: MutableInteractionSource,
) {
    val motion = LocalMotion.current
    val tint by animateColorAsState(if (focused) OnLight else Ink, if (motion) tween(105) else snap(), label = "标记文字")
    val pressed by source.collectIsPressedAsState()
    val pressScale = animateFloatAsState(if (pressed && motion) .9f else 1f, spring(.78f, 680f), label = "顶栏按下")
    // 焦点和读屏仍由下方的五个点击区域管理。文字跟着选中条走，滑动时无需重排顶栏。
    Box(modifier.clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        tabs.forEachIndexed { index, (page, mark) ->
            Row(Modifier.graphicsLayer {
                val offset = position.value
                val weight = tabWeight(index, offset)
                alpha = weight
                translationY = 19.dp.toPx() * (index - offset).sign * (1f - weight)
                scaleX = pressScale.value * (.84f + .16f * weight)
                scaleY = scaleX
            }, verticalAlignment = Alignment.CenterVertically) {
                Symbol(mark, tint, 19.dp)
                Box(Modifier.width(room), contentAlignment = Alignment.CenterEnd) {
                    Label(page.label, size = 15, color = tint, bold = true, modifier = Modifier.requiredWidth(31.dp))
                }
            }
        }
    }
}

@Composable
private fun TvTabIcon(index: Int, current: Int, mark: Mark, position: State<Float>, room: Dp) {
    // 点击区域立即对准新页面。未选中的图标只在标记外侧显示，不从白色底板上穿过。
    val anchor = when {
        index > current -> 1f
        index == current -> .5f
        else -> 0f
    }
    Box(Modifier.graphicsLayer {
        val distance = index - position.value
        alpha = ((abs(distance) - .5f) * 2f).coerceIn(0f, 1f)
        translationX = room.toPx() * ((if (distance > 0f) 1f else 0f) - anchor) +
            distance.sign * 10.dp.toPx() * (1f - alpha)
    }) { Symbol(mark, Color(0xE4EFF0F6), 19.dp) }
}

@Composable
private fun TouchTabFace(mark: Mark, label: String, active: Boolean, focused: Boolean, expansion: Dp) {
    val tint by animateColorAsState(when {
        active && focused -> OnLight
        active -> Ink
        else -> Color(0xE4EFF0F6)
    }, if (LocalMotion.current) tween(120) else snap(), label = "tab text")
    Symbol(mark, tint, 19.dp)
    if (active && expansion > 14.dp) {
        Box(Modifier.width(expansion).graphicsLayer {
            alpha = ((expansion.value - 14f) / 25f).coerceIn(0f, 1f)
        }, Alignment.CenterEnd) {
            Label(label, size = 15, color = tint, bold = true, modifier = Modifier.requiredWidth(31.dp).clearAndSetSemantics { })
        }
    }
}

@Composable
private fun PhoneNavigation(vm: Theater, downloading: Boolean, intro: LaunchIntro?, offset: State<Float>) {
    val nav = LocalTabs.current
    val layout = LocalLayout.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Extend the fades behind a camera cutout. Padding the entire overlay leaves a
    // hard horizontal seam exactly where the phone's status bar would end.
    val safe = WindowInsets.safeDrawing.exclude(WindowInsets.ime)
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0x9908090C), Color.Transparent)))
            .windowInsetsPadding(safe.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .height(layout.header)
            .padding(horizontal = Edge), verticalAlignment = Alignment.CenterVertically) {
            Wordmark(Modifier.weight(1f), intro)
            if (downloading && layout.contentWidth >= 298.dp) {
                Symbol(Mark.SAVE, Accent, 17.dp)
                Spacer(Modifier.width(10.dp))
            }
            if (vm.app.online && layout.headerQr) {
                RemoteQrAction(vm.remote)
                Spacer(Modifier.width(10.dp))
            }
            if (layout.headerQr) {
                QueueAction(vm)
                Spacer(Modifier.width(10.dp))
            }
            Label(wallTime(), size = 16, color = Ink, bold = true, spacing = .45f)
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Night.copy(.85f), Night)))
            .windowInsetsPadding(safe.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .height(layout.bottomBar)
            .padding(horizontal = Edge), contentAlignment = Alignment.Center) {
            val shape = RoundedCornerShape(28.dp)
            Box(Modifier.widthIn(max = 470.dp).fillMaxWidth().height(66.dp)
                .glass(30.dp, Color(0xEB0C111C), .8f).padding(5.dp)) {
                // Keep the indicator rigid even when moving across several tabs.
                Box(Modifier.fillMaxWidth(1f / tabs.size).fillMaxHeight().graphicsLayer {
                    translationX = size.width * offset.value
                }.background(Brush.verticalGradient(listOf(Ink, Color(0xFFD3E8FC))), shape)
                    .border(1.dp, Ink, shape))
                Row(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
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
                    tabs.forEachIndexed { index, (page, icon) ->
                        val active = vm.page == page
                        val source = remember { MutableInteractionSource() }
                        val tint by remember(offset, index) {
                            derivedStateOf {
                                val distance = kotlin.math.abs(offset.value - index)
                                lerp(OnLight, Secondary, ((distance - .18f) / .55f).coerceIn(0f, 1f))
                            }
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().focusRequester(nav.tab(page))
                            .onFocusChanged { nav.focusChanged(page, it.isFocused) }
                            .semantics { contentDescription = page.label; selected = active; role = Role.Tab }
                            .clickable(interactionSource = source, indication = null) {
                                keyboard?.hide()
                                when {
                                    !active -> vm.open(page)
                                    page == Page.SAVED && vm.downloadFolder != null -> vm.leaveFolder()
                                    else -> {
                                        nav.jumpToTop()
                                        if (page == Page.HOME) vm.refreshCharts()
                                    }
                                }
                            }, horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                            Symbol(icon, tint, 20.dp)
                            Label(page.label, size = 11, color = tint, bold = active, modifier = Modifier.clearAndSetSemantics { })
                        }
                    }
                }
            }
        }
    }
}

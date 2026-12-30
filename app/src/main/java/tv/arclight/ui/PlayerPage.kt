package tv.arclight.ui

import android.os.SystemClock
import android.view.KeyEvent as NativeKey
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.compose.ContentFrame
import kotlinx.coroutines.delay
import tv.arclight.Theater
import tv.arclight.Viewing
import tv.arclight.data.SkipPart
import tv.arclight.playback.Playback

private const val CONTROL_HOLD_MS = 4_300L
private const val NOTICE_AFTER_BAR_MS = 1_500L
internal const val PLAYER_EXIT_HINT = "再按一次返回键退出播放"

// Only FULL has focusable buttons. Playback and visibility are independent.
private enum class PlayerBar { HIDDEN, OPENING, SEEK, FULL }

internal class PlayerExitConfirmation {
    var deadline by mutableLongStateOf(0L)
        private set

    fun clear() { deadline = 0L }

    fun press(now: Long): Boolean {
        // A late UI timer must never enlarge the confirmation window.
        if (now < deadline) {
            clear()
            return true
        }
        deadline = now + 2_000L
        return false
    }
}

@Composable
fun PlayerPage(vm: Theater, viewing: Viewing) {
    key(viewing.instance) {
        PlayerSession(vm, viewing)
    }
}

@Composable
private fun PlayerSession(vm: Theater, viewing: Viewing) {
    val scope = rememberCoroutineScope()
    val c = remember { Playback(vm, viewing, scope) }
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val seeker = remember(c.choice) { SeekPreview() }
    val currentSeek by rememberUpdatedState(seeker)
    val exit = remember(c, c.choice) { PlayerExitConfirmation() }
    val currentExit by rememberUpdatedState(exit)
    DisposableEffect(c, lifecycle) {
        val original = view.keepScreenOn
        view.keepScreenOn = true
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) currentExit.clear()
            if (event == Lifecycle.Event.ON_STOP) {
                currentSeek.cancel()
                c.stopForBackground()
            }
            if (event == Lifecycle.Event.ON_START) c.foreground()
        }
        lifecycle.addObserver(observer)
        c.start()
        vm.remote.attach(c)
        onDispose {
            lifecycle.removeObserver(observer)
            view.keepScreenOn = original
            vm.remote.detach(c)
            c.release()
        }
    }
    LaunchedEffect(c) {
        while (true) {
            delay(250)
            c.tick()
            vm.remote.sleepIfDue(c)
        }
    }

    var bar by remember(c.choice) { mutableStateOf(PlayerBar.OPENING) }
    var activity by remember { mutableIntStateOf(0) }
    val panes = remember(c.choice) { mutableStateListOf<PlayerPane>() }
    val pane = panes.lastOrNull()
    var restore by remember { mutableStateOf<PlayerPane?>(null) }
    if (c.ended && !c.sleepPaused) {
        // Re-evaluate if another phone replaces the front item while its details are loading.
        val plan = vm.remote.plan
        LaunchedEffect(c.choice, plan.items.firstOrNull()?.id, plan.atEnd, c.seriesFirst) { vm.remote.finished(c) }
    }
    val scrubbing = seeker.target != null
    // One captured key belongs to one episode even if the next starts before key-up.
    var capturedRight by remember { mutableStateOf(false) }
    var dismissed by remember(c.choice, c.playing, c.ended, c.failure) { mutableStateOf(false) }
    val stopped = c.ended || c.failure.isNotBlank()
    val paused = c.paused && !stopped && !c.searching
    val controls = (bar == PlayerBar.FULL || stopped && !dismissed) && !c.searching && pane == null
    val controlsState = remember { MutableTransitionState(controls) }
    controlsState.targetState = controls
    val remote = vm.remote
    val cornerCode = paused && pane == null && remote.enabled && remote.address.isNotBlank() && !remote.panel
    val layout = LocalLayout.current
    var barHeight by remember { mutableIntStateOf(0) }
    val seekState = remember { MutableTransitionState(false) }
    val timeline = !controls && !paused && !stopped && !c.searching && pane == null &&
        (bar == PlayerBar.OPENING || bar == PlayerBar.SEEK || scrubbing)
    seekState.targetState = timeline
    val root = remember { FocusRequester() }
    val motion = LocalMotion.current
    val automatic = c.skipOptions?.automatic == true
    val part = c.skipPart?.takeIf { pane == null && !scrubbing && !c.buffering && c.playing &&
        !c.searching && !c.ended && c.failure.isBlank() && exit.deadline == 0L }
    val shortcut = part?.takeUnless { automatic || controls }
    LaunchedEffect(c, c.videoStart, part, automatic) {
        if (automatic && part != null) c.skip(part)
    }
    fun close() {
        panes.clear()
        restore = null
        activity++
    }
    fun back() {
        restore = panes.removeLastOrNull()
        if (panes.isEmpty()) restore = null
        activity++
    }
    fun open(next: PlayerPane) {
        exit.clear()
        restore = null
        panes.add(next)
    }
    fun hideBars() {
        exit.clear()
        seeker.cancel()
        dismissed = true
        bar = PlayerBar.HIDDEN
    }
    fun showBars() {
        if (c.searching) return
        exit.clear()
        seeker.cancel()
        bar = PlayerBar.FULL
        activity++
    }
    val tap by rememberUpdatedState {
        when {
            pane != null -> close()
            controls -> hideBars()
            else -> showBars()
        }
    }
    fun toggle() {
        exit.clear()
        if (!controls || stopped) hideBars()
        c.toggle()
    }
    val doubleTap by rememberUpdatedState {
        if (pane == null && !c.searching && c.failure.isBlank()) {
            activity++
            toggle()
        }
    }
    fun pulse() {
        if (!controls && !paused) bar = PlayerBar.SEEK
    }

    val deadline = exit.deadline
    LaunchedEffect(paused) {
        // A media-session pause may dismiss a temporary timeline, never the button row.
        if (paused && bar != PlayerBar.FULL && pane == null) hideBars()
    }
    LaunchedEffect(exit, deadline) {
        if (deadline == 0L) return@LaunchedEffect
        delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        if (exit.deadline == deadline) exit.clear()
    }
    LaunchedEffect(activity, c.playing, c.videoStart, bar, pane, scrubbing) {
        if (c.playing && bar != PlayerBar.HIDDEN && pane == null && !scrubbing) {
            delay(if (bar == PlayerBar.SEEK) 1_500L else CONTROL_HOLD_MS)
            if (c.player.playWhenReady) bar = PlayerBar.HIDDEN
        }
    }
    LaunchedEffect(controls, pane) {
        if (controls) exit.clear()
        else if (pane == null) root.requestFocus()
    }
    BackHandler {
        when {
            pane != null -> back()
            // Closing either timeline is a complete action, independent of the exit gesture.
            controls || timeline || scrubbing -> hideBars()
            // Only an unqualified system Back needs confirmation. The exit button is explicit.
            exit.press(SystemClock.elapsedRealtime()) -> vm.leavePlayer()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)
        .onPreviewKeyEvent { key ->
            val event = key.nativeKeyEvent
            val code = event.keyCode
            if (code == NativeKey.KEYCODE_DPAD_RIGHT && capturedRight) {
                if (event.action == NativeKey.ACTION_UP || event.repeatCount == 0) capturedRight = false
                if (event.action == NativeKey.ACTION_UP || event.repeatCount != 0) return@onPreviewKeyEvent true
            }
            if (event.action == NativeKey.ACTION_DOWN && code != NativeKey.KEYCODE_BACK &&
                code != NativeKey.KEYCODE_DPAD_CENTER && code != NativeKey.KEYCODE_ENTER &&
                code != NativeKey.KEYCODE_NUMPAD_ENTER) exit.clear()
            val direction = when (code) {
                NativeKey.KEYCODE_DPAD_RIGHT -> 1
                NativeKey.KEYCODE_DPAD_LEFT -> -1
                else -> 0
            }
            if (pane != null) {
                if (direction == -1 && pane != PlayerPane.EPISODES && event.action == NativeKey.ACTION_DOWN) {
                    if (event.repeatCount == 0) back()
                    return@onPreviewKeyEvent true
                }
                return@onPreviewKeyEvent false
            }
            if (key.type == KeyEventType.KeyUp) {
                if (direction == 0 || seeker.target == null) return@onPreviewKeyEvent false
                if (event.isCanceled) seeker.cancel() else seeker.finish(direction)?.let(c::seekTo)
                activity++
                pulse()
                return@onPreviewKeyEvent true
            }
            if (key.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (direction == 1 && event.repeatCount == 0 && shortcut != null) {
                capturedRight = true
                c.skip(shortcut)
                return@onPreviewKeyEvent true
            }
            val vertical = code == NativeKey.KEYCODE_DPAD_UP || code == NativeKey.KEYCODE_DPAD_DOWN
            val menu = code == NativeKey.KEYCODE_MENU || code == NativeKey.KEYCODE_TV_CONTENTS_MENU ||
                code == NativeKey.KEYCODE_TV_MEDIA_CONTEXT_MENU
            if (vertical || menu) {
                // One physical press changes the overlay once, even as focus moves to a button.
                if (event.repeatCount == 0) {
                    if (controls || code == NativeKey.KEYCODE_DPAD_UP) {
                        hideBars()
                    } else showBars()
                }
                return@onPreviewKeyEvent true
            }
            activity++
            if (direction != 0 && !controls) {
                if (!c.searching && c.failure.isEmpty()) {
                    seeker.arrow(direction, event.eventTime - event.downTime, c.progress, c.length)
                    pulse()
                }
                return@onPreviewKeyEvent true
            }
            when (code) {
                NativeKey.KEYCODE_MEDIA_PLAY_PAUSE -> { if (event.repeatCount == 0) toggle(); true }
                NativeKey.KEYCODE_MEDIA_PLAY -> { if (c.ended) toggle() else c.player.play(); true }
                NativeKey.KEYCODE_MEDIA_PAUSE -> { c.player.pause(); true }
                NativeKey.KEYCODE_MEDIA_FAST_FORWARD -> { c.seek(10_000); pulse(); true }
                NativeKey.KEYCODE_MEDIA_REWIND -> { c.seek(-10_000); pulse(); true }
                NativeKey.KEYCODE_MEDIA_PREVIOUS, NativeKey.KEYCODE_MEDIA_NEXT -> {
                    if (event.repeatCount == 0) c.adjacent(if (code == NativeKey.KEYCODE_MEDIA_NEXT) 1 else -1)
                    true
                }
                NativeKey.KEYCODE_DPAD_CENTER, NativeKey.KEYCODE_ENTER, NativeKey.KEYCODE_NUMPAD_ENTER -> {
                    if (controls) false else {
                        if (event.repeatCount == 0) toggle()
                        true
                    }
                }
                else -> false
            }
        }.focusRequester(root).focusable(!controls && pane == null), contentAlignment = Alignment.Center) {
        ContentFrame(player = c.player, modifier = Modifier.fillMaxSize(),
            contentScale = if (c.crop) ContentScale.Crop else ContentScale.Fit)
        AndroidView(factory = { SubtitleView(it).apply { setUserDefaultStyle(); setUserDefaultTextSize() } },
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = when {
                !controls -> 10.dp
                LocalLayout.current.splitControls -> 215.dp
                LocalLayout.current.short -> 140.dp
                else -> 175.dp
            }),
            update = { it.setCues(c.captions) })
        // The picture sits below the controls. Resolve the tap count before changing
        // either the overlay or playback, and discard pending taps on episode changes.
        Box(Modifier.matchParentSize().pointerInput(c.choice, pane) {
            detectTapGestures(onDoubleTap = { doubleTap() }, onTap = { tap() })
        })
        PlayerStatus(c, motion)
        AnimatedVisibility(visibleState = controlsState, modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (motion) fadeIn(tween(185)) + slideInVertically(tween(260, easing = LinearOutSlowInEasing)) { it / 5 }
                else EnterTransition.None,
            exit = if (motion) fadeOut(tween(180)) + slideOutVertically(tween(200)) { it / 6 }
                else ExitTransition.None) {
            CompositionLocalProvider(LocalAutoFocus provides controls) {
                PlayerControls(c, seeker, controls, Modifier.focusProperties { canFocus = controls }
                    .onSizeChanged { barHeight = it.height },
                    ::open, ::toggle, { activity++ }, exit = vm::leavePlayer,
                    remote = if (vm.app.online) remote::open else null,
                    reserveCorner = layout.codeBesideTitle && cornerCode)
            }
        }
        AnimatedVisibility(visibleState = seekState,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (motion) fadeIn(tween(85)) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(180)) else ExitTransition.None) {
            Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE505060B))))
                .safeDrawingPadding().padding(horizontal = Edge).padding(top = 52.dp, bottom = 24.dp)) { Timeline(c, seeker) }
        }
        val barsGone = !controlsState.currentState && controlsState.isIdle &&
            !seekState.currentState && seekState.isIdle
        PlaybackNotice(c, pane == null, barsGone, deadline != 0L,
            Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 24.dp))
        if (shortcut != null) {
            val bottom by animateDpAsState(if (timeline || seekState.currentState) 86.dp else 43.dp,
                if (motion) tween(190) else snap(), label = "skip hint position")
            Row(Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = Edge, bottom = bottom)
                .glass(22.dp, Color(0xD013141A)).focusProperties { canFocus = false }
                .clickable { c.skip(shortcut) }.padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp).background(Ink, Pill), Alignment.Center) {
                    Symbol(Mark.CHEVRON, OnLight, 13.dp)
                }
                val hint = if (LocalLayout.current.compact) "" else "按右键"
                Label(hint + if (shortcut == SkipPart.INTRO) "跳过片头" else "播放下一集", size = 14, color = Ink, bold = true)
            }
        }
        val drawer = pane?.takeUnless { it == PlayerPane.DOWNLOAD || it == PlayerPane.SOURCES || it == PlayerPane.QUEUE }
        AnimatedContent(drawer, Modifier.align(Alignment.CenterEnd), transitionSpec = {
            if (motion) (fadeIn(tween(165)) + slideInHorizontally(tween(215, easing = LinearOutSlowInEasing)) { it / 26 })
                .togetherWith(fadeOut(tween(120))) else EnterTransition.None.togetherWith(ExitTransition.None)
        }, label = "player options") { showing ->
            if (showing != null) {
                CompositionLocalProvider(LocalAutoFocus provides (showing == drawer), LocalFront provides (showing == drawer)) {
                    PlaybackOptions(c, showing, c.crop, { c.crop = it }, restore, ::open, ::back, ::close)
                }
            } else Spacer(Modifier.fillMaxSize())
        }
        AnimatedVisibility(paused && !controls && pane == null,
            enter = if (motion) fadeIn(tween(135)) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(90)) else ExitTransition.None) {
            PausedPicture(seeker.target ?: c.progress, c.length, Modifier.fillMaxSize())
        }
        if (paused) {
            val raised = controls || controlsState.currentState
            val moveClock = cornerCode && layout.short && raised
            PauseClock(Modifier.align(if (moveClock) Alignment.TopStart else Alignment.TopEnd)
                .safeDrawingPadding().padding(horizontal = Edge).padding(top = 25.dp))
            if (cornerCode) {
                // On narrow screens use the measured title height, including system font scaling.
                val bottom = when {
                    !raised -> 32.dp
                    layout.codeBesideTitle -> layout.pauseCodeInset
                    else -> (with(LocalDensity.current) { barHeight.toDp() } - 36.dp).coerceAtLeast(layout.pauseCodeInset)
                }
                PauseRemoteCode(remote, Modifier.align(Alignment.BottomEnd).safeDrawingPadding()
                    .padding(end = Edge, bottom = bottom, top = if (moveClock) 8.dp else 64.dp))
            }
        }
    }
    when (pane) {
        PlayerPane.SOURCES -> AlternativesSheet(vm, c.choice, ::close) { next, keep -> c.choose(next, keep, preferLocal = false) }
        PlayerPane.DOWNLOAD -> DownloadSheet(vm, c.choice, ::close)
        PlayerPane.QUEUE -> QueueSheet(vm, c, ::close)
        else -> Unit
    }
}

internal const val VIDEO_NOTICE = "视频来自第三方，请勿轻信片中广告"

@Composable
private fun PlaybackNotice(c: Playback, visible: Boolean, barsGone: Boolean, confirmExit: Boolean, modifier: Modifier) {
    val start = c.videoStart
    var warning by remember(c, start) { mutableStateOf(start > 0) }
    var hadBar by remember(c, start) { mutableStateOf(false) }
    val motion = LocalMotion.current
    LaunchedEffect(c, start, barsGone, visible) {
        if (!warning) return@LaunchedEffect
        if (!barsGone) hadBar = true
        if (!visible || !barsGone) return@LaunchedEffect
        // A late first frame or automatic episode change can arrive with no bar.
        if (!hadBar) delay(CONTROL_HOLD_MS)
        delay(NOTICE_AFTER_BAR_MS)
        warning = false
    }
    Column(modifier.widthIn(max = 535.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        AnimatedVisibility(warning && visible && !c.paused && !c.searching && c.failure.isBlank() && !c.ended,
            enter = if (motion) fadeIn(tween(210)) + slideInVertically(tween(240)) { -it / 4 } else EnterTransition.None,
            exit = if (motion) fadeOut(tween(320)) else ExitTransition.None) {
            Row(Modifier.background(Color(0xAD090A0F), Pill).padding(horizontal = 15.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Symbol(Mark.INFO, Ink, 15.dp)
                Label(VIDEO_NOTICE, size = 14, color = Ink)
            }
        }
        val tip = if (confirmExit) PLAYER_EXIT_HINT else c.tip
        if (tip.isNotBlank() && visible) {
            Label(tip, size = 14, color = Ink, bold = true, modifier = Modifier.glass(fill = Color(0xD51A1A21))
                .padding(horizontal = 17.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun PlayerStatus(c: Playback, motion: Boolean) {
    val message = when {
        c.failure.isNotEmpty() -> c.failure
        c.searching -> "正在匹配同一集的其他线路…"
        c.buffering && c.waiting >= 1 -> when {
            c.saved?.completed == true -> "正在读取本地视频"
            c.saved != null -> {
                val percent = c.saved?.percent?.takeIf { it >= 0 }
                (if (c.progress < 1000) "等待开头片段" else "等待下载至 ${duration(c.progress)}") +
                    (percent?.let { "  ·  ${it.toInt()}%" } ?: "")
            }
            else -> "正在缓冲"
        }
        c.ended -> "播放完毕"
        else -> ""
    }
    AnimatedContent(message, transitionSpec = {
        if (motion) fadeIn(tween(140)).togetherWith(fadeOut(tween(110)))
        else EnterTransition.None.togetherWith(ExitTransition.None)
    }, label = "playback status") { status ->
        if (status.isNotBlank()) {
            Label(status, size = 16, color = Ink, bold = true, lines = 2, modifier = Modifier.glass(fill = Color(0xDD14151B))
                .padding(horizontal = 23.dp, vertical = 13.dp))
        }
    }
}

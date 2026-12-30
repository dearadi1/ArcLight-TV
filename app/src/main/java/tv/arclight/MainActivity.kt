package tv.arclight

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import tv.arclight.data.Choice
import tv.arclight.data.incomingSiteFile
import tv.arclight.download.Quality
import tv.arclight.ui.*

class MainActivity : ComponentActivity() {
    private val theater: Theater by viewModels()
    private val launch = LaunchIntro()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { it.remove() }
        val transparent = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparent, navigationBarStyle = transparent)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        if (savedInstanceState == null) handleIntent(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                theater.sources.filterNotNull().map { it.phoneRemote }.distinctUntilChanged()
                    .collect { theater.remote.configure(it) }
            }
        }
        launch.active = savedInstanceState == null && theater.page == Page.HOME && if (Build.VERSION.SDK_INT >= 26)
            ValueAnimator.areAnimatorsEnabled() else android.provider.Settings.Global.getFloat(
                contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        setContent { MaterialTheme { TheaterScreen(theater, launch, onExit = ::finish) } }
    }

    // Before Compose has a focused child, unhandled keys reach the activity.
    // A directional key can arrive here as just an UP when leaving touch mode.
    override fun onKeyDown(keyCode: Int, event: KeyEvent) =
        launch.intercept(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        launch.intercept(event) || super.onKeyUp(keyCode, event)

    override fun onUserInteraction() {
        super.onUserInteraction()
        theater.lastInteraction.value = android.os.SystemClock.elapsedRealtime()
    }

    override fun onPause() {
        launch.active = false
        super.onPause()
    }

    override fun onStop() {
        theater.remote.stop()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        launch.active = false
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val document = intent.incomingSiteFile()
        if (document != null) {
            theater.open(Page.SITES)
            theater.previewFile(document)
        } else if (intent.getBooleanExtra("downloads", false)) theater.open(Page.SAVED)
    }
}

val LocalDownload = staticCompositionLocalOf<(List<Choice>, Quality) -> Unit> { error("No download handler") }

@Composable
private fun PrepareLaunch(vm: Theater, intro: LaunchIntro) {
    LaunchedEffect(vm, intro) {
        // 先提交静态字标，再在遮罩下排版。索引异常时仍能进入首页，迟到的数据照常更新。
        withFrameNanos { }
        withTimeoutOrNull(2_000L) { vm.awaitHomeSnapshot() }
        intro.prepareHome = true
    }
}

@Composable
private fun TheaterScreen(vm: Theater, launch: LaunchIntro, onExit: () -> Unit) {
    RemoteInput()
    val config by vm.sources.collectAsStateWithLifecycle()
    val library by vm.library.collectAsStateWithLifecycle()
    val downloads by vm.offline.browsing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!it) vm.notify("通知未开启，可在下载页查看进度")
    }
    val startDownload: (List<Choice>, Quality) -> Unit = { items, quality ->
        if (!asked && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            asked = true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        vm.download(items, quality)
    }
    var confirmExit by remember(vm.page) { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val cards = remember { CardMenuState(scope) }
    DisposableEffect(vm.page) { onDispose { cards.dismiss() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        cards.dismiss()
        // Resume on the original card, never on a previously highlighted delete action.
        if (!closing) confirmExit = false
    }
    BackHandler {
        when {
            launch.active -> launch.active = false
            closing -> Unit
            cards.showing -> cards.dismiss()
            confirmExit -> confirmExit = false
            vm.page == Page.HOME && !vm.busy -> confirmExit = true
            else -> vm.back()
        }
    }

    val tabs = remember { TabNavigation() }
    val travel = remember { Travel() }
    val motion = !(config?.reducedMotion ?: vm.app.profile.limited)
    val intro = launch.takeIf { it.active && config?.reducedMotion != true && vm.page == Page.HOME }
    if (vm.page == Page.HOME) LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshCharts(automatic = true) }
    if (intro != null && config != null) PrepareLaunch(vm, intro)
    val waitingForHome = intro != null && !intro.prepareHome
    if (config != null && intro == null && launch.active) SideEffect { launch.active = false }
    val layout = windowLayout()
    val tvBrowsing = !layout.portrait && vm.page != Page.PLAYER && remoteScreen()
    val richMotion = phoneMotion(motion && !vm.app.profile.limited && vm.page != Page.PLAYER)
    val wallpaperCovered = remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalRemote provides vm.remote, LocalDownload provides startDownload, LocalMotion provides motion,
        LocalWallpaperCovered provides wallpaperCovered, LocalTvBrowsing provides tvBrowsing,
        LocalLayout provides layout, LocalRichMotion provides richMotion,
        LocalTravel provides travel, LocalTabs provides tabs, LocalCardMenu provides cards,
        LocalTop provides vm.page.takeUnless { it == Page.DETAIL || it == Page.PLAYER }?.let(tabs::tab),
        LocalDeviceWallpaper provides remember(config?.wallpaperFile) {
            vm.app.wallpaper.file(config?.wallpaperFile.orEmpty())
        },
        LocalArtSize provides displayArtSize()) {
        BindPhoneKeys(vm)
        val shortcut = when {
            closing -> Modifier.onPreviewKeyEvent { true }
            config != null && !confirmExit -> Modifier.tabShortcut(vm.page)
            else -> Modifier
        }
        // Let the platform choose an allowed refresh rate for changing UI frames.
        // A video surface keeps its independent media frame-rate policy.
        val frameRate = if (richMotion) Modifier.preferredFrameRate(FrameRateCategory.High) else Modifier
        Box(Modifier.fillMaxSize().then(frameRate).onPreviewKeyEvent {
            launch.intercept(it.nativeKeyEvent) || cards.intercept(it.nativeKeyEvent)
        }
            .trackTravel(travel).then(shortcut).background(Night)) {
            val settings = config
            // 静态字标遮住首屏首次绘制。动画开始后到渐显前，暂停提交首页纹理。
            val pageLayer = if (intro == null) Modifier else Modifier.drawWithContent {
                if (intro.homeVisible) drawContent()
            }.graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = intro.homeAlpha
            }
            val softened = if (confirmExit && !vm.app.profile.limited) Modifier.blur(7.dp) else Modifier
            Box(Modifier.matchParentSize().then(pageLayer).then(softened)) {
                if (!waitingForHome && vm.page != Page.PLAYER && settings != null) {
                    WallpaperSurface(settings.wallpaper, Modifier.matchParentSize().drawWithContent {
                        if (!wallpaperCovered.value) drawContent()
                    })
                }
                when {
                    waitingForHome -> Spacer(Modifier.matchParentSize().focusRequester(rememberInitialFocus()).focusable())
                    settings == null -> if (intro == null) Wordmark(Modifier.align(Alignment.Center))
                    vm.page == Page.PLAYER -> vm.viewing?.let { PlayerPage(vm, it) }
                    else -> {
                        val content: @Composable (Page, Modifier) -> Unit = { section, entry ->
                            val front = section == vm.page
                            CompositionLocalProvider(LocalFront provides front,
                                LocalAutoFocus provides tabs.shouldEnterContent(section)) {
                                Box(Modifier.fillMaxSize().then(if (!front) Modifier.focusProperties { canFocus = false } else Modifier)) {
                                    when (section) {
                                        Page.HOME -> Home(vm, settings, library, downloads, opening = intro != null)
                                        Page.DETAIL -> vm.detail?.let { Details(vm, it, library, downloads) }
                                        else -> BrowseSurface {
                                            Box(Modifier.fillMaxSize().then(entry).safeDrawingPadding()
                                                .padding(top = layout.header + 6.dp, start = Edge, end = Edge,
                                                    bottom = layout.bottomBar)) {
                                                when (section) {
                                                    Page.SEARCH -> Search(vm, settings)
                                                    Page.SITES -> Sources(vm, settings)
                                                    Page.LIBRARY -> Collection(vm, library)
                                                    Page.SAVED -> Downloads(vm, vm.offline.entries.collectAsStateWithLifecycle().value)
                                                    else -> Unit
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        val pages = if (tvBrowsing) null else browseTransition(vm.page, layout.portrait && motion)
                        if (pages == null) TvPage(vm.page, motion, content)
                        else pages.AnimatedContent(Modifier.fillMaxSize().clipToBounds(), transitionSpec = {
                            val direction = tabDirection(initialState, targetState)
                            if (!motion) EnterTransition.None.togetherWith(ExitTransition.None)
                            else if (layout.portrait && direction != 0) {
                                // Both edges move by the same distance on the dock's animation clock.
                                (slideInHorizontally(tabSlide()) { direction * it } togetherWith
                                    slideOutHorizontally(tabSlide()) { -direction * it }).using(null)
                            } else if (richMotion && layout.portrait) {
                                val sign = if (targetState == Page.DETAIL) 1 else -1
                                val slide = slideInVertically(tween(375, easing = LinearOutSlowInEasing)) { sign * it / 9 }
                                (fadeIn(tween(215, 35)) + slide + scaleIn(tween(350), initialScale = .965f))
                                    .togetherWith(fadeOut(tween(155)) + scaleOut(tween(210), targetScale = 1.035f))
                            } else if (targetState == Page.DETAIL || initialState == Page.DETAIL) {
                                val enter = targetState == Page.DETAIL
                                (fadeIn(tween(230)) + scaleIn(tween(340, easing = LinearOutSlowInEasing),
                                    initialScale = if (enter) 1.045f else .96f))
                                    .togetherWith(fadeOut(tween(155)) + scaleOut(tween(220),
                                        targetScale = if (enter) .965f else 1.03f))
                            } else {
                                val sign = if (targetState.ordinal > initialState.ordinal) 1 else -1
                                (fadeIn(tween(210, 40)) + slideInHorizontally(tween(290, easing = LinearOutSlowInEasing)) { sign * it / 32 })
                                    .togetherWith(fadeOut(tween(135)) + slideOutHorizontally(tween(200)) { -sign * it / 46 })
                            }
                        }) { content(it, Modifier) }
                        if (vm.page != Page.DETAIL) Navigation(vm, downloads, pages, intro)
                    }
                }
                var working by remember { mutableStateOf(false) }
                LaunchedEffect(vm.busy) {
                    if (vm.busy) kotlinx.coroutines.delay(380)
                    working = vm.busy
                }
                val message = when {
                    working && vm.busy && vm.page == Page.HOME -> "正在匹配片源…"
                    working && vm.busy -> "正在读取…"
                    vm.notice.isNotBlank() -> vm.notice
                    vm.queueText.isNotEmpty() && vm.page != Page.SAVED -> vm.queueText
                    else -> ""
                }
                AnimatedContent(message, Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                    .padding(start = Edge, end = Edge, bottom = if (vm.page == Page.PLAYER || vm.page == Page.DETAIL)
                        20.dp else layout.bottomBar + 20.dp),
                    transitionSpec = {
                        if (motion) (fadeIn(tween(165)) + slideInVertically(tween(245)) { it / 2 })
                            .togetherWith(fadeOut(tween(110))) else EnterTransition.None.togetherWith(ExitTransition.None)
                    }, label = "feedback") { text ->
                    if (text.isNotEmpty()) Label(text, size = 15, color = Ink, bold = true, lines = 2, modifier = Modifier
                        .glass(fill = Color(0xF01D1E25)).padding(20.dp, 12.dp))
                }
                CardMenuOverlay(cards)
            }
            if (intro != null) LaunchArtwork(intro, Modifier.matchParentSize())
            ReleaseReminder(vm, blocked = intro != null || vm.busy || confirmExit || closing || cards.showing ||
                vm.remote.panel || vm.showingQueue || vm.queueVersions.isNotEmpty() || vm.preview != null || vm.siteExport != null ||
                vm.queueText.isNotEmpty() || (vm.page == Page.SEARCH && vm.search.running) ||
                downloads.any { it.canPause || it.busy })
            RemotePanel(vm.remote)
            if (vm.showingQueue) QueueSheet(vm) { vm.showingQueue = false }
            if (vm.queueVersions.isNotEmpty()) QueueVersionSheet(vm)
            if (confirmExit) {
                // Only the folders named at the time of the prompt can be removed.
                val folders = remember { vm.exitFolders() }
                HomeExitDialog(folders, resolving = vm.queueText.isNotEmpty(), downloading = downloads.any { it.canPause },
                    onCancel = { confirmExit = false }) {
                    closing = true
                    scope.launch {
                        vm.confirmedExit(folders)
                        onExit()
                    }
                }
            }
        }
    }
}

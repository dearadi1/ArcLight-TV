package tv.arclight.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tv.arclight.Theater
import tv.arclight.playback.Playback
import tv.arclight.remote.AfterEpisode
import tv.arclight.remote.RemoteError
import tv.arclight.remote.RequestItem

@Composable
internal fun QueueAction(vm: Theater, modifier: Modifier = Modifier) {
    val count = vm.remote.plan.items.size
    val size = if (LocalLayout.current.compact) 40.dp else 36.dp
    Box(modifier) {
        Tile(Modifier.size(size).semantics {
            contentDescription = "待播列表"
            stateDescription = if (count == 0) "暂无影片" else "$count 项待播"
        }, radius = size / 2, color = GlassCardFill, focusColor = Ink, outline = false,
            reflective = true, click = { vm.showingQueue = true }) { focused ->
            Box(Modifier.align(Alignment.Center)) { Symbol(Mark.QUEUE, if (focused) OnLight else Ink, 21.dp) }
        }
        if (count > 0) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-3).dp)
            .background(Accent, Pill).height(16.dp).widthIn(min = 16.dp).padding(horizontal = 4.dp), Alignment.Center) {
            Label(count.toString(), size = 10, color = OnLight, bold = true)
        }
    }
}

@Composable
internal fun QueueSheet(vm: Theater, active: Playback? = null, close: () -> Unit) {
    val plan = vm.remote.plan
    val items = plan.items
    val series = active?.takeIf { it.choice.track.episodes.size > 1 }
    val seriesKey = series?.choice?.film?.key
    val groups = remember(items) { items.groupBy { it.film.key } }
    var expanded by remember(seriesKey) { mutableStateOf<String?>(null) }
    // Collapsing a show only changes the view. Never move a friend's request behind later episodes.
    val visible = remember(items, seriesKey, expanded) {
        items.filter { it.film.key == expanded ||
            it.film.key != seriesKey && it === groups.getValue(it.film.key).first() }
    }
    val compact = LocalLayout.current.narrow
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf<RequestItem?>(null) }
    var error by remember { mutableStateOf("") }
    fun play(item: RequestItem) {
        if (playing != null) return
        playing = item
        error = ""
        scope.launch {
            try {
                vm.remote.playQueued(item)
                close()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = (e as? RemoteError)?.reason ?: "无法播放，请检查片源或下载文件"
            } finally { playing = null }
        }
    }
    val layout = LocalLayout.current
    val bottom = layout.portrait || layout.narrow
    val keys = directionalInput()
    val menu = remember { CardMenuState(scope) }
    val dismiss = { if (menu.showing) menu.dismiss() else close() }
    val motion = LocalMotion.current
    val reveal = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(Unit) { if (motion) reveal.animateTo(1f, tween(235, easing = LinearOutSlowInEasing)) }
    LifecycleResumeEffect(menu) { onPauseOrDispose { menu.dismiss() } }
    DisposableEffect(items) { onDispose { menu.dismiss() } }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        RemoteInput(force = keys)
        BindPhoneKeys(dismiss = dismiss)
        CompositionLocalProvider(LocalCardMenu provides menu, LocalAutoFocus provides true) {
            Box(Modifier.fillMaxSize().onPreviewKeyEvent { menu.intercept(it.nativeKeyEvent) },
                contentAlignment = if (bottom) Alignment.BottomCenter else Alignment.CenterEnd) {
                Box(Modifier.matchParentSize().pointerInput(close) { detectTapGestures { close() } })
                Column(Modifier.safeDrawingPadding().padding(if (compact) 10.dp else 20.dp)
                    .width(if (bottom) 464.dp else 406.dp).heightIn(max = layout.height * if (bottom) .83f else .92f)
                    .graphicsLayer {
                        val progress = reveal.value
                        alpha = progress
                        if (bottom) translationY = (1f - progress) * 38.dp.toPx()
                        else translationX = (1f - progress) * 46.dp.toPx()
                    }.glass(26.dp, GlassSheetFill).pointerInput(Unit) { detectTapGestures { } }
                    .padding(horizontal = 14.dp, vertical = 12.dp)) {
                    val first = rememberInitialFocus(items.firstOrNull()?.id, seriesKey)
                    Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Label("待播列表", size = 21, color = Ink, bold = true)
                        if (items.isNotEmpty()) Label("${items.size} 项", size = 14, color = Muted,
                            modifier = Modifier.padding(start = 10.dp))
                        Spacer(Modifier.weight(1f))
                        QueueButton("关闭待播列表", Mark.CLOSE, Modifier.focusAt(first, items.isEmpty() && series == null), close)
                    }
                    if (items.isEmpty() && series == null) {
                        Column(Modifier.fillMaxWidth().padding(vertical = if (layout.short) 12.dp else 42.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Symbol(Mark.QUEUE, Accent, 35.dp)
                            Label("暂无待播影片", size = 17, bold = true)
                            Label("长按影片卡片，选择「加入待播列表」", size = 13, color = Secondary, lines = 2)
                        }
                    } else {
                        val text = when {
                            error.isNotEmpty() -> error
                            playing != null -> "正在准备播放…"
                            plan.atEnd && series == null -> "本集结束后暂停，待播顺序将保留"
                            else -> ""
                        }
                        if (text.isNotBlank()) Label(text, size = 13, color = if (error.isEmpty()) Secondary else Warn, lines = 2,
                            modifier = Modifier.padding(start = 6.dp, bottom = 10.dp))
                        val list = rememberLazyListState()
                        LaunchedEffect(items.firstOrNull()?.id) { list.scrollToItem(0) }
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, false), state = list,
                            verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            if (series != null) {
                                val open = expanded == seriesKey
                                item("playing") {
                                    PlayingSeries(series, groups[seriesKey].orEmpty().size, first, open) {
                                        expanded = if (open) null else seriesKey
                                    }
                                }
                                if (open) item("priority") { SeriesPriority(series) }
                            }
                            itemsIndexed(visible, key = { _, item -> item.id }) { _, item ->
                                val group = groups.getValue(item.film.key)
                                val folded = group.size > 1 && expanded != item.film.key
                                val front = item === items.first()
                                val options = buildList {
                                    if (group.size > 1 && item.film.key != seriesKey) {
                                        add(CardOption(if (folded) "展开同剧" else "收起同剧", Mark.LIST) {
                                            expanded = if (folded) item.film.key else null
                                        })
                                    }
                                    if (!front) add(CardOption("置顶", Mark.TOP) {
                                        if (item in plan.items) plan.first(item.id)
                                    })
                                    add(CardOption("移出待播", Mark.CLOSE, danger = true) {
                                        error = ""
                                        if (item in plan.items) plan.remove(item.id)
                                    })
                                }
                                val heading = when {
                                    !front || item.film.key == seriesKey -> null
                                    series?.afterEpisode == AfterEpisode.SERIES -> "本剧之后"
                                    else -> "下一部"
                                }
                                QueueEntry(item, heading, first.takeIf { front && series == null }, options,
                                    if (folded) group.size else 1) { play(item) }
                            }
                        }
                    }
                }
                CardMenuOverlay(menu)
            }
        }
    }
}

@Composable
private fun PlayingSeries(
    player: Playback, queued: Int, first: FocusRequester, open: Boolean, expand: () -> Unit,
) {
    val choice = player.choice
    val count = choice.track.episodes.size
    val state = when {
        player.ended -> "已播完"
        player.paused || player.sleepPaused -> "已暂停"
        else -> "正在播放"
    }
    val following = when (player.afterEpisode) {
        AfterEpisode.PAUSE -> "本集结束后暂停"
        AfterEpisode.QUEUE -> player.plan.items.first().let {
            "接播 " + if (it.film.key == choice.film.key) it.label else it.film.title
        }
        AfterEpisode.SERIES -> "连播 " + player.usableNext()?.episode?.label.orEmpty()
        AfterEpisode.STOP -> "本集结束后停止"
    }
    Tile(Modifier.fillMaxWidth().focusRequester(first).semantics {
        contentDescription = "正在播放的剧集"
        stateDescription = if (open) "已展开" else "已收起"
    }, radius = 15.dp, color = Color.Transparent, focusColor = Ink.copy(.12f),
        outline = false, zoom = 1f, click = expand) { focused ->
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(54.dp, 73.dp).clip(RoundedCornerShape(9.dp))) {
                Cover(choice.film, Modifier.matchParentSize(), showTitle = false, localOnly = player.saved != null)
                if (player.length > 0) Progress(player.progress.toFloat() / player.length,
                    Modifier.align(Alignment.BottomStart).height(3.dp), Accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Label("$state  ·  ${choice.episode.label} / 共 $count 集", size = 12, color = Accent, bold = true)
                Label(choice.film.title, size = 17, color = Ink, bold = true)
                Label(if (queued > 0) "$following  ·  $queued 集待播" else following, size = 13, color = Secondary)
            }
            Box(Modifier.graphicsLayer { rotationZ = if (open) -90f else 90f }) {
                Symbol(Mark.CHEVRON, if (focused) Accent else Muted, 18.dp)
            }
        }
    }
}

@Composable
private fun SeriesPriority(player: Playback) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Color.Black.copy(.25f), Pill).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (series in listOf(false, true)) {
            val selectedMode = player.seriesFirst == series
            Tile(Modifier.weight(1f).height(38.dp).semantics { role = Role.Tab; selected = selectedMode }, radius = 19.dp,
                color = if (selectedMode) Ink.copy(.15f) else Color.Transparent, focusColor = Ink,
                outline = false, zoom = 1f, click = { player.seriesFirst = series }) { focused ->
                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    val tint = if (focused) OnLight else if (selectedMode) Accent else Secondary
                    if (selectedMode) Symbol(Mark.CHECK, tint, 15.dp)
                    Label(if (series) "本剧优先" else "待播优先", size = 14, color = tint, bold = true)
                }
            }
        }
    }
}

@Composable
private fun QueueButton(title: String, mark: Mark, modifier: Modifier, click: () -> Unit) {
    Tile(modifier.size(40.dp).semantics { contentDescription = title }, radius = 20.dp, outline = false,
        color = Color.Transparent, focusColor = Ink, click = click) { focused ->
        Box(Modifier.align(Alignment.Center).size(if (mark == Mark.CLOSE) 32.dp else 36.dp)
            .background(if (focused) Color.Transparent else if (mark == Mark.CLOSE) Ink.copy(.085f) else Color.Transparent, Pill),
            contentAlignment = Alignment.Center) {
            Symbol(mark, if (focused) OnLight else Ink, if (mark == Mark.CLOSE) 16.dp else 20.dp)
        }
    }
}

@Composable
private fun QueueEntry(
    item: RequestItem, heading: String?, first: FocusRequester?, options: List<CardOption>, count: Int, play: () -> Unit,
) {
    val next = heading != null
    val title = "${item.film.title} ${item.label}"
    val source = if (item.local) "离线" else item.film.siteName
    val meta = listOf(item.label, if (count > 1) "$count 集待播" else source, item.by.takeUnless { it == "本机" })
        .filterNotNull().filter(String::isNotBlank).joinToString("  ·  ")
    val menu = LocalCardMenu.current
    val (card, more) = remember { FocusRequester.createRefs() }
    var anchor by remember { mutableStateOf<LayoutCoordinates?>(null) }
    DisposableEffect(more) { onDispose { menu.detach(more) } }
    Box(Modifier.fillMaxWidth()) {
        Tile(Modifier.fillMaxWidth().focusAt(first).focusRequester(card).focusProperties { right = more }
            .semantics { contentDescription = "播放 $title" }, radius = 16.dp, outline = false, zoom = 1f,
            color = Color.Transparent, focusColor = Ink.copy(.13f), options = { options }, click = play) { focused ->
            if (next) {
                val short = LocalLayout.current.short
                Cover(item.film, Modifier.fillMaxWidth().height(if (short) 114.dp else 146.dp),
                    showTitle = false, localOnly = item.local, alignment = BiasAlignment(0f, -.45f))
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(.42f), .32f to Color.Black.copy(.12f), 1f to Color(0xEA06090F))))
                Label(heading, size = 13, color = Ink, bold = true, modifier = Modifier.padding(16.dp, 12.dp))
                Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(15.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(37.dp).background(if (focused) Accent else Ink, Pill), Alignment.Center) {
                        Symbol(Mark.PLAY, OnLight, 20.dp)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Label(item.film.title, size = 19, color = Ink, bold = true)
                        Label(meta, size = 13, color = Ink.copy(.85f))
                    }
                }
                if (focused) Box(Modifier.matchParentSize().border(2.dp, Accent, RoundedCornerShape(16.dp)))
            } else {
                Row(Modifier.fillMaxWidth().padding(start = 5.dp, end = 47.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(84.dp, 53.dp).clip(RoundedCornerShape(10.dp))) {
                        Cover(item.film, Modifier.matchParentSize(), showTitle = false, localOnly = item.local,
                            alignment = BiasAlignment(0f, -.45f))
                        if (focused) Box(Modifier.matchParentSize().background(Color.Black.copy(.3f)), Alignment.Center) {
                            Symbol(Mark.PLAY, Ink, 19.dp)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Label(item.film.title, size = 16, color = Ink, bold = true)
                        Label(meta, size = 13, color = Secondary)
                    }
                }
            }
        }
        QueueButton("更多操作 $title", Mark.MORE,
            Modifier.zIndex(2f).align(if (next) Alignment.TopEnd else Alignment.CenterEnd).padding(if (next) 4.dp else 0.dp)
                .focusRequester(more).focusProperties { left = card }
                .onGloballyPositioned { anchor = it; menu.placed(more, it) }) {
            anchor?.takeIf { it.isAttached }?.let { menu.touch(more, it.boundsInRoot(), options) }
        }
    }
}

@Composable
internal fun QueueVersionSheet(vm: Theater) {
    val close = { vm.queueVersions = emptyList() }
    Sheet("选择待播版本", close, header = {
        IconAction("关闭", Mark.CLOSE, small = true, onClick = close)
    }) {
        val first = rememberInitialFocus()
        LazyColumn(Modifier.weight(1f, false), contentPadding = PaddingValues(5.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            itemsIndexed(vm.queueVersions) { index, film ->
                Tile(Modifier.fillMaxWidth().focusAt(first, index == 0), 13.dp, GlassCardFill,
                    reflective = true, zoom = 1.02f, click = { close(); vm.addToQueue(film) }) {
                    Column(Modifier.padding(13.dp)) {
                        Label(film.title, size = 16, bold = true)
                        val specs = remember(film, vm.settings.tracks) { vm.listingInfo(film).label }
                        Label(listOf(film.siteName, film.description, specs).filter(String::isNotBlank)
                            .joinToString("  ·  "), size = 13, color = Secondary, lines = 2)
                    }
                }
            }
        }
    }
}

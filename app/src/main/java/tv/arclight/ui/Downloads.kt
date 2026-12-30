package tv.arclight.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.offline.Download
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.lineLabel
import tv.arclight.download.*

@Composable
fun Downloads(vm: Theater, items: List<SavedItem>) {
    val layout = LocalLayout.current
    val stacked = layout.contentWidth < 565.dp
    val settings by vm.sources.collectAsStateWithLifecycle()
    val count = settings?.downloadThreads ?: DEFAULT_THREADS
    val episodes = settings?.downloadEpisodes ?: DEFAULT_EPISODES
    var adjusting by remember { mutableStateOf(false) }
    val metadata = items.map { it.meta }
    // Recompute only on catalog changes, never reshuffle cards in response to a progress tick.
    val folders = remember(metadata) {
        downloadFolders(metadata).sortedBy { folder ->
            folder.indices.minOfOrNull { index ->
                when {
                    items[index].state == Download.STATE_DOWNLOADING -> Int.MIN_VALUE
                    !items[index].completed -> index
                    else -> items.size * 2 - index
                }
            }
        }
    }
    val openKey = vm.downloadFolder
    val selected = folders.firstOrNull { it.key == openKey }
    val motion = LocalMotion.current
    LaunchedEffect(Unit) { vm.offline.refresh() }
    LaunchedEffect(openKey, selected == null) {
        if (openKey != null && selected == null) vm.leaveFolder()
    }
    // Only folder changes need another transition inside a sliding page.
    val pageSlides = layout.portrait || LocalTvBrowsing.current
    var entered by remember { mutableStateOf(false) }
    key(selected?.key) {
        val body = remember { FocusRequester() }
        val header = remember { FocusRequester() }
        val toggle = remember { FocusRequester() }
        val lastRow = remember { mutableStateOf<FocusRequester?>(null) }
        val enter = remember { Animatable(if (motion && (entered || !pageSlides)) 0f else 1f) }
        LaunchedEffect(motion) {
            entered = true
            if (motion && enter.value < 1f) enter.animateTo(1f, tween(195, easing = LinearOutSlowInEasing))
            else enter.snapTo(1f)
        }
        Column(Modifier.fillMaxSize().graphicsLayer {
            val t = enter.value
            alpha = t
            translationX = (1f - t) * (if (selected == null) -12.dp.toPx() else 18.dp.toPx())
        }) {
            val control = Modifier.upToTabs().focusProperties { down = lastRow.value ?: body }
            val rows = selected?.indices?.map(items::get).orEmpty()
            val showActions = rows.size > 1 && vm.queueText.isBlank() && rows.none { it.busy }
            val shortcuts = if (showActions && rows.any { it.canPause || it.canResume }) toggle else header
            val summary: @Composable RowScope.() -> Unit = {
                val label = if (selected == null) {
                    val used by vm.offline.used.collectAsStateWithLifecycle()
                    val free by vm.offline.free.collectAsStateWithLifecycle()
                    if (items.isEmpty()) "" else "已用 ${bytes(used)}  /  可用 ${bytes(free)}"
                } else "已下载 ${rows.count { it.completed }}/${rows.size}  ·  ${bytes(rows.sumOf { it.bytes })}"
                if (label.isNotBlank()) Label(label, size = if (stacked) 13 else 14, color = Secondary,
                    modifier = if (stacked) Modifier.weight(1f) else Modifier)
                if (showActions && selected != null) FolderActions(vm, selected, rows, control, header, toggle)
                if (vm.queueText.isNotBlank()) {
                    Action(vm.queueText + "  ·  停止", mark = Mark.CLOSE, modifier = control, small = true, iconOnly = stacked) { vm.cancelQueue() }
                }
            }
            Row(Modifier.fillMaxWidth().height(43.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (stacked) 8.dp else 13.dp)) {
                if (selected == null) {
                    Label("离线下载", size = 25, bold = true, modifier = Modifier.weight(1f))
                } else {
                    IconAction("返回下载", Mark.BACK, control.focusRequester(header), small = true) { vm.leaveFolder() }
                    val film = rows.first().meta.film()
                    HighlightFilm(film, selected = true)
                    if (!stacked) OriginalPoster(film.poster, Modifier.size(29.dp, 41.dp).clip(RoundedCornerShape(4.dp)))
                    Label(selected.title, size = if (stacked) 19 else 23, bold = true, modifier = Modifier.weight(1f))
                }
                if (!stacked) summary()
                IconAction("下载设置", Mark.ADJUST, control.focusAt(header, selected == null), small = true) {
                    adjusting = true
                }
            }
            if (stacked) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp), content = summary)
            Spacer(Modifier.height(9.dp))
            CompositionLocalProvider(LocalTop provides header) {
                Box(Modifier.fillMaxSize().focusRequester(body)) {
                    when {
                        items.isEmpty() -> EmptyPage(Mark.SAVE, "暂无下载", "", rememberInitialFocus(), "搜索影片") {
                            vm.open(Page.SEARCH)
                        }
                        selected == null -> FolderGrid(vm, folders, items)
                        else -> EpisodeList(vm, rows, header, shortcuts, lastRow)
                    }
                }
            }
        }
    }
    if (adjusting) Sheet("下载设置", { adjusting = false }, 515.dp) {
        val current = rememberInitialFocus()
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label("同时下载", size = 16, color = Secondary, bold = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                episodeOptions.forEach { value ->
                    Action("$value 集", mark = if (value == episodes && !layout.narrow) Mark.CHECK else null,
                        modifier = Modifier.weight(1f).focusAt(current, value == episodes), chosen = value == episodes,
                        keepLabel = true) {
                        vm.downloadEpisodes(value)
                    }
                }
            }
            Label("单集线程数", size = 16, color = Secondary, bold = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                threadOptions.forEach { value ->
                    Action(value.toString(), mark = if (value == count && !layout.narrow) Mark.CHECK else null,
                        modifier = Modifier.weight(1f), chosen = value == count, keepLabel = true) {
                        vm.downloadThreads(value)
                    }
                }
            }
            val clean = settings?.removeWatchedOnExit == true
            SettingRow("退出时自动删除已看完的文件夹", clean) { vm.removeWatchedOnExit(!clean) }
        }
    }
}

@Composable
private fun FolderGrid(vm: Theater, folders: List<DownloadFolder>, items: List<SavedItem>) {
    val restore = remember { vm.focusedFolder }
    val index = folders.indexOfFirst { it.key == restore }.coerceAtLeast(0)
    val columns = LocalLayout.current.folders
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = index / columns * columns)
    OnJumpToTop {
        vm.focusedFolder = ""
        grid.requestScrollToItem(0)
    }
    val focus = rememberInitialFocus()
    LazyVerticalGrid(GridCells.Fixed(columns), state = grid, modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(8.dp, 10.dp, 8.dp, 28.dp),
        horizontalArrangement = Arrangement.spacedBy(19.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        itemsIndexed(folders, key = { _, folder -> folder.key }) { i, folder ->
            val rows = folder.indices.map(items::get)
            val open = { vm.enterFolder(folder.key) }
            val target = Modifier.focusAt(focus, index == i)
                .onFocusChanged { if (it.isFocused) vm.focusedFolder = folder.key }
            DownloadFolderCard(folder, rows, if (i < columns) target.upToTabs() else target, open) {
                val unit = if (folder.numbered) "集" else "项"
                buildList {
                    if (vm.app.online) {
                        val source = rows.firstOrNull { row -> vm.settings.active.any { it.key == row.meta.site } }
                        add(vm.onlineOption((source ?: rows.first()).meta.film()))
                    }
                    rows.singleOrNull()?.takeIf { it.playable }?.let { item ->
                        add(CardOption("加入待播列表", Mark.QUEUE) { vm.addToQueue(item) })
                    }
                    add(CardOption("删除文件夹", Mark.TRASH, danger = true,
                        confirmation = "删除 ${rows.size} $unit") { vm.deleteFolder(folder.key, rows) })
                }
            }
        }
    }
}

@Composable
private fun FolderActions(
    vm: Theater, folder: DownloadFolder, rows: List<SavedItem>, modifier: Modifier, header: FocusRequester,
    toggle: FocusRequester,
) {
    var deleting by remember { mutableStateOf<List<SavedItem>?>(null) }
    val pausing = rows.any { it.canPause }
    if (pausing || rows.any { it.canResume }) {
        Action(if (pausing) "全部暂停" else "全部继续", mark = if (pausing) Mark.PAUSE else Mark.PLAY,
            modifier = modifier.focusRequester(toggle), small = true) {
            if (pausing) vm.offline.pauseFolder(rows) else vm.restoreFolder(rows)
        }
    }
    Action("删除文件夹", mark = Mark.TRASH, modifier = modifier, small = true, caution = true) {
        deleting = rows
    }
    deleting?.let { snapshot ->
        val name = listOf(folder.title, folder.year).filter { it.isNotBlank() }.joinToString(" · ")
        Confirm("删除整个文件夹？", "将删除「$name」内的 ${snapshot.size} 项下载，移除约 ${bytes(snapshot.sumOf { it.bytes })} 缓存。观看记录和其他文件夹会保留。",
            "删除 ${snapshot.size} 项", { deleting = null }) {
            header.requestFocus()
            vm.deleteFolder(folder.key, snapshot)
        }
    }
}

@Composable
private fun EpisodeList(
    vm: Theater, rows: List<SavedItem>, header: FocusRequester, shortcuts: FocusRequester,
    lastRow: MutableState<FocusRequester?>,
) {
    val initial = remember {
        rows.firstOrNull { it.request.id == vm.focusedDownload && !it.busy }
            ?: rows.firstOrNull { it.state == Download.STATE_DOWNLOADING }
            ?: rows.firstOrNull { it.canResume && it.bytes > 0 }
            ?: rows.firstOrNull { !it.busy }
    }
    val width = LocalLayout.current.contentWidth
    val stacked = width < 555.dp
    val separateStatus = width < 360.dp
    val restoreOnline = remember { vm.onlineDownloadFocus }
    var targetId by remember { mutableStateOf(initial?.request?.id) }
    var revision by remember { mutableIntStateOf(0) }
    val target = rows.indexOfFirst { it.request.id == targetId }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (target - 1).coerceAtLeast(0))
    OnJumpToTop {
        vm.focusedDownload = ""
        vm.onlineDownloadFocus = ""
        lastRow.value = null
        state.requestScrollToItem(0)
    }
    val focus = rememberInitialFocus(targetId, revision)
    var confirm by remember { mutableStateOf<Pair<SavedItem, Boolean>?>(null) }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(6.dp, 6.dp, 6.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(rows, key = { _, item -> item.request.id }) { i, item ->
            val primary = remember { FocusRequester() }
            val onlineTarget = vm.app.online && revision == 0 && i == target && restoreOnline == item.request.id
            val main = Modifier.focusRequester(primary).focusAt(focus, i == target && !onlineTarget)
                .onFocusChanged { if (it.isFocused) vm.onlineDownloadFocus = "" }
                .focusProperties { left = shortcuts }
            DisposableEffect(primary, item.busy) {
                onDispose { if (lastRow.value === primary) lastRow.value = null }
            }
            // Keep vertical navigation on the primary action as the set of controls changes.
            val group = Modifier.fillMaxWidth().onFocusChanged {
                if (it.hasFocus && !item.busy) {
                    vm.focusedDownload = item.request.id
                    lastRow.value = primary
                }
            }.focusProperties {
                onEnter = {
                    if (!item.busy && (requestedFocusDirection == FocusDirection.Up ||
                            requestedFocusDirection == FocusDirection.Down)) primary.requestFocus()
                }
            }
                .focusGroup().glass(17.dp).padding(horizontal = 13.dp, vertical = 13.dp)
            val description: @Composable (Modifier) -> Unit = { placement ->
                Column(placement, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Label(item.meta.label, size = 17, bold = true)
                    val specs = remember(item.meta) { item.meta.selectedTracks?.lineLabel(item.meta.line) }
                    val detail = listOfNotNull(item.meta.source, item.meta.line, bytes(item.bytes), specs)
                        .filter(String::isNotBlank).distinct().joinToString("  ·  ")
                    Label(detail, size = 13, color = Secondary, lines = 2)
                    if (!item.completed && !item.damaged && item.percent >= 0f) {
                        Progress(item.percent / 100f, Modifier.height(3.dp), Accent)
                    }
                }
            }
            val status: @Composable RowScope.() -> Unit = {
                if (item.speed > 0) Label("${bytes(item.speed)}/s", size = if (stacked) 12 else 14, color = Accent, bold = true)
                Label(item.status, size = 14, color = when {
                    item.completed -> Accent
                    item.damaged || item.state == Download.STATE_FAILED -> Warn
                    else -> Secondary
                }, bold = true, modifier = if (stacked) Modifier.weight(1f) else Modifier)
            }
            val actions: @Composable RowScope.() -> Unit = {
                if (!separateStatus) status()
                if (!item.busy) {
                    val (text, icon) = when {
                        item.damaged -> "修复" to Mark.REFRESH
                        item.completed -> "播放" to Mark.PLAY
                        item.streaming -> "边下边播" to Mark.PLAY
                        item.state == Download.STATE_STOPPED -> "继续" to Mark.PLAY
                        item.state == Download.STATE_FAILED -> "重试" to Mark.REFRESH
                        else -> "暂停" to Mark.PAUSE
                    }
                    Action(text, mark = icon, modifier = if (i == 0) main.upToTabs() else main, small = true,
                        options = if (vm.app.online) ({ listOf(vm.onlineOption(item.meta.film())) }) else null,
                        iconOnly = stacked || icon == Mark.PAUSE || (icon == Mark.PLAY && !item.streaming)) {
                        when {
                            item.damaged -> confirm = item to true
                            item.playable -> vm.playSaved(item)
                            item.canResume -> vm.restore(item)
                            else -> vm.offline.pause(item)
                        }
                    }
                    if (vm.app.online) {
                        IconAction("查看在线", Mark.GLOBE, Modifier.focusAt(focus, onlineTarget), small = true) {
                            vm.focusedDownload = item.request.id
                            vm.onlineDownloadFocus = item.request.id
                            vm.onlineDetails(item.meta.film(), null, null)
                        }
                    }
                    if (item.playable) {
                        IconAction("加入待播列表", Mark.QUEUE, small = true) { vm.addToQueue(item) }
                    }
                    if (item.streaming) {
                        IconAction("暂停下载", Mark.PAUSE, small = true) { vm.offline.pause(item) }
                    }
                    if (item.completed || item.canResume) {
                        Action(if (item.completed) "修复" else "刷新地址", mark = Mark.REFRESH, small = true, iconOnly = stacked) { confirm = item to true }
                    }
                    Action("删除", mark = Mark.TRASH, small = true, caution = true, iconOnly = stacked) { confirm = item to false }
                }
            }
            if (stacked) {
                Column(group, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    description(Modifier.fillMaxWidth())
                    if (separateStatus) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp), content = status)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp), content = actions)
                }
            } else {
                Row(group, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    description(Modifier.weight(1f))
                    actions()
                }
            }
        }
    }
    confirm?.let { (item, repair) ->
        val name = "${item.meta.title}  ·  ${item.meta.label}"
        if (repair) Confirm("重新下载？", "将从原片源重新获取「$name」的地址，替换此集的缓存。", "重新获取", { confirm = null }) {
            vm.repair(item)
        } else Confirm("删除下载？", "将移除「$name」及其缓存，其他任务和续播记录会保留。", "确认删除", { confirm = null }) {
            val current = rows.indexOfFirst { it.request.id == item.request.id }
            val next = rows.getOrNull(current + 1) ?: rows.getOrNull(current - 1)
            header.requestFocus()
            targetId = next?.request?.id
            revision++
            vm.offline.remove(item)
        }
    }
}

package tv.arclight.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MimeTypes
import kotlinx.coroutines.launch
import tv.arclight.LocalDownload
import tv.arclight.Theater
import tv.arclight.data.*
import tv.arclight.download.Quality
import tv.arclight.download.SavedItem
import tv.arclight.playback.mediaItem

@Composable
internal fun SummarySheet(film: Film, local: Boolean, close: () -> Unit) {
    val scroll = rememberScrollState()
    val layout = LocalLayout.current
    Sheet("影片简介", close, 742.dp) {
        Row(Modifier.fillMaxWidth().weight(1f, false), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            if (!layout.narrow && !layout.short) {
                Cover(film, Modifier.width(144.dp).aspectRatio(.68f).clip(RoundedCornerShape(13.dp)), localOnly = local)
            }
            Column(Modifier.weight(1f).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Label(film.title, 22, Ink, true, Int.MAX_VALUE)
                if (film.description.isNotBlank()) Label(film.description, 14, Accent, true, Int.MAX_VALUE)
                if (film.summary.isNotBlank()) Label(film.summary, 16, Ink, lines = Int.MAX_VALUE)
                if (film.actors.isNotBlank()) {
                    Label("主演", 14, Accent, true)
                    Label(film.actors, 15, Secondary, lines = Int.MAX_VALUE)
                }
            }
        }
        SummaryNavigation(scroll, close)
    }
}

@Composable
private fun SummaryNavigation(scroll: ScrollState, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (scroll.canScrollForward || scroll.canScrollBackward) {
            Label("上下翻阅", 13, Secondary)
            Spacer(Modifier.weight(1f).height(3.dp).drawBehind {
                val fraction = scroll.value.toFloat() / scroll.maxValue.coerceAtLeast(1)
                drawRect(Ink.copy(alpha = .24f))
                drawRect(Accent, size = Size(size.width * fraction, size.height))
            })
        } else Spacer(Modifier.weight(1f))
        // 固定焦点，保留完整自然段，遥控器翻页时有少量上下文重叠。
        Action("关闭", modifier = Modifier.focusRequester(rememberInitialFocus()).onPreviewKeyEvent { event ->
            val direction = when (event.key) {
                Key.DirectionUp -> -1
                Key.DirectionDown -> 1
                else -> return@onPreviewKeyEvent false
            }
            if (event.type == KeyEventType.KeyDown) scope.launch { scroll.scrollBy(scroll.viewportSize * .8f * direction) }
            true
        }, onClick = close)
    }
}

private fun TrackPreferences.forDownload() = copy(
    height = height.takeIf { it > 0 } ?: 1080,
    text = text.ifEmpty { "zh" },
)

private fun Choice.adaptive() = when (mediaItem().localConfiguration?.mimeType) {
    MimeTypes.APPLICATION_M3U8, MimeTypes.APPLICATION_MPD -> true
    else -> false
}

private fun Choice.existing(entries: List<SavedItem>) = entries.asSequence()
    .filter { it.meta.site == film.siteKey && it.meta.id == film.vodId && it.meta.line == track.name }
    .associateBy { it.meta.label }

@Composable
internal fun DownloadSheet(vm: Theater, choice: Choice, close: () -> Unit) {
    val entries by vm.offline.browsing.collectAsStateWithLifecycle()
    val existing = remember(entries, choice) { choice.existing(entries) }
    val episodes = choice.track.episodes
    val available = remember(choice, existing) {
        episodes.indices.filterTo(linkedSetOf()) { episodes[it].label !in existing }
    }
    var selected by remember(choice) { mutableStateOf(setOf(choice.index)) }
    val selection = remember(selected, available) { selected.intersect(available) }
    var tracks by remember(choice) { mutableStateOf(vm.settings.tracks.forDownload()) }
    var editing by remember(choice) { mutableStateOf(false) }
    var returnToQuality by remember(choice) { mutableStateOf(false) }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = choice.index)
    val adaptive = remember(choice) { choice.adaptive() }
    val quality = remember(tracks) { Quality.from(tracks) }
    val download = LocalDownload.current
    if (editing) {
        TrackPicker(tracks, { editing = false; returnToQuality = true }, download = true) { tracks = it }
        return
    }
    Sheet("离线下载", close, 726.dp, header = {
        if (episodes.size > 1) Chip("已选 ${selection.size} / ${episodes.size}", Accent)
    }) {
        val first = rememberInitialFocus(available.isEmpty())
        DownloadHeading(choice, quality, adaptive, Modifier.focusAt(first, returnToQuality)) { editing = true }
        if (episodes.size > 1) {
            DownloadGrid(choice, existing, selection, grid, Modifier.weight(1f, false)) { index ->
                selected = if (index in selection) selection - index else selection + index
            }
        } else {
            val status = existing[choice.episode.label]?.status ?: "待下载"
            Label("${choice.episode.label}  ·  $status", 15, Secondary, lines = 2)
        }
        DownloadActions(episodes.size, available, selection, close, Modifier.focusAt(first, !returnToQuality), { selected = it }) {
            close()
            download(selection.sorted().map { choice.copy(index = it) }, quality)
        }
    }
}

@Composable
private fun DownloadHeading(
    choice: Choice, quality: Quality, adaptive: Boolean, modifier: Modifier, edit: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().glass(15.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (!LocalLayout.current.compact) {
            Cover(choice.film, Modifier.size(50.dp, 70.dp).clip(RoundedCornerShape(7.dp)), showTitle = false)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Label(choice.film.title, 18, Ink, true)
            Label(if (adaptive) quality.description else "原始文件  ·  保留内置音轨和字幕", 14, Secondary, lines = 2)
        }
        if (adaptive) Action("规格", Mark.TUNE, modifier = modifier, small = true, keepLabel = true, onClick = edit)
    }
}

@Composable
private fun DownloadGrid(
    choice: Choice, existing: Map<String, SavedItem>, selection: Set<Int>, state: LazyGridState,
    modifier: Modifier, toggle: (Int) -> Unit,
) {
    LazyVerticalGrid(GridCells.Adaptive(104.dp), modifier.fillMaxWidth(), state,
        contentPadding = PaddingValues(5.dp), horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        itemsIndexed(choice.track.episodes) { index, episode ->
            val item = existing[episode.label]
            if (item != null) {
                ExistingEpisode(episode.label, item)
            } else {
                val active = index in selection
                Action(episode.label, if (active) Mark.CHECK else null, Modifier.fillMaxWidth().semantics { selected = active },
                    chosen = active, small = true, keepLabel = true) { toggle(index) }
            }
        }
    }
}

@Composable
private fun ExistingEpisode(label: String, item: SavedItem) {
    // 即使整屏都是已有任务，方向键也应能继续浏览更远的集数。
    var focused by remember { mutableStateOf(false) }
    val border = if (focused) Modifier.border(2.dp, Ink, RoundedCornerShape(12.dp)) else Modifier
    Column(Modifier.fillMaxWidth().then(border).onFocusChanged { focused = it.isFocused }.focusable()
        .glass(12.dp).padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Label(label, 13, Secondary)
        Label(if (item.canPause) "已在队列" else item.status, 12, Muted)
    }
}

@Composable
private fun DownloadActions(
    count: Int, available: Set<Int>, selection: Set<Int>, close: () -> Unit, modifier: Modifier,
    select: (Set<Int>) -> Unit, enqueue: () -> Unit,
) {
    val all = selection.size == available.size
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (available.isNotEmpty()) {
            val title = if (selection.isEmpty()) "选中一集" else "加入队列（${selection.size}）"
            Action(title, modifier = modifier, primary = true) {
                if (selection.isEmpty()) select(setOf(available.first())) else enqueue()
            }
            if (count > 1) Action(if (all) "清空" else "全选") { select(if (all) emptySet() else available) }
        } else Label("已在下载列表中", 14, Accent, modifier = Modifier.weight(1f))
        Action(if (available.isEmpty()) "关闭" else "取消", modifier = if (available.isEmpty()) modifier else Modifier, onClick = close)
    }
}

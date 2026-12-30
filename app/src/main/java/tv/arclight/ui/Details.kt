package tv.arclight.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import tv.arclight.Theater
import tv.arclight.data.*
import tv.arclight.download.*
import tv.arclight.playback.alternatives

@Composable
fun Details(vm: Theater, choice: Choice, library: List<Bookmark>, downloads: List<SavedItem>) {
    val layout = LocalLayout.current
    val film = choice.film
    val bookmark = library.firstOrNull { it.key == film.key }
    val saved = remember(downloads, choice) { downloads.playbackCopy(choice) }
    val preview = remember(downloads, choice) { downloads.previewCopy(choice, saved) }
    val local = vm.downloadDetail
    val acceptsPreview = remember(choice, preview?.meta, local) {
        local || preview == null || preview.meta.matchesLine(choice)
    }
    val advertised = remember(choice) { choice.advertised() }
    var measured by remember(choice, preview?.request, preview?.startedAt, acceptsPreview) {
        val tracks = if (acceptsPreview) preview?.meta?.selectedTracks else null
        mutableStateOf(tracks ?: vm.inspector.measured(choice))
    }
    // 只有片源标注时，仍让换源列表用探测到的实际轨道修正它。
    val currentInfo = remember(measured, advertised) { measured?.withFallback(advertised) }
    val pos = vm.detailPosition(choice, bookmark)
    val first = rememberInitialFocus(film.key)
    var dialog by remember(film.key) { mutableStateOf("") }
    val close = { dialog = "" }
    Box(Modifier.fillMaxSize()) {
        val artwork = rememberCinemaArt(film, settleMs = 150)
        Backdrop(film, Modifier.matchParentSize(), detail = true, art = artwork)
        // 弹窗独立于预览会话，避免关闭弹窗时重启视频。
        DetailVideo(vm, choice, preview, pos, Modifier.matchParentSize()) { if (acceptsPreview) measured = it }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = Edge)
            .padding(top = if (layout.compact) 10.dp else 24.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                IconAction("返回", Mark.BACK, small = true) { vm.back() }
                Spacer(Modifier.weight(1f))
                val labelWidth = minOf(460.dp, layout.contentWidth - if (local && layout.compact) 219.dp else 155.dp).coerceAtLeast(80.dp)
                val source = listOf(film.siteName, (currentInfo ?: advertised).label).filter(String::isNotBlank).joinToString(" · ")
                Label(source, size = if (layout.narrow) 11 else 13, color = Ink, lines = 2,
                    modifier = Modifier.widthIn(max = labelWidth).glass(12.dp).padding(horizontal = 9.dp, vertical = 3.dp))
                if (local) {
                    Action("在线详情与选集", mark = Mark.GLOBE, small = true, keepLabel = layout.compact) { vm.details(film.copy(lines = emptyList())) }
                } else {
                    Action("换源", mark = Mark.SWAP, small = true, keepLabel = true) { dialog = "source" }
                }
            }
            val featureHeight = layout.detailHeight
            Column(Modifier.fillMaxWidth().height(featureHeight), verticalArrangement = Arrangement.Bottom) {
                Column(Modifier.width(481.dp).weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val textSize = when {
                        layout.short -> 26
                        layout.narrow -> 28
                        film.title.length <= 9 -> 41
                        film.title.length <= 14 -> 31
                        else -> 24
                    }
                    Text(film.title, fontSize = textSize.sp, color = Ink, fontWeight = FontWeight.Black,
                        letterSpacing = .35.sp, lineHeight = (textSize * 1.27f).sp, maxLines = if (layout.short) 1 else 2, overflow = TextOverflow.Ellipsis)
                    if (featureHeight >= 128.dp) Label(film.description.ifBlank { film.kind }, size = 14, color = Ink, bold = true)
                    if (!layout.short && film.summary.isNotBlank()) Label(film.summary, size = 15, color = Secondary,
                        lines = if (layout.smallCards) 1 else 2)
                    if (!layout.smallCards && film.actors.isNotBlank()) Label("主演   ${film.actors}", size = 13, color = Secondary)
                }
                Spacer(Modifier.height(if (layout.short) 8.dp else 20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val play = if (pos > 0) "续播 ${duration(pos)}" else "播放"
                    val action = when {
                        saved?.completed == true -> "离线$play"
                        saved?.streaming == true -> if (pos > 0) "边下边播  ${duration(pos)}" else "边下边播"
                        saved?.canPause == true -> "下载中"
                        else -> play
                    }
                    IconAction(action, Mark.PLAY, Modifier.focusRequester(first), primary = true) { vm.play(choice) }
                    if (!local) IconAction("下载", Mark.SAVE) { dialog = "download" }
                    if (!local && saved?.completed == true) {
                        IconAction("在线播放", Mark.GLOBE) { vm.play(choice, preferLocal = false) }
                    }
                    val savedFavorite = remember(library, film) { library.favoriteFor(film) }
                    val favorite = savedFavorite != null
                    IconAction(if (favorite) "已收藏" else "收藏", if (favorite) Mark.LIKED else Mark.HEART) {
                        vm.favorite(savedFavorite?.film() ?: film, !favorite)
                    }
                    if (film.summary.isNotEmpty() || film.actors.isNotEmpty()) {
                        IconAction("影片简介", Mark.INFO) { dialog = "summary" }
                    }
                }
            }
            Spacer(Modifier.height(if (layout.short) 9.dp else 29.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(if (local) "下载选集" else "选集", size = 20, bold = true)
                Label("    共 ${choice.track.episodes.size} 集", size = 14, color = Secondary)
                Spacer(Modifier.weight(1f))
                val episode = buildList {
                    add(saved?.meta?.line ?: choice.track.name)
                    add(choice.episode.label)
                    when {
                        saved?.streaming == true -> add("边下边播")
                        saved?.canPause == true -> add("下载中")
                        saved?.completed == true && !local -> add("已下载")
                    }
                    if (pos > 0) add(duration(pos))
                }
                Label(episode.joinToString("  ·  "), size = 15, color = Ink, bold = true,
                    modifier = Modifier.widthIn(max = if (layout.narrow) layout.contentWidth * .5f else 430.dp))
            }
            Spacer(Modifier.height(8.dp))
            key(film.key, choice.line) {
                EpisodeGrid(choice, Modifier.weight(1f), selected = setOf(choice.index)) { vm.select(choice.copy(index = it)) }
            }
        }
    }
    when (dialog) {
        "source" -> AlternativesSheet(vm, choice, close, currentInfo) { candidate, _ -> vm.select(candidate) }
        "download" -> DownloadSheet(vm, choice, close)
        "summary" -> SummarySheet(film, local, close)
    }
}

@Composable
fun EpisodeGrid(
    choice: Choice, modifier: Modifier, columns: Int = 7, selected: Set<Int> = setOf(choice.index),
    initialFocus: Boolean = false, toggle: (Int) -> Unit,
) {
    val focus = if (initialFocus) rememberInitialFocus() else null
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = choice.index)
    val cells = if (LocalLayout.current.compact) GridCells.Adaptive(100.dp) else GridCells.Fixed(columns)
    LazyVerticalGrid(cells, modifier.fillMaxWidth(), state,
        contentPadding = PaddingValues(6.dp, 6.dp, 6.dp, 15.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        itemsIndexed(choice.track.episodes) { i, ep ->
            Action(ep.label, mark = if (i in selected) Mark.CHECK else null,
                modifier = Modifier.fillMaxWidth().focusAt(focus, i == choice.index), chosen = i in selected, small = true,
                keepLabel = true) { toggle(i) }
        }
    }
}

@Composable
private fun rememberLineInfo(
    vm: Theater, candidate: Choice, local: SavedItem?, canProbe: Boolean, currentInfo: MediaInfo?,
): MediaInfo {
    val detected = remember(candidate, local?.request, local?.startedAt) {
        mutableStateOf(local?.meta?.selectedTracks ?: vm.inspector.known(candidate))
    }
    LaunchedEffect(detected, canProbe) {
        // 只探测用户停留时可见的同集线路，避免快速滚动导致无效请求。
        if (canProbe && local == null) {
            delay(220)
            detected.value = vm.inspector.inspect(candidate)
        }
    }
    // 预览可能在弹窗打开后才读出轨道，较早发出的探测只能补全缺项。
    return currentInfo?.withFallback(detected.value) ?: detected.value
}

@Composable
fun AlternativesSheet(
    vm: Theater, current: Choice, close: () -> Unit, currentInfo: MediaInfo? = null,
    choose: (Choice, Boolean) -> Unit,
) {
    val results = remember(current.film.key) { mutableStateListOf<Film>() }
    var loading by remember(current.film.key) { mutableStateOf(true) }
    var inspect by remember(current) { mutableStateOf<Choice?>(null) }
    LaunchedEffect(current.film.key) {
        withTimeoutOrNull(30_000) { vm.alternatives(current, false).collect { film -> results.add(film) } }
        loading = false
    }
    val pending = inspect
    if (pending != null) {
        Sheet("选择版本  ·  ${pending.sourceName}", { inspect = null }, 680.dp) {
            Label("${pending.film.title}  ·  ${pending.film.description}", size = 16, color = Ink, bold = true, lines = 2)
            Label("无法确认是同一版本或集号，选择后从头开始。", size = 14, color = Warn)
            EpisodeGrid(pending, Modifier.weight(1f, false), columns = 5, initialFocus = true) {
                close(); choose(pending.copy(index = it), false)
            }
        }
        return
    }
    Sheet("换源与换线", close, 660.dp) {
        Label("${current.film.title}   /   ${current.episode.label}", size = 15, color = Secondary)
        val first = rememberInitialFocus()
        val downloads by vm.offline.browsing.collectAsStateWithLifecycle()
        val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val foreground = LocalFront.current && lifecycle == Lifecycle.State.RESUMED
        val options = remember(current, results.size) {
            (listOf(current.film) + results).distinctBy { it.key }.flatMap { film ->
                film.lines.indices.map { index -> film to index }
            }
        }
        LazyColumn(Modifier.weight(1f, false), contentPadding = PaddingValues(6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(options) { index, (film, i) ->
                val line = film.lines[i]
                val matched = remember(current, film, i) { Matching.episodeIndex(current, film, line) }
                val active = current.film.key == film.key && current.line == i
                val candidate = remember(current, film, i) {
                    if (active) current else Choice(film, i, matched ?: 0)
                }
                val local = remember(candidate, downloads) { downloads.lineCopy(candidate) }
                val info = rememberLineInfo(vm, candidate, local, foreground && (matched != null || active),
                    currentInfo = if (active) currentInfo else null)
                val extra = remember(info, line.name) { info.lineLabel(line.name) }
                Tile(Modifier.fillMaxWidth().focusAt(first, index == 0), 11.dp, if (active) Color(0xFF364058) else Night, zoom = 1.01f,
                    click = {
                        when {
                            active -> close()
                            matched != null -> { close(); choose(Choice(film, i, matched), true) }
                            else -> inspect = Choice(film, i, 0)
                        }
                    }) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Label(candidate.sourceName, size = 16, bold = true)
                            if (extra.isNotBlank()) Label(extra, size = 14, color = Secondary, lines = 2)
                            if (!active && matched == null) Label(film.description, size = 13, color = Muted)
                        }
                        when {
                            active -> Chip("当前线路", Accent)
                            matched != null -> Chip("同集  ·  ${line.episodes[matched].label}", Accent)
                            else -> Chip("手动确认", Warn)
                        }
                    }
                }
            }
        }
        if (loading) Label("正在查找…", size = 14, color = Muted)
        else if (results.isEmpty() && options.size == 1) Label("暂无其他线路", size = 14, color = Muted)
    }
}

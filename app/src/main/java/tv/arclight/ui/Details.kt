package tv.arclight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import kotlinx.coroutines.withTimeoutOrNull
import tv.arclight.LocalDownload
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
    val pos = bookmark?.positionFor(choice) ?: 0L
    val first = rememberInitialFocus(film.key)
    var dialog by remember(film.key) { mutableStateOf("") }
    val close = { dialog = "" }
    Box(Modifier.fillMaxSize()) {
        val artwork = rememberCinemaArt(film, settleMs = 150)
        Backdrop(film, Modifier.matchParentSize(), detail = true, art = artwork)
        // Browsing an overlay doesn't change the episode or the preview's lifetime.
        DetailVideo(vm, choice, preview, pos, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = Edge)
            .padding(top = if (layout.compact) 10.dp else 24.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                IconAction("返回", Mark.BACK, small = true) { vm.back() }
                Spacer(Modifier.weight(1f))
                if (local) {
                    Action("在线详情与选集", Mark.GLOBE, small = true, keepLabel = layout.compact) { vm.details(film.copy(lines = emptyList())) }
                } else {
                    Action("${film.siteName}   ·   换源", Mark.SWAP, Modifier.widthIn(max = if (layout.narrow) 218.dp else 290.dp), small = true, keepLabel = layout.compact) { dialog = "source" }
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
                    if (featureHeight >= 128.dp) Label(film.description.ifBlank { film.kind }, 14, Ink, true)
                    if (!layout.short && film.summary.isNotBlank()) Label(film.summary, 15, Secondary, lines = if (layout.smallCards) 1 else 2)
                    if (!layout.smallCards && film.actors.isNotBlank()) Label("主演   ${film.actors}", 13, Secondary)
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
                    if (!local && saved?.completed == true) Action("在线播放", Mark.GLOBE, iconOnly = layout.narrow) { vm.play(choice, preferLocal = false) }
                    val savedFavorite = remember(library, film) { library.favoriteFor(film) }
                    val favorite = savedFavorite != null
                    Action(if (favorite) "已收藏" else "收藏", if (favorite) Mark.CHECK else Mark.HEART, chosen = favorite, iconOnly = layout.narrow) {
                        vm.favorite(savedFavorite?.film() ?: film, !favorite)
                    }
                    if (film.summary.isNotEmpty() || film.actors.isNotEmpty()) {
                        IconAction("影片简介", Mark.INFO) { dialog = "summary" }
                    }
                }
            }
            Spacer(Modifier.height(if (layout.short) 9.dp else 29.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(if (local) "下载选集" else "选集", 20, bold = true)
                Label("    共 ${choice.track.episodes.size} 集", 14, Secondary)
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
                Label(episode.joinToString("  ·  "), 15, Ink, true, modifier = Modifier.widthIn(max = if (layout.narrow) layout.contentWidth * .5f else 430.dp))
            }
            Spacer(Modifier.height(8.dp))
            key(film.key, choice.line) {
                EpisodeGrid(choice, Modifier.weight(1f), selected = setOf(choice.index)) { vm.select(choice.copy(index = it)) }
            }
        }
    }
    when (dialog) {
        "source" -> AlternativesSheet(vm, choice, close) { candidate, _ -> vm.select(candidate) }
        "download" -> DownloadSheet(choice, close)
        "summary" -> Sheet(film.title, close, 650.dp) {
            val top = rememberInitialFocus()
            LazyColumn(Modifier.weight(1f, false), contentPadding = PaddingValues(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(listOf(film.description, film.actors.takeIf { it.isNotBlank() }?.let { "主演   $it" }.orEmpty(), film.summary).filter { it.isNotBlank() }.flatMap { it.chunked(240) }) { index, part ->
                    Tile(Modifier.fillMaxWidth().focusAt(top, index == 0), zoom = 1f, click = {}) {
                        Label(part, 16, Secondary, lines = 11, modifier = Modifier.padding(10.dp))
                    }
                }
            }
        }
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
            Action(ep.label, if (i in selected) Mark.CHECK else null,
                Modifier.fillMaxWidth().focusAt(focus, i == choice.index), chosen = i in selected, small = true, keepLabel = true) { toggle(i) }
        }
    }
}

@Composable
fun AlternativesSheet(vm: Theater, current: Choice, close: () -> Unit, choose: (Choice, Boolean) -> Unit) {
    val results = remember { mutableStateListOf<Film>() }
    var loading by remember { mutableStateOf(true) }
    var inspect by remember { mutableStateOf<Choice?>(null) }
    LaunchedEffect(current.film.key) {
        withTimeoutOrNull(30_000) { vm.alternatives(current, false).collect { film -> results.add(film) } }
        loading = false
    }
    val pending = inspect
    if (pending != null) {
        Sheet("选择版本  ·  ${pending.film.siteName}", { inspect = null }, 680.dp) {
            Label("${pending.film.title}  ·  ${pending.film.description}", 16, Ink, true, 2)
            Label("无法确认是同一版本或集号，选择后从头开始。", 14, Warn)
            EpisodeGrid(pending, Modifier.weight(1f, false), columns = 5, initialFocus = true) {
                close(); choose(pending.copy(index = it), false)
            }
        }
        return
    }
    Sheet("换源与换线", close, 660.dp) {
        Label("${current.film.title}   /   ${current.episode.label}", 15, Secondary)
        val first = rememberInitialFocus()
        val options = (listOf(current.film) + results).flatMap { film -> film.lines.indices.map { i -> film to i } }
        LazyColumn(Modifier.weight(1f, false), contentPadding = PaddingValues(6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(options) { index, (film, i) ->
                val line = film.lines[i]
                val matched = Matching.episodeIndex(current, film, line)
                val active = current.film.key == film.key && current.line == i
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
                            Label("${film.siteName}  ·  ${line.name}", 16, bold = true)
                            Label(listOf(film.year, film.category, film.language, film.note).filter { it.isNotBlank() }.joinToString("  ·  "), 13, Secondary)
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
        if (loading) Label("正在查找…", 14, Muted)
        else if (results.isEmpty() && options.size == 1) Label("暂无其他线路", 14, Muted)
    }
}

@Composable
fun DownloadSheet(choice: Choice, close: () -> Unit) {
    var selected by remember { mutableStateOf(setOf(choice.index)) }
    val all = choice.track.episodes.indices
    var quality by remember { mutableStateOf(Quality()) }
    val download = LocalDownload.current
    val first = rememberInitialFocus()
    val compact = LocalLayout.current.compact
    Sheet("离线下载  ·  ${choice.film.title}", close, 720.dp) {
        Label("${choice.film.siteName}  ·  ${choice.track.name}", 14, Secondary)
        val isAdaptive = choice.episode.url.substringBefore('?').lowercase().let { it.endsWith(".m3u8") || it.endsWith(".mpd") } ||
            webUrl(choice.episode.url)?.queryParameter("format").equals("m3u8", true)
        if (isAdaptive) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val labels = quality.description.split("  ·  ")
                Action(labels[0], small = true) {
                    quality = quality.copy(height = when (quality.height) { 1080 -> 720; 720 -> 480; 480 -> 0; else -> 1080 })
                }
                Action(labels[1], small = true) {
                    quality = quality.copy(audio = when (quality.audio) { "" -> "zh"; "zh" -> "en"; "en" -> "ja"; else -> "" })
                }
                Action(labels[2], small = true) {
                    quality = quality.copy(text = when (quality.text) { "" -> "zh"; "zh" -> "en"; else -> "" })
                }
            }
        }
        if (all.count() > 1) {
            EpisodeGrid(choice, Modifier.heightIn(max = 150.dp).weight(1f, false), 5, selected) {
                selected = if (it in selected) selected - it else selected + it
            }
        } else Label(choice.episode.label, 16, bold = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Action("加入队列（${selected.size}）", Mark.SAVE, Modifier.focusRequester(first), primary = true, keepLabel = compact) {
                if (selected.isNotEmpty()) {
                    close()
                    download(selected.sorted().map { choice.copy(index = it) }, quality)
                }
            }
            if (all.count() > 1) {
                Action(if (selected.size == all.count()) "取消全选" else "全选", Mark.ALL, chosen = selected.size == all.count(), keepLabel = compact) {
                    selected = if (selected.size == all.count()) emptySet() else all.toSet()
                }
            }
            IconAction("取消", Mark.CLOSE, onClick = close)
        }
    }
}

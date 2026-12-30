package tv.arclight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.*

@Composable
fun EmptyPage(
    mark: Mark, title: String, explanation: String, focus: FocusRequester? = null,
    action: String = "", onClick: () -> Unit = {},
) {
    val short = LocalLayout.current.short
    Box(Modifier.fillMaxSize().padding(bottom = if (short) 6.dp else 32.dp), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (short) 6.dp else 10.dp)) {
            Box(Modifier.size(if (short) 42.dp else 72.dp).glass(36.dp), Alignment.Center) {
                Symbol(mark, Ink, if (short) 22.dp else 32.dp)
            }
            Label(title, size = 21, bold = true)
            if (explanation.isNotBlank()) Label(explanation, size = 15, color = Secondary, lines = 2)
            if (action.isNotBlank()) {
                if (!short) Spacer(Modifier.height(5.dp))
                Action(action, mark = if (mark == Mark.SEARCH && action == "管理片源") Mark.SITES else Mark.SEARCH,
                    modifier = Modifier.focusAt(focus).upToTabs(), keepLabel = LocalLayout.current.compact, onClick = onClick)
            }
        }
    }
}

@Composable
fun Search(vm: Theater, settings: Settings) {
    val layout = LocalLayout.current
    val state = vm.search
    val siteCount = settings.searchSites(SearchMode.MANUAL).size
    val keyboard = LocalSoftwareKeyboardController.current
    val filter = vm.searchFilter
    var listOpen by remember { mutableStateOf(false) }
    val sources = remember(state.results) { state.results.groupBy { it.siteKey } }
    val activeSource = sources[filter]?.firstOrNull()?.siteName
    val results = if (filter.isBlank()) state.results else sources[filter].orEmpty()
    val selected = results.indexOfFirst { it.key == vm.selectedResult }
    val initial = remember { selected.coerceAtLeast(0) }
    val focus = rememberInitialFocus(siteCount > 0)
    val box = remember { FocusRequester() }
    if (siteCount == 0) {
        EmptyPage(Mark.SEARCH, "需要可搜索的片源", "导入配置或启用片源后即可跨站点搜索。", focus, "管理片源") { vm.open(Page.SITES) }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (layout.narrow) 6.dp else 13.dp), verticalAlignment = Alignment.CenterVertically) {
            EntryField(vm.query, if (layout.narrow) "输入片名" else "搜索电影和剧集", { vm.query = it },
                Modifier.weight(1f).upToTabs().focusRequester(box).focusAt(focus, selected < 0)) {
                vm.find()
            }
            IconAction("搜索", Mark.SEARCH, Modifier.upToTabs(), primary = true) { keyboard?.hide(); vm.find() }
            if (vm.query.isNotEmpty() || state.query.isNotEmpty()) IconAction("清空搜索", Mark.CLOSE, Modifier.upToTabs()) {
                vm.resetSearch()
                box.requestFocus()
            }
            if (sources.isNotEmpty()) Action(activeSource ?: "全部片源", mark = Mark.TUNE,
                modifier = Modifier.widthIn(max = 183.dp).upToTabs(), chosen = filter.isNotBlank(),
                keepLabel = !layout.narrow, iconOnly = layout.narrow) { listOpen = true }
        }
        if (state.query.isBlank()) {
            SearchCharts(vm.chartRows, vm.chartLoading, siteCount, vm::artworkFor, vm::explore) { subject ->
                vm.filmOptions(subject.asFavorite(), subject)
            }
        } else {
            Row(Modifier.height(if (layout.short) 40.dp else 57.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val heading = if (layout.narrow && activeSource != null) activeSource else "“${state.query}”"
                Label(heading, size = if (layout.narrow) 16 else 19, bold = true, modifier = Modifier.weight(1f))
                if (state.running) {
                    Label("${state.complete} / ${state.expected} 个片源", size = 13, color = Secondary)
                    Progress(state.complete.toFloat() / state.expected, Modifier.width(54.dp).height(3.dp), Accent)
                }
                Chip("${results.size} 条", Accent)
            }
            when {
                results.isEmpty() && state.running -> EmptyPage(Mark.SEARCH, "正在搜索", "")
                results.isEmpty() -> EmptyPage(Mark.SEARCH, when {
                    state.failed == state.expected -> "片源未响应"
                    state.fromChart -> "暂未匹配到正片"
                    else -> "未找到影片"
                }, "", action = if (state.fromChart) "按片名搜索" else "重新搜索") { vm.find() }
                else -> {
                    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = initial)
                    OnJumpToTop {
                        vm.selectedResult = ""
                        grid.requestScrollToItem(0)
                    }
                    LaunchedEffect(state.query, filter) {
                        if (selected < 0) grid.scrollToItem(0)
                    }
                    LazyVerticalGrid(GridCells.Fixed(layout.posters), state = grid, contentPadding = PaddingValues(6.dp, 8.dp, 6.dp, 30.dp),
                        horizontalArrangement = Arrangement.spacedBy(17.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        items(results, key = { it.key }) { film ->
                            FilmCard(vm, film, settings.tracks, focus.takeIf { film.key == vm.selectedResult },
                                options = { vm.filmOptions(film) }) { vm.details(film) }
                        }
                        if (!state.running && !state.exhausted) item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth(), Alignment.Center) { Action("加载下一页", mark = Mark.PLUS) { vm.find(next = true) } }
                        }
                    }
                }
            }
        }
    }
    if (listOpen) {
        Sheet("按片源筛选", { listOpen = false }, 430.dp) {
            val first = rememberInitialFocus()
            Action("全部片源", modifier = Modifier.fillMaxWidth().focusRequester(first), chosen = filter.isBlank()) {
                vm.filterBy(""); listOpen = false
            }
            LazyColumn(Modifier.weight(1f, false), contentPadding = PaddingValues(5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(sources.values.toList(), key = { it.first().siteKey }) { films ->
                    val source = films.first()
                    Action("${source.siteName}  ·  ${films.size} 条", modifier = Modifier.fillMaxWidth(),
                        chosen = source.siteKey == filter, small = true) { vm.filterBy(source.siteKey); listOpen = false }
                }
            }
        }
    }
}

@Composable
private fun FilmCard(
    vm: Theater, film: Film, preferences: TrackPreferences, focus: FocusRequester?,
    options: () -> List<CardOption>, click: () -> Unit,
) {
    Tile(Modifier.fillMaxWidth().focusAt(focus), radius = 12.dp, zoom = 1.065f, options = options, click = click) { focused ->
        HighlightFilm(film, focused)
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(.715f)) {
                Cover(film, Modifier.fillMaxSize())
                Box(Modifier.fillMaxWidth().height(56.dp).align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE708111B)))))
                Label(film.note.ifBlank { film.category }, size = 12, color = Ink, bold = true,
                    modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 6.dp))
                if (film.kind != "正片") {
                    Box(Modifier.padding(7.dp)) { Chip(film.kind, Warn) }
                } else Box(Modifier.align(Alignment.TopEnd).padding(7.dp)) {
                    SearchQuality(vm, film, preferences, focused)
                }
            }
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Label(film.title, size = 15, color = Ink, bold = true)
                Label(listOf(film.year, film.siteName).filter(String::isNotBlank).joinToString(" · "), size = 12, color = Secondary)
            }
        }
    }
}

@Composable
private fun SearchQuality(vm: Theater, film: Film, preferences: TrackPreferences, focused: Boolean) {
    var info by remember(film, preferences) { mutableStateOf(vm.listingInfo(film)) }
    if (focused && LocalFront.current && preferences.matchesSources && !info.satisfies(preferences)) {
        val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        if (lifecycle == Lifecycle.State.RESUMED) LaunchedEffect(film, preferences) {
            // 只对停留的这一张海报补查一次，不给整屏搜索结果排队。
            delay(600)
            info = vm.inspectListing(film)
        }
    }
    val matched = preferences.matchesSources && info.satisfies(preferences)
    val height = info.heights.maxOrNull()
    if (matched) Chip("符合偏好", Accent)
    else if (height != null) Chip("${height}p", Ink)
}

@Composable
fun Collection(vm: Theater, marks: List<Bookmark>) {
    val layout = LocalLayout.current
    var recent by remember { mutableStateOf(vm.historyTab ?: (marks.none { it.favorite } && marks.any { it.updated > 0 })) }
    var confirm by remember { mutableStateOf(false) }
    val items = remember(marks, recent) { marks.filter { if (recent) it.updated > 0 else it.favorite } }
    val selected = items.indexOfFirst { it.key == vm.restoredCollection }
    val focus = rememberInitialFocus()
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action("我的收藏", mark = Mark.HEART, modifier = Modifier.upToTabs().focusAt(focus, !recent && selected < 0),
                chosen = !recent, small = true, keepLabel = layout.compact) { recent = false; vm.historyTab = false; vm.restoredCollection = "" }
            Action("观看历史", mark = Mark.CLOCK, modifier = Modifier.upToTabs().focusAt(focus, recent && selected < 0), chosen = recent,
                small = true, keepLabel = layout.compact) { recent = true; vm.historyTab = true; vm.restoredCollection = "" }
            Spacer(Modifier.weight(1f))
            if (recent && items.isNotEmpty()) Action("清空历史", mark = Mark.TRASH, modifier = Modifier.upToTabs(), small = true,
                caution = true, iconOnly = layout.narrow) { confirm = true }
        }
        Spacer(Modifier.height(17.dp))
        if (items.isEmpty()) {
            EmptyPage(if (recent) Mark.MOVIE else Mark.HEART, if (recent) "暂无观看记录" else "还没有收藏",
                "",
                action = "搜索影片") { vm.open(Page.SEARCH) }
        } else {
            val grid = rememberLazyGridState(initialFirstVisibleItemIndex = selected.coerceAtLeast(0))
            OnJumpToTop {
                vm.restoredCollection = ""
                grid.requestScrollToItem(0)
            }
            LazyVerticalGrid(GridCells.Fixed(layout.posters), state = grid, contentPadding = PaddingValues(6.dp, 8.dp, 6.dp, 30.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                items(items, key = { it.key }) { m ->
                    val subject = remember(m) { m.chartSubject() }
                    val watched = remember(subject, marks) { subject?.historyIn(marks) } ?: m
                    val display = subject?.let { vm.artworkFor(it) }
                        ?: remember(m, watched) { if (watched.poster.isNotBlank()) watched.film() else m.film() }
                    PosterCard(m.title, watched, Modifier.fillMaxWidth().aspectRatio(.715f)
                        .focusAt(focus, m.key == vm.restoredCollection),
                        options = { vm.filmOptions(m.film(), subject, watched) },
                        click = { vm.openCollection(m, watched, recent) }) { picture, focused ->
                        HighlightFilm(display, focused, subject)
                        Cover(display, picture, showTitle = false)
                    }
                }
            }
        }
    }
    if (confirm) Confirm("清空观看历史？", "收藏、片源和离线文件都会保留。", "清空历史", { confirm = false }) { vm.forgetHistory() }
}

@Composable
fun LicenseSheet(close: () -> Unit) {
    val context = LocalContext.current
    val paragraphs = remember {
        context.assets.open("licenses.txt").bufferedReader().use { it.readText() }
            .split("\n\n").flatMap { it.trim().chunked(680) }.filter { it.isNotBlank() }
    }
    Sheet("开源许可", close, 730.dp) {
        val first = rememberInitialFocus()
        LazyColumn(Modifier.weight(1f, false), contentPadding = PaddingValues(5.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(paragraphs.size) { index ->
                Tile(Modifier.fillMaxWidth().focusAt(first, index == 0), 10.dp, Night, zoom = 1f, click = {}) {
                    Label(paragraphs[index], size = 13, color = Secondary, lines = 24, modifier = Modifier.padding(10.dp))
                }
            }
        }
    }
}

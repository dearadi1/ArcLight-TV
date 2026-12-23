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
            Box(Modifier.size(if (short) 42.dp else 72.dp).glass(36.dp, Color(0x9C282931)), Alignment.Center) {
                Symbol(mark, Ink, if (short) 22.dp else 32.dp)
            }
            Label(title, 21, bold = true)
            if (explanation.isNotBlank()) Label(explanation, 15, Secondary, lines = 2)
            if (action.isNotBlank()) {
                if (!short) Spacer(Modifier.height(5.dp))
                Action(action, if (mark == Mark.SEARCH && action == "管理片源") Mark.SITES else Mark.SEARCH,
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
    val sources = remember(state.results) { state.results.distinctBy { it.siteKey } }
    val results = remember(filter, state.results) {
        if (filter.isBlank()) state.results else state.results.filter { it.siteKey == filter }
    }
    val selected = results.indexOfFirst { it.key == vm.selectedResult }
    val initial = remember { selected.coerceAtLeast(0) }
    val focus = rememberInitialFocus(siteCount > 0)
    val box = remember { FocusRequester() }
    if (siteCount == 0) {
        EmptyPage(Mark.SEARCH, "需要可搜索的片源", "导入配置或启用片源后即可跨站点搜索。", focus, "管理片源") { vm.open(Page.SITES) }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically) {
            EntryField(vm.query, "搜索电影和剧集", { vm.query = it },
                Modifier.weight(1f).upToTabs().focusRequester(box).focusAt(focus, selected < 0)) {
                vm.find()
            }
            IconAction("搜索", Mark.SEARCH, Modifier.upToTabs(), primary = true) { keyboard?.hide(); vm.find() }
            if (vm.query.isNotEmpty() || state.query.isNotEmpty()) IconAction("清空搜索", Mark.CLOSE, Modifier.upToTabs()) {
                vm.resetSearch()
                box.requestFocus()
            }
            if (sources.isNotEmpty()) Action(sources.find { it.siteKey == filter }?.siteName ?: "全部片源", Mark.TUNE,
                modifier = Modifier.widthIn(max = 183.dp).upToTabs(), iconOnly = layout.narrow) { listOpen = true }
        }
        if (state.query.isBlank()) {
            val hot = vm.chartRows.firstOrNull { it.chart == Chart.MOVIES } ?: vm.chartRows.firstOrNull()
            if (hot != null) {
                Label(hot.chart.label, 21, bold = true, modifier = Modifier.padding(top = 25.dp, bottom = 9.dp))
                val grid = rememberLazyGridState()
                OnJumpToTop { grid.requestScrollToItem(0) }
                LazyVerticalGrid(GridCells.Fixed(layout.suggestions), Modifier.fillMaxSize(), state = grid, contentPadding = PaddingValues(5.dp, 7.dp, 5.dp, 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(15.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    items(hot.items, key = { it.id }) { entry ->
                        Tile(Modifier.fillMaxWidth().height(61.dp), radius = 13.dp,
                            color = GlassCardFill, focusColor = GlassCardFocus.copy(alpha = .84f),
                            zoom = 1.04f, reflective = true, click = { vm.explore(entry) }) { focused ->
                            HighlightFilm(vm.artworkFor(entry), focused, entry)
                            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Label(entry.title, 16, Ink, true, lines = 2, modifier = Modifier.weight(1f))
                                if (entry.score.isNotEmpty()) Label(entry.score, 15, Star, true)
                            }
                        }
                    }
                }
            }
        } else {
            Row(Modifier.height(57.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("“${state.query}”", 19, bold = true, modifier = Modifier.widthIn(max = 386.dp))
                Spacer(Modifier.weight(1f))
                sources.firstOrNull { it.siteKey == filter }?.let { Label(it.siteName, 14, Secondary) }
                if (state.running) {
                    Progress(state.complete.toFloat() / state.expected, Modifier.width(64.dp).height(3.dp))
                    Spacer(Modifier.width(11.dp))
                }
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
                            FilmCard(film, focus = focus.takeIf { film.key == vm.selectedResult }) { vm.details(film) }
                        }
                        if (!state.running && !state.exhausted) item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth(), Alignment.Center) { Action("加载下一页", Mark.PLUS) { vm.find(next = true) } }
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
                items(sources) {
                    Action("${it.siteName}  ·  ${state.results.count { film -> film.siteKey == it.siteKey }} 条", modifier = Modifier.fillMaxWidth(),
                        chosen = it.siteKey == filter, small = true) { vm.filterBy(it.siteKey); listOpen = false }
                }
            }
        }
    }
}

@Composable
private fun FilmCard(
    film: Film, focus: FocusRequester? = null, tag: String = "", options: (() -> List<CardOption>)? = null, click: () -> Unit,
) {
    Tile(Modifier.fillMaxWidth().focusAt(focus), radius = 12.dp, zoom = 1.065f, options = options, click = click) { focused ->
        HighlightFilm(film, focused)
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(.715f)) {
                Cover(film, Modifier.fillMaxSize())
                Box(Modifier.fillMaxWidth().height(56.dp).align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE708111B)))))
                Label(tag.ifBlank { film.note.ifBlank { film.category } }, 12, Ink, bold = true,
                    modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 6.dp))
                if (film.kind != "正片") {
                    Box(Modifier.padding(7.dp)) { Chip(film.kind, Warn) }
                }
            }
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Label(film.title, 15, Ink, true)
                Label(listOf(film.year, film.siteName).filter { it.isNotBlank() }.joinToString(" · "), 12, Secondary)
            }
        }
    }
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
            Action("我的收藏", Mark.HEART, Modifier.upToTabs().focusAt(focus, !recent && selected < 0), chosen = !recent, small = true, keepLabel = layout.compact) { recent = false; vm.historyTab = false; vm.restoredCollection = "" }
            Action("观看历史", Mark.CLOCK, Modifier.upToTabs().focusAt(focus, recent && selected < 0), chosen = recent, small = true, keepLabel = layout.compact) { recent = true; vm.historyTab = true; vm.restoredCollection = "" }
            Spacer(Modifier.weight(1f))
            if (recent && items.isNotEmpty()) Action("清空历史", Mark.TRASH, Modifier.upToTabs(), small = true, caution = true, iconOnly = layout.narrow) { confirm = true }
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
                    val tag = when {
                        recent -> "${m.label}  ${if (m.isFinished()) "已看完" else duration(m.position)}"
                        else -> "已收藏"
                    }
                    val open = { vm.bookmark(m) }
                    val film = m.film()
                    val display = m.chartSubject()?.let { vm.artworkFor(it) } ?: film
                    FilmCard(display, focus.takeIf { m.key == vm.restoredCollection }, tag,
                        options = { vm.filmOptions(film, m.chartSubject(), m) }, click = open)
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
                    Label(paragraphs[index], 13, Secondary, lines = 24, modifier = Modifier.padding(10.dp))
                }
            }
        }
    }
}

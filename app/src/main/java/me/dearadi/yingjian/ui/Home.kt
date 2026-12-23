package me.dearadi.yingjian.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import me.dearadi.yingjian.Page
import me.dearadi.yingjian.Theater
import me.dearadi.yingjian.data.*
import me.dearadi.yingjian.download.SavedItem
import me.dearadi.yingjian.download.folderKey
import me.dearadi.yingjian.download.playbackCopy

val Star = Color(0xFFFFD68C)

private data class Pick(
    val key: String, val subject: Subject? = null, val mark: Bookmark? = null,
    val offline: SavedItem? = null, val watchable: Boolean = true,
) {
    val title get() = subject?.title ?: mark?.title.orEmpty()
    val resume get() = mark != null && mark.position > 0 && !mark.isFinished()
    val description get() = mark?.let {
        listOfNotNull(it.year.takeIf(String::isNotBlank), it.siteName, it.label.takeIf(String::isNotBlank),
            when { resume -> "看到 ${duration(it.position)}"; it.isFinished() -> "已看完"; else -> null },
            if (offline?.completed == true) "已下载" else null).joinToString("   ·   ")
    }.orEmpty()
}
private data class Shelf(val name: String, val picks: List<Pick>, val continuing: Boolean = false)

// Keep the TV's horizontal focus pivot. The vertical position is owned by the row heading.
private object RowAlignment : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

@Composable
fun Home(vm: Theater, settings: Settings, library: List<Bookmark>, downloads: List<SavedItem>, opening: Boolean) {
    val front = LocalFront.current
    val rows = vm.chartRows
    val snapshotReady = vm.chartSnapshotReady
    val pool = vm.dailyPool
    val day = vm.homeDate
    val dailyReady = vm.dailyReady
    // Speed and progress must not invalidate every shelf while an episode downloads.
    val availability = downloads.map { Triple(it.request, it.state, it.playable) }
    val local = remember(availability) { downloads.filter { it.completed || it.canPause } }
    val shelves = remember(library, local, settings, rows, snapshotReady, pool, day, dailyReady) {
        fun saved(row: Bookmark) = local.playbackCopy(row)
        val sites = settings.active.map { it.key }.toSet()
        fun bookshelf(marks: List<Bookmark>, label: String) = marks.take(24).map { m ->
            Pick("$label${m.key}", subject = m.chartSubject(), mark = m, offline = saved(m), watchable = m.siteKey in sites)
        }
        val viewing = library.filter { it.updated > 0 && it.position > 0 && !it.isFinished() &&
            (it.siteKey in sites || saved(it) != null) }
        val watching = viewing.mapTo(hashSetOf()) { it.key }
        val favorites = library.filter { it.favorite && it.key !in watching }
        val past = library.filter { it.updated > 0 && !it.favorite && it.key !in watching }
        buildList {
            if (viewing.isNotEmpty()) add(Shelf("继续观看", bookshelf(viewing, "继续观看"), continuing = true))
            val seen = hashSetOf<String>()
            fun chartShelf(label: String, items: List<Subject>) {
                val picks = items.filter { seen.add(it.id) }.map { item ->
                    Pick("chart/${item.id}", subject = item)
                }
                if (picks.isNotEmpty()) add(Shelf(label, picks))
            }
            if (dailyReady) chartShelf("每日推荐", dailyPicks(day, pool, rows, viewing.take(24)))
            rows.forEach { row -> chartShelf(row.chart.label, row.items) }
            // Don't let a fast database read pin the opening focus to the last
            // row while the local chart snapshots are still being read.
            if (snapshotReady && favorites.isNotEmpty()) add(Shelf("我的收藏", bookshelf(favorites, "我的收藏")))
            if (snapshotReady && past.isNotEmpty()) add(Shelf("最近看过", bookshelf(past, "最近看过")))
        }
    }
    val empty = settings.searchSites(SearchMode.MANUAL).isEmpty()
    val nav = LocalTabs.current
    val ready = shelves.isNotEmpty() || !vm.chartLoading
    var waitingForFirstCard by remember { mutableStateOf(false) }
    DisposableEffect(nav, ready, front) {
        nav.homeReady = front && ready
        onDispose { nav.homeReady = false }
    }
    LaunchedEffect(nav, ready, front) {
        if (!front) waitingForFirstCard = false
        else if (!ready && nav.shouldEnterContent(Page.HOME)) {
            waitingForFirstCard = true
            nav.tab(Page.HOME).requestFocus()
        }
    }
    if (shelves.isEmpty()) {
        HomeWaiting(vm, empty)
        return
    }
    var selected by remember { mutableStateOf(vm.homeSelection) }
    val activeRow = shelves.indexOfFirst { it.picks.any { item -> item.key == selected } }.coerceAtLeast(0)
    val active = shelves[activeRow].picks.firstOrNull { it.key == selected } ?: shelves.first().picks.first()
    val currentKey = rememberUpdatedState(active.key)
    val shelfFocus = nav.homeCard
    val outer = rememberLazyListState(initialFirstVisibleItemIndex = activeRow)
    val firstRow = key(shelves.first().name) {
        rememberLazyListState(shelves.first().picks.indexOfFirst { it.key == selected }.coerceAtLeast(0))
    }
    OnJumpToTop {
        if (vm.busy) vm.back()
        selected = shelves.first().picks.first().key
        vm.homeSelection = selected
        outer.requestScrollToItem(0)
        firstRow.requestScrollToItem(0)
    }
    val motion = LocalMotion.current
    val travel = LocalTravel.current
    val quick = remember(active.key) { travel.rapid() }
    val selectedFilm = active.subject?.let { vm.artworkFor(it) } ?: active.mark?.film()
    val art = rememberCinemaArt(selectedFilm, subject = active.subject)
    val searchResults = vm.search.results
    val preloadRows = remember(shelves, local, searchResults) {
        buildList {
            shelves.forEach { shelf ->
                add(shelf.picks.map { HomeItem(it.subject, if (it.subject == null) it.mark?.film() else null) })
            }
            if (local.isNotEmpty()) add(local.asSequence().distinctBy { it.meta.folderKey() }
                .take(12).map { HomeItem(film = it.meta.film()) }.toList())
            if (searchResults.isNotEmpty()) add(searchResults.take(12).map { HomeItem(film = it) })
        }
    }
    PreloadHome(vm, preloadRows, activeRow, shelves[activeRow].picks.indexOf(active),
        settings, local.any { it.canPause }, opening)
    LaunchedEffect(front, active.subject?.id, settings.sites) {
        if (front && !empty && active.subject != null) {
            delay(55)
            vm.loadArtwork(active.subject)
        }
    }
    // A newly loaded chart may be inserted above history while the numerical index remains zero.
    // Pin the list to the hero instead of keeping the former first item's lazy-layout anchor.
    LaunchedEffect(shelves.map { it.name }) {
        outer.requestScrollToItem(activeRow)
    }
    LaunchedEffect(front) {
        if (!front || !waitingForFirstCard && !nav.shouldEnterContent(Page.HOME)) return@LaunchedEffect
        waitingForFirstCard = false
        repeat(6) {
            withFrameNanos { }
            if (runCatching { shelfFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
        nav.tab(Page.HOME).requestFocus()
    }
    LaunchedEffect(activeRow) {
        if (outer.firstVisibleItemIndex == activeRow && outer.firstVisibleItemScrollOffset == 0) return@LaunchedEffect
        if (motion) outer.animateScrollToItem(activeRow) else outer.scrollToItem(activeRow)
    }
    fun activate(pick: Pick) {
        when {
            pick.subject != null -> vm.explore(pick.subject)
            pick.mark != null && (pick.watchable || pick.offline != null) ->
                vm.bookmark(pick.mark, resume = pick.resume || pick.offline != null)
            else -> { vm.open(Page.SITES); vm.notify("请先启用原片源") }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(selectedFilm, Modifier.matchParentSize(), art = art, home = true)
        Column(Modifier.fillMaxWidth().align(Alignment.BottomStart)) {
            Column(Modifier.padding(horizontal = Edge).width(495.dp)) {
                AnimatedContent(active, transitionSpec = {
                    if (motion && quick) fadeIn(tween(105, 30)).togetherWith(fadeOut(tween(65))).using(null)
                    else if (motion) (fadeIn(tween(200, 45)) + slideInVertically(tween(260, 30)) { it / 9 })
                        .togetherWith(fadeOut(tween(100)) + slideOutVertically(tween(125)) { -it / 12 })
                        .using(null)
                    else EnterTransition.None.togetherWith(ExitTransition.None)
                }, contentKey = { it.key }, label = "featured information") { pick ->
                    Featured(pick, pick.subject?.let { vm.artworkFor(it) })
                }
            }
            Spacer(Modifier.height(29.dp))
            val horizontalSpec = LocalBringIntoViewSpec.current
            CompositionLocalProvider(LocalBringIntoViewSpec provides RowAlignment) {
                LazyColumn(Modifier.fillMaxWidth().height(201.dp), state = outer) {
                    itemsIndexed(shelves, key = { _, row -> row.name }) { rowIndex, row ->
                        CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalSpec) {
                            Column(Modifier.fillMaxWidth().height(201.dp)) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = Edge), verticalAlignment = Alignment.CenterVertically) {
                                    Label(row.name, 20, if (activeRow == rowIndex) Ink else Secondary, true)
                                    if (rowIndex < shelves.lastIndex && activeRow == rowIndex) {
                                        Box(Modifier.padding(start = 7.dp).graphicsLayer { rotationZ = 90f }) {
                                            Symbol(Mark.CHEVRON, Secondary, 14.dp)
                                        }
                                    }
                                }
                                val initial = remember { row.picks.indexOfFirst { it.key == currentKey.value }.coerceAtLeast(0) }
                                val horizontal = if (rowIndex == 0) firstRow else rememberLazyListState(initialFirstVisibleItemIndex = initial)
                                LazyRow(Modifier.fillMaxWidth(), state = horizontal, horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    contentPadding = PaddingValues(horizontal = Edge, vertical = 11.dp)) {
                                    items(row.picks, key = { it.key }) { pick ->
                                        val subject = pick.subject
                                        val film = subject?.let { vm.artworkFor(it) } ?: remember(pick.mark) { pick.mark?.film() }
                                        val chosen by remember(pick.key) { derivedStateOf { currentKey.value == pick.key } }
                                        HeroCard(pick, film,
                                            Modifier.focusAt(shelfFocus, chosen).cardOptions({ activate(pick) }) {
                                                val target = pick.mark?.film() ?: film ?: requireNotNull(subject).asFavorite()
                                                vm.filmOptions(target, subject, pick.mark?.takeIf { row.continuing })
                                            }
                                            .focusProperties {
                                                if (rowIndex == 0) up = nav.tab(Page.HOME)
                                                if (pick.key == row.picks.first().key) left = FocusRequester.Cancel
                                                if (pick.key == row.picks.last().key) right = FocusRequester.Cancel
                                            }
                                            .onFocusChanged {
                                                if (it.isFocused && front) {
                                                    if (vm.busy && selected != pick.key) vm.back()
                                                    selected = pick.key
                                                    vm.homeSelection = pick.key
                                                }
                                            }) { activate(pick) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Featured(pick: Pick, film: Film?) {
    val subject = pick.subject
    Column(Modifier.fillMaxWidth().height(160.dp), verticalArrangement = Arrangement.Bottom) {
        if (subject != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (subject.score.isNotEmpty()) Label("豆瓣 ${subject.score}", 16, Star, true)
                val type = film?.category.orEmpty().ifBlank { if (subject.series) "剧集" else "电影" }
                val year = film?.year.orEmpty().ifBlank { subject.year }
                Label(listOf(year, film?.area.orEmpty(), type).filter { it.isNotBlank() }.joinToString("  ·  "),
                    14, Ink.copy(.9f), true)
            }
            Spacer(Modifier.height(3.dp))
        }
        val pointSize = when {
            pick.title.length <= 8 -> 48
            pick.title.length <= 12 -> 38
            else -> 30
        }
        Text(pick.title, fontWeight = FontWeight.Black, fontSize = pointSize.sp,
            lineHeight = (pointSize * 1.23f).sp, letterSpacing = .2.sp,
            color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val actors = film?.actors.orEmpty().split(',', '，', '/', '、').map { it.trim() }
            .filter { it.isNotEmpty() }.take(4).joinToString("   ")
        val copy = if (subject != null) actors else pick.description
        if (copy.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Label(copy, 15, Ink.copy(.91f))
        }
    }
}

@Composable
private fun HeroCard(pick: Pick, film: Film?, modifier: Modifier, activate: () -> Unit) {
    Tile(modifier.width(111.dp).height(145.dp), 10.dp, color = Panel, zoom = 1.065f,
        cacheCard = true, click = activate) { focused ->
        val motion = LocalMotion.current
        val travel = LocalTravel.current
        val quick = remember(focused) { travel.rapid() }
        val depth = animateFloatAsState(if (focused && motion) 1.046f else 1f,
            if (quick) snap() else spring(.82f, 245f), label = "art depth")
        val picture = Modifier.matchParentSize().graphicsLayer { scaleX = depth.value; scaleY = depth.value }
        val mark = pick.mark
        val subject = pick.subject
        if (mark != null && (subject == null || mark.poster.isNotBlank())) Cover(mark.film(), picture, showTitle = false)
        else if (subject != null) {
            val colors = listOf(0xFF325371, 0xFF664458, 0xFF295956, 0xFF735445, 0xFF434C74, 0xFF4D4067)
            val tone = Color(colors[Math.floorMod(subject.id.hashCode(), colors.size)])
            Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(tone, Night))))
            OriginalPoster(film?.poster.orEmpty(), picture, alignment = BiasAlignment(0f, -.1f))
        }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent,
            .55f to Color.Transparent, .91f to Color(0xD0000105), 1f to Color(0xEB000105))))
        if (!subject?.score.isNullOrBlank()) {
            Label(subject.score, 13, Star, true, modifier = Modifier.align(Alignment.TopEnd)
                .padding(8.dp).clip(Pill).background(Color(0xBF0B0B10)).padding(horizontal = 7.dp, vertical = 2.dp))
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
            Label(pick.title, if (pick.title.length == 7) 13 else 14, Color.White, true, lines = if (mark == null) 2 else 1)
            if (mark != null && mark.label.isNotBlank()) {
                Label(listOf(mark.label, if (mark.isFinished()) "已看完" else duration(mark.position)).joinToString("  ·  "), 12, Secondary)
                if (pick.resume && mark.duration > 0) {
                    Spacer(Modifier.height(5.dp))
                    Progress(mark.position.toFloat() / mark.duration, Modifier.height(3.dp))
                }
            }
        }
    }
}

@Composable
private fun HomeWaiting(vm: Theater, empty: Boolean) {
    val loading = vm.chartLoading
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.CenterStart).padding(start = Edge), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Label(if (loading) "豆瓣电影" else "暂时无法获取榜单", 32, Ink, true)
            if (!loading) {
                val action = Modifier.focusRequester(LocalTabs.current.homeCard).focusRequester(rememberInitialFocus()).upToTabs()
                if (empty) Action("导入片源", Mark.PLUS, action) { vm.open(Page.SITES) }
                else Action("重试", Mark.REFRESH, action) { vm.refreshCharts() }
            }
        }
    }
}

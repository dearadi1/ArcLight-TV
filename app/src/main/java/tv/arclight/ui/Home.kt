package tv.arclight.ui

import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.*
import tv.arclight.download.SavedItem
import tv.arclight.download.folderKey
import tv.arclight.download.playbackCopy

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

/** When motion is reduced, keep full cards between the page margins in one layout pass. */
internal fun shelfStart(first: Int, partial: Boolean, selected: Int, capacity: Int): Int? = when {
    selected < first || selected == first && partial -> selected
    selected >= first + capacity -> selected - capacity + 1
    else -> null
}

// Between two rapid presses the lazy row may still be placing its next page.
// Visit children in list order so the old and new bounds can't skip a card.
private fun Modifier.shelfKeys(focus: FocusManager?, index: Int, last: Int): Modifier {
    if (focus == null) return this
    return onPreviewKeyEvent { event ->
        val move = when (event.key) {
            Key.DirectionRight -> if (index < last) FocusDirection.Next else null
            Key.DirectionLeft -> if (index > 0) FocusDirection.Previous else null
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown && move != null) focus.moveFocus(move)
        true
    }
}

@Composable
fun Home(vm: Theater, settings: Settings, library: List<Bookmark>, downloads: List<SavedItem>, opening: Boolean) {
    val layout = LocalLayout.current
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
    val entryJump = remember(nav, front) { nav.jumpNumber }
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
    // Only portrait has a spotlight item. Reusing a shelf anchor across rotation
    // would scroll that first item off screen before the user has touched it.
    val outer = key(layout.portrait) {
        rememberLazyListState(initialFirstVisibleItemIndex = if (layout.portrait) 0 else activeRow)
    }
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
    val limited = vm.app.profile.limited
    // Keep the title, focus rim and click target in sync. On small devices the
    // expensive artwork lookup waits for the last move of a rapid sequence.
    var settled by remember(active.key) { mutableStateOf(!limited || !quick) }
    val selectedFilm = active.subject?.let { vm.artworkFor(it) } ?: active.mark?.film()
    val art = if (settled) rememberCinemaArt(selectedFilm, subject = active.subject) else CinemaArt.Pending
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
    val visibleCards = remember { mutableStateMapOf<String, HomeItem>() }
    PreloadHome(vm, preloadRows, activeRow, shelves[activeRow].picks.indexOf(active),
        settings, local.any { it.canPause }, opening, visibleCards)
    LaunchedEffect(front, active.key, settings.sites) {
        if (!front) return@LaunchedEffect
        if (!settled) {
            delay(travel.remaining(SystemClock.uptimeMillis()))
            settled = true
        }
        if (!empty && active.subject != null) {
            delay(55)
            vm.loadArtwork(active.subject)
        }
    }
    // A newly loaded chart may be inserted above history while the numerical index remains zero.
    // Pin the list to the hero instead of keeping the former first item's lazy-layout anchor.
    LaunchedEffect(shelves.map { it.name }, layout.portrait) {
        if (!layout.portrait) outer.requestScrollToItem(activeRow)
    }
    LaunchedEffect(front, layout.portrait) {
        if (layout.portrait || !front) return@LaunchedEffect
        val waiting = waitingForFirstCard
        waitingForFirstCard = false
        if (!nav.enterHomeShelf(entryJump, waiting)) return@LaunchedEffect
        repeat(6) {
            withFrameNanos { }
            if (!nav.enterHomeShelf(entryJump, waiting)) return@LaunchedEffect
            if (runCatching { shelfFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
        nav.tab(Page.HOME).requestFocus()
    }
    LaunchedEffect(activeRow, layout.portrait) {
        if (layout.portrait) return@LaunchedEffect
        if (outer.firstVisibleItemIndex == activeRow && outer.firstVisibleItemScrollOffset == 0) return@LaunchedEffect
        if (motion) outer.animateScrollToItem(activeRow) else outer.scrollToItem(activeRow)
    }
    fun activate(pick: Pick) {
        vm.homeSelection = pick.key
        when {
            pick.subject != null -> vm.explore(pick.subject)
            pick.mark != null && (pick.watchable || pick.offline != null) ->
                vm.bookmark(pick.mark, resume = pick.resume || pick.offline != null)
            else -> { vm.open(Page.SITES); vm.notify("请先启用原片源") }
        }
    }

    val snapRows = !motion && !layout.portrait
    val rowFocus = if (snapRows) LocalFocusManager.current else null
    val horizontalSpec = if (snapRows) RowAlignment else LocalBringIntoViewSpec.current
    val capacity = ((layout.contentWidth.value + 14f) / (layout.cardWidth.value + 14f)).toInt().coerceAtLeast(1)
    val shelfRows: LazyListScope.() -> Unit = {
        itemsIndexed(shelves, key = { _, row -> row.name }) { rowIndex, row ->
            CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalSpec) {
                Column(Modifier.fillMaxWidth().height(layout.shelfHeight)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Edge), verticalAlignment = Alignment.CenterVertically) {
                        Label(row.name, if (layout.smallCards) 16 else 20, if (layout.portrait || activeRow == rowIndex) Ink else Secondary, true)
                        if (!layout.portrait && rowIndex < shelves.lastIndex && activeRow == rowIndex) {
                            Box(Modifier.padding(start = 7.dp).graphicsLayer { rotationZ = 90f }) {
                                Symbol(Mark.CHEVRON, Secondary, 14.dp)
                            }
                        }
                    }
                    val initial = remember { row.picks.indexOfFirst { it.key == currentKey.value }.coerceAtLeast(0) }
                    val horizontal = if (rowIndex == 0) firstRow else rememberLazyListState(initialFirstVisibleItemIndex = initial)
                    LazyRow(Modifier.fillMaxWidth(), state = horizontal, horizontalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(horizontal = Edge, vertical = if (layout.smallCards) 8.dp else 11.dp)) {
                        itemsIndexed(row.picks, key = { _, pick -> pick.key }) { index, pick ->
                            val subject = pick.subject
                            val film = subject?.let { vm.artworkFor(it) } ?: remember(pick.mark) { pick.mark?.film() }
                            // Touch scrolling can expose another row without moving keyboard focus.
                            if (limited && subject != null && film == null) DisposableEffect(pick.key, subject) {
                                visibleCards[pick.key] = HomeItem(subject)
                                onDispose { visibleCards.remove(pick.key) }
                            }
                            val chosen by remember(pick.key) { derivedStateOf { currentKey.value == pick.key } }
                            HeroCard(pick, film, index + 1,
                                options = {
                                    val target = pick.mark?.film() ?: film ?: requireNotNull(subject).asFavorite()
                                    vm.filmOptions(target, subject, pick.mark?.takeIf { row.continuing })
                                }, modifier = Modifier.focusAt(shelfFocus, chosen)
                                .shelfKeys(rowFocus, index, row.picks.lastIndex)
                                .focusProperties {
                                    if (rowIndex == 0) up = nav.tab(Page.HOME)
                                    if (pick.key == row.picks.first().key) left = FocusRequester.Cancel
                                    if (pick.key == row.picks.last().key) right = FocusRequester.Cancel
                                }
                                .onFocusChanged {
                                    if (it.isFocused && front) {
                                        if (vm.busy && selected != pick.key) vm.back()
                                        if (snapRows) shelfStart(horizontal.firstVisibleItemIndex,
                                            horizontal.firstVisibleItemScrollOffset > 0, index, capacity)
                                            ?.let { start -> horizontal.requestScrollToItem(start) }
                                        vm.homeSelection = pick.key
                                        selected = pick.key
                                    }
                                }) { activate(pick) }
                        }
                    }
                }
            }
        }
    }
    val rich = LocalRichMotion.current
    val shelf = shelves[activeRow]
    val pages = if (layout.portrait) key(shelf.name) {
        rememberPagerState(initialPage = shelf.picks.indexOf(active).coerceAtLeast(0)) { shelf.picks.size }
    } else null
    Box(Modifier.fillMaxSize()) {
        val parallax = if (pages != null && rich) Modifier.graphicsLayer {
            val distance = if (outer.firstVisibleItemIndex == 0) outer.firstVisibleItemScrollOffset.toFloat()
                else layout.heroHeight.toPx()
            val t = (distance / layout.heroHeight.toPx()).coerceIn(0f, 1f)
            // Keep the artwork anchored at both ends of a swipe. Read scroll offsets
            // in the render layer, without recomposing a shelf on every display tick.
            val slide = pages.currentPage - pages.settledPage + pages.currentPageOffsetFraction
            val arc = sin(PI * slide.coerceIn(-1f, 1f)).toFloat()
            scaleX = 1f + .07f * t + .10f * abs(arc)
            scaleY = scaleX
            translationX = -.04f * size.width * arc
            translationY = -.16f * distance
        } else Modifier
        Backdrop(selectedFilm, Modifier.matchParentSize().then(parallax), art = art, home = true)
        if (pages != null) {
            Box(Modifier.matchParentSize().drawBehind {
                val scroll = if (outer.firstVisibleItemIndex > 0) 1f else
                    (outer.firstVisibleItemScrollOffset / (layout.heroHeight - layout.header).toPx()).coerceIn(0f, 1f)
                if (scroll > 0f) drawRect(Night, alpha = .78f * scroll)
            })
            LazyColumn(Modifier.fillMaxSize().safeDrawingPadding().padding(top = layout.header), state = outer,
                contentPadding = PaddingValues(bottom = layout.bottomBar)) {
                item("spotlight") {
                    key(shelf.name) {
                        PortraitFeature(vm, pages, shelf, active, library, empty, ::activate) { pick ->
                            if (vm.busy && selected != pick.key) vm.back()
                            selected = pick.key
                            vm.homeSelection = pick.key
                        }
                    }
                }
                shelfRows()
            }
        } else {
            Column(Modifier.fillMaxWidth().align(Alignment.BottomStart).safeDrawingPadding()) {
                Column(Modifier.padding(horizontal = Edge).width(495.dp)) {
                    if (!motion) Featured(active, selectedFilm)
                    else AnimatedContent(active, transitionSpec = {
                        if (quick) fadeIn(tween(105, 30)).togetherWith(fadeOut(tween(65))).using(null)
                        else (fadeIn(tween(200, 45)) + slideInVertically(tween(260, 30)) { it / 9 })
                            .togetherWith(fadeOut(tween(100)) + slideOutVertically(tween(125)) { -it / 12 })
                            .using(null)
                    }, contentKey = { it.key }, label = "featured information") { pick ->
                        Featured(pick, pick.subject?.let { vm.artworkFor(it) })
                    }
                }
                Spacer(Modifier.height(if (layout.short) 10.dp else 29.dp))
                CompositionLocalProvider(LocalBringIntoViewSpec provides RowAlignment) {
                    LazyColumn(Modifier.fillMaxWidth().height(layout.shelfViewport), state = outer, content = shelfRows)
                }
            }
        }
    }
}

@Composable
private fun PortraitFeature(
    vm: Theater, pages: PagerState, shelf: Shelf, active: Pick, library: List<Bookmark>, empty: Boolean,
    activate: (Pick) -> Unit, select: (Pick) -> Unit,
) {
    val layout = LocalLayout.current
    val rich = LocalRichMotion.current
    val current = shelf.picks.indexOf(active).coerceAtLeast(0)
    val latestSelect by rememberUpdatedState(select)
    LaunchedEffect(pages, shelf.picks) {
        snapshotFlow { pages.settledPage }.drop(1).collect { page ->
            shelf.picks.getOrNull(page)?.let(latestSelect)
        }
    }
    LaunchedEffect(current, pages) {
        if (current != pages.settledPage) pages.scrollToPage(current)
    }
    HorizontalPager(pages, Modifier.fillMaxWidth().height(layout.heroHeight - layout.header), key = { shelf.picks[it].key }) { i ->
        val pick = shelf.picks[i]
        val subject = pick.subject
        val film = subject?.let(vm::artworkFor) ?: pick.mark?.film()
        val target = pick.mark?.film() ?: film ?: requireNotNull(subject).asFavorite()
        val favorite = remember(library, target, subject) { library.favoriteFor(target, subject) }
        val button = when {
            pick.resume -> "继续观看"
            subject != null && empty -> "导入片源"
            else -> "查看详情"
        }
        val effect = if (!rich) Modifier else Modifier.graphicsLayer {
            val t = abs(pages.currentPage - i + pages.currentPageOffsetFraction).coerceAtMost(1f)
            scaleX = 1f - .09f * t
            scaleY = scaleX
            alpha = 1f - .75f * t
            translationY = 18.dp.toPx() * t
        }
        Column(Modifier.fillMaxSize().then(effect).padding(horizontal = Edge).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.Bottom) {
            Featured(pick, film)
            Spacer(Modifier.height(15.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Tile(Modifier.height(46.dp).semantics { contentDescription = button }, radius = 23.dp,
                    color = Ink, focusColor = Accent, outline = false, click = { activate(pick) }) {
                    Row(Modifier.padding(horizontal = 18.dp).fillMaxHeight().clearAndSetSemantics { },
                        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Symbol(if (button == "导入片源") Mark.PLUS else Mark.PLAY, OnLight, 19.dp)
                        Label(button, 15, OnLight, true)
                    }
                }
                IconAction(if (favorite != null) "取消收藏" else "收藏", if (favorite != null) Mark.CHECK else Mark.HEART) {
                    vm.favorite(favorite?.film() ?: target, favorite == null)
                }
                Spacer(Modifier.weight(1f))
                if (shelf.picks.size > 1) Label("${i + 1}  /  ${shelf.picks.size}", 13, Secondary, true)
            }
        }
    }
}

@Composable
private fun Featured(pick: Pick, film: Film?) {
    val subject = pick.subject
    val layout = LocalLayout.current
    Column(Modifier.fillMaxWidth().height(layout.featureHeight), verticalArrangement = Arrangement.Bottom) {
        if (subject != null && layout.featureHeight >= 72.dp) {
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
            layout.short -> if (pick.title.length > 12) 24 else 30
            layout.narrow -> if (pick.title.length > 8) 26 else 34
            pick.title.length <= 8 -> 48
            pick.title.length <= 12 -> 38
            else -> 30
        }
        Text(pick.title, fontWeight = FontWeight.Black, fontSize = pointSize.sp,
            lineHeight = (pointSize * 1.23f).sp, letterSpacing = .2.sp,
            color = Color.White, maxLines = if (layout.smallCards) 1 else 2, overflow = TextOverflow.Ellipsis)
        val actors = film?.actors.orEmpty().split(',', '，', '/', '、').map { it.trim() }
            .filter { it.isNotEmpty() }.take(4).joinToString("   ")
        val copy = if (subject != null) actors else pick.description
        if (copy.isNotBlank() && layout.featureHeight >= 100.dp) {
            Spacer(Modifier.height(6.dp))
            Label(copy, 15, Ink.copy(.91f))
        }
    }
}

@Composable
private fun HeroCard(
    pick: Pick, film: Film?, rank: Int, modifier: Modifier, options: () -> List<CardOption>, activate: () -> Unit,
) {
    val layout = LocalLayout.current
    Tile(modifier.size(layout.cardWidth, layout.cardHeight), 10.dp, color = Panel, zoom = 1.065f,
        cacheCard = true, options = options, click = activate) { focused ->
        val motion = LocalMotion.current
        val picture = if (!motion) Modifier.matchParentSize() else {
            val travel = LocalTravel.current
            val quick = remember(focused) { travel.rapid() }
            val depth = animateFloatAsState(if (focused) 1.046f else 1f,
                if (quick) snap() else spring(.82f, 245f), label = "art depth")
            Modifier.matchParentSize().graphicsLayer { scaleX = depth.value; scaleY = depth.value }
        }
        val mark = pick.mark
        val subject = pick.subject
        if (mark != null && (subject == null || mark.poster.isNotBlank())) Cover(mark.film(), picture, showTitle = false)
        else if (subject != null) {
            val colors = listOf(0xFF325371, 0xFF664458, 0xFF295956, 0xFF735445, 0xFF434C74, 0xFF4D4067)
            val tone = Color(colors[Math.floorMod(subject.id.hashCode(), colors.size)])
            Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(tone, Night))))
            if (layout.portrait && film?.poster.isNullOrBlank()) {
                Text(rank.toString().padStart(2, '0'), modifier = Modifier.align(Alignment.CenterStart)
                    .padding(start = 7.dp).clearAndSetSemantics { }, color = Ink.copy(.17f),
                    fontSize = 57.sp, fontWeight = FontWeight.Black, letterSpacing = (-3).sp)
            }
            OriginalPoster(film?.poster.orEmpty(), picture, alignment = BiasAlignment(0f, -.1f))
        }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent,
            .55f to Color.Transparent, .91f to Color(0xD0000105), 1f to Color(0xEB000105))))
        if (!subject?.score.isNullOrBlank()) {
            Label(subject.score, 13, Star, true, modifier = Modifier.align(Alignment.TopEnd)
                .padding(8.dp).clip(Pill).background(Color(0xBF0B0B10)).padding(horizontal = 7.dp, vertical = 2.dp))
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
            Label(pick.title, if (layout.smallCards || pick.title.length == 7) 13 else 14, Color.White, true, lines = if (mark == null) 2 else 1)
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
        Column(Modifier.align(Alignment.CenterStart).safeDrawingPadding().padding(horizontal = Edge), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Label(if (loading) "豆瓣电影" else "暂时无法获取榜单", 32, Ink, true)
            if (!loading) {
                val action = Modifier.focusRequester(LocalTabs.current.homeCard).focusRequester(rememberInitialFocus()).upToTabs()
                if (empty) Action("导入片源", Mark.PLUS, action, keepLabel = LocalLayout.current.compact) { vm.open(Page.SITES) }
                else Action("重试", Mark.REFRESH, action, keepLabel = LocalLayout.current.compact) { vm.refreshCharts() }
            }
        }
    }
}

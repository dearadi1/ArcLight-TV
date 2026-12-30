package tv.arclight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import tv.arclight.data.Chart
import tv.arclight.data.ChartRow
import tv.arclight.data.Film
import tv.arclight.data.Subject

private val chartOrder = listOf(Chart.MOVIES, Chart.SERIES, Chart.ACCLAIMED)

@Composable
internal fun SearchCharts(
    rows: List<ChartRow>, loading: Boolean, siteCount: Int,
    artwork: (Subject) -> Film?, explore: (Subject) -> Unit,
    options: ((Subject) -> List<CardOption>)? = null,
) {
    val layout = LocalLayout.current
    val available = remember(rows) {
        chartOrder.mapNotNull { chart -> rows.find { it.chart == chart && it.items.isNotEmpty() } }
    }
    var choice by remember { mutableStateOf<Chart?>(null) }
    val current = available.find { it.chart == choice } ?: available.firstOrNull()
    if (current == null) {
        EmptyPage(Mark.MOVIE, if (loading) "正在加载榜单" else "榜单暂不可用", "输入片名即可搜索 $siteCount 个片源")
        return
    }

    val grid = rememberLazyGridState()
    OnJumpToTop { grid.requestScrollToItem(0) }
    val select: (Chart) -> Unit = {
        choice = it
        grid.requestScrollToItem(0)
    }
    val content: @Composable () -> Unit = {
        LazyVerticalGrid(GridCells.Adaptive(232.dp), Modifier.fillMaxSize(), state = grid,
            contentPadding = PaddingValues(6.dp, 6.dp, 6.dp, 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(current.items, key = { _, entry -> entry.id }) { index, entry ->
                ChartTicket(index + 1, entry, artwork(entry), options?.let { { it(entry) } }) { explore(entry) }
            }
        }
    }
    if (layout.compact) {
        Column {
            Row(Modifier.fillMaxWidth().padding(vertical = if (layout.short) 6.dp else 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                available.forEach { row ->
                    Action(row.chart.label.removePrefix("豆瓣"), modifier = Modifier.weight(1f),
                        small = true, chosen = current.chart == row.chart) { select(row.chart) }
                }
            }
            content()
        }
    } else {
        Row(Modifier.fillMaxSize().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(Modifier.width(174.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Label("豆瓣榜单", size = 20, bold = true, spacing = 1f)
                available.forEach { row ->
                    key(row.chart) {
                        val chosen = current.chart == row.chart
                        Tile(Modifier.fillMaxWidth().height(50.dp), radius = 12.dp,
                            color = if (chosen) Color(0xB6335672) else GlassCardFill,
                            focusColor = GlassCardFocus, reflective = true, click = { select(row.chart) }) {
                            Row(Modifier.fillMaxSize().padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Label(row.chart.label.removePrefix("豆瓣"), size = 16, color = if (chosen) Accent else Ink,
                                    bold = chosen, modifier = Modifier.weight(1f))
                                if (chosen) Symbol(Mark.CHEVRON, Accent, 18.dp)
                            }
                        }
                    }
                }
                Label("可搜索 $siteCount 个片源", size = 13, color = Secondary)
            }
            content()
        }
    }
}

@Composable
private fun ChartTicket(rank: Int, entry: Subject, film: Film?, options: (() -> List<CardOption>)?, onClick: () -> Unit) {
    val tint = if (rank <= 3) Star else Accent
    Tile(Modifier.fillMaxWidth().height(if (LocalLayout.current.short) 62.dp else 76.dp),
        radius = 13.dp, color = GlassCardFill, focusColor = GlassCardFocus.copy(alpha = .84f),
        zoom = 1.03f, reflective = true, options = options, click = onClick) { focused ->
        HighlightFilm(film, focused, entry)
        Row(Modifier.fillMaxSize().padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(53.dp).fillMaxHeight().background(
                Brush.horizontalGradient(listOf(tint.copy(alpha = .17f), Color.Transparent))), Alignment.Center) {
                Label(rank.toString().padStart(2, '0'), size = 21, color = tint, bold = true)
            }
            Spacer(Modifier.width(1.dp).height(30.dp).background(tint.copy(alpha = .35f)))
            Label(entry.title, size = 16, bold = true, lines = 2,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
            if (entry.score.isNotBlank()) Label(entry.score, size = 15, color = Star, bold = true)
        }
    }
}

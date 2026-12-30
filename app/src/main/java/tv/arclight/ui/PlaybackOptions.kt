package tv.arclight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import tv.arclight.data.SkipPart
import tv.arclight.playback.Playback
import java.util.Locale

internal enum class PlayerPane(val title: String, val type: Int = C.TRACK_TYPE_UNKNOWN) {
    SETTINGS("播放设置"), SPEED("播放速度"), ASPECT("画面比例"), AUDIO("音轨", C.TRACK_TYPE_AUDIO),
    SUBTITLES("字幕", C.TRACK_TYPE_TEXT), QUALITY("画质", C.TRACK_TYPE_VIDEO),
    SKIP("片头与片尾"), INFO("播放信息"), EPISODES("选集"), SOURCES("换源"), DOWNLOAD("下载"),
    TIMER("睡眠定时"), QUEUE("待播列表")
}

internal val playSpeeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

private data class Option(val name: String, val note: String = "", val chosen: Boolean = false,
    val child: PlayerPane? = null, val action: () -> Unit)

internal data class Track(val group: Tracks.Group, val index: Int, val name: String) {
    val selected get() = group.isTrackSelected(index)
}

private fun Format.trackName(type: Int, number: Int): String {
    val languageName = language?.takeUnless { it == "und" }?.let {
        Locale.forLanguageTag(it).getDisplayLanguage(Locale.CHINESE)
    }
    val codec = if (type == C.TRACK_TYPE_TEXT) null else when (sampleMimeType) {
        "audio/mp4a-latm" -> "AAC"
        "video/avc" -> "H.264"
        "video/hevc" -> "H.265"
        else -> sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT)
    }
    val channels = when (channelCount) {
        1 -> "单声道"
        2 -> "立体声"
        in 3..32 -> "$channelCount 声道"
        else -> null
    }
    return listOfNotNull(languageName, label, if (height > 0) "${height}p" else null, channels, codec)
        .filter { it.isNotBlank() }.distinct().joinToString("  ·  ").ifEmpty { "轨道 $number" }
}

internal fun Tracks.optionsFor(type: Int) = buildList {
    for (group in groups.filter { it.type == type }) {
        for (i in 0 until group.length) if (group.isTrackSupported(i)) {
            add(Track(group, i, group.getTrackFormat(i).trackName(type, size + 1)))
        }
    }
}

@Composable
internal fun PlaybackOptions(
    c: Playback, pane: PlayerPane, crop: Boolean, changeCrop: (Boolean) -> Unit, restore: PlayerPane?,
    open: (PlayerPane) -> Unit, back: () -> Unit, close: () -> Unit,
) {
    val tracks = c.tracks
    val choices = remember(tracks) {
        listOf(PlayerPane.AUDIO, PlayerPane.SUBTITLES, PlayerPane.QUALITY).associateWith { tracks.optionsFor(it.type) }
    }
    val parameters = c.player.trackSelectionParameters
    val videoAuto = !parameters.forceHighestSupportedBitrate && parameters.overrides.values.none { it.type == C.TRACK_TYPE_VIDEO }
    val skip = c.skipOptions
    val options = buildList {
        fun child(item: PlayerPane, note: String) {
            add(Option(item.title, note, child = item) { open(item) })
        }
        when (pane) {
            PlayerPane.SETTINGS -> {
                if (c.failure.isBlank()) {
                    child(PlayerPane.SPEED, speedName(c.speed))
                    child(PlayerPane.ASPECT, if (crop) "铺满裁切" else "原始比例")
                    if (skip != null) child(PlayerPane.SKIP, if (skip.automatic) "自动跳过" else "右键跳过")
                    for ((category, available) in choices) {
                        if (available.isEmpty()) continue
                        val selected = available.firstOrNull { it.selected }
                        val note = when {
                            category == PlayerPane.QUALITY && videoAuto && available.size > 1 -> "自动"
                            selected != null -> selected.name
                            category == PlayerPane.SUBTITLES -> "关闭"
                            else -> "自动"
                        }
                        child(category, note)
                    }
                }
                child(PlayerPane.INFO, c.size)
            }
            PlayerPane.SKIP -> if (skip != null) {
                add(Option("自动跳过片头片尾", if (skip.automatic) "开启" else "关闭", skip.automatic) {
                    c.automaticSkip(!skip.automatic)
                })
                add(Option("标记片头结束", "当前位置  ${duration(c.progress)}") {
                    c.mark(SkipPart.INTRO)
                    close()
                })
                add(Option("标记片尾开始", "剩余  ${duration(c.length - c.progress)}") {
                    c.mark(SkipPart.CREDITS)
                    close()
                })
                if (skip.marks.intro > 0) add(Option("清除片头标记", duration(skip.marks.intro)) {
                    c.mark(SkipPart.INTRO, clear = true)
                })
                if (skip.marks.credits > 0) add(Option("清除片尾标记", "剩余  ${duration(skip.marks.credits)}") {
                    c.mark(SkipPart.CREDITS, clear = true)
                })
            }
            PlayerPane.TIMER -> for (minutes in listOf(30, 60, 90, -1, 0)) {
                val name = when (minutes) {
                    -1 -> "本集结束后暂停"
                    0 -> "关闭定时"
                    else -> "$minutes 分钟"
                }
                add(Option(name, chosen = c.plan.minutes == minutes) {
                    c.plan.timer(minutes)
                    close()
                })
            }
            PlayerPane.SPEED -> for (value in playSpeeds) {
                add(Option(speedName(value), if (value == 1f) "正常" else "", chosen = value == c.speed) {
                    c.changeSpeed(value)
                    back()
                })
            }
            PlayerPane.ASPECT -> {
                add(Option("原始比例", "完整显示", !crop) { changeCrop(false); back() })
                add(Option("铺满裁切", "等比放大", crop) { changeCrop(true); back() })
            }
            PlayerPane.AUDIO, PlayerPane.SUBTITLES, PlayerPane.QUALITY -> {
                val available = choices[pane].orEmpty()
                val auto = pane == PlayerPane.QUALITY && available.size > 1
                if (pane == PlayerPane.SUBTITLES || auto) {
                    add(Option(if (auto) "自动画质" else "关闭字幕",
                        chosen = if (auto) videoAuto else available.none { it.selected }) {
                        c.selectTrack(pane.type, null, -1)
                        back()
                    })
                }
                for (item in available) add(Option(item.name, chosen = item.selected && !(auto && videoAuto)) {
                    c.selectTrack(pane.type, item.group, item.index)
                    back()
                })
            }
            else -> Unit
        }
    }
    val initial = options.indexOfFirst { it.chosen || it.child != null && it.child == restore }.coerceAtLeast(0)
    val first = rememberInitialFocus(pane)
    val isEpisodes = pane == PlayerPane.EPISODES
    val compact = LocalLayout.current.compact
    val margin = if (compact) PaddingValues(12.dp) else PaddingValues(start = 40.dp, top = 65.dp, bottom = 26.dp, end = 36.dp)
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
        0f to Color.Transparent, .42f to Color(0x18040509), 1f to Color(0xB5090A10))),
        contentAlignment = Alignment.CenterEnd) {
        Column(Modifier.safeDrawingPadding().padding(margin)
            .width(if (isEpisodes) 422.dp else 355.dp).heightIn(max = 429.dp)
            .glass(23.dp, Color(0xF012141A), .7f).pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = if (compact) 12.dp else 19.dp, vertical = if (compact) 10.dp else 17.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val anchor = options.isEmpty() && !isEpisodes
                IconAction("返回", Mark.BACK, Modifier.focusAt(first, anchor), small = true, onClick = back)
                Label(pane.title, size = 21, color = Ink, bold = true, modifier = Modifier.weight(1f))
                if (isEpisodes) Label("共 ${c.choice.track.episodes.size} 集", size = 13, color = Secondary)
                if (pane == PlayerPane.TIMER) {
                    val plan = c.plan
                    val remaining by produceState(plan.remaining, plan.deadline) {
                        do {
                            value = plan.remaining
                            if (value > 0) kotlinx.coroutines.delay(1000)
                        } while (value > 0)
                    }
                    Label(when {
                        plan.atEnd -> "本集结束"
                        remaining > 0 -> "剩余 ${duration(remaining + 999)}"
                        else -> "未开启"
                    }, size = 13, color = Accent)
                }
            }
            when {
                isEpisodes -> {
                    Label(c.choice.film.title, size = 15, color = Secondary)
                    EpisodeGrid(c.choice, Modifier.weight(1f, false), columns = 3, initialFocus = true) {
                        close()
                        if (it != c.choice.index) c.choose(c.choice.copy(index = it), false)
                    }
                }
                pane == PlayerPane.INFO -> PlaybackStats(c)
                options.isNotEmpty() -> {
                    val state = rememberLazyListState(initialFirstVisibleItemIndex = (initial - 1).coerceAtLeast(0))
                    LazyColumn(Modifier.weight(1f, false), state = state, contentPadding = PaddingValues(4.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        itemsIndexed(options) { index, option ->
                            Tile(Modifier.fillMaxWidth().height(43.dp).focusAt(first, initial == index)
                                .semantics { if (option.child == null) selected = option.chosen },
                                12.dp, if (option.chosen) Color(0x593C648A) else Color(0x14FFFFFF), Ink,
                                outline = false, zoom = 1.025f, click = option.action) { focused ->
                                Row(Modifier.fillMaxSize().padding(horizontal = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    val tint = if (focused) OnLight else Ink
                                    Label(option.name, size = 15, color = tint, bold = true,
                                        modifier = if (option.note.isEmpty()) Modifier.weight(1f) else Modifier.widthIn(max = 128.dp))
                                    if (option.note.isNotBlank()) {
                                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                            Label(option.note, size = 13, color = if (focused) OnLight else Secondary)
                                        }
                                    }
                                    if (option.chosen) Symbol(Mark.CHECK, tint, 17.dp)
                                    if (option.child != null) Symbol(Mark.CHEVRON, tint.copy(.7f), 14.dp)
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
private fun PlaybackStats(c: Playback) {
    val details = listOf(
        "播放方式" to when {
            c.saved?.completed == true -> "离线下载"
            c.saved != null -> "边下边播"
            else -> "在线"
        },
        "片源" to (c.saved?.meta?.source ?: c.choice.film.siteName),
        "线路" to (c.saved?.meta?.line ?: c.choice.track.name),
        "字幕" to c.playingSubtitles.removePrefix("字幕").trim(),
        "音轨" to c.playingAudio.removePrefix("音轨 "),
        "画面" to c.size.ifBlank { "—" },
        "播放速度" to speedName(c.speed),
        "已缓冲" to duration(c.buffered - c.progress),
        "缓冲记录" to "${c.count} 次  ·  ${c.seconds} 秒",
        "自动切换" to "${c.changes} 次"
    )
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 5.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        details.forEach { (name, value) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(name, size = 14, color = Secondary, modifier = Modifier.weight(1f))
                Label(value, size = 15, color = Ink, bold = true, modifier = Modifier.widthIn(max = 198.dp))
            }
        }
    }
}

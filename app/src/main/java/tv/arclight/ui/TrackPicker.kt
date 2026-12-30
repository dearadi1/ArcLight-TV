package tv.arclight.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import tv.arclight.data.*

@Composable
internal fun TrackSetting(tracks: TrackPreferences, open: () -> Unit) {
    SettingTile(Modifier, open) {
        Row(Modifier.fillMaxWidth().padding(15.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Label("播放偏好", size = 15, color = Ink, bold = true)
                Label(tracks.description, size = 12, color = Secondary, lines = 2)
            }
            Symbol(Mark.CHEVRON, Secondary, 16.dp)
        }
    }
}

@Composable
private fun <T> Choices(
    title: String, items: Map<T, String>, current: T, initial: FocusRequester? = null, change: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(title, size = 14, color = Accent, bold = true)
            Label("·  ${items[current].orEmpty()}", size = 13, color = Secondary)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items.forEach { (value, label) ->
                val active = value == current
                Action(label, modifier = Modifier.focusAt(initial, active).semantics { selected = active },
                    chosen = active, small = true) { change(value) }
            }
        }
    }
}

@Composable
internal fun TrackPicker(
    original: TrackPreferences, close: () -> Unit, download: Boolean = false, save: (TrackPreferences) -> Unit,
) {
    var tracks by remember { mutableStateOf(original) }
    val video = remember(download) {
        videoHeights.associateWith { height ->
            if (height == 0 && download) "最高" else TrackPreferences(height).qualityName
        }
    }
    val audio = remember { mapOf("" to "自动") + languageNames }
    val subtitles = remember { mapOf("" to "自动", SUBTITLES_OFF to "关闭") + languageNames }
    Sheet(if (download) "本次下载规格" else "播放偏好", close, 800.dp) {
        Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()).padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Choices("分辨率", video, tracks.height, rememberInitialFocus()) { tracks = tracks.copy(height = it) }
            Choices("字幕", subtitles, tracks.text) { tracks = tracks.copy(text = it) }
            Choices("音轨语言", audio, tracks.audio) { tracks = tracks.copy(audio = it) }
            Label(if (download) "仅调整本次任务。可用画质和语言以媒体文件为准。"
                else "优先选择符合偏好的同一版本和集数。没有完全匹配的线路时，优先选取接近的画质和可用语言。",
                size = 13, color = Secondary, lines = 4)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action(if (download) "应用" else "保存", primary = true) { save(tracks); close() }
            Action("恢复自动", small = LocalLayout.current.narrow) { tracks = TrackPreferences() }
            Action("取消", onClick = close)
        }
    }
}

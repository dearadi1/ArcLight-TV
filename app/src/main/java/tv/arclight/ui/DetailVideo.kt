package tv.arclight.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import tv.arclight.Theater
import tv.arclight.data.Choice
import tv.arclight.data.MediaInfo
import tv.arclight.data.advertised
import tv.arclight.playback.mediaInfo
import tv.arclight.playback.withVideoHeight
import tv.arclight.download.SavedItem
import tv.arclight.playback.DetailPreview

internal const val PREVIEW_DELAY_MS = 1250L

/** Keep the still underneath until the first video frame really reaches the
 * display. A focus move over the controls does not restart this effect. */
@Composable
internal fun DetailVideo(
    vm: Theater, choice: Choice, saved: SavedItem?, position: Long, modifier: Modifier = Modifier,
    report: (MediaInfo) -> Unit = {},
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateAsState()
    var diskOnly by remember(choice, vm.downloadDetail) { mutableStateOf(vm.downloadDetail || saved != null) }
    if (saved != null && !diskOnly) SideEffect { diskOnly = true }
    if (!LocalFront.current || state != Lifecycle.State.RESUMED) return
    if (saved?.playable == false || saved == null && (diskOnly || !vm.app.online)) return

    // A progress update changes SavedItem but not the request or generation.
    key(choice, saved?.request, saved?.startedAt, position) {
        val currentReport by rememberUpdatedState(report)
        val session = remember {
            DetailPreview(vm.app, choice, saved, diskOnly || saved != null, position) { tracks, height ->
                // 复用预览已读出的轨道，详情页不再单独请求一遍媒体文件。
                if (!diskOnly && saved == null) {
                    vm.inspector.remember(choice, tracks, height)
                    currentReport(vm.inspector.known(choice))
                } else currentReport(tracks.mediaInfo().withVideoHeight(height).withFallback(choice.advertised()))
            }
        }
        var render by remember { mutableStateOf(false) }
        DisposableEffect(session) {
            vm.detailPreview = session
            onDispose {
                if (vm.detailPreview === session) vm.detailPreview = null
                session.close()
            }
        }
        LaunchedEffect(session) {
            delay(PREVIEW_DELAY_MS)
            vm.offline.snapshot()
            render = true
            delay(12_000)
            if (!session.shown) session.close()
        }
        if (render) {
            val motion = LocalMotion.current
            val opacity = animateFloatAsState(if (session.shown && !session.finished) 1f else .001f,
                if (motion) tween(420) else snap(), label = "first video frame")
            // The GL output holds its last frame after the decoder releases.
            // Let the poster fade back in when a clip ends or playback fails.
            if (!session.finished || opacity.value > .001f) {
                val layout = LocalLayout.current
                val placement = if (layout.portrait) Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .padding(top = layout.previewTop).height(layout.previewHeight)
                    else Modifier.fillMaxHeight(.765f)
                Box(modifier.graphicsLayer { alpha = opacity.value }.background(Night)) {
                    AndroidView(factory = { PreviewSurface(it, session, vm.app.profile.limited) },
                        update = { it.portrait = layout.portrait },
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().then(placement))
                }
            }
        }
    }
}

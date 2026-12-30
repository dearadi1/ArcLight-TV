package tv.arclight.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import tv.arclight.R
import tv.arclight.download.WatchedFolder

internal fun exitCleanupNotice(folders: List<WatchedFolder>): String? {
    if (folders.isEmpty()) return null
    val count = folders.sumOf { it.copies.size }
    val name = folders.singleOrNull()?.title?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
    if (name.isEmpty()) return "将删除 ${folders.size} 个已看完的下载文件夹，共 $count 集。"
    val short = if (name.codePointCount(0, name.length) <= 22) name
        else name.substring(0, name.offsetByCodePoints(0, 21)).trimEnd() + "…"
    return "《$short》已看完，将删除 $count 项本地下载。"
}

internal fun exitDownloadNotice(resolving: Boolean, downloading: Boolean) = when {
    resolving -> "未加入队列的剧集将停止解析，已加入的下载会继续。"
    downloading -> "下载将在后台继续。"
    else -> null
}

private enum class ExitChoice { CANCEL, LEAVE }

@Composable
internal fun HomeExitDialog(
    folders: List<WatchedFolder>, resolving: Boolean, downloading: Boolean,
    onCancel: () -> Unit, onExit: () -> Unit,
) {
    val motion = LocalMotion.current
    val cleanup = remember(folders) { exitCleanupNotice(folders) }
    val status = exitDownloadNotice(resolving, downloading)
    var choice by remember { mutableStateOf<ExitChoice?>(null) }
    var waiting by remember { mutableStateOf(false) }
    fun select(value: ExitChoice) {
        if (choice == null) choice = value
    }
    val cancel = { select(ExitChoice.CANCEL) }
    val reveal = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(choice) {
        when (choice) {
            null -> if (motion) reveal.animateTo(1f, tween(240, easing = LinearOutSlowInEasing))
            ExitChoice.CANCEL -> {
                if (motion) reveal.animateTo(0f, tween(135, easing = FastOutLinearInEasing))
                onCancel()
            }
            ExitChoice.LEAVE -> {
                onExit()
                delay(400)
                waiting = true
            }
        }
    }

    // A new dialog has its own window. Honour the input that opened it.
    val focusCancel = directionalInput()
    Dialog(onDismissRequest = cancel, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        RemoteInput(force = focusCancel)
        BindPhoneKeys(dismiss = cancel)
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            // The scrim, panel and backdrop share one entrance, independent of the TV theme.
            window?.setDimAmount(0f)
            window?.setWindowAnimations(0)
            onDispose { }
        }
        val first = if (focusCancel) rememberInitialFocus() else null
        val shape = RoundedCornerShape(30.dp)
        Box(Modifier.fillMaxSize().onPreviewKeyEvent { choice != null }, contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { cancel() } }
                .drawWithCache {
                    val tint = Brush.radialGradient(listOf(Color(0x55060A13), Color(0xAD02040A)),
                        radius = size.maxDimension * .62f)
                    onDrawBehind { drawRect(tint, alpha = reveal.value) }
                })
            val compact = LocalLayout.current.short
            Column(Modifier.safeDrawingPadding().padding(if (compact) 8.dp else 20.dp).widthIn(max = 374.dp).fillMaxWidth()
                .graphicsLayer {
                    val t = reveal.value
                    alpha = t
                    scaleX = .94f + .06f * t
                    scaleY = scaleX
                    translationY = (1f - t) * 14.dp.toPx()
                }.shadow(22.dp, shape).clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xE72A3141), Color(0xF312141B))))
                .drawWithCache {
                    val glow = Brush.radialGradient(listOf(Color(0x474695E8), Color.Transparent),
                        center = Offset(size.width * .5f, 0f), radius = size.width * .52f)
                    onDrawBehind { drawRect(glow) }
                }.border(.8.dp, Brush.verticalGradient(listOf(Color(0x72EEF7FF), Color(0x21D7EAFF))), shape)
                .semantics { paneTitle = "退出弧光" }
                .padding(horizontal = if (LocalLayout.current.narrow) 14.dp else 23.dp,
                    vertical = if (compact) 12.dp else 23.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (!compact) {
                    ExitMark()
                    Spacer(Modifier.height(9.dp))
                }
                Label("确定退出弧光？", size = 25, bold = true, modifier = Modifier.padding(start = 8.dp))
                if (cleanup != null || status != null) {
                    Spacer(Modifier.height(9.dp))
                    Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        if (cleanup != null) ExitNote(cleanup, Warn)
                        if (status != null) ExitNote(status, Secondary)
                    }
                }
                Spacer(Modifier.height(if (compact) 13.dp else 23.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ExitButton("取消", Mark.BACK, Modifier.weight(1f).focusAt(first), click = cancel)
                    val leave = if (cleanup == null) "退出" else "退出并删除"
                    ExitButton(if (waiting) "正在退出" else leave, if (cleanup == null) Mark.EXIT else Mark.TRASH,
                        Modifier.weight(1f), cleanup != null) {
                        select(ExitChoice.LEAVE)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExitMark() {
    // The first 100 units in the 310 × 100 wordmark are the original arc symbol.
    val logo = painterResource(R.drawable.wordmark)
    Canvas(Modifier.size(54.dp)) {
        clipRect { with(logo) { draw(Size(size.height * 3.1f, size.height)) } }
    }
}

@Composable
private fun ExitNote(text: String, color: Color) {
    Text(text, color = color, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
}

@Composable
private fun ExitButton(
    label: String, mark: Mark, modifier: Modifier, destructive: Boolean = false, click: () -> Unit,
) {
    Tile(modifier.height(48.dp).focusProperties { up = FocusRequester.Cancel; down = FocusRequester.Cancel }
        .semantics { contentDescription = label; role = Role.Button },
        radius = 24.dp, color = Color(0x20FFFFFF), focusColor = Ink,
        outline = false, zoom = 1.04f, click = click) { focused ->
        val color = when {
            destructive && focused -> Color(0xFF9C2C1B)
            destructive -> Warn
            focused -> OnLight
            else -> Ink
        }
        Row(Modifier.align(Alignment.Center).clearAndSetSemantics { },
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Symbol(mark, color, 19.dp)
            Label(label, size = 17, color = color, bold = true)
        }
    }
}

package tv.arclight.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.remote.RemoteError
import tv.arclight.remote.RemoteHub

internal val LocalRemote = staticCompositionLocalOf<RemoteHub?> { null }

@Composable
internal fun RemoteQrAction(hub: RemoteHub, modifier: Modifier = Modifier) {
    val active = hub.address.isNotBlank()
    val size = if (LocalLayout.current.compact) 40.dp else 36.dp
    Tile(modifier.size(size).semantics {
        contentDescription = "手机遥控二维码"
        stateDescription = if (active) "服务已开启" else if (hub.enabled) "等待连接" else "服务已关闭"
    }, radius = size / 2, color = GlassCardFill, focusColor = Ink, outline = false,
        reflective = true, click = hub::open) { focused ->
        Box(Modifier.align(Alignment.Center)) { Symbol(Mark.QR, if (focused) OnLight else Ink, 21.dp) }
        if (active) Box(Modifier.align(Alignment.TopEnd).padding(5.dp)
            .size(6.dp).background(if (focused) OnLight else Accent, CircleShape))
    }
}

/** Confine navigation to the current Compose window. Never dispatch to Android or another app. */
@Composable
internal fun BindPhoneKeys(vm: Theater? = null, dismiss: (() -> Unit)? = null) {
    val hub = LocalRemote.current ?: return
    val view = LocalView.current
    val mode = LocalInputModeManager.current
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val close by rememberUpdatedState(dismiss)
    DisposableEffect(hub, view, vm) {
        val handler: (String) -> Unit = { key ->
            when (key) {
                "back" -> close?.invoke() ?: dispatcher?.onBackPressed()
                "home" -> if (vm != null) vm.open(Page.HOME) else close?.invoke()
                else -> {
                    val code = when (key) {
                        "up" -> KeyEvent.KEYCODE_DPAD_UP
                        "down" -> KeyEvent.KEYCODE_DPAD_DOWN
                        "left" -> KeyEvent.KEYCODE_DPAD_LEFT
                        "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
                        "ok" -> KeyEvent.KEYCODE_DPAD_CENTER
                        "menu" -> KeyEvent.KEYCODE_MENU
                        else -> throw RemoteError("不支持的按键")
                    }
                    mode.requestInputMode(InputMode.Keyboard)
                    view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
            }
        }
        if (vm == null) hub.dialogKeys = handler else hub.keys = handler
        onDispose {
            if (hub.dialogKeys === handler) hub.dialogKeys = null
            if (hub.keys === handler) hub.keys = null
        }
    }
}

internal fun pairingImage(url: String, pixelsWide: Int = 380): Bitmap {
    val matrix = pairingMatrix(url, pixelsWide)
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.RGB_565)
}

@Composable
private fun PairingImage(hub: RemoteHub, size: Dp, description: String) {
    LinkCode(hub.address + "/#" + hub.ticket, size, description)
}

@Composable
internal fun LinkCode(link: String, size: Dp, description: String) {
    // Let ZXing round each module to whole screen pixels, especially on lower-resolution TVs.
    val width = with(LocalDensity.current) { size.roundToPx().coerceIn(1, 768) }
    key(link, width) {
        val bitmap by produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.Default) { pairingImage(link, width) }
        }
        Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(Color.White), Alignment.Center) {
            bitmap?.let {
                Image(BitmapPainter(it.asImageBitmap(), filterQuality = FilterQuality.None), description, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
internal fun PauseRemoteCode(hub: RemoteHub, modifier: Modifier) {
    DisposableEffect(hub, hub.address) {
        hub.pauseCode(true)
        onDispose { hub.pauseCode(false) }
    }
    if (hub.ticket.isEmpty()) return
    BoxWithConstraints(modifier) {
        val size = minOf(LocalLayout.current.pauseCodeSize, maxHeight - 16.dp)
        val showLabel = maxHeight >= size + 46.dp
        if (size > 0.dp) {
            Column(Modifier.glass(16.dp).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PairingImage(hub, size, "暂停扫码遥控")
                if (showLabel) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Symbol(Mark.QR, Accent, 15.dp)
                        Label("扫码遥控", size = 13, bold = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun PairingCode(hub: RemoteHub) {
    val code = hub.ticket
    val layout = LocalLayout.current
    val size = when {
        layout.short -> 132.dp
        layout.portrait -> (layout.height * .30f).coerceIn(144.dp, 200.dp)
        else -> 202.dp
    }
    Column(Modifier.glass(18.dp).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (code.isNotBlank()) {
            PairingImage(hub, size, "手机遥控连接码")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Symbol(Mark.CLOCK, Accent, 14.dp)
                Label("单次有效 · ${hub.seconds} 秒", size = 13, color = Accent, bold = true)
            }
        } else {
            Column(Modifier.size(size), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
                Symbol(Mark.QR, Muted, 36.dp)
                Label("连接码已失效", size = 14, color = Secondary)
                Action("生成新码", mark = Mark.REFRESH, small = true, keepLabel = true, onClick = hub::renew)
            }
        }
    }
}

@Composable
private fun PairingInfo(address: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("手机连上同一网络后扫码", size = 17, bold = true, lines = 2)
        Row(Modifier.fillMaxWidth().glass(13.dp).padding(12.dp, 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Symbol(Mark.LINK, Accent, 20.dp)
            Column(Modifier.weight(1f)) {
                Label("$address/", size = 15, color = Ink, bold = true, lines = 2)
                Label("已连接过的手机可用收藏的网址重连", size = 12, color = Secondary, lines = 2)
            }
        }
        Label("访客可以找片和点播，管理权限需要单独开启。连接未加密，请只在可信网络使用。", size = 14, color = Secondary, lines = 4)
    }
}

@Composable
internal fun RemotePanel(hub: RemoteHub) {
    if (!hub.panel) return
    val startRemote = rememberLocalNetworkAction {
        if (hub.enabled) hub.open() else hub.setServiceEnabled(true)
    }
    if (!hub.enabled) {
        Sheet("开启手机遥控？", hub::dismiss) {
            Row(Modifier.fillMaxWidth().glass(13.dp).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Symbol(Mark.QR, Accent, 26.dp)
                Label("弧光在前台时，同一网络的手机可以扫码点播。连接未加密，请只在可信网络使用。", size = 15, color = Secondary, lines = 5)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("取消", modifier = Modifier.focusRequester(rememberInitialFocus()), onClick = hub::dismiss)
                Action("开启并显示二维码", mark = Mark.QR, primary = true, keepLabel = true, onClick = startRemote)
            }
        }
        return
    }
    var managing by remember { mutableStateOf(false) }
    val layout = LocalLayout.current
    val back = { if (managing) managing = false else hub.dismiss() }
    Sheet(if (managing) "管理手机" else "手机遥控", back, 660.dp) {
        val first = rememberInitialFocus(managing, hub.address, hub.error)
        if (hub.error.isNotEmpty()) {
            Label(hub.error, size = 16, color = Secondary, lines = 2)
            Action("重试", modifier = Modifier.focusRequester(first), mark = Mark.REFRESH, keepLabel = true, onClick = startRemote)
        } else if (hub.address.isEmpty()) {
            Label("正在连接局域网…", size = 16, color = Secondary)
            Action("收起", modifier = Modifier.focusRequester(first), onClick = hub::dismiss)
        } else if (managing) {
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Label("管理者可导出含请求头的片源、查看和删除自选背景。只信任自己的手机，已信任的浏览器 30 天内可免扫码恢复管理权限。", size = 14, color = Secondary, lines = 5)
                if (hub.devices.isEmpty()) Label("尚无手机连接", size = 16)
                hub.devices.forEach { device ->
                    key(device.peer) {
                        val role = when {
                            device.trusted -> "已信任 · 免扫码"
                            device.manager -> "本次管理"
                            else -> "访客"
                        }
                        Column(Modifier.fillMaxWidth().glass(13.dp).padding(13.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Label(device.peer.name + "  ·  " + role, size = 15, bold = true, lines = 2,
                                    modifier = Modifier.weight(1f))
                                Label(if (device.online) "在线" else "离线", size = 13, color = if (device.online) Accent else Muted)
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                if (!device.manager) Action("允许管理", small = true) { hub.grant(device, true) }
                                if (device.manager) Action("改为访客", small = true) { hub.grant(device, false) }
                                if (!device.trusted && device.peer.device.isNotEmpty())
                                    Action("信任并免扫码 30 天", small = true) { hub.grant(device, true, true) }
                                Action("断开并取消信任", small = true, caution = true) { hub.revoke(device) }
                            }
                        }
                    }
                }
                Action("撤销所有管理权限", caution = true, small = true, onClick = hub::forgetTrusted)
            }
            Action("完成", modifier = Modifier.focusRequester(first), onClick = hub::dismiss)
        } else {
            if (layout.narrow && !layout.short || layout.portrait) {
                Column(Modifier.fillMaxWidth().weight(1f, false).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    PairingCode(hub)
                    PairingInfo(hub.address)
                }
            } else {
                Row(Modifier.fillMaxWidth().weight(1f, false), horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PairingCode(hub)
                    PairingInfo(hub.address, Modifier.weight(1f).verticalScroll(rememberScrollState()))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fun slot(weight: Float) = if (layout.portrait) Modifier.weight(weight) else Modifier
                Action("管理手机 · " + hub.devices.count { it.online }, modifier = slot(1.35f).focusRequester(first),
                    primary = true, small = true) { managing = true }
                Action("收起", modifier = slot(.8f), small = true, onClick = hub::dismiss)
                Action("关闭服务", modifier = slot(1.1f), small = true, caution = true) { hub.setServiceEnabled(false) }
            }
        }
    }
}

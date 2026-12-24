package tv.arclight.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.remote.RemoteError
import tv.arclight.remote.RemoteHub

internal val LocalRemote = staticCompositionLocalOf<RemoteHub?> { null }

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

internal fun pairingImage(url: String): Bitmap {
    val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 380, 380)
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.RGB_565)
}

@Composable
private fun PairingCode(hub: RemoteHub) {
    val code = hub.ticket
    val size = if (LocalLayout.current.short) 135.dp else 190.dp
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (code.isNotBlank()) key(code) {
            val bitmap by produceState<Bitmap?>(null) {
                val link = hub.address + "/#" + code
                value = withContext(Dispatchers.Default) { pairingImage(link) }
            }
            Box(Modifier.size(size), Alignment.Center) {
                bitmap?.let {
                    Image(BitmapPainter(it.asImageBitmap(), filterQuality = FilterQuality.None), "手机遥控连接码", Modifier.fillMaxSize())
                }
            }
            Label("一次有效 · " + hub.seconds + " 秒", 13, Accent)
        } else {
            Label("连接码已失效", 16, Secondary)
            Action("生成新码", Mark.QR, small = true, keepLabel = true, onClick = hub::renew)
        }
    }
}

@Composable
internal fun RemotePanel(hub: RemoteHub) {
    if (!hub.panel) return
    if (!hub.enabled) {
        Sheet("开启手机遥控？", hub::dismiss) {
            Label("开启后，弧光在前台时可用同一局域网的手机控制。连接未加密，请只在可信网络使用。", 15, Secondary, lines = 5)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("取消", modifier = Modifier.focusRequester(rememberInitialFocus()), onClick = hub::dismiss)
                Action("开启并显示二维码", Mark.QR, primary = true, keepLabel = true) { hub.setServiceEnabled(true) }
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
            Label(hub.error, 16, Secondary, lines = 2)
            Action("重试", Mark.REFRESH, Modifier.focusRequester(first), keepLabel = true, onClick = hub::open)
        } else if (hub.address.isEmpty()) {
            Label("正在连接局域网…", 16, Secondary)
            Action("收起", modifier = Modifier.focusRequester(first), onClick = hub::dismiss)
        } else if (managing) {
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Label("只信任自己的手机。开启遥控服务后，已信任的浏览器 30 天内可从收藏的网址直接恢复管理权限。", 14, Secondary, lines = 3)
                if (hub.devices.isEmpty()) Label("尚无手机连接", 16)
                hub.devices.forEach { device ->
                    key(device.peer) {
                        val role = when {
                            device.trusted -> "已信任 · 免扫码"
                            device.manager -> "本次管理"
                            else -> "访客"
                        }
                        Label(device.peer.name + "  ·  " + role + if (device.online) "  ·  在线" else "  ·  离线", 16, bold = true)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            if (!device.manager) Action("允许管理", small = true) { hub.grant(device, true) }
                            if (device.manager) Action("改为访客", small = true) { hub.grant(device, false) }
                            if (!device.trusted && device.peer.device.isNotEmpty())
                                Action("信任并免扫码 30 天", small = true) { hub.grant(device, true, true) }
                            Action("断开并取消信任", small = true, caution = true) { hub.revoke(device) }
                        }
                    }
                }
                Action("撤销所有管理权限", caution = true, small = true, onClick = hub::forgetTrusted)
            }
            Action("完成", modifier = Modifier.focusRequester(first), onClick = hub::dismiss)
        } else {
            val controls: @Composable () -> Unit = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Label("同一网络扫码，浏览器直接点播", 17, bold = true, lines = 2)
                    Label("已连接过的手机可打开收藏的网址", 14, Secondary, lines = 2)
                    Label(hub.address + "/", 15, Accent)
                    Label("访客可找片和控制播放，管理片库和设置需在这里授权。连接使用明文，请只在可信局域网开启。", 14, Secondary, lines = 4)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Action("管理手机 · " + hub.devices.count { it.online }, modifier = Modifier.focusRequester(first),
                            small = true) { managing = true }
                        Action("关闭服务", small = true, caution = true) { hub.setServiceEnabled(false) }
                        Action("收起", small = true, onClick = hub::dismiss)
                    }
                }
            }
            if (layout.narrow && !layout.short || layout.portrait) {
                Column(Modifier.fillMaxWidth().weight(1f, false), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    PairingCode(hub)
                    controls()
                }
            } else {
                Row(Modifier.fillMaxWidth().weight(1f, false), horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PairingCode(hub)
                    controls()
                }
            }
        }
    }
}

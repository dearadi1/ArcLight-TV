package tv.arclight.ui

import android.Manifest
import android.net.InetAddresses
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import tv.arclight.Theater
import tv.arclight.canAccessLocalNetwork
import java.net.Inet6Address

@Composable
internal fun LocalNetworkSettings(vm: Theater, phoneRemote: Boolean) {
    val hint = when {
        !phoneRemote -> "仅在可信局域网开启，连接未加密"
        vm.remote.error.isNotEmpty() -> vm.remote.error + "，点右上角重试"
        vm.remote.address.isBlank() -> "正在连接局域网…"
        else -> "点右上角二维码，连接或管理手机"
    }
    val enableRemote = rememberLocalNetworkAction { vm.remote.setServiceEnabled(true) }
    SettingRow("手机遥控", phoneRemote, hint) {
        if (phoneRemote) vm.remote.setServiceEnabled(false) else enableRemote()
    }
    if (Build.VERSION.SDK_INT >= 37) LocalSourceAccess(vm)
}

@Composable
private fun LocalSourceAccess(vm: Theater) {
    var granted by remember { mutableStateOf(vm.app.canAccessLocalNetwork()) }
    // 也可能从扫码入口或系统设置授权，返回片源页时同步入口状态。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = vm.app.canAccessLocalNetwork() }
    val allowLocal = rememberLocalNetworkAction {
        granted = true
        if (vm.remote.enabled) vm.remote.configure(true)
        vm.notify("已允许访问局域网")
    }
    if (!granted) Action("允许访问局域网片源", mark = Mark.LINK, small = true, keepLabel = true, onClick = allowLocal)
}

// 仅在用户发起局域网操作时申请，拒绝后仍可访问公网和使用离线内容。
@Composable
internal fun rememberLocalNetworkAction(onGranted: () -> Unit): () -> Unit {
    if (Build.VERSION.SDK_INT < 37) return onGranted
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onGranted()
        else Toast.makeText(context, "局域网访问未授权，可在系统设置中允许访问附近的设备", Toast.LENGTH_LONG).show()
    }
    return {
        if (context.canAccessLocalNetwork()) onGranted()
        else permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }
}

// 只判断地址本身，不在界面线程解析域名。自定义内网域名可从片源设置手动授权。
internal fun isLocalNetworkHost(host: String): Boolean {
    if (Build.VERSION.SDK_INT < 37) return false
    val name = host.trimEnd('.')
    if (!InetAddresses.isNumericAddress(name)) return name.endsWith(".local", ignoreCase = true)
    val address = InetAddresses.parseNumericAddress(name)
    // IPv6 的唯一本地地址 fc00::/7 不属于旧的站点本地地址范围。
    return address.isSiteLocalAddress || address.isLinkLocalAddress ||
        (address is Inet6Address && (address.address.first().toInt() and 0xfe) == 0xfc)
}

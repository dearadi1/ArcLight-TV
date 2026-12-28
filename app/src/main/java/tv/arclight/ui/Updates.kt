package tv.arclight.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.arclight.BuildConfig
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.Release
import tv.arclight.data.ReleaseCheck

@Composable
internal fun ReleaseReminder(vm: Theater, blocked: Boolean, releases: ReleaseCheck = vm.releases) {
    if (!vm.app.online || vm.page == Page.PLAYER) return
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (lifecycle != Lifecycle.State.RESUMED) return
    LaunchedEffect(releases) {
        while (true) {
            releases.check()
            delay(releases.delayMillis)
        }
    }
    val update = releases.pending ?: return
    if (blocked) return
    // 等用户关掉已有窗口后再提示。提示自身取得焦点后，不因主窗口失焦而反复消失。
    val focused = LocalWindowInfo.current.isWindowFocused
    var shown by remember(update) { mutableStateOf(false) }
    LaunchedEffect(focused) { if (focused) shown = true }
    if (shown) UpdateSheet(update) { releases.dismiss(update) }
}

@Composable
internal fun AboutUpdates(releases: ReleaseCheck, viewRelease: () -> Unit) {
    val scope = rememberCoroutineScope()
    val update = releases.update
    LaunchedEffect(releases) { releases.check() }
    LaunchedEffect(update) { if (update != null) releases.dismiss(update) }
    val message = when {
        releases.checking -> "正在检查 GitHub 正式版…"
        releases.failed -> "检查失败，请稍后重试"
        update != null -> "发现新版 ${update.version}"
        releases.latest != null -> "已是最新版本"
        else -> "检查 GitHub 正式版"
    }
    Label(message, 15, if (releases.failed) Warn else Accent, true)
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Action("检查更新", Mark.REFRESH, small = true, keepLabel = true,
            modifier = Modifier.focusRequester(rememberInitialFocus())) {
            scope.launch { releases.check(force = true) }
        }
        if (update != null) Action("查看新版", primary = true, small = true, onClick = viewRelease)
    }
}

@Composable
internal fun UpdateSheet(release: Release, close: () -> Unit) {
    val context = LocalContext.current
    var noBrowser by remember { mutableStateOf(false) }
    val compact = LocalLayout.current.compact
    Sheet("发现新版弧光", close, 510.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LinkCode(release.page, if (compact) 106.dp else 132.dp, "扫码查看 GitHub 正式版")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("v${release.version}", 22, Accent, true)
                Label("当前 ${BuildConfig.VERSION_NAME}", 14, Secondary)
                Label(if (noBrowser) "未找到浏览器，请用手机扫码" else "打开 GitHub 发版页或扫码查看更新并下载 APK。",
                    14, if (noBrowser) Warn else Secondary, lines = 4)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action("稍后", modifier = Modifier.focusRequester(rememberInitialFocus()), onClick = close)
            Action("查看新版", primary = true) {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, release.page.toUri()))
                    close()
                } catch (_: ActivityNotFoundException) {
                    noBrowser = true
                } catch (_: SecurityException) {
                    noBrowser = true
                }
            }
        }
    }
}

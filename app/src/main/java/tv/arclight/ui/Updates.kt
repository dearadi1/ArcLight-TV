package tv.arclight.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import tv.arclight.BuildConfig
import tv.arclight.Page
import tv.arclight.Theater
import tv.arclight.data.Release
import tv.arclight.data.ReleaseCheck
import tv.arclight.data.installUpdateIntent

private const val IDLE_INTERVAL = 8_000L

@Composable
internal fun ReleaseReminder(
    vm: Theater, blocked: Boolean, releases: ReleaseCheck = vm.releases, idleMillis: Long = IDLE_INTERVAL,
) {
    if (!vm.app.online || vm.page == Page.PLAYER) return
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycle == Lifecycle.State.RESUMED
    if (resumed) LaunchedEffect(releases) {
        while (true) {
            releases.check()
            delay(releases.delayMillis)
        }
    }
    val update = releases.update ?: return
    if (releases.ready == update && releases.pending == null) return
    var shown by remember(update) { mutableStateOf(false) }
    // 授权和安装时系统会接管前台，保留已打开的弹窗以接收返回结果。
    if (shown && releases.ready == update) {
        UpdateSheet(releases, update) { releases.dismiss(update) }
    } else if (resumed && !blocked && vm.page != Page.DETAIL) {
        IdleDownload(vm, releases, update, idleMillis) { shown = true }
    }
}

@Composable
private fun IdleDownload(
    vm: Theater, releases: ReleaseCheck, update: Release, idleMillis: Long, show: () -> Unit,
) {
    val focused = LocalWindowInfo.current.isWindowFocused
    val requested = releases.requested
    var idle by remember(update) { mutableStateOf(false) }
    LaunchedEffect(releases, update, requested) {
        vm.lastInteraction.collectLatest {
            idle = false
            if (!requested) delay(idleMillis)
            idle = true
            releases.prepareWhenDue(update)
        }
    }
    // 设置或其他对话框占用焦点时只更新下载状态，不抢走用户正在操作的窗口。
    val canShow = idle && focused && releases.ready == update && releases.pending == update
    LaunchedEffect(canShow) { if (canShow) show() }
}

private fun ReleaseCheck.description(): String = when {
    checking -> "正在检查 GitHub 正式版…"
    ready != null -> "新版 ${ready?.version} 已下载并校验"
    progress == 100 -> "正在校验安装包…"
    progress >= 0 -> "正在下载 ${update?.version}  ·  $progress%"
    requested -> "等待当前任务结束后下载"
    problem != null -> problem.orEmpty()
    update != null -> "发现新版 ${update?.version}，空闲时自动下载"
    failed -> "检查失败，请稍后重试"
    latest != null -> "已是最新版本"
    else -> "检查 GitHub 正式版"
}

@Composable
internal fun AboutUpdates(releases: ReleaseCheck, viewRelease: () -> Unit) {
    val scope = rememberCoroutineScope()
    val update = releases.update
    LaunchedEffect(releases) { releases.check() }
    val warning = releases.problem != null || releases.failed && update == null
    Label(releases.description(), 15, if (warning) Warn else Accent, true, lines = 2)
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Action("检查更新", Mark.REFRESH, small = true, keepLabel = true,
            modifier = Modifier.focusRequester(rememberInitialFocus())) {
            scope.launch { releases.check(force = true) }
        }
        if (update != null) UpdateActions(releases, viewRelease)
    }
}

@Composable
private fun UpdateActions(releases: ReleaseCheck, viewRelease: () -> Unit) {
    val busy = releases.progress >= 0 || releases.requested
    val title = when {
        releases.ready != null -> "安装新版"
        busy -> "发版页"
        releases.problem != null -> "重试"
        else -> "立即下载"
    }
    // 下载状态改变时复用同一个按钮，避免遥控器焦点随按钮一起消失。
    Action(title, primary = true, small = true) {
        if (releases.ready != null || busy) viewRelease() else releases.requestDownload()
    }
    if (releases.ready == null && !busy) Action("发版页", small = true, onClick = viewRelease)
}

private fun Context.canInstall() = try {
    Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()
} catch (_: SecurityException) {
    false
}

private inline fun openSystemPage(block: () -> Unit): Boolean = try {
    block()
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

@Composable
internal fun UpdateSheet(releases: ReleaseCheck, release: Release, close: () -> Unit) {
    val context = LocalContext.current
    val ready = releases.ready == release
    var error by remember(release) { mutableStateOf<String?>(null) }
    var installing by remember(release) { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.canInstall()) installing = true
        else error = "尚未允许弧光安装应用，可稍后再试"
    }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LaunchedEffect(installing, lifecycle) {
        if (!installing || lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
        val file = releases.forInstall(release)
        installing = false
        if (file == null) error = "安装包已失效，请重新下载"
        else if (!openSystemPage { context.startActivity(context.installUpdateIntent(file)) }) {
            error = "无法打开系统安装程序，请扫码查看发版页"
        }
    }
    val description = when {
        installing -> "正在校验安装包…"
        error != null -> error.orEmpty()
        !ready -> "请扫码查看 GitHub 正式版，或在浏览器中打开。"
        !context.canInstall() -> "安装包已校验。首次安装需在系统设置中允许弧光安装应用。"
        else -> "安装包已下载并校验，选择安装后请在系统中确认。"
    }
    Sheet("发现新版弧光", close, 510.dp) {
        UpdateSummary(release, description, error != null)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val first = Modifier.focusRequester(rememberInitialFocus())
            if (ready) Action("安装", modifier = first, primary = true) {
                error = null
                if (context.canInstall()) installing = true
                else if (Build.VERSION.SDK_INT >= 26 && !openSystemPage {
                    permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()))
                }) error = "无法打开授权设置，请扫码查看发版页"
            }
            Action("稍后", modifier = if (ready) Modifier else first, onClick = close)
            if (!ready || error != null) Action("发版页") {
                if (!openSystemPage { context.startActivity(Intent(Intent.ACTION_VIEW, release.page.toUri())) }) {
                    error = "未找到浏览器，请用手机扫码"
                }
            }
        }
    }
}

@Composable
private fun UpdateSummary(release: Release, description: String, warning: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        LinkCode(release.page, if (LocalLayout.current.compact) 106.dp else 132.dp, "扫码查看 GitHub 正式版")
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label("v${release.version}", 22, Accent, true)
            Label("当前 ${BuildConfig.VERSION_NAME}", 14, Secondary)
            Label(description, 14, if (warning) Warn else Secondary, lines = 4)
        }
    }
}

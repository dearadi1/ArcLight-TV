package tv.arclight.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import tv.arclight.data.RELEASES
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
    if (resumed) LaunchedEffect(releases, releases.nextCheck) {
        while (true) {
            releases.check()
            delay(releases.delayMillis)
        }
    }
    val update = releases.update ?: return
    val available = resumed && !blocked && vm.page != Page.DETAIL
    // 与 APK 并行读取说明。安装包就绪后沿用同一任务，不等待说明才允许安装。
    if (available && releases.notes == null && (releases.progress >= 0 || releases.ready == update)) {
        LaunchedEffect(releases, update) { releases.loadNotes(update) }
    }
    if (releases.ready == update && releases.pending == null) return
    var shown by remember(update) { mutableStateOf(false) }
    // 授权和安装时系统会接管前台，保留已打开的弹窗以接收返回结果。
    if (shown && releases.ready == update) {
        UpdateSheet(releases, update) { releases.dismiss(update) }
    } else if (available) {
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
        // 用户主动下载后，移动焦点或抬键不应取消传输。播放或切到后台仍会移除此组件。
        if (requested) {
            idle = true
            releases.prepare()
            return@LaunchedEffect
        }
        vm.lastInteraction.collectLatest {
            idle = false
            delay(idleMillis)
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
    progress == 0 -> "正在获取 ${update?.version} 安装包…"
    progress >= 0 -> "正在下载 ${update?.version}  ·  $progress%"
    requested -> "等待当前任务结束后下载"
    problem != null -> problem.orEmpty()
    update != null -> "发现新版 ${update?.version}，空闲时自动下载"
    failed -> "无法获取 GitHub 正式版，请检查网络后重试"
    latest != null -> "已是最新版本  ·  GitHub 正式版 ${latest?.version}"
    else -> "检查 GitHub 正式版"
}

@Composable
internal fun AboutUpdates(releases: ReleaseCheck, install: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val update = releases.update
    var browserError by remember(update) { mutableStateOf(false) }
    fun viewRelease() {
        val page = update?.page?.takeUnless { releases.failed } ?: "$RELEASES/latest"
        browserError = !openSystemPage { context.startActivity(Intent(Intent.ACTION_VIEW, page.toUri())) }
    }
    LaunchedEffect(releases) { releases.check() }
    val warning = releases.problem != null || releases.failed && update == null
    Label(releases.description(), size = 15, color = if (warning) Warn else Accent, bold = true, lines = 2)
    if (releases.failed && !releases.checking && update != null) {
        Label("本次检查失败，上次发现的新版为 ${update.version}", size = 14, color = Warn, lines = 2)
    }
    if (browserError) Label("未找到浏览器，可在其他设备上查看 GitHub 发版页。", size = 14, color = Warn, lines = 2)
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Action("检查更新", mark = Mark.REFRESH, small = true, keepLabel = true,
            modifier = Modifier.focusRequester(rememberInitialFocus())) {
            browserError = false
            scope.launch { releases.check(force = true) }
        }
        if (update != null) UpdateActions(releases, install, ::viewRelease)
        else if (releases.failed) Action("发版页", small = true, onClick = ::viewRelease)
    }
}

@Composable
private fun UpdateActions(releases: ReleaseCheck, install: () -> Unit, viewRelease: () -> Unit) {
    val busy = releases.progress >= 0 || releases.requested
    val title = when {
        releases.ready != null -> "安装新版"
        busy -> "发版页"
        releases.problem != null -> "重试"
        else -> "立即下载"
    }
    // 下载状态改变时复用同一个按钮，避免遥控器焦点随按钮一起消失。
    Action(title, primary = true, small = true) {
        when {
            releases.ready != null -> install()
            busy -> viewRelease()
            else -> releases.requestDownload()
        }
    }
    if (!busy) Action("发版页", small = true, onClick = viewRelease)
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
            error = "无法打开系统安装程序，请从关于弧光查看发版页。"
        }
    }
    val description = when {
        installing -> "正在校验安装包…"
        error != null -> error.orEmpty()
        !context.canInstall() -> "首次安装需在系统设置中允许弧光安装应用。"
        else -> "安装包已校验，请在系统中确认安装。"
    }
    UpdateDialog(release, releases.notes, description, error != null, close) {
        if (installing) return@UpdateDialog
        error = null
        if (context.canInstall()) installing = true
        else if (Build.VERSION.SDK_INT >= 26 && !openSystemPage {
            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()))
        }) error = "无法打开授权设置，请在系统中允许弧光安装应用。"
    }
}

@Composable
private fun UpdateDialog(
    release: Release, notes: String?, description: String, warning: Boolean, close: () -> Unit, install: () -> Unit,
) {
    val layout = LocalLayout.current
    val scroll = rememberScrollState()
    Sheet("发现新版弧光", close, 574.dp, header = {
        if (!layout.narrow) Label("当前 ${BuildConfig.VERSION_NAME}   →   ", size = 14, color = Secondary)
        Label("v${release.version}", size = 19, color = Accent, bold = true)
    }) {
        NotesPanel(notes, scroll, Modifier.fillMaxWidth().weight(1f, false))
        val color = if (warning) Warn else Secondary
        if (layout.narrow) Label(description, size = 13, color = color, lines = 3)
        Row(Modifier.fillMaxWidth().pageText(scroll), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Action("安装", modifier = Modifier.focusRequester(rememberInitialFocus()), primary = true, onClick = install)
            Action("稍后", onClick = close)
            if (!layout.narrow) {
                Spacer(Modifier.weight(1f))
                Label(description, size = 13, color = color, lines = 2, modifier = Modifier.widthIn(max = 292.dp))
            }
        }
    }
}

@Composable
private fun NotesPanel(notes: String?, scroll: ScrollState, modifier: Modifier) {
    val compact = LocalLayout.current.short
    Column(modifier.glass(14.dp, GlassCardFill).padding(if (compact) 10.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("本次更新", size = 15, color = Accent, bold = true, modifier = Modifier.weight(1f))
            if (scroll.canScrollForward || scroll.canScrollBackward) {
                Label(if (directionalInput()) "上下翻阅" else "滑动查看更多", size = 13, color = Secondary)
            }
        }
        val lines = remember(notes) { notes?.lines().orEmpty() }
        Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                notes == null -> Label("正在读取更新说明…", size = 15, color = Secondary)
                notes.isBlank() -> Label("此版本暂无可用的更新说明。", size = 15, color = Secondary, lines = 2)
                else -> lines.forEach { line -> NoteLine(line) }
            }
        }
    }
}

@Composable
private fun NoteLine(line: String) {
    if (line.startsWith("• ")) {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Label("•", size = 16, color = Accent, bold = true)
            Label(line.drop(2), size = 16, color = Ink, lines = Int.MAX_VALUE)
        }
    } else Label(line, size = 16, color = Ink, lines = Int.MAX_VALUE)
}

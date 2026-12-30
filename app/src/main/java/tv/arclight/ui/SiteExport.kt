package tv.arclight.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.arclight.Theater
import tv.arclight.data.SITE_MIME
import tv.arclight.data.SiteFile

@Composable
internal fun SiteExportSheet(vm: Theater, file: SiteFile) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val tv = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
    val downloads = tv && Build.VERSION.SDK_INT >= 29
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(SITE_MIME)) { uri ->
        if (uri != null) vm.saveSiteFile(file, uri)
    }
    fun save() {
        if (sharing) return
        error = ""
        if (downloads) return vm.saveSiteFile(file, null)
        try { picker.launch(file.name) }
        catch (_: ActivityNotFoundException) {
            if (Build.VERSION.SDK_INT >= 29) vm.saveSiteFile(file, null)
            else error = "此设备没有文件选择器，请改用分享文件"
        }
        catch (_: SecurityException) { error = "无法打开文件选择器，请改用分享文件" }
    }
    fun share() {
        if (sharing) return
        sharing = true
        error = ""
        scope.launch {
            try {
                val send = withContext(Dispatchers.IO) { file.share(vm.app) }
                context.startActivity(Intent.createChooser(send, "分享片源文件").apply {
                    putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName.createRelative(context.packageName, ".ImportSites")))
                })
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "无法分享，请先保存文件再发送" }
            finally { sharing = false }
        }
    }
    Sheet("导出片源", vm::back) {
        Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().glass(14.dp, GlassCardFill).padding(14.dp, 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Symbol(Mark.EXPORT, Accent, 26.dp)
                Column(Modifier.weight(1f)) {
                    Label(file.name, size = 15, bold = true, lines = 2)
                    val disabled = if (file.disabled > 0) "，含 ${file.disabled} 个已停用" else ""
                    Label("共 ${file.count} 个片源$disabled", size = 14, color = Secondary, lines = 2)
                }
            }
            Label("对方用弧光打开文件，确认即可导入。保留片源顺序和开关状态，不含收藏、观看记录和下载。", size = 15, color = Secondary, lines = 4)
            Label("文件中的片源地址和请求头可能含登录凭证，请只发给可信的人。", size = 14, color = Warn, lines = 4)
            if (error.isNotEmpty()) Label(error, size = 14, color = Warn, lines = 2)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(if (downloads) "保存到下载" else "保存文件", mark = Mark.SAVE, modifier = Modifier.focusRequester(rememberInitialFocus()),
                primary = true, keepLabel = true, onClick = ::save)
            Action(if (sharing) "正在准备" else "分享文件", mark = Mark.SHARE, keepLabel = true, onClick = ::share)
            Action("取消", onClick = vm::back)
        }
    }
}

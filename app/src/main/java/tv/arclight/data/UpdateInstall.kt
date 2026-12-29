package tv.arclight.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import tv.arclight.ArcLightApp
import java.io.File

class UpdateProvider : FileProvider()

class UpdateInstalledReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as ArcLightApp
        val pending = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            try {
                app.cleanupUpdates()
            } finally {
                pending.finish()
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28)
    signingInfo?.apkContentsSigners.orEmpty().toSet() else signatures.orEmpty().toSet()

@Suppress("DEPRECATION")
private val PackageInfo.code get() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

internal fun verifyUpdateSdk(minimum: Int, current: Int) {
    if (minimum > current) throw UpdateProblem("新版需要更高的 Android 系统版本", incompatible = true)
}

@Suppress("DEPRECATION")
private val signingFlags get() = if (Build.VERSION.SDK_INT >= 28)
    PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

@Suppress("DEPRECATION")
internal fun PackageManager.readUpdateArchive(file: File): PackageInfo {
    // 部分 Android 13 系统只在指定 GET_SIGNATURES 时才采集 APK 证书。
    // API 28 起仍只比较 signingInfo 中的当前签名，不使用历史签名兜底。
    return getPackageArchiveInfo(file.absolutePath, signingFlags or PackageManager.GET_SIGNATURES)
        ?: throw UpdateProblem("当前系统无法读取该安装包，可稍后手动重试", incompatible = true)
}

internal fun PackageInfo.verifyUpdateSigners(candidate: PackageInfo) {
    val current = signers()
    val incoming = candidate.signers()
    if (current.isEmpty() || incoming.isEmpty()) {
        throw UpdateProblem("无法读取应用或安装包签名，已停止更新", incompatible = true)
    }
    if (current != incoming) {
        throw UpdateProblem("安装包签名与当前应用不一致，无法覆盖安装", incompatible = true)
    }
}

@Suppress("DEPRECATION")
internal fun Context.verifyUpdate(file: File, release: Release) {
    val installed = packageManager.getPackageInfo(packageName, signingFlags)
    val candidate = packageManager.readUpdateArchive(file)
    if (candidate.packageName != packageName || candidate.versionName != release.version || candidate.code <= installed.code) {
        throw UpdateProblem("安装包与当前应用或版本不匹配", incompatible = true)
    }
    verifyUpdateSdk(candidate.applicationInfo?.minSdkVersion ?: 0, Build.VERSION.SDK_INT)
    installed.verifyUpdateSigners(candidate)
}

internal fun Context.installUpdateIntent(file: File): Intent {
    val uri = FileProvider.getUriForFile(this, "$packageName.updates", file)
    return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

package tv.arclight.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

internal interface UpdateSource {
    suspend fun notes(release: Release): String?
    suspend fun restore(current: Release): Release?
    suspend fun prepare(release: Release, manual: Boolean = false, progress: (Int) -> Unit)
    suspend fun forInstall(release: Release): File?
}

private val storedName = Regex("""(.+)-([a-f0-9]{64})""")

private fun File.asset(extension: String): ReleaseAsset? {
    if (!isFile || this.extension != extension) return null
    val match = storedName.matchEntire(nameWithoutExtension) ?: return null
    val release = Release.parse(match.groupValues[1]) ?: return null
    return ReleaseAsset(release, match.groupValues[2])
}

private suspend fun File.matches(asset: ReleaseAsset): Boolean {
    if (length() !in 1..MAX_APK_BYTES) return false
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    inputStream().use { input ->
        while (true) {
            coroutineContext.ensureActive()
            val count = input.read(buffer)
            if (count == -1) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHexString() == asset.digest
}

internal class UpdatePackages(
    private val directory: File,
    private val transfer: UpdateTransfer,
    private val systemApi: Int,
    private val verify: (File, Release) -> Unit,
) : UpdateSource {
    private val ready = File(directory, "ready")
    private val lock = Mutex()

    private suspend fun <T> exclusive(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { lock.withLock { block() } }

    // 只管理本功能命名的文件。升级广播和冷启动可能同时到达，均以已安装版本为准。
    suspend fun cleanup(installed: Release) = exclusive {
        prune(ready, "apk") { it.release <= installed }
        prune(directory, "part") { it.release <= installed }
        prune(directory, "rejected") { it.release <= installed }
        pruneNotes { it <= installed }
    }

    private fun prune(folder: File, extension: String, remove: (ReleaseAsset) -> Boolean) {
        folder.listFiles()?.forEach { file ->
            if (file.asset(extension)?.let(remove) == true) file.delete()
        }
    }

    private fun pruneNotes(remove: (Release) -> Boolean) {
        directory.listFiles()?.forEach { file ->
            if (file.isFile && file.extension == "notes" &&
                Release.parse(file.nameWithoutExtension)?.let(remove) == true) file.delete()
        }
    }

    // 与 APK 并行读取，说明保存在只读分享目录之外。点“稍后”后即使断网也能继续阅读。
    override suspend fun notes(release: Release): String? = withContext(Dispatchers.IO) {
        val file = File(directory, "${release.tag}.notes")
        val saved = optional { file.inputStream().use { it.readBounded(64 * 1024) } }
        if (!saved.isNullOrBlank()) return@withContext saved
        transfer.notes(release)?.also { text ->
            optional { file.replaceAtomically(text) }
            pruneNotes { it < release }
        }
    }

    override suspend fun restore(current: Release): Release? = exclusive {
        ready.listFiles().orEmpty().mapNotNull { it.asset("apk")?.release }.filter { it > current }
            .sortedDescending().firstOrNull { verified(it) != null }
    }

    override suspend fun forInstall(release: Release): File? = exclusive { verified(release) }

    private suspend fun verified(release: Release): File? {
        for (file in ready.listFiles().orEmpty()) {
            val asset = file.asset("apk")?.takeIf { it.release == release } ?: continue
            if (optional { checkPackage(file, asset) } != null) return file
            file.delete()
        }
        return null
    }

    private suspend fun checkPackage(file: File, asset: ReleaseAsset) {
        if (!file.matches(asset)) throw UpdateProblem("安装包校验失败，请重新下载")
        verify(file, asset.release)
    }

    override suspend fun prepare(release: Release, manual: Boolean, progress: (Int) -> Unit) = exclusive {
        if (verified(release) != null) return@exclusive
        val asset = transfer.asset(release)
        val rejection = prepareDirectory(asset, manual)
        val partial = File(directory, "${asset.name}.part")
        // 下载恰好在最后一块写完时被打断，也可以直接进入校验。
        if (!partial.matches(asset)) transfer.download(asset, partial, progress)
        progress(100)
        publish(partial, asset, rejection)
        rejection.delete()
        prune(ready, "apk") { it.release < release }
    }

    private fun prepareDirectory(asset: ReleaseAsset, manual: Boolean): File {
        if (!ready.isDirectory && !ready.mkdirs()) throw IOException()
        prune(directory, "part") { it.name != asset.name }
        prune(directory, "rejected") { it.name != asset.name }
        val rejection = File(directory, "${asset.name}.rejected")
        if (!manual) previousRejection(rejection)?.let { throw UpdateProblem(it, incompatible = true) }
        return rejection
    }

    // 旧系统可能读不出新版 APK。仅在相同系统、相同摘要下停止自动重下，系统升级后恢复尝试。
    private fun previousRejection(file: File): String? {
        if (file.length() !in 1..512) return null
        val lines = file.readLines()
        return lines.getOrNull(1)?.takeIf { lines.first() == systemApi.toString() && it.isNotBlank() }
    }

    private suspend fun publish(partial: File, asset: ReleaseAsset, rejection: File) {
        try {
            checkPackage(partial, asset)
        } catch (problem: UpdateProblem) {
            partial.delete()
            if (problem.incompatible) optional { rejection.writeText("$systemApi\n${problem.message.orEmpty()}") }
            throw problem
        }
        coroutineContext.ensureActive()
        if (!partial.renameTo(File(ready, "${asset.name}.apk"))) throw IOException()
    }
}

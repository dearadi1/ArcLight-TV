package me.dearadi.yingjian.download

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.ThreadPoolExecutor

private const val KIB = 1024L
private val responseRange = Regex("""(?i)bytes\s+(\d+)-(\d+)/(\d+)""")

internal data class Representation(val length: Long, val validator: String)
internal interface RangeTarget {
    /** Prepare the target, returning the bytes already committed for this representation. */
    fun prepare(value: Representation): Long
    /** Same sign convention as Cache.getCachedLength. Positive is present, negative is a hole. */
    fun coverage(position: Long, length: Long): Long
    fun write(position: Long, length: Long, work: (java.io.OutputStream) -> Unit)
    fun discard()
}

private fun Response.validator(): String =
    header("ETag")?.takeIf { it.length in 2..512 && it.startsWith('"') && it.endsWith('"') }
        ?: header("Last-Modified")?.takeIf { it.length in 1..128 }.orEmpty()

private fun Response.bounds(start: Long, length: Long): Long? {
    if (code != 206 || !header("Content-Encoding").orEmpty().ifBlank { "identity" }.equals("identity", true)) return null
    val groups = responseRange.matchEntire(header("Content-Range")?.trim() ?: return null)?.groupValues ?: return null
    val size = groups[3].toLongOrNull() ?: return null
    if (groups[1].toLongOrNull() != start || groups[2].toLongOrNull() != start + length - 1 ||
        size < start + length || (body.contentLength() >= 0 && body.contentLength() != length)) return null
    return size
}

private class RangeRejected : IOException("服务器未按请求返回文件分段")

/** Make the first parallel requests cover a contiguous opening instead of scattering
 * the initial 10% throughout half the file. Keep the original request count and range
 * size ceiling. A resumed file still skips all previously committed spans. */
internal class RangeLayout(size: Long, workers: Int) {
    private val first: Long
    private val rest: Long
    private val boundary: Long

    init {
        fun divideUp(n: Long, d: Long) = 1L + (n - 1) / d
        val limit = 4096 * KIB
        val normal = divideUp(size, workers * 2L).coerceIn(256 * KIB, limit)
        val blocks = divideUp(size, normal)
        val opening = (size / (10L * workers)).coerceIn(128 * KIB, normal)
        val later = if (blocks > workers) divideUp(size - opening * workers, blocks - workers) else normal
        val frontLoad = workers > 1 && blocks > workers && opening < normal && later <= limit
        first = if (frontLoad) opening else normal
        rest = if (frontLoad) later else normal
        boundary = first * workers
    }

    fun block(position: Long) = if (position < boundary) minOf(first, boundary - position) else rest
}

/** One transfer per episode. The coordinator runs on DownloadManager's thread, never on
 * a worker. Only the current window is scheduled, even for a multi-gigabyte file. */
internal class RangeTransfer(
    private val client: OkHttpClient,
    private val request: Request,
    private val workers: ThreadPoolExecutor,
    private val target: RangeTarget,
) {
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    @Volatile private var stopped = false

    fun cancel() {
        stopped = true
        calls.forEach { it.cancel() }
    }

    private fun checkRunning() {
        if (stopped || Thread.currentThread().isInterrupted) throw InterruptedIOException("下载已中止")
    }

    private fun <T> read(start: Long, length: Long, validator: String = "", block: (Response) -> T): T {
        val builder = request.newBuilder().header("Accept-Encoding", "identity")
            .header("Range", "bytes=$start-${start + length - 1}")
        if (validator.isNotEmpty()) builder.header("If-Range", validator)
        val call = client.newCall(builder.build())
        calls.add(call)
        try {
            checkRunning()
            return call.execute().use(block)
        } finally {
            calls.remove(call)
        }
    }

    private fun probe(): Representation? = read(0, 1) { response ->
        if (response.code == 429 || response.code in 500..599) throw IOException("HTTP ${response.code}")
        val size = response.bounds(0, 1) ?: return@read null
        if (response.body.byteStream().read() == -1) return@read null
        Representation(size, response.validator())
    }

    /** False asks the caller to use Media3's sequential downloader. Transport failures
     * propagate for its normal retry/backoff, keeping already committed spans. */
    fun download(report: (Long, Long) -> Unit): Boolean {
        val file = probe() ?: return false
        checkRunning()
        if (file.length < 1024 * KIB) return false
        val progress = RangeProgress(file.length, target.prepare(file), report)
        val layout = RangeLayout(file.length, workers.maximumPoolSize)
        val completions = ExecutorCompletionService<Unit>(workers)
        var outstanding = 0
        var cursor = 0L
        var rejected = false
        try {
            progress.update(0)
            while (cursor < file.length || outstanding > 0) {
                checkRunning()
                while (cursor < file.length && outstanding < workers.maximumPoolSize) {
                    val start = cursor
                    val remaining = file.length - start
                    val coverage = target.coverage(start, remaining)
                    if (coverage == 0L || coverage !in -remaining..remaining) throw IOException("缓存区间错误")
                    if (coverage > 0L) {
                        cursor += coverage
                        continue
                    }
                    val length = minOf(-coverage, layout.block(start))
                    completions.submit(java.util.concurrent.Callable {
                        fetch(file, start, length, progress)
                    })
                    outstanding++
                    cursor += length
                }
                if (outstanding == 0) break
                val done = completions.take()
                outstanding--
                try {
                    done.get()
                } catch (failure: ExecutionException) {
                    val cause = failure.cause
                    if (cause is RangeRejected) {
                        rejected = true
                        break
                    }
                    if (cause is Error) throw cause
                    throw cause as? IOException ?: IOException("分段下载失败", cause)
                }
            }
        } finally {
            if (outstanding > 0) {
                // A cancelled Future can still be flushing a cache file. Wait for real exits
                // before the next episode, retry, or remove operation can own this key.
                cancel()
                var interrupted = false
                while (outstanding > 0) {
                    try {
                        completions.take()
                        outstanding--
                    } catch (_: InterruptedException) {
                        interrupted = true
                    }
                }
                if (interrupted) Thread.currentThread().interrupt()
            }
        }
        if (rejected) {
            target.discard()
            return false
        }
        checkRunning()
        if (target.coverage(0, file.length) != file.length) throw IOException("文件仍有未完成的分段")
        return true
    }

    private fun fetch(file: Representation, start: Long, length: Long, progress: RangeProgress) {
        read(start, length, file.validator) { response ->
            if (response.code == 200 || response.code == 416) throw RangeRejected()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            if (response.bounds(start, length) != file.length ||
                file.validator.isNotBlank() && file.validator != response.validator()) throw RangeRejected()
            val input = response.body.byteStream()
            val buffer = ByteArray(32 * 1024)
            target.write(start, length) { output ->
                var remaining = length
                while (remaining > 0) {
                    checkRunning()
                    val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                    if (count < 0) throw EOFException("文件分段不完整")
                    output.write(buffer, 0, count)
                    remaining -= count
                    progress.update(count)
                }
            }
        }
    }
}

private class RangeProgress(
    private val size: Long,
    private var bytes: Long,
    private val report: (Long, Long) -> Unit,
) {
    private var previous = 0L
    @Synchronized fun update(count: Int) {
        bytes += count
        val now = System.nanoTime()
        if (count == 0 || bytes == size || now - previous >= 100_000_000) {
            report(size, bytes)
            previous = now
        }
    }
}

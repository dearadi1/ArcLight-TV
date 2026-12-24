package tv.arclight.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

private const val MAX_BYTES = 32 * 1024 * 1024
internal val privateImage = Regex("image-[a-zA-Z0-9-]+[.]img")

/** An imported file has a unique Coil key. Never keep a provider URI or require storage permissions. */
internal class DeviceWallpaper(private val context: Context, private val store: SiteStore) {
    private val dir = File(context.noBackupFilesDir, "wallpaper")
    private val changes = Mutex()

    fun file(name: String): File? = if (privateImage.matches(name)) File(dir, name) else null

    suspend fun importImage(uri: Uri) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        choose(Wallpaper.DEVICE) { requireNotNull(context.contentResolver.openInputStream(uri)) }
    }

    suspend fun select(name: String, beforeSave: suspend () -> Unit = {}) = withContext(Dispatchers.IO) {
        changes.withLock {
            require(file(name)?.isFile == true)
            beforeSave()
            store.wallpaper(Wallpaper.DEVICE, name)
        }
    }

    suspend fun delete(name: String, beforeSave: suspend () -> Unit = {}) = withContext(Dispatchers.IO) {
        changes.withLock {
            val image = requireNotNull(file(name))
            beforeSave()
            withContext(NonCancellable) {
                // The store also checks membership. A stale request cannot delete an unrelated file.
                store.removeWallpaper(name)
                check(!image.exists() || image.delete())
            }
        }
    }

    suspend fun choose(
        value: Wallpaper,
        beforeSave: suspend () -> Unit = {},
        open: (() -> InputStream)? = null,
    ) = withContext(Dispatchers.IO) {
        changes.withLock {
            val image = if (value == Wallpaper.DEVICE) {
                dir.mkdirs()
                File.createTempFile("image-", ".img", dir)
            } else null
            var saved = false
            try {
                if (image != null) {
                    requireNotNull(open).invoke().use { input ->
                        image.outputStream().buffered().use { output ->
                            val buf = ByteArray(32 * 1024)
                            var size = 0
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n == -1) break
                                size += n
                                require(size <= MAX_BYTES)
                                output.write(buf, 0, n)
                            }
                        }
                    }
                    // Validate a small decode before changing the preference. Coil sizes the original
                    // for the screen and handles its orientation only when it is actually shown.
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(image.path, opts)
                    require(opts.outWidth > 0 && opts.outHeight > 0 &&
                        opts.outWidth.toLong() * opts.outHeight <= 100_000_000)
                    opts.inJustDecodeBounds = false
                    opts.inSampleSize = 1
                    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 512)
                        opts.inSampleSize *= 2
                    requireNotNull(BitmapFactory.decodeFile(image.path, opts)).recycle()
                }
                beforeSave()
                // Once committed, cancellation of the caller must not remove a referenced image.
                withContext(NonCancellable) {
                    store.wallpaper(value, image?.name.orEmpty(), imported = image != null)
                    saved = true
                }
            } finally {
                if (!saved) image?.delete()
            }
        }
    }
}

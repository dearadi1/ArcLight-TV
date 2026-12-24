package tv.arclight.data

import android.content.ClipData
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val SITE_MIME = "application/json"
private const val SHARE_DIR = "site-exports"

/** A snapshot of exactly the sites reviewed by the sender, even if the picker takes a while. */
internal class SiteFile(settings: Settings) {
    val name = "弧光片源-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)) + ".json"
    val count = settings.sites.size
    val disabled = settings.sites.count { !it.enabled }
    private val bytes = settings.exportSites()

    fun write(resolver: ContentResolver, uri: Uri) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
    }

    // Many TVs have a Downloads provider but no system document picker.
    @RequiresApi(29)
    fun saveInDownloads(resolver: ContentResolver): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, SITE_MIME)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            write(resolver, uri)
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) == 1)
            return uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    fun share(context: Context): Intent {
        val dir = File(context.cacheDir, SHARE_DIR)
        check(dir.mkdirs() || dir.isDirectory)
        pruneSharedSites(context)
        // A previously granted URI must never point at a later export.
        val file = File.createTempFile("sites-", ".json", dir)
        val uri = try {
            file.writeBytes(bytes)
            FileProvider.getUriForFile(context, context.packageName + ".sites", file, name)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return Intent(Intent.ACTION_SEND).apply {
            type = SITE_MIME
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

internal fun pruneSharedSites(context: Context) {
    val before = System.currentTimeMillis() - 24 * 60 * 60_000L
    File(context.cacheDir, SHARE_DIR).listFiles()?.forEach {
        if (it.lastModified() < before) it.delete()
    }
}

/** Handle only a single content grant. Imported data always goes through SiteParser.preview. */
internal fun Intent.incomingSiteFile(): Uri? {
    val uri = when (action) {
        Intent.ACTION_VIEW -> data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java)
            ?: clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
        else -> null
    }
    return uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && !it.authority.isNullOrBlank() }
}

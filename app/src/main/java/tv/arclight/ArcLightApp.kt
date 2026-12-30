package tv.arclight

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.room.Room
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import tv.arclight.data.CinemaArtwork
import tv.arclight.data.DeviceWallpaper
import tv.arclight.data.LibraryDb
import tv.arclight.data.Network
import tv.arclight.data.Release
import tv.arclight.data.Settings
import tv.arclight.data.SiteStore
import tv.arclight.data.SkipStore
import tv.arclight.data.SubjectYears
import tv.arclight.data.UpdatePackages
import tv.arclight.data.pruneSharedSites
import tv.arclight.data.verifyUpdate
import tv.arclight.download.OfflineStore
import java.io.File

internal fun Context.canAccessLocalNetwork() = Build.VERSION.SDK_INT < 37 ||
    checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

class ArcLightApp : Application(), SingletonImageLoader.Factory {
    val appScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    internal val profile by lazy { DeviceProfile.detect(this) }
    val sources by lazy { SiteStore(this, appScope, profile.defaults) }
    internal val wallpaper by lazy { DeviceWallpaper(this, sources) }
    internal val skips by lazy { SkipStore(this) }
    val library by lazy { Room.databaseBuilder(this, LibraryDb::class.java, "library.db").build().library() }
    val network by lazy { Network { sources.state.value ?: Settings() } }
    internal val cinema by lazy { CinemaArtwork(File(cacheDir, "cinema-art-v3"), network::stillJson) }
    internal val years by lazy { SubjectYears(File(cacheDir, "chart-years"), network::chartJson) }
    internal val online get() = checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
    val offline by lazy { OfflineStore(this) }
    internal val updates by lazy {
        UpdatePackages(File(filesDir, "updates"), network.updateTransfer, Build.VERSION.SDK_INT, ::verifyUpdate)
    }

    internal suspend fun cleanupUpdates() {
        if (!File(filesDir, "updates").isDirectory) return
        Release.installed(BuildConfig.VERSION_NAME)?.let { updates.cleanup(it) }
    }

    override fun onCreate() {
        super.onCreate()
        sources
        appScope.launch(Dispatchers.IO) {
            pruneSharedSites(this@ArcLightApp)
            cleanupUpdates()
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    override fun newImageLoader(context: android.content.Context) = ImageLoader.Builder(context)
        .memoryCache {
            // The active hero is held by the UI. Don't also pin several decoded UHD
            // frames while the video decoder and offline service share this process.
            MemoryCache.Builder().maxSizeBytes(profile.imageCacheBytes(Runtime.getRuntime().maxMemory())).build()
        }
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { network.client() },
                concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }))
        }
        .build()
}

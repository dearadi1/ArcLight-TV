package me.dearadi.yingjian

import android.app.Application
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
import me.dearadi.yingjian.data.LibraryDb
import me.dearadi.yingjian.data.CinemaArtwork
import me.dearadi.yingjian.data.DeviceWallpaper
import me.dearadi.yingjian.data.Network
import me.dearadi.yingjian.data.Settings
import me.dearadi.yingjian.data.SiteStore
import me.dearadi.yingjian.data.SkipStore
import me.dearadi.yingjian.data.SubjectYears
import me.dearadi.yingjian.download.OfflineStore

class ArcLightApp : Application(), SingletonImageLoader.Factory {
    val appScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    val sources by lazy { SiteStore(this, appScope) }
    internal val wallpaper by lazy { DeviceWallpaper(this, sources) }
    internal val skips by lazy { SkipStore(this) }
    val library by lazy { Room.databaseBuilder(this, LibraryDb::class.java, "library.db").build().library() }
    val network by lazy { Network { sources.state.value ?: Settings() } }
    internal val cinema by lazy { CinemaArtwork(java.io.File(cacheDir, "cinema-art-v3"), network::stillJson) }
    internal val years by lazy { SubjectYears(java.io.File(cacheDir, "chart-years"), network::chartJson) }
    internal val online get() = checkSelfPermission(android.Manifest.permission.INTERNET) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    val offline by lazy { OfflineStore(this) }

    override fun onCreate() {
        super.onCreate()
        sources
    }

    @OptIn(ExperimentalCoilApi::class)
    override fun newImageLoader(context: android.content.Context) = ImageLoader.Builder(context)
        .memoryCache {
            // The active hero is held by the UI. Don't also pin several decoded UHD
            // frames while the video decoder and offline service share this process.
            MemoryCache.Builder().maxSizeBytes(minOf(32L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8)).build()
        }
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { network.client() },
                concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }))
        }
        .build()
}

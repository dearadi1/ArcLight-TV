package me.dearadi.yingjian.download

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import me.dearadi.yingjian.R
import me.dearadi.yingjian.ArcLightApp

private const val CHANNEL = "offline"

class OfflineService : DownloadService(310, 1000L, CHANNEL, R.string.channel_name, 0) {
    private val notifications by lazy { DownloadNotificationHelper(this, CHANNEL) }
    override fun getDownloadManager() = (application as ArcLightApp).offline.manager
    override fun getScheduler() = PlatformScheduler(this, 311)

    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification {
        val open = packageManager.getLeanbackLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("downloads", true)
        }?.let { PendingIntent.getActivity(this, 312, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
        return notifications.buildProgressNotification(this, android.R.drawable.stat_sys_download,
            open, "弧光 · 离线下载", downloads, notMetRequirements)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        downloadManager.currentDownloads.filter { it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED }
            .forEach { downloadManager.setStopReason(it.request.id, STOP_LIMIT) }
        stopSelf()
    }
}

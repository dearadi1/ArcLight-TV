package me.dearadi.yingjian.ui

import me.dearadi.yingjian.download.WatchedFolder
import org.junit.Assert.*
import org.junit.Test

class HomeExitTest {
    private fun folder(title: String, count: Int) =
        WatchedFolder(title, title, (1..count).associate { "episode-$it" to it.toLong() })

    @Test fun idleExitHasNoFootnotes() {
        assertNull(exitCleanupNotice(emptyList()))
        assertNull(exitDownloadNotice(resolving = false, downloading = false))
    }

    @Test fun oneFinishedFolderShowsItsTitleAndLocalCopyCount() {
        assertEquals("《湖畔 来信》已看完，将删除 2 项本地下载。",
            exitCleanupNotice(listOf(folder("  湖畔\n 来信  ", 2))))
    }

    @Test fun longTitleTruncationPreservesSupplementaryCharacters() {
        val prefix = "映".repeat(20) + "🎬"
        assertEquals("《$prefix…》已看完，将删除 1 项本地下载。",
            exitCleanupNotice(listOf(folder(prefix + "电影节", 1))))
        assertTrue(exitCleanupNotice(listOf(folder(prefix + "节", 1)))!!.contains("《${prefix}节》"))
    }

    @Test fun multipleOrUnnamedFoldersUseTotalCounts() {
        assertEquals("将删除 2 个已看完的下载文件夹，共 5 集。",
            exitCleanupNotice(listOf(folder("湖畔", 2), folder("来信", 3))))
        assertEquals("将删除 1 个已看完的下载文件夹，共 1 集。",
            exitCleanupNotice(listOf(folder("  ", 1))))
    }

    @Test fun explainsInterruptedResolutionEvenWhenOtherEpisodesAreDownloading() {
        assertEquals("下载将在后台继续。", exitDownloadNotice(resolving = false, downloading = true))
        val notice = "未加入队列的剧集将停止解析，已加入的下载会继续。"
        assertEquals(notice, exitDownloadNotice(resolving = true, downloading = true))
        assertEquals(notice, exitDownloadNotice(resolving = true, downloading = false))
    }
}

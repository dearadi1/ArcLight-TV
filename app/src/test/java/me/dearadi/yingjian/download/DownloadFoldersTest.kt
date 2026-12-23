package me.dearadi.yingjian.download

import org.junit.Assert.*
import org.junit.Test

class DownloadFoldersTest {
    private val show = OfflineMeta("east", "样片一号", "42", "远山 第一季", "2025", "HLS", "第1集", Quality())

    @Test fun oneFolderForCompleteQueuedAndAlternateVersionsWithoutChangingCacheIds() {
        val rows = listOf(show, show.copy(label = "第2集"), show.copy(line = "高清"),
            show.copy(site = "west", source = "样片二号", id = "four", title = "远山　第一季", label = "EP01"))
        val ids = rows.map { it.downloadId }
        val folder = downloadFolders(rows.map { OfflineMeta.parse(it.toBytes()) }).single()
        assertEquals(listOf(0, 2, 3, 1), folder.indices)
        assertEquals(4, ids.toSet().size)
        assertEquals(ids.toSet(), folder.indices.map { rows[it].downloadId }.toSet())
        assertFalse(folder.numbered)
    }

    @Test fun sameNameRemakesAndSeasonsStaySeparate() {
        val rows = listOf(show, show.copy(id = "43", title = "远山 第二季"), show.copy(id = "44", year = "2017"),
            show.copy(id = "45", title = "远山 第一季（特别版）"))
        assertEquals(4, downloadFolders(rows).size)
        assertEquals(4, downloadFolders(rows).map { it.key }.toSet().size)
    }

    @Test fun sameFilmWithNoDateUsesSourceAndCatalogId() {
        val undated = show.copy(year = "", label = "正片")
        val rows = listOf(undated, undated.copy(line = "备用"), undated.copy(id = "4"), undated.copy(site = "west"))
        val folders = downloadFolders(rows)
        assertEquals(listOf(listOf(0, 1), listOf(2), listOf(3)), folders.map { it.indices })
        assertFalse(folders.first().numbered)
    }

    @Test fun numericOrderAndStableSpecialsAcrossNewEntries() {
        val rows = listOf("第１０集", "花絮", "第02集 彩蛋", "第1集", "番外", "EP03", "4").map { show.copy(label = it) }
        val original = downloadFolders(rows).single()
        assertEquals(listOf(3, 2, 5, 6, 0, 1, 4), original.indices)
        val changed = downloadFolders(rows.drop(1)).single()
        assertEquals(original.key, changed.key)
        assertEquals(listOf("第1集","第02集 彩蛋","EP03","4","花絮","番外"), changed.indices.map { rows[it + 1].label })
    }

    @Test fun moviesAndEpisodesNeverCollapseOrGetLost() {
        val film = show.copy(title = "晨风", id = "movie", label = "正片")
        val rows = listOf(show, film, show.copy(label = "第11集"), film.copy(line = "MP4", label = "高清"))
        val folders = downloadFolders(rows)
        assertEquals(listOf(0, 2), folders.first().indices)
        assertTrue(folders.first().numbered)
        assertEquals(listOf(1, 3), folders.last().indices)
        assertFalse(folders.last().numbered)
        assertTrue(downloadFolders(emptyList()).isEmpty())
    }
}

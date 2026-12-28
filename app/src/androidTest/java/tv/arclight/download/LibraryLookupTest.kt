package tv.arclight.download

import android.net.Uri
import android.util.Log
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import tv.arclight.data.Bookmark

@RunWith(AndroidJUnit4::class)
class LibraryLookupTest {
    private fun item(index: Int): SavedItem {
        val meta = OfflineMeta("sample", "样片", "$index", "海 岸 $index", "2026", "主线", "第1集", Quality())
        val request = DownloadRequest.Builder(meta.downloadId, Uri.parse("https://example.invalid/$index.mp4")).build()
        return SavedItem(request, meta, Download.STATE_COMPLETED, 0, 1024, 100f, 0)
    }

    @Test fun findOnlyMatchingCopiesInLargeLibrary() {
        val items = List(200, ::item)
        val marks = List(200) { index ->
            Bookmark.from(items[index].meta.film()).copy(title = if (index % 2 == 0) "海岸$index" else "河畔$index",
                line = "主线", label = "第1集")
        }
        // 复用同一批下载记录，排除造数据、冷启动和首轮即时编译对比较结果的影响。
        val samples = List(7) {
            val start = System.nanoTime()
            val matches = marks.mapNotNull { items.playbackCopy(it)?.meta?.id }
            val elapsed = System.nanoTime() - start
            assertEquals((0 until 200 step 2).map(Int::toString), matches)
            elapsed / 1000
        }
        Log.i("ArcLookup", "中位数 ${samples.drop(2).sorted()[2]} 微秒，样本 $samples")
    }
}

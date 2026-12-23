package me.dearadi.yingjian.download

import me.dearadi.yingjian.data.Episode
import me.dearadi.yingjian.data.normalize

/** A view of the current index. Folder keys are never file names or Media3 cache keys. */
internal data class DownloadFolder(
    val key: String,
    val title: String,
    val year: String,
    val indices: List<Int>,
    val numbered: Boolean,
)

// Preserve seasons, edition suffixes and punctuation. Without a year, only join known siblings.
internal fun OfflineMeta.folderKey(): String {
    val name = normalize(title)
    return if (year.isBlank() || name.isEmpty()) "site:${film().key}"
    else "title:$year:$name"
}

private val episodePrefix = Regex("""^(?:第|ep|e)?0*(\d{1,4})(?:集|期|话|回).*""")

private fun episodeNumber(label: String): Int? = Episode(label, "").number
    ?: episodePrefix.matchEntire(normalize(label))?.groupValues?.get(1)?.toIntOrNull()

/** Only rebuild when metadata changes. Preserve the arrival order of versions and specials. */
internal fun downloadFolders(metadata: List<OfflineMeta>): List<DownloadFolder> {
    val numbers = metadata.map { episodeNumber(it.label) }
    return metadata.indices.groupBy { metadata[it].folderKey() }.map { (key, indices) ->
        val first = metadata[indices.first()]
        val sorted = indices.sortedBy { numbers[it] ?: Int.MAX_VALUE }
        DownloadFolder(key, first.title, first.year, sorted,
            sorted.all { numbers[it] != null } && sorted.distinctBy { numbers[it] }.size == sorted.size)
    }
}

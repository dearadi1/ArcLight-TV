package me.dearadi.yingjian.download

/** Start time distinguishes a saved copy from a later repair or re-download with the same ID. */
internal data class WatchedFolder(
    val key: String, val title: String, val copies: Map<String, Long>,
)

internal data class OfflineCopy(
    val meta: OfflineMeta, val id: String, val startedAt: Long, val complete: Boolean,
)

internal fun watchedFolders(
    copies: List<OfflineCopy>, finished: Map<String, *>, blocked: Set<String> = emptySet(),
): List<WatchedFolder> {
    if (finished.isEmpty()) return emptyList()
    return copies.groupBy { it.meta.folderKey() }.mapNotNull { (key, members) ->
        if (key in blocked || members.any {
                !it.complete || it.startedAt <= 0 || it.id != it.meta.downloadId || finished[it.id] != it.startedAt
            }) return@mapNotNull null
        val versions = members.associate { it.id to it.startedAt }
        if (versions.size != members.size) return@mapNotNull null
        WatchedFolder(key, members.first().meta.title, versions)
    }
}

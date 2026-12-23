# 播放与预览

- 全屏从 `ui/PlayerPage.kt` 进入 `Playback.kt`。在主线程操作 ExoPlayer 和 MediaSession。修改生命周期时一起核对 `stopForBackground`、`foreground`、`release`，检查进度保存、换源任务取消和 `OfflineStore.setWatching` 的恢复。
- 详情预览走 `DetailPreview.kt`，静音、不抢音频焦点、不写历史或播完标记。失败或结束后恢复海报。两种播放共用 `MediaAccess.kt` 的 `videoSource`，本地副本等待、损坏或删除时都不能自动切回网络流。
- `Playback.sample` 用 `elapsedRealtime()` 的毫秒值驱动 `StallWatch`。起播等待与播放中缓冲分开统计，排除暂停、用户拖动和本地缓存等待。同集重试清滚动窗口，换集再重置累计值。
- 自动换源从 `Playback.fail` 跟到 `Candidates.kt` 和 [Catalog.kt](../data/Catalog.kt) 的 `Matching`。先检查同站其他线路，再按设置找可确认的同版本同集。保留进度，用 URL 和下载 ID 去重。手动候选可以更宽松。单集失败不能停用整个片源。
- 跳过逻辑检查 `availableSkip`、`usableNext` 和 `data/SkipMarks.kt`。片头存结束位置，片尾存剩余时长。执行时复核标记和播放位置，跳片尾还要求唯一连续的下一集。本地播放时下一集也必须本地可播。

计时、匹配和跳过分别跑 `StallWatchTest`、`CatalogTest`、`SkipMarksTest`。解码、首帧、控制栏与预览生命周期用设备测试 `PlayerPageInstrumentedTest`、`DetailPreviewInstrumentedTest` 验证。

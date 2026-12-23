# 离线下载与本地播放

## 先区分三个标识

- `DownloadFolders.kt` 的 `folderKey()` 只用于分组管理。选播同集走 `LocalPlayback.kt`，优先完整副本。未完成副本还要匹配原站点、条目和线路。
- `OfflineMeta.downloadId` 由站点、条目、线路、集名生成。刷新签名地址不能改变 ID。缓存键保留每集独立的 `id|` 前缀，避免删除一集时误删其他集的同名分片。
- 同一集重新下载后，`request.id` 可能相同。整夹删除用 `OfflineStore.deleteFolderIfCurrent` 复核成员和每份副本的 `startedAt`。退出清理由 `removeFinished` 再查持久化索引，仅处理用户确认过、每集都完整下载且本地播完的文件夹。观看历史不能替代播完标记。

## 修改下载链路

- 边下边播统一用 `SavedItem.playable`。未完成任务须满足 `canPause`、已写入字节数大于零且实际进度严格超过 10%。`DownloadPlayback` 只读已提交区间，遇到空洞可中断地等待，禁止占用写锁、越过空洞或回源。
- 调整并发检查 `OfflineStore.applyLimits` 和 `balanceQueue`。播放优先级是临时的，只解除 `STOP_PLAYBACK`，保留用户暂停及原并发设置。预览释放时核对持有者，避免覆盖新播放会话。
- `Prepare.kt` 检查可下载格式与所选轨道。`RangeTransfer.kt` 校验 206、区间、长度和版本标记。分段不受支持时等全部写线程退出再回退顺序下载，传输中断则保留可续传的区间。

匹配和清理跑 `OfflineMetaTest`、`LocalPlaybackTest`、`DownloadFoldersTest`、`WatchedFoldersTest`。传输跑 `RangeTransferTest`。缓存、并发和实际删除另见设备测试 `DownloadPlaybackTest`、`ParallelDownloadTest`、`FolderQueueTest`、`WatchedExitTest`。

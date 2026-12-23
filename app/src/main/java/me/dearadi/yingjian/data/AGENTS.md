# 片源与资料

## 网络和匹配

- 外部导入走 `Sites.kt` 的 `SiteParser.preview`，读取本机配置才用 `saved`。明文 HTTP 由用户在本机授权。保留读取大小限制和 `Network.kt` 的 `OriginPolicy`，重定向及 HLS 子请求都要逐跳核对协议、主机和端口再加片源请求头。
- `Catalog.kt` 解析线路时保留 URL 内的 `$` 和签名参数。普通搜索按 `Film.key` 跨页去重，单站失败不影响其他站，协程取消要继续抛出。跨站自动切换复用 `Matching.sameVersion` 与 `episodeIndex`，版本或集号有歧义时留给用户选择。
- 区分 `Theater.find` 和 `SubjectLookup.resolve`。普通搜索满额即可停止。榜单选片即使手选列表已满，也要检查后到的精确结果。列表与详情都为 `Identity.EXACT` 且详情有线路时才自动选中。
- 榜单和查图分别走 `chartJson`、`stillJson`，隔离片源凭据。猫眼查询只传片名，年份、类型和演员在本机核对。刷新失败保留有效快照。

## 本机数据

`Storage.kt` 的 `Bookmark` 同时承载历史和收藏。删除记录保留收藏，取消收藏保留进度。空 `siteKey` 可以表示尚未匹配片源的榜单收藏。改 Room 表时同步检查 `LibraryDb` 版本、`ArcLightApp` 建库与迁移路径，以及 KSP 导出的 `app/schemas/`，保留旧版本 schema。

片源和搜索优先跑 `SiteTest`、`CatalogTest`、`SearchLimitTest`、`SubjectLookupTest`。榜单和图片看 `ChartsTest`、`DailyFilmsTest`、`CinemaArtworkTest`。Room 行为用设备测试 `LibraryInstrumentedTest`。

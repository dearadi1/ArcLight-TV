# 播放器内核与依赖调研

作者 **lyj** · 2026 年 12 月 20 日

弧光选用 AndroidX Media3 的 ExoPlayer，使用 Kotlin 和 Compose for TV 实现电视端界面。本页保留立项时的选型依据和测试建议。已实现的行为见 [README](../README.md)，各组件的实际版本见 [构建脚本](../app/build.gradle.kts)。

## 测试设备

测试平台为 Android 13（API 33），使用 32 位 ARM 应用。系统报告 3840 × 2160 输出，应用界面为 1920 × 1080，密度为 320 dpi。测试海报与视频渲染时需要区分物理输出和实际应用窗口。使用原生库时要检查是否提供 `armeabi-v7a`。

## 现有应用的播放器与依赖

**[影视TV 5.9.3](https://github.com/FongMi/TV)** 的 ARMv7 安装包标示 Media3 **1.11.1**。投影使用 EXO 引擎。包内有 FFmpeg 和 libass 原生组件，[播放管理器](https://github.com/FongMi/TV/blob/e31a664b0fe55dcce2a60de711247c4599d6168d/app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java)还支持另装的 MPV 引擎。[构建文件](https://github.com/FongMi/TV/blob/e31a664b0fe55dcce2a60de711247c4599d6168d/app/build.gradle)引用本地 AAR，官方 Media3 不保证包含相同扩展。

**[静观 TV 2.0.24](https://github.com/wangshaojie/LibreTV-App)** 的[构建清单](https://github.com/wangshaojie/LibreTV-App/blob/8a38c8b81425fb39af5189867269551fae747e99/android/app/build.gradle)和安装包均指向 Media3 **1.5.1**。其[播放器](https://github.com/wangshaojie/LibreTV-App/blob/8a38c8b81425fb39af5189867269551fae747e99/android/app/src/main/java/com/wangshaojie/libretv/PlayerActivity.java)启用解码器回退，并使用标准 HTTP 数据源，直接依赖 ExoPlayer、HLS、DASH 和播放器界面模块。

影视TV 的[依赖表](https://github.com/FongMi/TV/blob/e31a664b0fe55dcce2a60de711247c4599d6168d/gradle/libs.versions.toml)还列出 OkHttp 5.5.1、Glide 5.0.10、Room 2.8.5 和 Leanback 1.2.0。静观用原生 View 构建界面，用 [SharedPreferences](https://github.com/wangshaojie/LibreTV-App/blob/8a38c8b81425fb39af5189867269551fae747e99/android/app/src/main/java/com/wangshaojie/libretv/Store.java) 保存配置和观看记录。

### 源码核对结果

| 层面 | 影视TV 5.9.3 | 静观 TV 2.0.24 |
| --- | --- | --- |
| 应用包名 | `com.fongmi.android.tv` | `com.wangshaojie.libretv` |
| 视频和音频 | EXO 路径使用 Media3，另有 FFmpeg 扩展和可选 MPV 运行模块。 | 使用标准 ExoPlayer 渲染器。解码器初始化失败时可以尝试其他可用解码器。 |
| 电视界面 | 电视端独立布局，使用 Leanback、RecyclerView 和 View Binding。 | 使用 Java 构造原生控件，详情页和播放控制分别实现。 |
| 网络与存储 | OkHttp、Glide 和 Room 分别处理网络、图片及结构化数据。 | 使用自有网络与图片加载逻辑，影片记录保存在应用私有设置中。 |
| 构建要求 | Java 21，compileSdk 37，minSdk 24。另需准备定制播放器库。 | Java 17，compileSdk 35，minSdk 21。版本信息可在 Android 模块构建文件中复核。 |

### 独立开发时的取舍

优先采用官方播放库和系统音视频解码器。可以借鉴影视TV 的多源候选逻辑与静观的选集方式，独立设计页面、焦点和下载队列。首版先确认某类样片确实存在解码缺口，再考虑增加 FFmpeg 或 MPV，避免引入无用的原生库和额外维护成本。

_核对依据为调研时的两个应用版本、对应 APK 和源码快照。影视TV 对应提交为 e31a664b，静观 TV 为 8a38c8b8。同一版本标识不代表定制内核与官方二进制完全一致。_

## 新项目的依赖清单

首版建议采用 Kotlin、[Compose for TV](https://developer.android.com/training/tv/playback/compose) 和 [Media3 1.11.1](https://developer.android.com/jetpack/androidx/releases/media3)。下表中所有播放器模块的组名都是 `androidx.media3`，版本统一为 `1.11.1`。例如完整坐标为 `androidx.media3:media3-exoplayer:1.11.1`。

### 播放、音频与下载

| 模块名 | 建议 | 用途 |
| --- | --- | --- |
| `media3-exoplayer` | 首版 | 播放、选轨、缓冲控制和离线任务管理。常规 MP4 点播可从这里开始。 |
| `media3-exoplayer-hls` | 首版 | 支持现有片源常见的 M3U8 播放列表和视频分片，覆盖在线播放及下载。 |
| `media3-datasource` | 首版 | 提供 HTTP 读取、[本地缓存](https://developer.android.com/reference/androidx/media3/datasource/cache/SimpleCache)和只读离线数据源。 |
| `media3-database` | 首版 | 为下载索引和缓存提供[数据库支持](https://developer.android.com/reference/androidx/media3/database/StandaloneDatabaseProvider)。直接使用相关类时显式声明依赖。 |
| `media3-ui-compose` | 首版 | 用 [PlayerSurface 或 ContentFrame](https://developer.android.com/media/media3/ui/compose) 显示视频，控制栏和焦点由应用设计。 |
| `media3-session` | 推荐 | 用 [MediaSession](https://developer.android.com/media/media3/session/control-playback) 连接系统媒体按键和播放状态。 |
| `media3-exoplayer-dash` | 按需 | 当输入包含 MPD 清单时加入。 |
| `media3-datasource-okhttp` | 按需 | 需要共享连接池、统一请求策略时，接入 [OkHttp](https://developer.android.com/media/media3/exoplayer/network-stacks)。 |

[ExoPlayer 的解码能力](https://developer.android.com/media/media3/exoplayer/supported-formats)取决于设备和媒体格式。首版优先验证系统硬解 H.264 视频和 AAC 音频，再测试 HEVC、多音轨及字幕。遇到特定音轨无声时，先记录编码和设备解码能力，再决定是否增加原生解码扩展。

### 电视界面与本地数据

[TV Material 1.1.0](https://developer.android.com/jetpack/androidx/releases/tv) 的坐标为 `androidx.tv:tv-material:1.1.0`。可配合 `androidx.activity:activity-compose:1.13.0` 和 [Compose BOM](https://developer.android.com/develop/ui/compose/bom) `2026.12.00`。BOM 仅管理其覆盖的 Compose 库，TV Material 和 Media3 单独定版。

收藏与续播可用 [Room 2.8.5](https://developer.android.com/jetpack/androidx/releases/room)，偏好设置可用 [DataStore 1.3.0](https://developer.android.com/jetpack/androidx/releases/datastore)。下载状态直接读取 Media3 的 DownloadIndex，避免在两个数据库里重复维护同一个任务。

## 片源迁移与卡顿处理

### 配置导入

播放配置由用户自行提供。实际可用的来源取决于影片、站点响应和当前网络。

| 配置或接口 | 新项目的处理建议 |
| --- | --- |
| 站点表 `sites[]` | 读取 `key`、`name`、`type`、`api`、`header`。示例使用 type 1。保留原查询参数，敏感请求头限定在对应主机。 |
| 搜索与详情 | 按站点并发查询，先展示先返回的结果。参考[静观的片单和剧集解析](https://github.com/wangshaojie/LibreTV-App/blob/8a38c8b81425fb39af5189867269551fae747e99/android/app/src/main/java/com/wangshaojie/libretv/Catalog.java)，区分片名、年份、正片、解说、线路和集号。 |
| 参与换源的条件 | 分别处理 `searchable`、`quickSearch`、`changeable` 和 `timeout`，区分手动搜索、自动匹配、换源及等待时间。 |
| 导入与公开发行 | 公开安装包不预置个人配置。提供导入、预览、去重和撤销入口。遇到 HTTP 接口时，需明确处理[明文网络限制](https://developer.android.com/privacy-and-security/security-config)。 |

### 起播失败与中途卡顿要分开处理

影视TV 的[失败处理逻辑](https://github.com/FongMi/TV/blob/e31a664b0fe55dcce2a60de711247c4599d6168d/app/src/main/java/com/fongmi/android/tv/playback/vod/VodFallbackPolicy.java)会先试下一条线路，再查同名影片。正常起播进入 READY 后，启动计时器就会移除。静观的点播报错界面主要提供重试和手动换线。两种方式都无法保证解决“约五分钟后反复转圈”。

**建议起始参数，需真机调优。** 起播等待 15 秒仍未就绪，或播放中连续缓冲 12 秒，可试下一线路。最近 60 秒若出现至少 3 次缓冲且累计超过 15 秒，也触发一次。依据[播放器事件](https://developer.android.com/media/media3/exoplayer/listening-to-player-events)计时，排除暂停、拖动进度条和主动切集。

**切换时保护观看进度。** 先匹配片名、年份、季和集号，再保存当前位置并尝试续播。无法确认版本时交给用户选择。候选全部失败后停止循环，保留重试和下载入口。单片失败只影响当前排序，不全局停用该源。

## 离线下载与首版验收

### 从选集到断网播放

**选择内容。** 详情页把“播放”和“下载”放在同一行。电影可直接加入队列，剧集支持多选。对 HLS 或 DASH，先用 [DownloadHelper](https://developer.android.com/reference/androidx/media3/exoplayer/offline/DownloadHelper) 选定清晰度、音轨和字幕。分片视频需要保存清单、所选轨道和对应分片，单独保存 M3U8 文件无法离线观看。

**后台下载。** 使用 [Media3 下载框架](https://developer.android.com/media/media3/exoplayer/downloading-media)中的 DownloadService 和 DownloadManager，首版默认同时下载 1 集。DownloadIndex 记录任务状态。给单集设置非零停止原因可持久暂停，清除原因后继续。网络中断后保留已完成部分，地址失效时应提供重新获取入口。

**保存与播放。** 下载内容写入应用专用的持久目录，使用 SimpleCache 和 NoOpCacheEvictor，和在线临时缓存分开。空间不足时暂停并提示清理。离线播放通过[只读缓存数据源](https://developer.android.com/reference/androidx/media3/datasource/cache/CacheDataSource.Factory)读取，禁用网络回退。缺少分片时明确提示修复，不把未完成的任务显示为已下载。

**系统约束。** 长时间后台下载需要配置数据同步类型的前台服务和通知，按目标系统处理[服务权限](https://developer.android.com/develop/background-work/services/fgs/service-types)与[运行时限](https://developer.android.com/develop/background-work/services/fgs/timeout)。第一版优先支持有保存权限的普通点播内容，直播和需要单独离线授权的内容不列入首版承诺。

### 建议的真机验收场景

| 场景 | 通过条件 |
| --- | --- |
| 第五分钟开始卡顿 | 连播至少 15 分钟，记录缓冲次数与累计等待。达到阈值后自动换到同一集，保留进度并允许手动改选。 |
| 断网、退出与重启 | 暂停后重新打开仍显示暂停。恢复下载完成后断网，冷启动进入下载页，检查片头、中段、结尾、音轨和续播。 |
| 遥控器与空间管理 | 仅用[方向键、确认和返回](https://developer.android.com/training/tv/get-started/navigation)即可完成搜索、换源、选集、下载及删除。删除后核查可用空间和其他任务。 |

### 公开版本的边界

[Media3](https://github.com/androidx/media/blob/release/LICENSE) 采用 Apache 2.0。[影视TV](https://github.com/FongMi/TV/blob/e31a664b0fe55dcce2a60de711247c4599d6168d/LICENSE.md) 采用 GPLv3，[静观 TV](https://github.com/wangshaojie/LibreTV-App/blob/8a38c8b81425fb39af5189867269551fae747e99/README.md) 标注 AGPLv3 或更新版本。建议独立实现界面和业务逻辑，保留所用依赖的许可声明。公开包不附个人片源表、访问凭据或签名密钥。

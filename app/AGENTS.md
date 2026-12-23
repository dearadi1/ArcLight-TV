# Android 应用

业务源码位于 `app/src/main/java/me/dearadi/yingjian/`。应用支持 Android 8.0（API 26）及以上，调用较新的系统 API 时检查版本兼容性。升级时保留应用标识 `me.dearadi.yingjian` 和原签名。

## 先确定状态归谁管理

- `ArcLightApp.kt` 持有应用级的 Room、DataStore、网络、图片加载和 `OfflineStore`。复用这些实例。配置流初值为 `null`，加载期间不要用空配置覆盖已保存的设置。
- `MainActivity.kt` 处理启动和下载通知入口，`TheaterScreen` 负责按键拦截和页面切换。`Theater.kt` 中的 ViewModel 管理 `Page`、`Choice`、`Viewing` 和返回路径。改导航时一起检查 `open`、`back`、`beforeDetail`、`beforePlayer` 以及下载文件夹的焦点恢复。
- 区分页面操作、搜索、榜单刷新和下载解析各自的协程。保留取消信号，避免旧请求覆盖新页面。首页确认退出时 `confirmedExit` 停止尚未入队的解析，已入队下载由 `OfflineService` 继续。

## 按改动验证

- 纯逻辑的单元测试放在 `app/src/test/java/me/dearadi/yingjian/` 的对应包，用 JUnit 4。可用 `./gradlew :app:testDebugUnitTest --tests 'me.dearadi.yingjian.playback.StallWatchTest'` 运行单个测试类。设备相关行为见 [androidTest](src/androidTest/AGENTS.md)。
- 改网络权限或离线启动时执行 `./gradlew :app:assembleOfflineCheck`。[offlineCheck 清单](src/offlineCheck/AndroidManifest.xml) 移除 INTERNET 权限，`ArcLightApp.online` 只检查这项权限。先在测试模拟器用 Debug 下载样片，再覆盖安装 offlineCheck 验证冷启动、续播和选集。
- 改依赖时核对 [模块构建脚本](build.gradle.kts)、[许可证](src/main/assets/licenses.txt) 和 README。Media3 组件共用版本，[lint.xml](lint.xml) 已为其不稳定 API 做了定向配置。改混淆规则、依赖或资源引用时用 `./gradlew :app:assembleRelease` 检查代码和资源压缩。默认 Release 未签名。

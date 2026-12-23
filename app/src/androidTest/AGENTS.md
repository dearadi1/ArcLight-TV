# Android 设备测试

这些用例会改动设置、写入下载，并可能实际删除文件。使用独立的 Android TV 模拟器，先用 `adb devices -l` 核对目标，将其序列号设为 `DEVICE`。不要在有个人数据的投影仪上跑整套用例，也不要为了让测试通过而清空用户数据。

## 运行

1. 从根目录执行 `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`。如需样片，按 [tools 指引](../../../tools/AGENTS.md) 启动服务。
2. 按 [README 本机测试](../../../README.md#本机测试) 建立 `adb -s "$DEVICE" reverse tcp:18758 tcp:18758` 映射、安装两个 APK 并运行测试。若上次装过 `offlineCheck`，确保已用 Debug 包覆盖安装以恢复联网权限。仅跑一个测试类时，在 runner 名之前增加 `-e class me.dearadi.yingjian.ui.PlayerPageInstrumentedTest` 并换成目标类名。
3. 检查 runner 输出中的失败和跳过项。缺少 `-e arcFixtures true` 会跳过样片用例。部分用例还要求片源为空或仅含 `127.0.0.1`、下载列表为空、未使用自选壁纸。核对各用例的 `assumeTrue`，不要把跳过计为通过。
4. 测试结束或中断后用 `adb -s "$DEVICE" reverse --remove tcp:18758` 移除本次映射，关闭本次启动的服务。

## 写用例

修改持久化设置时保存原值，在 `finally` 中恢复。为下载使用独立 ID，只清理用例创建的文件。UI 测试用真实按下、重复、抬起事件，并限时等待可观察状态。Compose 焦点和文字可能在父子节点上，参照 `HomeExitInstrumentedTest` 在聚焦子树中查找标签。

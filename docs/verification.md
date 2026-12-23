# 弧光 0.7.12 验证记录

2026 年 12 月 22 日。应用标识 `me.dearadi.yingjian`，版本号 19。首页的退出确认使用独立卡片。播放页的返回和暂停逻辑沿用 [0.7.11 的按键规则](archive/0.7.11/player-remote.md)。上一版的测试记录见 [0.7.11](archive/0.7.11/verification.md)。当前源码的适配验证另见[多设备适配与验证](adaptive.md)。

## 公开版本

标签 `v0.7.12` 对应首次公开的源码快照。与下方投影实测的安装包相比，应用代码只改动了“关于弧光”的署名。下方的签名与 SHA-256 记录对应当时实测的安装包。仓库不含签名密钥、安装包或个人片源表。

## 首页返回键

下列画面来自 Android 13 模拟器，运行的签名 APK 与投影所装版本一致。旧版行为见 [0.7.11 验证记录](archive/0.7.11/verification.md)。新版有[设计和动效说明](artwork.md)。

| 操作 | 验证结果 |
| --- | --- |
| 在“每日推荐”的影片卡片上按返回 | 首页保留在背景中。[默认选中取消](evidence/home-default.png)，没有下载任务时只显示问题和两个按钮 |
| 直接按确定，或向右选中退出后按返回 | 两种路径均恢复原片名与卡片位置。按返回取消后的首页截图与打开前一致 |
| 向右选中退出，再按确定 | 关闭本次弧光页面。上下键不会切换为退出 |
| 打开确认卡并选中“退出并删除”，切到系统桌面再回到原会话 | 按电视启动器的方式恢复，系统记录为同一活动。卡片已收起，焦点仍在《让子弹飞》上。再次按返回默认选中取消。点遮罩也能取消 |
| 减少动态效果下连续确认 | 模拟清理回调只触发一次。等待超过 400 毫秒才显示“正在退出” |

只有退出首页的确认卡使用此布局。下载文件夹、单集和片源各自的操作仍使用原来的确认流程。

## 离线下载

1. 使用两集自制离线样片《湖畔来信》，每集 48 秒。快进并播放第一集到结尾，首页仍是普通退出。
2. 两集均播放到结尾后，确认卡显示片名和本地下载数。向右后显示[选中的退出并删除](evidence/home-warning.png)。按返回取消，回到下载页仍可见两集。切到系统桌面、点背景取消后再次确认两集都保留。
3. [自动清理测试](../app/src/androidTest/java/tv/arclight/download/WatchedExitTest.kt)在独立模拟器执行真实删除。取消完成标记、关闭设置、文件夹中新增一集时，过期的清理计划均不生效。满足条件的整夹清理后，同名不同年份的下载保留，重下的文件不会继承已看完标记。
4. [确认卡测试](../app/src/androidTest/java/tv/arclight/ui/HomeExitInstrumentedTest.kt)验证默认焦点、方向键、取消、切入后台和重复确认。[提示文案测试](../app/src/test/java/tv/arclight/ui/HomeExitTest.kt)检查长标题、多个文件夹、没有任务、继续下载和停止解析等情况。

## 投影覆盖安装

投影原本停在 0.7.11 的简略暂停画面。展开控制栏，读取片名、集号和进度，收起控制栏后连续两次返回，正常离开播放器。切回桌面，使用 `adb install -r` 原位更新，随后打开新版首页。对照旧版暂停时刻和新版“继续观看”，片名和集号一致，屏幕显示时间相差 0 秒。没有在投影上确认退出或清理下载。

升级前后，首次安装时间、应用 UID 和片源配置文件的 SHA-256 均保持一致。安装后和打开首页后两次核对安装包摘要，均与交付文件相同。

```text
SHA-256 7495c8f8931b831323ebe8ad693ff8c4739ac513ec0f2c2de846ac1a89e2b627
```

## 构建和测试

131 项单元测试和 35 项 Android 测试全部通过，没有跳过。首次运行时两个新增测试要求标签和焦点位于同一节点。实测 Compose 分别把焦点和文字放在可点击的父节点及其子节点。测试改用焦点所在的子树查找标签后，单独复测两项，再跑完全部测试。

Debug、断网 offlineCheck、Android 测试和精简 Release 构建成功。Lint 为 0 个错误、8 条既有警告。APK 对齐检查、v2 和 v3 签名校验通过，签名证书与旧版一致。

## 复测步骤

下方命令对应 `v0.7.12`。当前开发版的测试包名已改为 `tv.arclight.test`，请使用 [README 的本机测试步骤](../README.md#本机测试)。

1. 根据 [README](../README.md) 编译调试、测试和断网构建。使用独立 Android 模拟器，以下 `$DEVICE` 应指向该模拟器。不要把带有个人观看数据的投影当作故障注入环境。
2. 使用 Python 3 和支持 drawtext、libx264、libx265 与 AAC 的 FFmpeg 生成样片。可用 `--font` 和 `--mono` 指定本机字体。保持回环服务运行。

```sh
python3 tools/make_samples.py --long
python3 tools/fixture_server.py --port 18758
```

3. 另开终端运行下列命令。队列测试使用空配置或只有回环站点的模拟器。未提供 `arcFixtures` 时会跳过需要样片服务的用例。

```sh
adb -s "$DEVICE" reverse tcp:18758 tcp:18758
adb -s "$DEVICE" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$DEVICE" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$DEVICE" shell am instrument -w -e arcFixtures true me.dearadi.yingjian.test/androidx.test.runner.AndroidJUnitRunner
adb -s "$DEVICE" reverse --remove tcp:18758
```

4. 手动复测时重新建立端口映射，在模拟器导入 `http://127.0.0.1:18758/sources.json` 并仅为回环样片允许 HTTP。搜索 `watch` 检查双集 HLS，搜索 `fileplay` 检查 MP4 边下边播，搜索 `folders` 检查同剧分组，搜索 `markers` 检查具名片头片尾，搜索 `long` 检查第五分钟卡顿。测试完成后移除映射并关闭样片服务。

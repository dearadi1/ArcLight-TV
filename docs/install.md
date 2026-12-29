# 弧光安装指南

当前源码支持 Android 7.0（API 24）及以上的手机、平板、Android TV 和投影仪。源码命名空间为 `tv.arclight`。为保留已安装应用的数据和桌面入口，安装标识仍为 `me.dearadi.yingjian`。安装后即使没有片源，也可以用内置的“声画测试”检查播放效果。

用户可以复制 [README 中的提示词](../README.md#让-agent-帮你安装)。Agent 负责在电脑上获取安装包、连接设备、安装和验证。需要遥控器操作、配对或授权时，请逐步引导用户。只操作用户确认的设备，保留原应用和数据。

## 应用内更新

已装支持自动更新的联网版时，可直接在 **片源与设置 → 关于弧光** 检查更新。检测到正式版后，浏览页面空闲 8 秒会自动下载，也可以点 **立即下载**。从 1.0.4 起，手动下载时移动焦点不会取消请求。下载会使用当前网络。播放、进入详情、切到后台或下载影片时暂停，恢复空闲后继续。

**从 1.0.2 或 1.0.3 升级时**，部分 Android 13 设备上的旧版更新器可能读不到 APK 的签名，误报签名不一致。旧版还可能因遥控器操作中断请求。如果进度一直是 0%、下载失败或遇到这条签名提示，请保留原应用，从[本仓库正式发布页](https://github.com/dearadi1/ArcLight-TV/releases/latest)下载官方 APK，核对文件、包名和签名后，用设备的文件管理器打开，选择更新。投影仪无法直接下载时，可在电脑上下载后通过 U 盘传入。若核对发现证书不同或系统拒绝覆盖，请停止安装，切勿卸载或清空数据。

下载优先使用 GitHub 发版网页和正式附件。网页超时或无法提供附件信息时，应用会尝试 GitHub 官方 API。原下载入口返回 404 或服务器错误时，仅在 API 的附件摘要与网页一致时切换入口。传输超时、中途断开时会自动尝试续传一次。若 GitHub 返回限流提示，请等页面标明的时间过后再试。

如果检查失败，可点 **检查更新** 立即重试，或点 **发版页** 在浏览器中核对。网页与 GitHub API 都无法访问时，应用会标明检查失败。上次发现的新版仍可查看，已校验的安装包仍可安装。

安装弹窗会直接显示 **本次更新**。用遥控器上下键翻阅，左右键选择按钮，触屏可直接滑动说明。内容取自相应版本的 GitHub 发版页。已读取的说明会保留在本机，断网也能查看。若未提供说明或网页暂时不可用，仍可安装已校验的安装包。需要用浏览器打开原文时，点 **关于弧光 → 发版页**。

1. 选择 **安装**。首次使用时部分系统会打开“安装未知应用”设置，核对应用为弧光后按需授权，按返回继续。系统仍会要求你确认安装。
2. 选择 **稍后**、拒绝授权或取消系统安装时，已校验的文件会保留。可从 **关于弧光 → 安装新版** 再次打开。安装前会重新核对文件。
3. 成功覆盖安装后，弧光自动清理私有更新目录中已安装版本及旧版本的安装包、更新说明和临时文件。若系统未发送升级通知，下次启动会补做清理。通过浏览器、文件管理器或电脑另存的 APK 需自行管理。

如果设备系统不兼容或签名不一致，弧光会丢弃该安装包。相同系统版本下不会反复自动下载同一份不兼容的文件。系统升级或发版附件更新后会重新尝试，也可在“关于弧光”手动重试。

Android 7.0（API 24）可能缺少 GitHub 发版页所需的根证书。弧光仅为 GitHub 发版页、官方 API 和安装包下载域名补充 [ISRG Root X1](https://letsencrypt.org/certificates/)，仍会校验证书链和主机名。该设置不修改设备的证书库，API 25 及以上仅使用系统证书。

自动更新读取本仓库最新正式版及其附件。发版时沿用 `v主版本.次版本.修订号` 标签和 `ArcLight-TV-<标签>.apk` 命名，确保 APK 的 `versionName` 与标签去掉 `v` 后一致、`versionCode` 递增，并沿用原签名。若找不到对应附件或 SHA-256，或系统未提供安装入口，可以在“关于弧光”查看发版页，按下方步骤手动核对安装。自行构建的调试版通常与公开正式版签名不同，无法互相覆盖。请使用与原安装包签名相同的新版本，保留现有数据。

## 1. 获取安装包

先查看 [ArcLight-TV 发布页](https://github.com/dearadi1/ArcLight-TV/releases)。如果有已签名的正式版 APK，下载它并核对发布页提供的校验值（如有），然后跳到第 2 步。若没有可用的正式版 APK，按下面的步骤构建。

### 从源码构建

电脑需要 Git、JDK 17 和 Android SDK。可在 [Android Studio](https://developer.android.com/studio) 的 SDK Manager 中安装 Android SDK Platform 37.2、Build-Tools 36.0.0 和 Platform-Tools。已有 Android 命令行工具时可直接用 [sdkmanager](https://developer.android.com/tools/sdkmanager) 安装这些组件。

```sh
sdkmanager "platforms;android-37.2" "build-tools;36.0.0" "platform-tools"
```

将 `JAVA_HOME` 指向 JDK 17、`ANDROID_HOME` 指向 SDK 根目录，把 SDK 的 `platform-tools` 加入 `PATH`。首次构建需要联网下载依赖。在新的工作目录中执行以下命令。如果已有对应版本的干净副本，进入项目根目录后执行最后一行即可。

```sh
git clone https://github.com/dearadi1/ArcLight-TV.git
cd ArcLight-TV
./gradlew :app:assembleDebug
```

Windows PowerShell 中把最后一行换成 `.\gradlew.bat :app:assembleDebug`。安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。这是本机签名的调试版。保存好本机的调试签名密钥，后续升级需沿用它，切勿将密钥上传到仓库。默认的 Release 构建未签名，不能直接安装。

## 2. 连接设备

**设备不支持调试时**，如果允许从 U 盘安装应用，可将核对过的 APK 复制到 U 盘，通过电视的文件管理器打开并按系统提示安装。若提示需要卸载旧版，请取消。安装完成后直接用遥控器做第 4 步中的声画测试。

电脑需要 [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) 中的 `adb`。先在电脑上运行 `adb devices -l`。如果目标设备已显示为 `device`，跳过下面的连接步骤，直接核对设备。否则在设备的“设置 → 关于”中找到版本号，连续点击或按确定键，直到提示已开启开发者选项。不同品牌的菜单名称可能不同。

- **无线调试**（有配对码入口的设备）

  让电脑和安卓设备连接同一可信局域网。在开发者选项中打开“无线调试”，选择“使用配对码配对”。在电脑上执行 `adb pair IP:配对端口`，按提示输入设备上显示的配对码。回到无线调试主页，若尚未自动连接，执行 `adb connect IP:连接端口`。配对端口和连接端口可能不同，请分别照屏幕填写。

- **USB 调试**

  如果设备支持通过 USB 调试，启用该选项并用数据线连接电脑。在设备上核对并允许这台电脑调试。

- **厂商提供的网络调试**

  若投影仪提供独立的 ADB 网络调试入口，在可信局域网中执行 `adb connect IP:连接端口`，使用设备显示的地址和端口。仅授权自己的电脑。

再次执行 `adb devices -l`。请核对型号和序列号。列出多台设备时，先让用户选定目标。下文的 `SERIAL` 替换为该设备第一列的完整值，`APK_PATH` 替换为安装包的实际路径。更多连接方式见 [Android 官方 ADB 指南](https://developer.android.com/tools/adb)。

## 3. 安装或升级

```sh
adb -s SERIAL shell getprop ro.build.version.sdk
adb -s SERIAL shell pm path me.dearadi.yingjian
```

第一条命令返回的数字必须达到待安装 APK 的 `minSdkVersion`。当前源码构建的最低版本是 24，旧版 APK 可能仍要求 26。第二条命令若返回 `package:` 开头的路径，说明设备上已有弧光。

安装前核对 APK 的包名、版本和签名。可用 SDK Build-Tools 中的 `aapt2 dump badging "APK_PATH"` 查看包信息，用 [`apksigner verify --print-certs "APK_PATH"`](https://developer.android.com/tools/apksigner) 验证签名。包名不符或签名验证失败时停止安装。

- 首次安装用 `adb -s SERIAL install "APK_PATH"`。
- 已安装时，用 `adb -s SERIAL shell dumpsys package me.dearadi.yingjian` 查看 `versionName` 和 `versionCode`。同一版本号可能有不同的开发构建，请一起核对 APK 摘要。升级使用 `adb -s SERIAL install -r "APK_PATH"` 保留数据。**不要降级、卸载或清空应用数据。**

## 4. 验证和收尾

```sh
adb -s SERIAL shell dumpsys package me.dearadi.yingjian
adb -s SERIAL shell am start -W -n me.dearadi.yingjian/.MainActivity
```

核对实际版本，确认设备显示弧光首页。用触屏或遥控器进入“片源与设置 → 声画测试”，检查画面和左右声道。弧光不附片源，用户可在同一页面从文件或地址导入自己的配置。

请 Agent 报告设备型号、已安装版本、启动结果和仍需用户确认的项目。无线连接用 `adb disconnect IP:连接端口` 断开本次连接。若仅为安装临时开启了调试，完成后可在设备上关闭。

## 常见问题

| 现象 | 处理方式 |
| --- | --- |
| 找不到 `adb` | 安装 [Platform-Tools](https://developer.android.com/tools/releases/platform-tools)，检查 `PATH`，重新打开终端。 |
| 设备显示 `unauthorized` 或 `offline` | 在设备上确认调试授权，或按屏幕当前显示的端口重新连接。 |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 常见原因是签名不同。保留旧版，找回同一签名的安装包或原构建密钥。 |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | 当前设备版本更高。保留现有版本，改用更新的安装包。 |
| `INSTALL_FAILED_INSUFFICIENT_STORAGE` | 请用户确认可释放的空间，再重试。不要自动删除已有下载。 |

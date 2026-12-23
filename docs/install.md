# 弧光安装指南

当前源码支持 Android 7.0（API 24）及以上的 Android TV 和安卓投影仪。源码命名空间为 `tv.arclight`。为保留已安装应用的数据和桌面入口，安装标识仍为 `me.dearadi.yingjian`。安装后即使没有片源，也可以用内置的“声画测试”检查播放效果。

用户可以复制 [README 中的提示词](../README.md#让-agent-帮你安装)。Agent 负责在电脑上获取安装包、连接设备、安装和验证。需要遥控器操作、配对或授权时，请逐步引导用户。只操作用户确认的设备，保留原应用和数据。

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

## 2. 连接电视或投影仪

**设备不支持调试时**，如果允许从 U 盘安装应用，可将核对过的 APK 复制到 U 盘，通过电视的文件管理器打开并按系统提示安装。若提示需要卸载旧版，请取消。安装完成后直接用遥控器做第 4 步中的声画测试。

电脑需要 [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) 中的 `adb`。先在电脑上运行 `adb devices -l`。如果目标设备已显示为 `device`，跳过下面的连接步骤，直接核对设备。否则在电视的“设置 → 关于”中找到版本号，连续按确定键，直到提示已开启开发者选项。不同品牌的菜单名称可能不同。

- **无线调试**（Android TV 13 及以上支持标准配对流程）

  让电脑和电视连接同一可信局域网。在开发者选项中打开“无线调试”，选择“使用配对码配对”。在电脑上执行 `adb pair IP:配对端口`，按提示输入设备上显示的配对码。回到无线调试主页，若尚未自动连接，执行 `adb connect IP:连接端口`。配对端口和连接端口可能不同，请分别照屏幕填写。

- **USB 调试**

  如果设备支持通过 USB 调试，启用该选项并用数据线连接电脑。在电视上核对并允许这台电脑调试。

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

核对实际版本，确认设备显示弧光首页。用遥控器进入“片源与设置 → 声画测试”，检查画面和左右声道。弧光不附片源，用户可在同一页面从文件或地址导入自己的配置。

请 Agent 报告设备型号、已安装版本、启动结果和仍需用户确认的项目。无线连接用 `adb disconnect IP:连接端口` 断开本次连接。若仅为安装临时开启了调试，完成后可在设备上关闭。

## 常见问题

| 现象 | 处理方式 |
| --- | --- |
| 找不到 `adb` | 安装 [Platform-Tools](https://developer.android.com/tools/releases/platform-tools)，检查 `PATH`，重新打开终端。 |
| 设备显示 `unauthorized` 或 `offline` | 在设备上确认调试授权，或按屏幕当前显示的端口重新连接。 |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 常见原因是签名不同。保留旧版，找回同一签名的安装包或原构建密钥。 |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | 当前设备版本更高。保留现有版本，改用更新的安装包。 |
| `INSTALL_FAILED_INSUFFICIENT_STORAGE` | 请用户确认可释放的空间，再重试。不要自动删除已有下载。 |

# 弧光文档

- [安装指南](install.md) · 从源码构建、连接设备、安装、升级和排错。也可以复制[给 Agent 的安装提示词](../README.md#让-agent-帮你安装)。
- [多设备适配与验证](adaptive.md) · 系统兼容、屏幕布局、资源预算和测试条件。
- [播放页按键对照](player-remote.md) · 按下确定、方向或返回键时，当前画面会怎样变化。
- [手机遥控与一起点播](lan-remote.md) · 扫码、手机找片、权限、共享待播、定时、片源和背景。
- [图形与背景](artwork.md) · 字标、开场动画、内置背景和退出确认卡的设计。
- [播放器内核与依赖调研](player-research.md) · 项目立项时的选型依据。当前依赖版本以[构建脚本](../app/build.gradle.kts)为准。

## 版本记录

以下记录按当时的版本和测试环境整理。日常操作请看[当前使用说明](../README.md)。仓库保留测试结论和部分界面截图，原始日志、录屏及逐帧导出数据留在本地。

| 版本 | 验证内容 | 相关文档 |
| --- | --- | --- |
| [0.7.12](verification.md) | 首页退出确认、已看完的下载清理、覆盖安装 | [退出确认卡](artwork.md#首页退出确认) |
| [0.7.11](archive/0.7.11/verification.md) | 播放和暂停时的控制栏、返回与定位 | [遥控器操作](archive/0.7.11/player-remote.md) |
| [0.7.9 至 0.7.10](archive/0.7.10/verification.md) | 每日推荐、片头片尾标记、壁纸导入 | [旧版按键对照](archive/0.7.10/player-remote.md) |
| [0.7.8](archive/0.7.8/verification.md) | 背景复用、开场动画、播放提示和返回 | [逐帧检查工具](../tools/check_launch.py) |
| [0.7.7](archive/0.7.7/verification.md) | 开场字标的移动轨迹与首页衔接 | [当时的设计说明](archive/0.7.7/artwork.md) |
| [0.7.5 至 0.7.6](archive/0.7.6/verification.md) | 默认背景、开场字标、离线播放 | |
| [0.7.4](archive/0.7.4/verification.md) | 首页长按菜单、播放器按键和提示 | |
| [0.7.3](archive/0.7.3/verification.md) | 字标、在线和本地详情预览 | |
| [0.7.2](archive/0.7.2/verification.md) | 退出清理、缓存和滚动表现 | |
| [0.7.1](archive/0.7.1/verification.md) | 高清背景、导航、边下边播和下载速度 | |

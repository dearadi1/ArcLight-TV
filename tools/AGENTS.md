# 本机样片与资源工具

从仓库根目录运行。脚本使用相对路径，生成前先确认哪些文件会被覆盖。

## 样片服务

```sh
python3 tools/make_samples.py --long
python3 tools/fixture_server.py --port 18758
```

- 生成器需要 Python 3 及支持 drawtext、libx264、libx265、AAC 的 FFmpeg。默认字体路径适用于 macOS，其他环境可传 `--font` 和 `--mono`。样片默认写入 `.local/fixtures/`。已有完整样片时可直接启动服务。自定义 `--directory` 时两条命令用同一目录。
- 服务只监听 `127.0.0.1`，默认端口是 `18757`，而 [设备测试](../app/src/androidTest/AGENTS.md) 使用 `18758`。服务启动会重写 `.local/checks/demo.local.json`。手动验证可在端口映射后导入 `http://127.0.0.1:18758/sources.json`。
- 修改样片路由时保留 `alpha`、`beta` 的请求头和分页校验。`quick` 模拟卡顿，`markers` 测片头片尾，`parallel` 测并发下载，`watch` 测离线播完。改路径、限速或 Range 响应时一起检查设备端断言和超时。
- `warm/clip/index.m3u8` 和 `warm/short.mp4` 允许短期复用媒体数据，用于核对详情静音预览切到全屏时的请求。原路径保留 `no-store`，用于验证禁用缓存的回退行为。

## 应用资源和开场录屏

- `make_samples.py` 的 `--demo` 和 `--demo-only` 都会覆盖已跟踪的 `app/src/main/assets/signal.mp4`，即使指定了其他样片目录。普通测试只用 `--long`。
- `java -Djava.awt.headless=true tools/LauncherArtwork.java` 读取 [wordmark.xml](../app/src/main/res/drawable/wordmark.xml) 的五条路径，重写五种密度的图标和横幅。改字标时一起检查路径顺序和支持的绘图指令。
- `check_launch.py` 分析录屏时，用 `--start` 和 `--end` 指定字标完全展开至左上角停稳的时间段，避开首页变亮的帧。默认值对应旧录屏。录屏和 `--csv` 结果保存在本地忽略目录。

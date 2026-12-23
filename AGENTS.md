# 弧光 · ArcLight-TV

这是一个面向 Android TV 和投影仪的 Kotlin 播放器，只有 `:app` 一个模块。先看 [README.md](README.md) 中与任务有关的行为约定。改动遥控器操作、播放策略、下载条件或构建流程时，同步更新相应说明和测试。

## 从哪里开始

修改 `app/` 前先读 [应用指引](app/AGENTS.md)，再按下表读取相关目录的 `AGENTS.md`。改测试时也看对应业务包的指引。跨包改动沿调用链一起检查。

| 任务 | 指引 |
| --- | --- |
| 片源、匹配、榜单、图片、收藏和历史 | [data](app/src/main/java/me/dearadi/yingjian/data/AGENTS.md) |
| 离线队列、缓存、边下边播、删除 | [download](app/src/main/java/me/dearadi/yingjian/download/AGENTS.md) |
| Media3、卡顿换源、片头片尾、静音预览 | [playback](app/src/main/java/me/dearadi/yingjian/playback/AGENTS.md) |
| Compose、遥控器、焦点、背景和动画 | [ui](app/src/main/java/me/dearadi/yingjian/ui/AGENTS.md) |
| 模拟器测试、样片及资源生成 | [androidTest](app/src/androidTest/AGENTS.md) · [tools](tools/AGENTS.md) |

## 分支命名与推送

每项独立任务使用一个专属分支，通过一个 PR 合入 `main`。不要直接在 `main` 上提交或向其推送。按任务的主要目的选择类型，配套测试、文档和优化随原任务一起提交。

分支名采用 `codex/<类型>/<范围>-<简述>`。范围优先用包名，跨模块应用改动用 `app`，仓库级文档用 `repo`。简述用小写英文，单词用短横线连接。不同任务重名时依次追加 `-2`、`-3`。

| 类型 | 适用任务 | 分支示例 |
| --- | --- | --- |
| `feat` | 新增功能，如下载批量重试 | `codex/feat/download-batch-retry` |
| `perf` | 独立性能优化，如缩短起播时间 | `codex/perf/playback-reduce-startup-time` |
| `docs` | 独立编写或修订文档，如更新协作指引 | `codex/docs/repo-agent-guide` |

1. 任务完成后、首次提交前，执行 `git fetch origin`，再用 `git switch --no-track -c <分支名> origin/main` 创建并切换到任务分支。若已有该任务的专属分支，直接复用。只提交本任务相关改动，保留工作区里的其他改动。
2. 完成相关验证后，用 `git branch --show-current` 确认当前是任务分支，检查 `git diff origin/main...HEAD`，再用 `git push -u origin HEAD` 推送。创建目标为 `main` 的草稿 PR，写明改动内容、验证结果和未验证项，并向用户返回 PR 链接。
3. 同一任务的后续修订继续推送到原分支，更新原 PR。准备就绪后将 PR 标为可审查，向管理员提供当前提交的 `main-admin-approval` 运行链接。每次推送新提交后，检查最新一轮审批状态。
4. 合入 `main` 前，由管理员 `dearadi1` 亲自在 GitHub Actions 的 **Review deployments** 中勾选 `main-approval` 并点击 **Approve and deploy**。即使本机登录了管理员账号，也不要代为批准或绕过审批。确认最新提交的审批和必需检查都已通过后，再通过原 PR 合并。
5. 每次确认 PR 已合入 `main` 后，自动执行 `git switch main` 和 `git pull --ff-only origin main`。同步成功后，删除该 PR 对应的本地任务分支和 `origin` 上的同名分支，再执行 `git fetch --prune origin` 清理失效的远程跟踪引用。已删除的分支直接跳过。若切换或同步失败，停止清理并说明原因。若分支有未合入的提交或无法确认合并状态，保留该分支并说明原因。

## 构建与验证

命令均从仓库根目录执行。用项目的 Gradle Wrapper、JDK 17 和 Android SDK Platform 37.2。SDK 通过 `ANDROID_HOME` 或本机 `local.properties` 指定。若当前工作区已备好以下四个目录，可在本次 shell 中复用它们。

```sh
export JAVA_HOME="$PWD/.local/java17" ANDROID_HOME="$PWD/.local/sdk"
export GRADLE_USER_HOME="$PWD/.local/gradle" ANDROID_USER_HOME="$PWD/.local/user"
```

- 改业务逻辑先跑相关单测。跨包改动可用 `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`。依赖已缓存时可加 `--offline`。
- 性能优化尽量在相同设备、构建类型和场景下对比改动前后的指标。无法实测时，在 PR 中说明限制，区分预期收益与实测结果。
- 只改文档时核对路径、命令和链接。交付前用 `git status --short` 和 `git diff --check` 检查变更，单独检查新增文件。说明实际执行的验证、跳过项和限制。
- 正式文档和历史记录放在 [docs](docs/README.md)。测试日志留在本机，截图只保留文档需要且已核对可公开的文件。检查文档链接时确认目标已纳入 Git。
- 片源配置、请求头、签名链接、密钥、设备信息和观看记录留在本机。遵循 [.gitignore](.gitignore)，不要强制添加 `.local/`、`outputs/`、构建产物或本地调研资料。测试优先使用合成样片和独立模拟器。

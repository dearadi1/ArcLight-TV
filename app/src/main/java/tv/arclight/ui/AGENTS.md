# TV 界面与遥控器

## 按键与焦点

- 顺着 `MainActivity.kt` 的 `TheaterScreen`、`Navigation.kt` 和页面自身的按键处理查事件。进入页面、弹层取消和逐层返回都要有可见焦点。转场中的旧页面用 `LocalFront` 区分，避免抢焦点。纯图标按钮保留读屏名称。
- 五个主页面通过 `tabShortcut` 和 `OnJumpToTop` 处理菜单键或长按上键。回顶并聚焦当前标签时保留筛选、搜索结果和下载文件夹，不要重新打开页面。播放页的菜单键由播放器消费。
- `CardMenu.kt` 长按确定后焦点留在原卡片。重复事件和本次抬键都不能执行菜单项。退出和整夹删除确认默认选“取消”，切后台时收起未确认的操作。
- `PlayerPage.kt` 分开管理播放暂停和控制栏显隐。完整栏左右移焦，隐藏后用 `SeekPreview` 在匹配的抬键提交一次定位。系统返回键先取消预定位或收起控件，再处理两次返回退出。点按完整栏左侧的退出按钮或聚焦后按确定，直接返回进入播放前的页面。

## 图片、预览与动效

- `BackdropRequest.kt` 区分仍在查图和确认无图。首页保留上一张背景直到新图解码完成，避免放大卡片封面。详情页可用片源海报兜底。动画遵循 `LocalMotion`。
- `HomePreload.kt` 和 `DetailVideo.kt` 只在页面位于前台且生命周期为 `RESUMED` 时运行。移动焦点或刷新下载百分比不应重建预览。改开场动画时检查 `LaunchTimeline.kt` 的慢帧处理和跳过手势，避免同一次按键点开影片。

单测按功能选 `TabShortcutTest`、`HomeExitTest`、`LaunchAndPlayerTest`、`BackdropRequestTest`、`PreviewPlacementTest`。涉及真实焦点或按键时，再用 `androidTest` 下的对应 UI 用例验证短按、长按、松手和返回路径。

改首页卡片间距、滚动或焦点顺序时，运行 `HomeShelfInstrumentedTest`。减少动态效果时同一帧可能收到多次方向键，跨越片单可见边界也要逐张移动。

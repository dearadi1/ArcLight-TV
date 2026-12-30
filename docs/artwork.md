# 弧光图形与背景

## 首页退出确认

[退出确认卡](evidence/home-default.png)沿用弧光字标中的图形。卡面最宽 374 dp，顶端是蓝色柔光，两个圆角按钮等宽。遥控器打开时默认选中左侧的“取消”，白色按钮表示当前焦点。触屏打开时两个按钮都没有预选高光。有已看完的下载待清理时，[右侧按钮](evidence/home-warning.png)使用暖色文字、垃圾桶图标和“退出并删除”字样。

[HomeExit.kt](../app/src/main/java/tv/arclight/ui/HomeExit.kt) 保留焦点所在的首页，叠加向边缘加深的遮罩。Android 12 及以上的常规设备还会虚化首页。卡片用 240 毫秒从下方 14 dp 处淡入，尺寸从 94% 变为 100%。取消时用 135 毫秒淡出。开启“减少动态效果”时直接显示或收起。

## 启动与浏览

系统启动画面和应用内的静态 Logo 共用[弧光字标](../app/src/main/res/drawable/wordmark.xml)。读取设置后，应用等待片库、下载索引和榜单的首次本地快照，最多等 2 秒。空快照也算就绪。首页在静态字标后完成首次排版和绘制，[Navigation.kt](../app/src/main/java/tv/arclight/ui/Navigation.kt) 测量顶栏落点。联网刷新、封面和背景图不参与等待。首页开始排版后，若前台窗口连续 2 秒仍无法取得落点或飞行贴图，直接显示首页。

窗口取得焦点、落点和贴图就绪后，[LaunchArtwork.kt](../app/src/main/java/tv/arclight/ui/LaunchArtwork.kt) 从头播放约 2.02 秒的动画。静态字标用 0.12 秒过渡到星光，随后用 0.9 秒依次点亮光束、弧线、文字与星芒。在中央停留 0.18 秒后，字标用 0.82 秒缩小并移向左上角。位移开始 0.164 秒后，首页和背景用剩余 0.656 秒渐显。字标抵达左上角时，首页完全显示并交由顶栏绘制字标。系统动画倍率大于零时保留这个节奏。完全禁用系统动画或启用弧光的“减少动态效果”时跳过开场。

[LaunchTimeline.kt](../app/src/main/java/tv/arclight/ui/LaunchTimeline.kt) 使用五次平滑曲线，起点和终点的速度、加速度都为 0。每帧最多推进 34 毫秒，窗口失焦时停止计时。首页排布、慢帧和设备合成都可能延长实测时间。

起步和落位时直接绘制字标的矢量路径。飞行时以实际位移方向为轴，速度达到峰值时沿轴拉伸 32%，垂直于轴的方向压缩 16%。移动中的字标复用一张透明贴图，按瞬时速度估算 19 毫秒内的位移，向后叠加最多 18 个逐渐变淡的采样。拖影和形变在落位前收回。该效果只绘制字标，首页和顶栏不参与模糊。

榜单从启动时开始读取。开场期间优先准备当前行的最多 8 张卡片，落位后同一队列继续准备其他卡片和附近的高清背景。动画不等待网络图片。字标和首页共用同一条时间线，首页明暗按平滑曲线变化。慢帧时位移和渐显同时放慢，交接后即释放临时合成图层。

搜索框、搜索热榜与下载文件夹共用半透明底色和边缘反光。普通底色不透明度为 156/255，搜索框和热榜聚焦时底色不透明度为 84%，保留白色焦点框。卡片内文字与评分单独绘制。查找高清背景时区分片名与末尾括号内的发行年份，原封面、展示标题与播放标识保持独立。

暂停画面保留视频原帧。中央的半透明圆形直径为 62 dp，底部进度条高 2 dp，距底边 7 dp，右上角显示时钟。打开播放详情时隐藏中央图标和底部细线，收起后恢复原来位置。[PlayerControls.kt](../app/src/main/java/tv/arclight/ui/PlayerControls.kt) 中的简略进度和完整时间条读取同一份播放位置。

首页的“弧光”两个字逐笔绘制成矢量轮廓。“弧”字的弓部用斜切收笔，右侧撇捺顺着图形中的弧线展开。“光”字以一条上扬的长横连起下方两笔，右上角的一点收成四角星芒。字标在首页的显示区域为 97 × 32 dp。电视横幅使用同一组轮廓，方形启动图标沿用光束图形。

详情页的预览直接把解码后的视频纹理送入 OpenGL ES。横屏给左侧文字留出暗部，竖屏将画面放在顶部按钮和片名之间，左右居中，上下渐隐。视频保持原比例，中心区域只采样一次。常规设备的预览合成层最宽 1280 像素，优先选择不超过 720p 的视频轨道。低内存设备最宽 854 像素，优先选择不超过 480p 的轨道。全屏播放保持原有的画质选项。

[弧光标志](arc-light.svg)使用白色弧线与蓝色光束。应用内使用矢量字标 `wordmark.xml`。桌面图标和 16∶9 电视横幅由 [LauncherArtwork.java](../tools/LauncherArtwork.java) 绘制，运行 `java -Djava.awt.headless=true tools/LauncherArtwork.java` 可以重新生成五档分辨率的 `arc_icon.png` 和 `arc_banner.png`。应用和启动 Activity 都指定了图标、横幅与名称。参见 [Android TV 图标规范](https://developer.android.com/design/ui/tv/guides/system/tv-app-icon-guidelines)。

海报和剧照在使用时从[猫眼](https://www.maoyan.com/)或已启用的片源加载。远端图片不随 APK 分发。画面接入和缓存策略见 [README](../README.md)。支持的图片服务使用 [imageMogr2 等比缩小](https://cloud.tencent.com/document/product/436/121486)，高清请求按当前显示模式生成。验证目录中的截图用于展示界面，不构成对影片图片的授权。

兜底影院背景由内置 imagegen 的文本生图模式生成。应用包含[影院宽图](../app/src/main/res/drawable-nodpi/topic_cinema.webp)与[缩略图](../app/src/main/res/drawable-nodpi/thumb_cinema.webp)。原图的完整提示词见[影院背景的生成提示词](#影院背景的生成提示词)。

## 按窗口比例选择构图

旋转、分屏或改变窗口大小时，应用按当前窗口的宽高比选择构图。长竖屏小于 0.68，平板和近方屏从 0.68 到小于 1.5，宽屏从 1.5 到小于 2，超宽屏从 2 起。每个主题只保存一个选择，换屏时仍是同一场景。自选图片使用原图等比居中裁切。

| 主题 | 长竖屏 | 平板和近方屏 | 宽屏原图 | 超宽屏 |
| --- | --- | --- | --- | --- |
| 放映厅 | [tall](../app/src/main/res/drawable-nodpi/topic_cinema_tall.webp) | [tablet](../app/src/main/res/drawable-nodpi/topic_cinema_tablet.webp) | [wide](../app/src/main/res/drawable-nodpi/topic_cinema.webp) | [scope](../app/src/main/res/drawable-nodpi/topic_cinema_scope.webp) |
| 星际晨光 | [tall](../app/src/main/res/drawable-nodpi/topic_orbit_tall.webp) | [tablet](../app/src/main/res/drawable-nodpi/topic_orbit_tablet.webp) | [wide](../app/src/main/res/drawable-nodpi/topic_orbit.webp) | [scope](../app/src/main/res/drawable-nodpi/topic_orbit_scope.webp) |
| 林间列车 | [tall](../app/src/main/res/drawable-nodpi/topic_forest_tall.webp) | [tablet](../app/src/main/res/drawable-nodpi/topic_forest_tablet.webp) | [wide](../app/src/main/res/drawable-nodpi/topic_forest.webp) | [scope](../app/src/main/res/drawable-nodpi/topic_forest_scope.webp) |
| 山间云海 | [tall](../app/src/main/res/drawable-nodpi/topic_dawn_tall.webp) | [tablet](../app/src/main/res/drawable-nodpi/topic_dawn_tablet.webp) | [wide](../app/src/main/res/drawable-nodpi/topic_dawn.webp) | [scope](../app/src/main/res/drawable-nodpi/topic_dawn_scope.webp) |
| 雨夜窗边 | [tall](../app/src/main/res/drawable-nodpi/topic_rain_tall.webp) | [tablet](../app/src/main/res/drawable-nodpi/topic_rain_tablet.webp) | [wide](../app/src/main/res/drawable-nodpi/topic_rain.webp) | [scope](../app/src/main/res/drawable-nodpi/topic_rain_scope.webp) |

对应的小图在同一目录，文件名将 `topic_` 换为 `thumb_`。先显示同构图小图，再异步解码当前窗口所需的大图。手机导航栏的明暗渐变延伸到屏幕边缘，字标、时钟和操作按钮单独避开摄像头和系统栏。

### 新增背景的生成提示词

用内置 imagegen 将每个主题的宽屏原图作为参考，分别重新构图。每次输入由一个画幅段落、一个场景段落和通用约束组成，依次用换行连接。生成后转为 WebP，并为每张新图制作长边 320 像素的缩略图。

#### 画幅

**tall**

Create a new TALL PORTRAIT 9:20 phone wallpaper, ideally 960 by 2112. Recompose this photograph vertically, opening up the ceiling, sky or foreground as appropriate so the scene feels deliberately photographed vertically. Put the focal point at 64% from the left and 27% down the canvas. Keep it within the upper third with breathing space from all edges. Keep the top 10% subtly shaded for a wordmark and the lower half richly detailed but naturally falling into dark, quiet shadows for a mobile film catalog overlay.

**tablet**

Create a new near-SQUARE 1:1 photograph for both vertical and horizontal tablet windows with a centered crop to either 3:4 or 4:3. Put the focal point at 66% across, 34% from the top, well inside a central crop with generous headroom and footroom. Keep the left third and the lower third naturally dark and uncluttered for an interface to be added later.

**scope**

Create a new cinematic ULTRAWIDE panorama, 21:9 landscape, ideally 2240 by 960 pixels. Extend this scene to the left with naturally darker, quieter space that echoes its atmosphere. Place the focal point at 74% across and 35% from the top. Retain the large subject on the right, visible and balanced within the middle vertical band, leaving the lower third naturally shaded. All details at natural proportions.

#### 场景

**放映厅**

An empty grand art deco cinema with dark red velvet chairs, warm wall sconces, gold trim, and ONE working vintage film projector seen in its projection booth. The glowing projector lens is the focal point. Its softly defined golden light shaft passes from the right toward the left through drifting dust.

**星际晨光**

A magnificent blue planet with a cobalt atmospheric arc and intricate white cloud swirls, rising against silent midnight space with very few stars. The tiny sunrise at the planet's rim is the focal point.

**林间列车**

A single vintage emerald green passenger train with brass trim, two warm headlamps and illuminated windows crossing a mossy old stone viaduct in a misty cedar forest. Its front is the focal point. Mist and layers of deep jade mountains, beautiful light, believable scale and anatomy of the train.

**山间云海**

Huangshan at dawn. The focal point is one elegant windswept pine silhouetted on a granite pinnacle above layers of peach and purple clouds. A small warm apricot sun to its right. Preserve delicate natural light, mist and vast space.

**雨夜窗边**

One realistic fluffy ginger cat sitting on the wooden sill beside a rain-covered window, calm and gazing right at turquoise, pink and amber reflections in the distant city. Its head in profile is the focal point. Dark interior, glistening raindrops, detailed fine fur lit by amber rim light.

#### 通用约束

The attached image is the edit target. Preserve its setting, photographic realism, specific color grade, cinematic lighting, textures and identity. Change framing and scene extent only. Produce ONE full-bleed image without panels, borders, text, graphics, logos, watermarks, characters, people or UI. Avoid stretching, distorted geometry and mirror repetition.

## 影院背景的生成提示词

A single full-bleed 16:9 horizontal cinematic still for the backdrop of a premium TV streaming app. A meticulously art-directed original film photograph, sweeping anamorphic spectacle with tangible materials, luminous highlights, gently rolled off blacks, photochemical color separation, crisp detail, gorgeous believable lighting, restrained fine film grain. This is pure photographic key art, edge to edge, absolutely no text, no type, no writing, no insignia, no symbols or logos, no watermarks, no graphic elements, no UI, no matte bars, no collage. Compose for a widescreen TV: the main subject occupies the RIGHT third at x=71%, its point of interest at y=37%. The left 44% is naturally darker with quiet atmosphere, still real scenery with subtle depth. Preserve the action inside the middle 75% of the height. Keep the bottom edge less important. A landscape photograph, NOT a poster layout.

A magnificent empty vintage movie theater at night photographed from the right front of the seating as if near the screen looking back up to the projection booth. The hero, the bright round illuminated glass of one actual cinema projector, is in the back wall at the upper RIGHT at x=76% y=28%, emitting a well-defined volumetric cone of ethereal pale warm light that fans diagonally forward and towards the center-left, catching fine dust in the air. A few soft golden aisle lights, elegant curving stepped rows of plush burgundy velvet seats sweeping across the lower center and right, a dark navy ceiling, rich deep midnight shadows, near black at the left edge, asymmetric dynamic composition. Deep dark ruby and ink-blue, tactile understated art deco architecture, tasteful nostalgic and sumptuous cinematic feeling, shot on 35mm film, authentic textures and rich contrast. A warm invitation to watch a movie. No visible screen, no people, no letters, no signage, no text.

## 可选默认背景

0.7.5 加入四幅由内置 imagegen 生成的横屏背景，与原来的放映厅一起放在本地。宽图为 1672 × 941 像素，缩略图为 500 × 282 像素。每幅图的两个版本使用相同构图。通过 [Wallpaper.kt](../app/src/main/java/tv/arclight/ui/Wallpaper.kt) 加载所选图，卡片原封面保持独立。背景预览按焦点切换，只有按下确定才写入 DataStore。在线高清剧照根据屏幕分辨率单独获取。

最右侧是“从设备选择”，图标为文件夹。选定后，应用私有目录中的图片副本用于背景和缩略图。选择器取消、验证失败或导入未完成时，保留原有设置。校验细节见 [DeviceWallpaper.kt](../app/src/main/java/tv/arclight/data/DeviceWallpaper.kt)。

四幅图各生成一次。每条提示词由下面的共同段落、一个空行和对应图片的段落组成。

Create a single full-bleed widescreen landscape photograph for the collection of background stills in an elegant living-room TV app. Landscape 16:9. Make it feel like one exquisitely photographed shot in a quiet cinematic feature, tactile fine detail, rich film color, smooth deep shadows and luminous restrained highlights. Asymmetric composition to fit real overlay controls: the main subject belongs on the right at 73% across and 37% down. Reserve the left 42% as naturally dark, quiet, low-contrast negative space with depth. Keep the top 13% softly shaded and the lower quarter subdued. No composite panels. No people, no typography, no signage, no words, no logos or watermarks, no graphics, no UI, no matte bars. Just the beautiful scene.

### 星际晨光

[宽图](../app/src/main/res/drawable-nodpi/topic_orbit.webp) · [缩略图](../app/src/main/res/drawable-nodpi/thumb_orbit.webp)

Orbital dawn. From the black silent upper atmosphere above a magnificent blue planet, looking diagonally across the luminous arc of its horizon. A brilliant but tiny star just emerging behind the cobalt atmospheric rim at the upper right, its thin line of icy light tracing the curvature of the planet down toward the dark lower left. Extremely finely resolved swirls of pearl-white storm clouds over the ocean on the right, deep sapphire shadows. A few very faint individual stars in the upper left. Realistic space photography, truly vast planetary scale, subtle lens glint only. No land maps, spaceships, moons, or exaggerated nebulae.

### 林间列车

[宽图](../app/src/main/res/drawable-nodpi/topic_forest.webp) · [缩略图](../app/src/main/res/drawable-nodpi/thumb_forest.webp)

Forest express. A small and elegant vintage dark emerald-green passenger train, its lacquered brass-trimmed front with two warm incandescent headlamps and softly glowing amber windows clearly visible at the middle right, viewed at a slight three-quarter angle, crossing a stone arch viaduct in a lush forest of towering Japanese cedars. A muted shaft of pale light through high mist near the train. The wooded ravine to the left drops away into velvety teal shadow, distant hills in successive layers of sage and jade behind. A few softly out-of-focus needles at the frame edge. Early blue hour, lush moss, soft light, quiet wonder, slightly telephoto, realistic travel photography. No steam plumes or railway signs.

### 山间云海

[宽图](../app/src/main/res/drawable-nodpi/topic_dawn.webp) · [缩略图](../app/src/main/res/drawable-nodpi/thumb_dawn.webp)

Sea of clouds. Sublime early dawn at the Huangshan granite peaks. A majestic sharply hewn dark mountain spire crowned with one beautifully silhouetted windswept pine, off center toward the right, rising dramatically from a flowing ocean of luminous peach mist. A distinct small deep apricot rising sun to its right at 80% across and 32% down behind thin haze. Successive staggered layers of violet-gray peaks fading into the distance. A deeply shadowed cliff in the foreground at the left. Copper, coral and apricot highlights, plum shadows, the compositional grace of classical Chinese landscape art rendered as a genuine large-format landscape photograph with natural rock and tree texture. No buildings or birds.

### 雨夜窗边

[宽图](../app/src/main/res/drawable-nodpi/topic_rain.webp) · [缩略图](../app/src/main/res/drawable-nodpi/thumb_rain.webp)

Late night café. An intimate cinematic photograph through a rain-speckled window at night. One sharply detailed fluffy ginger cat sits in a relaxed elegant profile on the windowsill on the right, its head at x=75%, y=38%, gazing out at the distant city lights. A narrow edge of warm amber tungsten light traces its fur, bright whiskers in profile. Outside, hundreds of tiny raindrops sparkle like jewels in soft focus and a handful of circular blurred turquoise, muted ruby and deep violet lights reflect off the wet night street. The left side is a quiet rich shadowed indigo interior, the seat below falls into velvety darks. A photographic, calm, cozy, contemplative mood. No legible letters, no signs, no human figures, no objects on the sill other than the cat.

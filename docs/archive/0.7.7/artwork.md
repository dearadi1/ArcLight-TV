# 弧光图形与背景

开场使用启动主题中的星芒和首页字标的同一组矢量路径。[LaunchArtwork.kt](../../../app/src/main/java/me/dearadi/yingjian/ui/LaunchArtwork.kt) 按屏幕大小绘制光束、弧线、字形与星光。字标展开后，单独的图层负责位移和缩放。[Navigation.kt](../../../app/src/main/java/me/dearadi/yingjian/ui/Navigation.kt) 测量顶栏的实际位置。完整的字标从中心移到左上角，到达后再交给顶栏显示，画面中始终只有一个字标。

开场在窗口取得焦点后按帧计时，基准时长为 6.06 秒。系统缩短动画时仍保持这个节奏，系统完全禁用动画或在应用中启用“减少动态效果”时跳过开场。榜单从启动时开始读取，约 1.8 秒后再排布卡片和顶栏。最早在 2.18 秒、顶栏完成测量后开始移动。移动持续约 3.4 秒，最后 10% 的移动时间开始显现首页，落位后再用约 0.48 秒完成淡入。开场期间只为焦点所在行预取最多 8 张卡片的资料，优先使用已缓存的原始封面。落位后，原队列继续准备其他卡片和附近的高清背景，保留已完成的任务。动画不等待网络图片。

[LaunchTimeline.kt](../../../app/src/main/java/me/dearadi/yingjian/ui/LaunchTimeline.kt) 使用同一个进度调整位置和大小，字标上的各个点均沿直线移动。前后各 18% 的时间平滑加减速，中间保持匀速。按最远角点的路程计算每次更新的进度上限，1080p 下四个角点每次更新均不超过 7 像素，其他窗口按短边比例换算。慢帧会延长总时间。实际显示仍受设备合成和刷新状况影响。

移动期间，首页先在临时图层中合成，接近顶栏时再调节透明度，动画结束即释放临时图层。这样可以减少字标移动期间整页的重复绘制。

首页的“弧光”两个字逐笔绘制成矢量轮廓。“弧”字的弓部用斜切收笔，右侧撇捺顺着图形中的弧线展开。“光”字以一条上扬的长横连起下方两笔，右上角的一点收成四角星芒。字标在首页的显示区域为 97 × 32 dp。电视横幅使用同一组轮廓，方形启动图标沿用光束图形。

详情页的预览直接把解码后的视频纹理送入 OpenGL ES。按原比例排布画面，窄画幅向右侧留白区居中，超宽画幅从中心裁切。片名附近、四周和选集上沿采用逐渐加宽的采样范围，中心区域只采样一次。视频合成层宽度最多为 1280 像素，预览优先选用不超过 720p 的视频轨道。此限制仅用于内嵌预览，设备分辨率仍决定海报请求尺寸。

[弧光标志](../../arc-light.svg)使用白色弧线与蓝色光束。应用内使用矢量字标 `wordmark.xml`。桌面图标和 16∶9 电视横幅由 [LauncherArtwork.java](../../../tools/LauncherArtwork.java) 绘制，运行 `java -Djava.awt.headless=true tools/LauncherArtwork.java` 可以重新生成五档分辨率的 `arc_icon.png` 和 `arc_banner.png`。应用和启动 Activity 都指定了图标、横幅与名称。参见 [Android TV 图标规范](https://developer.android.com/design/ui/tv/guides/system/tv-app-icon-guidelines)。

海报和剧照在使用时从[猫眼](https://www.maoyan.com/)或已启用的片源加载。远端图片不随 APK 分发。画面接入和缓存策略见 [README](../../../README.md)。支持的图片服务使用 [imageMogr2 等比缩小](https://cloud.tencent.com/document/product/436/121486)，高清请求按当前显示模式生成。验证目录中的截图用于展示界面，不构成对影片图片的授权。

兜底影院背景由内置 imagegen 的文本生图模式生成。应用包含[影院宽图](../../../app/src/main/res/drawable-nodpi/topic_cinema.webp)与[缩略图](../../../app/src/main/res/drawable-nodpi/thumb_cinema.webp)。下面是生成时的完整提示词。

## 影院背景的生成提示词

A single full-bleed 16:9 horizontal cinematic still for the backdrop of a premium TV streaming app. A meticulously art-directed original film photograph, sweeping anamorphic spectacle with tangible materials, luminous highlights, gently rolled off blacks, photochemical color separation, crisp detail, gorgeous believable lighting, restrained fine film grain. This is pure photographic key art, edge to edge, absolutely no text, no type, no writing, no insignia, no symbols or logos, no watermarks, no graphic elements, no UI, no matte bars, no collage. Compose for a widescreen TV: the main subject occupies the RIGHT third at x=71%, its point of interest at y=37%. The left 44% is naturally darker with quiet atmosphere, still real scenery with subtle depth. Preserve the action inside the middle 75% of the height. Keep the bottom edge less important. A landscape photograph, NOT a poster layout.

A magnificent empty vintage movie theater at night photographed from the right front of the seating as if near the screen looking back up to the projection booth. The hero, the bright round illuminated glass of one actual cinema projector, is in the back wall at the upper RIGHT at x=76% y=28%, emitting a well-defined volumetric cone of ethereal pale warm light that fans diagonally forward and towards the center-left, catching fine dust in the air. A few soft golden aisle lights, elegant curving stepped rows of plush burgundy velvet seats sweeping across the lower center and right, a dark navy ceiling, rich deep midnight shadows, near black at the left edge, asymmetric dynamic composition. Deep dark ruby and ink-blue, tactile understated art deco architecture, tasteful nostalgic and sumptuous cinematic feeling, shot on 35mm film, authentic textures and rich contrast. A warm invitation to watch a movie. No visible screen, no people, no letters, no signage, no text.

## 可选默认背景

0.7.5 加入四幅由内置 imagegen 生成的横屏背景，与原来的放映厅一起放在本地。宽图为 1672 × 941 像素，缩略图为 500 × 282 像素。每幅图的两个版本使用相同构图。通过 [Wallpaper.kt](../../../app/src/main/java/me/dearadi/yingjian/ui/Wallpaper.kt) 加载所选图，卡片原封面保持独立。背景预览按焦点切换，只有按下确定才写入 DataStore。在线高清剧照根据屏幕分辨率单独获取。

四幅图各生成一次。每条提示词由下面的共同段落、一个空行和对应图片的段落组成。

Create a single full-bleed widescreen landscape photograph for the collection of background stills in an elegant living-room TV app. Landscape 16:9. Make it feel like one exquisitely photographed shot in a quiet cinematic feature, tactile fine detail, rich film color, smooth deep shadows and luminous restrained highlights. Asymmetric composition to fit real overlay controls: the main subject belongs on the right at 73% across and 37% down. Reserve the left 42% as naturally dark, quiet, low-contrast negative space with depth. Keep the top 13% softly shaded and the lower quarter subdued. No composite panels. No people, no typography, no signage, no words, no logos or watermarks, no graphics, no UI, no matte bars. Just the beautiful scene.

### 星际晨光

[宽图](../../../app/src/main/res/drawable-nodpi/topic_orbit.webp) · [缩略图](../../../app/src/main/res/drawable-nodpi/thumb_orbit.webp)

Orbital dawn. From the black silent upper atmosphere above a magnificent blue planet, looking diagonally across the luminous arc of its horizon. A brilliant but tiny star just emerging behind the cobalt atmospheric rim at the upper right, its thin line of icy light tracing the curvature of the planet down toward the dark lower left. Extremely finely resolved swirls of pearl-white storm clouds over the ocean on the right, deep sapphire shadows. A few very faint individual stars in the upper left. Realistic space photography, truly vast planetary scale, subtle lens glint only. No land maps, spaceships, moons, or exaggerated nebulae.

### 林间列车

[宽图](../../../app/src/main/res/drawable-nodpi/topic_forest.webp) · [缩略图](../../../app/src/main/res/drawable-nodpi/thumb_forest.webp)

Forest express. A small and elegant vintage dark emerald-green passenger train, its lacquered brass-trimmed front with two warm incandescent headlamps and softly glowing amber windows clearly visible at the middle right, viewed at a slight three-quarter angle, crossing a stone arch viaduct in a lush forest of towering Japanese cedars. A muted shaft of pale light through high mist near the train. The wooded ravine to the left drops away into velvety teal shadow, distant hills in successive layers of sage and jade behind. A few softly out-of-focus needles at the frame edge. Early blue hour, lush moss, soft light, quiet wonder, slightly telephoto, realistic travel photography. No steam plumes or railway signs.

### 山间云海

[宽图](../../../app/src/main/res/drawable-nodpi/topic_dawn.webp) · [缩略图](../../../app/src/main/res/drawable-nodpi/thumb_dawn.webp)

Sea of clouds. Sublime early dawn at the Huangshan granite peaks. A majestic sharply hewn dark mountain spire crowned with one beautifully silhouetted windswept pine, off center toward the right, rising dramatically from a flowing ocean of luminous peach mist. A distinct small deep apricot rising sun to its right at 80% across and 32% down behind thin haze. Successive staggered layers of violet-gray peaks fading into the distance. A deeply shadowed cliff in the foreground at the left. Copper, coral and apricot highlights, plum shadows, the compositional grace of classical Chinese landscape art rendered as a genuine large-format landscape photograph with natural rock and tree texture. No buildings or birds.

### 雨夜窗边

[宽图](../../../app/src/main/res/drawable-nodpi/topic_rain.webp) · [缩略图](../../../app/src/main/res/drawable-nodpi/thumb_rain.webp)

Late night café. An intimate cinematic photograph through a rain-speckled window at night. One sharply detailed fluffy ginger cat sits in a relaxed elegant profile on the windowsill on the right, its head at x=75%, y=38%, gazing out at the distant city lights. A narrow edge of warm amber tungsten light traces its fur, bright whiskers in profile. Outside, hundreds of tiny raindrops sparkle like jewels in soft focus and a handful of circular blurred turquoise, muted ruby and deep violet lights reflect off the wet night street. The left side is a quiet rich shadowed indigo interior, the seat below falls into velvety darks. A photographic, calm, cozy, contemplative mood. No legible letters, no signs, no human figures, no objects on the sill other than the cat.

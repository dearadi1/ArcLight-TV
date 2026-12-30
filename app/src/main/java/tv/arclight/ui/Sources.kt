package tv.arclight.ui

import android.content.ActivityNotFoundException
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tv.arclight.BuildConfig
import tv.arclight.Theater
import tv.arclight.data.Preview
import tv.arclight.data.Settings
import tv.arclight.data.Site
import tv.arclight.data.Wallpaper
import tv.arclight.data.webUrl

@Composable
fun EntryField(
    value: String, hint: String, change: (String) -> Unit, modifier: Modifier = Modifier,
    link: Boolean = false, submit: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val manager = LocalFocusManager.current
    val shape = Pill
    val field = if (link && focused) OnLight else Ink
    val face = when {
        link -> Modifier.background(if (focused) Ink else Color(0xFF292B32), shape)
            .border(1.dp, if (focused) Ink else Ink.copy(.15f), shape)
        focused -> Modifier.background(GlassCardFocus.copy(alpha = .84f), shape).border(2.2.dp, Ink, shape)
        else -> Modifier.glass(24.dp, GlassCardFill, .8f)
    }
    val max = if (link) 4096 else 100
    // Hardware events can arrive in a burst before the parent has recomposed.
    var physicalText by remember(value) { mutableStateOf(value) }
    fun physicalInput(input: String) {
        physicalText = input.take(max)
        change(physicalText)
    }
    val hub = LocalRemote.current
    val receive by rememberUpdatedState { text: String ->
        keyboard?.hide()
        editing = false
        physicalInput(text)
    }
    if (hub != null && focused && LocalFront.current) DisposableEffect(hub) {
        val writer: (String) -> Unit = { receive(it) }
        hub.input = writer
        onDispose { if (hub.input === writer) hub.input = null }
    }
    // Some TV keyboards start voice capture as soon as a writable field gains focus.
    // Keep D-pad navigation separate from editing and still allow a physical keyboard.
    LaunchedEffect(editing) {
        if (editing) {
            withFrameNanos { }
            keyboard?.show()
        }
    }
    val touches = remember { MutableInteractionSource() }
    LaunchedEffect(touches) {
        touches.interactions.collect { interaction ->
            if (interaction is PressInteraction.Release) {
                editing = true
                withFrameNanos { }
                keyboard?.show()
            }
        }
    }
    BasicTextField(value, { change(it.take(max)) },
        modifier.height(47.dp).onFocusChanged {
            focused = it.isFocused
            if (!focused) editing = false
        }
            .onPreviewKeyEvent {
                val direction = when (it.key) {
                    Key.DirectionRight -> FocusDirection.Right
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    else -> null
                }
                if (direction != null && it.type == KeyEventType.KeyDown) {
                    keyboard?.hide()
                    editing = false
                    manager.moveFocus(direction)
                } else if (it.key == Key.DirectionCenter || it.key == Key.Enter || it.key == Key.NumPadEnter) {
                    if (it.type == KeyEventType.KeyUp) {
                        if (editing) keyboard?.show() else editing = true
                    }
                    true
                } else if (!editing && it.type == KeyEventType.KeyDown) {
                    val code = it.nativeKeyEvent.unicodeChar
                    when {
                        it.key == Key.Backspace -> { physicalInput(physicalText.dropLast(1)); true }
                        code > 0 && !Character.isISOControl(code) && Character.isValidCodePoint(code) -> {
                            physicalInput(physicalText + String(Character.toChars(code))); true
                        }
                        else -> false
                    }
                } else false
            }.then(face),
        interactionSource = touches,
        readOnly = !editing,
        textStyle = TextStyle(color = field, fontSize = 17.sp), singleLine = true,
        cursorBrush = SolidColor(field),
        keyboardOptions = KeyboardOptions(
            showKeyboardOnFocus = false,
            keyboardType = if (link) KeyboardType.Uri else KeyboardType.Text,
            imeAction = if (link) ImeAction.Done else ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = { keyboard?.hide(); editing = false; submit() },
            onDone = { keyboard?.hide(); editing = false; submit() }),
        decorationBox = { input ->
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Symbol(if (link) Mark.SITES else Mark.SEARCH, if (focused) field else Secondary, 19.dp)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Label(hint, size = 16, color = if (link && focused) Color(0xFF5F6065) else Secondary)
                    input()
                }
            }
        })
}

@Composable
fun Sources(vm: Theater, settings: Settings) {
    val layout = LocalLayout.current
    val preview = vm.preview
    var mode by remember { mutableStateOf("") }
    var staged by remember { mutableStateOf(BuildConfig.DEBUG && vm.staged.isFile) }
    val onFile: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) vm.previewFile(uri)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onFile)
    val fileManager = rememberLauncherForActivityResult(ActivityResultContracts.GetContent(), onFile)
    fun chooseFile() {
        try { picker.launch(arrayOf("*/*")) }
        catch (_: ActivityNotFoundException) {
            try { fileManager.launch("*/*") }
            catch (_: ActivityNotFoundException) { vm.notify("系统没有文件选择器，请从地址导入或使用手机遥控") }
        }
    }
    val onImage: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) {
            mode = ""
            vm.importWallpaper(uri)
        }
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onImage)
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent(), onImage)
    fun chooseImage() {
        try { photo.launch(arrayOf("image/*")) }
        catch (_: ActivityNotFoundException) {
            try { gallery.launch("image/*") }
            catch (_: ActivityNotFoundException) {
                mode = ""
                vm.notify("此设备没有可用的图片选择器")
            }
        }
    }
    // 对话框由系统恢复焦点，避免关闭播放偏好或关于窗口后又跳回顶部。
    val first = rememberInitialFocus(preview == null, mode == "link" || mode == "plain" || mode == "clear")
    val options = rememberScrollState()
    val sites = rememberLazyListState()
    OnJumpToTop {
        sites.requestScrollToItem(0)
        options.scrollTo(0)
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("片源与设置", size = 25, bold = true, modifier = Modifier.weight(1f))
                if (!layout.headerQr) {
                    if (vm.app.online) {
                        RemoteQrAction(vm.remote)
                        Spacer(Modifier.width(8.dp))
                    }
                    QueueAction(vm)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("从文件导入", mark = Mark.FOLDER, modifier = Modifier.weight(1f).upToTabs().focusAt(first, !staged),
                    primary = true, small = true, keepLabel = true, onClick = ::chooseFile)
                Action("从地址导入", mark = Mark.LINK, modifier = Modifier.weight(1f).upToTabs(), small = true, keepLabel = true) { mode = "link" }
            }
            if (staged) {
                Action("预览本机传入的文件", mark = Mark.FOLDER, modifier = Modifier.fillMaxWidth().focusRequester(first), small = true,
                    keepLabel = layout.compact) {
                    vm.previewFile()
                    staged = false
                }
            }
            if (settings.sites.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("导出片源", mark = Mark.EXPORT, modifier = Modifier.weight(1f), small = true, keepLabel = true,
                        onClick = vm::prepareSiteExport)
                    Action("清除片源", mark = Mark.TRASH, modifier = Modifier.weight(1f), small = true, caution = true, keepLabel = true) { mode = "clear" }
                }
            }
            Spacer(Modifier.height(1.dp))
            SettingRow("自动换源", settings.automatic) { vm.autoSwitch(!settings.automatic) }
            TrackSetting(settings.tracks) { mode = "tracks" }
            SettingRow("允许 HTTP 明文访问", settings.allowHttp) {
                if (settings.allowHttp) vm.allowPlain(false) else mode = "plain"
            }
            SettingRow("减少动态效果", settings.reducedMotion) { vm.reduceMotion(!settings.reducedMotion) }
            if (vm.app.online) LocalNetworkSettings(vm, settings.phoneRemote)
            WallpaperSetting(settings.wallpaper) { mode = "wallpaper" }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Action("声画测试", mark = Mark.SCREEN, small = true, keepLabel = layout.compact) { vm.sample() }
                Action("关于弧光", mark = Mark.INFO, small = true, keepLabel = true) { mode = "about" }
            }
        }
    }
    val heading: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("我的片源", size = 20, bold = true, modifier = Modifier.weight(1f))
            if (settings.active.size < settings.sites.size) Label("启用 ${settings.active.size} / ${settings.sites.size}", size = 14,
                color = Secondary)
        }
    }
    val empty: @Composable () -> Unit = {
        Box(if (layout.narrow) Modifier.fillMaxWidth().height(135.dp) else Modifier.fillMaxSize(), Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Symbol(Mark.FOLDER, Muted, 42.dp)
                Label("还没有导入片源", size = 18, bold = true)
            }
        }
    }
    fun androidx.compose.foundation.lazy.LazyListScope.sourceRows() {
        items(settings.sites, key = { it.key }) { site ->
            val blocked = !site.api.isHttps && !settings.allowHttp
            SourceSwitch(site, blocked) {
                if (blocked) mode = "plain" else vm.toggle(site)
            }
        }
    }
    if (layout.narrow) {
        LazyColumn(Modifier.fillMaxSize(), state = sites, contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { controls(Modifier.fillMaxWidth()) }
            item { heading() }
            if (settings.sites.isEmpty()) item { empty() } else sourceRows()
        }
    } else {
        Row(Modifier.fillMaxSize().padding(bottom = if (layout.short) 10.dp else 29.dp),
            horizontalArrangement = Arrangement.spacedBy(if (layout.compact) 14.dp else 25.dp)) {
            controls(Modifier.width(if (layout.compact) 300.dp else 345.dp).verticalScroll(options))
            Column(Modifier.weight(1f).fillMaxHeight().padding(4.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                heading()
                if (settings.sites.isEmpty()) empty()
                else LazyColumn(Modifier.weight(1f), state = sites, contentPadding = PaddingValues(4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) { sourceRows() }
            }
        }
    }
    val close = { mode = "" }
    when (mode) {
        "wallpaper" -> WallpaperPicker(settings, close, vm::deleteWallpaper) { chosen, file ->
            if (chosen == Wallpaper.DEVICE && file.isEmpty()) chooseImage()
            else {
                if (chosen != settings.wallpaper || file != settings.wallpaperFile) vm.wallpaper(chosen, file)
                close()
            }
        }
        "tracks" -> TrackPicker(settings.tracks, close) { vm.setTracks(it) }
        "link" -> ImportLink(vm, close)
        "plain" -> Confirm("允许 HTTP 明文访问？", "未加密的请求、片名、视频和请求头可能被查看或修改。只对可信网络和配置启用。", "允许访问", close) { vm.allowPlain(true) }
        "clear" -> Confirm("清除片源？", "将移除本机所有片源和上次导入的备份。收藏、观看记录和下载会保留。需要备份时，请先导出片源。", "清除片源", close) { vm.forgetSites() }
        "update" -> {
            val release = vm.releases.ready
            if (release == null) LaunchedEffect(Unit) { mode = "about" }
            else UpdateSheet(vm.releases, release) {
                vm.releases.dismiss(release)
                mode = "about"
            }
        }
        "about" -> Sheet("弧光  ·  ${BuildConfig.VERSION_NAME}", close) {
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Label("电视、投影、平板与手机点播播放器", size = 16, color = Accent, lines = 2)
                if (vm.app.online) AboutUpdates(vm.releases) { mode = "update" }
                Column(Modifier.fillMaxWidth().glass(12.dp, GlassCardFill).padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Label("联系作者", size = 13, color = Secondary)
                    Label("dearadi134679@gmail.com", size = 16, bold = true, lines = 2)
                }
                Label("榜单和评分来自豆瓣电影。弧光会用选中的片名向猫眼查找高清图片。播放地址和进度不会随查图请求发送。", size = 15, color = Secondary, lines = 6)
                Label("使用 AndroidX Media3、Compose for TV、Room、DataStore、OkHttp 和 Coil。仅播放或保存你有权使用的内容。配置、收藏和下载保存在这台设备。", size = 15,
                    color = Secondary, lines = 8)
            }
            Action("开源许可", mark = Mark.LIST, modifier = if (!vm.app.online) Modifier.focusRequester(rememberInitialFocus()) else Modifier,
                keepLabel = true) { mode = "license" }
        }
        "license" -> LicenseSheet(close)
    }
    if (preview != null) PreviewSheet(vm, preview)
    vm.siteExport?.let { SiteExportSheet(vm, it) }
}

private fun Modifier.switchDrag(on: Boolean, toggle: () -> Unit) = pointerInput(on) {
    var distance = 0f
    detectHorizontalDragGestures(
        onDragStart = { distance = 0f },
        onDragEnd = { if (kotlin.math.abs(distance) > 3.dp.toPx() && (distance > 0) != on) toggle() },
    ) { _, delta -> distance += delta }
}

@Composable
private fun SwitchThumb(on: Boolean) {
    val motion = LocalMotion.current
    val offset = animateFloatAsState(if (on) 1f else 0f, if (motion) spring(.77f, 580f) else snap(), label = "switch")
    val color by animateColorAsState(if (on) Color(0xFF38B869) else Color(0xFF5B5D65),
        if (motion) tween(170) else snap(), label = "switch color")
    Box(Modifier.size(36.dp, 21.dp).background(color, Pill).padding(2.dp)) {
        Box(Modifier.size(17.dp).graphicsLayer { translationX = offset.value * 15.dp.toPx() }.background(Color.White, Pill))
    }
}

@Composable
internal fun SettingTile(modifier: Modifier, click: () -> Unit, content: @Composable () -> Unit) {
    Tile(modifier.fillMaxWidth(), 13.dp, GlassCardFill, GlassCardFocus, zoom = 1.025f,
        reflective = true, click = click) { content() }
}

@Composable
internal fun SettingRow(label: String, on: Boolean, description: String = "", toggle: () -> Unit) {
    val current by rememberUpdatedState(toggle)
    SettingTile(Modifier.switchDrag(on) { current() }.semantics {
        role = Role.Switch
        toggleableState = ToggleableState(on)
        stateDescription = if (on) "开启" else "关闭"
    }, click = toggle) {
        Column(Modifier.fillMaxWidth().padding(15.dp, 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(label, size = 15, color = Ink, bold = true, lines = 2, modifier = Modifier.weight(1f).padding(end = 6.dp))
                SwitchThumb(on)
            }
            if (description.isNotBlank()) {
                Spacer(Modifier.height(5.dp))
                Label(description, size = 12, color = Secondary, lines = 2)
            }
        }
    }
}

@Composable
private fun SourceSwitch(site: Site, blocked: Boolean, toggle: () -> Unit) {
    val on = site.enabled && !blocked
    val status = when {
        blocked -> "已拦截"
        !site.enabled -> "已停用"
        !site.searchable -> "不搜索"
        !site.changeable || !site.quickSearch -> "手动"
        else -> "已启用"
    }
    var focused by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(toggle)
    val shape = RoundedCornerShape(13.dp)
    val frame = if (focused) Modifier.border(2.dp, Ink, shape).background(GlassCardFocus, shape) else Modifier.glass(13.dp)
    Row(Modifier.fillMaxWidth().then(frame)
        .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Label(site.name, size = 15, bold = true)
            Label(site.api.host, size = 12, color = Secondary)
        }
        if (!site.api.isHttps) Chip("HTTP", Warn)
        Label(status, size = 13, color = if (blocked) Warn else if (on) Accent else Secondary)
        // One focus target for a remote. On touch screens, scrolling or tapping the name is harmless.
        Box(Modifier.size(62.dp, 58.dp).onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = site.name; stateDescription = status }
            .switchDrag(on) { current() }
            .toggleable(value = on, role = Role.Switch) { toggle() }, contentAlignment = Alignment.Center) {
            SwitchThumb(on)
        }
    }
}

@Composable
private fun ImportLink(vm: Theater, close: () -> Unit) {
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var plain by remember { mutableStateOf(false) }
    val preview = {
        close()
        vm.previewLink(link.trim(), plain)
    }
    val previewLocal = rememberLocalNetworkAction(preview)
    val fetch = {
        val url = webUrl(link)
        when {
            url == null -> error = "请输入完整的 http 或 https 地址"
            !url.isHttps && !plain -> error = "明文地址需要先允许本次 HTTP 请求"
            vm.app.online && isLocalNetworkHost(url.host) -> previewLocal()
            else -> preview()
        }
    }
    Sheet("从地址导入", close, 610.dp) {
        EntryField(link, "https://", { link = it; error = "" }, Modifier.fillMaxWidth().focusRequester(rememberInitialFocus()), true, fetch)
        Label(error.ifBlank { "仅从可信地址读取 JSON。明文传输可能泄露配置。" }, size = 14, color = if (error.isBlank()) Secondary else Warn, lines = 2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Action("读取并预览", mark = Mark.ARROW, primary = true, keepLabel = LocalLayout.current.compact, onClick = fetch)
            Action(if (plain) "已允许本次 HTTP" else "允许本次 HTTP", chosen = plain) { plain = !plain }
        }
    }
}

@Composable
private fun SourceInfo(site: Site) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(site.name, size = 15, bold = true)
            Label(site.api.host, size = 12, color = Muted)
        }
        if (!site.enabled) Chip("已停用", Secondary)
        if (!site.api.isHttps) Chip("HTTP", Warn)
    }
}

@Composable
private fun PreviewSheet(vm: Theater, preview: Preview) {
    Sheet("导入预览", { vm.back() }, 630.dp) {
        Label(listOfNotNull("导入将替换当前片源", if (preview.duplicate > 0) "去重 ${preview.duplicate} 项" else null,
            if (preview.ignored > 0) "忽略 ${preview.ignored} 项" else null).joinToString("  ·  "), size = 14, color = Secondary)
        if (preview.plainCount > 0) {
            Label("含 ${preview.plainCount} 个 HTTP 接口。导入全部会允许明文访问，请求和内容可能被查看或修改。", size = 14, color = Warn, lines = 2)
        }
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(4.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(preview.sites, key = { it.key }) { site ->
                Tile(Modifier.fillMaxWidth(), 13.dp, GlassCardFill, GlassCardFocus, zoom = 1.01f,
                    reflective = true, click = {}) { SourceInfo(site) }
            }
        }
        val first = rememberInitialFocus()
        val secure = preview.sites.size - preview.plainCount
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (secure > 0) Action(if (preview.plainCount > 0) "仅导入 HTTPS（$secure）" else "确认导入（$secure）",
                modifier = Modifier.focusRequester(first), primary = true) { vm.applyPreview(false) }
            if (preview.plainCount > 0) Action("导入全部（${preview.sites.size}）", caution = true) { vm.applyPreview(true) }
            Action("取消", modifier = Modifier.focusAt(first, secure == 0)) { vm.back() }
        }
    }
}

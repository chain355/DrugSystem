package com.example.ticketocr.ui.camera

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ticketocr.scan.BarcodeDecoder
import com.example.ticketocr.R
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.ScanMode
import com.example.ticketocr.model.AppModel
import com.example.ticketocr.model.ModelStore
import com.example.ticketocr.ui.components.AppLargeTopBar
import com.example.ticketocr.ui.components.ModelDownloadDialog
import com.example.ticketocr.ui.components.CloudCredentialDialog
import com.example.ticketocr.ui.components.GlassCircleButton
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.components.rememberPageBlur
import com.example.ticketocr.ui.debug.ReportScreen
import com.example.ticketocr.ui.gallery.GalleryActivity
import com.example.ticketocr.ui.history.HistoryScreen
import com.example.ticketocr.ui.history.Filter
import com.example.ticketocr.ui.settings.SettingsScreen
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.CrashReport
import com.example.ticketocr.util.LogExporter
import com.example.ticketocr.util.PermissionUtil
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.LoadingDialog
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.Scaffold
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var pendingMode by mutableStateOf(ScanMode.TICKET)

    /** 快捷方式直达待拍模式；权限授权完成后据此拉起系统相机。 */
    // 冷启动未配置腾讯云密钥时弹出录入框；保存后本次即启用云端优先。
    private var showCloudDialog by mutableStateOf(false)

    /** 首次使用扫描功能时才请求云端模型信息；保存后继续这次扫描。 */
    private var pendingCloudMode by mutableStateOf<ScanMode?>(null)

    /** 扫描类功能缺少本地模型时弹出确认下载弹窗；下载完成后继续原操作。 */
    private var modelDialogMissing by mutableStateOf<List<AppModel>>(emptyList())
    private var pendingModelAction by mutableStateOf<(() -> Unit)?>(null)

    /** 销库存半屏面板。 */
    private var showSellSheet by mutableStateOf(false)

    // 首页头图 / 头像自选图的本地缓存路径（持久化到 SP）。
    private var headerPath by mutableStateOf("")
    private var avatarPath by mutableStateOf("")

    private val importSeq = AtomicLong(0)

    /** 内嵌历史页刷新计数：onResume 自增，通知 HistoryScreen 重新拉取仓储。 */
    private var refreshKey by mutableStateOf(0)

    /** 当前是否停留在历史页（供系统返回键先回首页）。 */
    private var historyVisible by mutableStateOf(false)

    /** 返回键请求回首页的桥接标记，由 Composable 观察后驱动 Pager 翻页。 */
    private var requestHome by mutableStateOf(false)

    /** 底部导航胶囊是否可见：历史页进入选择/搜索态时由 HistoryScreen 通知隐藏。 */
    private var bottomBarVisible by mutableStateOf(true)

    /** 历史页列表回顶信号：在历史页再次点击「历史记录」胶囊时自增，通知内层列表动画回顶。 */
    private var historyScrollTopSignal by mutableStateOf(0)

    /** 历史页当前分类列表是否已下滚超过阈值：控制底栏左侧回顶钮显隐。 */
    private var canScrollTop by mutableStateOf(false)

    /** 日志导出进行中：显示加载弹窗。 */
    private var exporting by mutableStateOf(false)

    /** 相册多选后正在复制图片并预判模式：立即显示加载状态，避免数秒无反馈。 */
    private var albumImporting by mutableStateOf(false)

    private val pref by lazy { getSharedPreferences("home_pref", MODE_PRIVATE) }

    /** 已生效的字体/深色配置签名：从设置页返回变化时重建，确保即时生效。 */
    private var appliedSettings = ""

    /** 系统相机拍第一张照片：拍完直接进入新版预览页。 */
    private var pendingCapture: File? = null
    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCapture
        if (success && file != null && file.exists() && file.length() > 0) {
            openGallery(pendingMode, listOf(file.absolutePath))
        }
        pendingCapture = null
    }

    /**
     * 底部 FAB / 首页相册多选导入：可能是票据 / 表格，也可能是药盒追溯码照片。
     * 后台用 ZXing 试解一次，任一图片解出 20 位追溯码就按追溯码模式进预览页，否则走票据识别。
     */
    private val pickAlbumLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isEmpty() || albumImporting) return@registerForActivityResult
        albumImporting = true
        lifecycleScope.launch {
            try {
                val paths = withContext(Dispatchers.IO) {
                    uris.mapNotNull { copyUriToCache(it) }.map { it.absolutePath }
                }
                if (paths.isEmpty()) {
                    Toast.makeText(this@MainActivity, "未读取到所选照片", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val mode = withContext(Dispatchers.IO) {
                    val hasTrace = paths.any { path ->
                        runCatching { BarcodeDecoder.decodeFile(path).isNotEmpty() }.getOrDefault(false)
                    }
                    if (hasTrace) ScanMode.BARCODE else ScanMode.TICKET
                }
                openGallery(mode, paths)
            } finally {
                albumImporting = false
            }
        }
    }

    /** 头图自选单图。 */
    private val pickHeaderLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri ?: return@registerForActivityResult
        copyUriToProfile(uri)?.let {
            headerPath = it.absolutePath
            pref.edit().putString(KEY_HEADER, headerPath).apply()
        }
    }

    /** 头像自选单图。 */
    private val pickAvatarLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri ?: return@registerForActivityResult
        copyUriToProfile(uri)?.let {
            avatarPath = it.absolutePath
            pref.edit().putString(KEY_AVATAR, avatarPath).apply()
        }
    }

    /** 全文件访问授权页回调：授权返回后若已通过则直接导出日志。 */
    private val allFilesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (PermissionUtil.hasAllFilesAccess()) exportLogs()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        headerPath = pref.getString(KEY_HEADER, "").orEmpty()
        avatarPath = pref.getString(KEY_AVATAR, "").orEmpty()
        // 兼容旧版本：头图/头像曾存 cacheDir，已被临时清理规则删掉；文件不存在时清掉失效路径，避免空图残留。
        headerPath = headerPath.takeIf { it.isNotBlank() && File(it).exists() }.orEmpty()
        avatarPath = avatarPath.takeIf { it.isNotBlank() && File(it).exists() }.orEmpty()
        pref.edit()
            .putString(KEY_HEADER, headerPath)
            .putString(KEY_AVATAR, avatarPath)
            .apply()

        // 外部应用分享图片直达：复制到缓存后按追溯码预览。
        handleSharedIntent(intent)
        // 桌面快捷方式直达：按 extra_mode 直接拉起系统相机，拍完复用预览-识别链路。
        handleShortcutIntent(intent)

        val crashReport = CrashReport.read(this)

        setContent {
            // 主界面的窗口源复用下方已录制的 navBackdrop，避免在相机预览外再叠整屏录制层。
            AppTheme(menuBackdrop = false) {
                if (crashReport != null) {
                    ReportScreen(
                        report = crashReport,
                        onContinue = {
                            CrashReport.clear(this@MainActivity)
                            recreate()
                        },
                    )
                } else {
                    val app = application as TicketOcrApp
                    val pagerState = rememberPagerState(initialPage = 0) { 3 }
                    // 历史页三分类 Pager 状态提升到外层，供统一手势层直接驱动翻页。
                    val innerPagerState = rememberPagerState(initialPage = 0) { Filter.values().size }
                    val scope = rememberCoroutineScope()
                    LaunchedEffect(pagerState.currentPage) {
                        historyVisible = pagerState.currentPage == 1
                        // 回到首页时复位底栏可见性，避免历史页选择/搜索态隐藏后残留。
                        if (pagerState.currentPage == 0 || pagerState.currentPage == 2) {
                            bottomBarVisible = true
                            canScrollTop = false
                        }
                    }
                    LaunchedEffect(requestHome) {
                        if (requestHome) {
                            pagerState.animateScrollToPage(0)
                            requestHome = false
                        }
                    }

                    // 冷启动停留在首页时，后台预读历史仓储并把各条首图缩略图预取进 Coil 缓存，
                    // 避免首次切入历史页时列表组合与图片解码造成的轻微卡顿。
                    val preloadContext = LocalContext.current
                    LaunchedEffect(Unit) {
                        withContext(Dispatchers.IO) {
                            val loader = Coil.imageLoader(preloadContext)
                            val paths = buildList {
                                app.repository.listAll().forEach { rec ->
                                    rec.imagePaths.firstOrNull()?.let { add(it) }
                                }
                                app.scanRepository.listSessions().forEach { session ->
                                    session.imagePaths.firstOrNull()?.let { add(it) }
                                }
                            }.distinct().take(40)
                            paths.forEach { path ->
                                runCatching {
                                    loader.enqueue(
                                        ImageRequest.Builder(preloadContext)
                                            .data(path)
                                            .size(144, 144)
                                            .build()
                                    )
                                }
                            }
                        }
                    }

                    // 历史页普通态（选择/搜索未拦截）系统返回手势先回首页，而不是退出 App。
                    BackHandler(enabled = historyVisible || pagerState.currentPage == 2) {
                        requestHome = true
                    }

                    // 统一水平手势层：外层、内层 Pager 均关闭内置拖拽，由这一祖先节点按
                    // 「外层当前页 + 内层当前分类 + 滑动方向」分流，避免嵌套双 pointerInput 互相截流。
                    val density = LocalDensity.current
                    val dragThreshold = with(density) { 60.dp.toPx() }
                    var dragDx by remember { mutableStateOf(0f) }
                    // 正文录制层：导航胶囊用真实页面内容做模糊采样，避免出现大黑底。
                    val pageBlur = rememberPageBlur()
                    val navBackdropBg = CouiTheme.colorScheme.background
                    val navBackdrop = com.itos.coui.backdrop.rememberCouiBackdrop(drawSource = {
                        // 冷启动首帧 pageBlur 还没录到内容时，用页面底色兜底，
                        // 不能把空图层交给 COUI 材质，否则玻璃会被渲染成整块黑色。
                        if (pageBlur.ready) drawLayer(pageBlur.layer) else drawRect(navBackdropBg)
                    })
                    // 录制层就绪后重建一次采样节点，确保 COUI 记录到的是真实页面，
                    // 而不是冷启动首帧的空图层。
                    val blurReady = pageBlur.ready
                    var navBackdropEpoch by remember { mutableStateOf(0) }
                    LaunchedEffect(Unit) {
                        // 极少数机型首帧录制层尚未就绪，延迟再挂一次采样节点，
                        // 避免空图层被 COUI 材质缓存成永久的黑块。
                        kotlinx.coroutines.delay(150)
                        navBackdropEpoch += 1
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(bottomBarVisible, pagerState.currentPage, innerPagerState.currentPage) {
                                // 选择 / 搜索态底栏隐藏，不响应翻页手势。
                                if (!bottomBarVisible) return@pointerInput
                                detectHorizontalDragGestures(
                                    onDragStart = { dragDx = 0f },
                                    onHorizontalDrag = { _, amount -> dragDx += amount },
                                    onDragEnd = {
                                        when {
                                            // 右滑
                                            dragDx > dragThreshold -> when (pagerState.currentPage) {
                                                2 -> scope.launch { pagerState.animateScrollToPage(1) }
                                                1 -> if (innerPagerState.currentPage == 0) {
                                                    scope.launch { pagerState.animateScrollToPage(0) }
                                                } else {
                                                    scope.launch {
                                                        innerPagerState.animateScrollToPage(
                                                            (innerPagerState.currentPage - 1).coerceAtLeast(0),
                                                            animationSpec = tween(420, easing = FastOutSlowInEasing),
                                                        )
                                                    }
                                                }
                                            }
                                            // 左滑
                                            dragDx < -dragThreshold -> when (pagerState.currentPage) {
                                                0 -> scope.launch { pagerState.animateScrollToPage(1) }
                                                1 -> scope.launch {
                                                    innerPagerState.animateScrollToPage(
                                                        (innerPagerState.currentPage + 1).coerceAtMost(Filter.values().size - 1),
                                                        animationSpec = tween(420, easing = FastOutSlowInEasing),
                                                    )
                                                }
                                            }
                                        }
                                        dragDx = 0f
                                    },
                                    onDragCancel = { dragDx = 0f },
                                )
                            },
                    ) {
                        // 关键：把 backdrop 挂到一个不显示内容的整屏节点上，COUI 才会真正
                        // 记录采样层；只在 NavigationBar 里传 backdrop 会得到未录制的黑色材质。
                        key(blurReady, navBackdropEpoch) {
                            Box(Modifier.matchParentSize().couiBackdrop(navBackdrop))
                        }
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize().background(CouiTheme.colorScheme.background).capturePageBlur(pageBlur),
                            // 预组合相邻历史页，让其首次 measure/组合在后台完成，切入时不再首帧卡顿。
                            beyondViewportPageCount = 1,
                            // 内置拖拽关闭，水平翻页统一由外层手势层驱动。
                            userScrollEnabled = false,
                        ) { page ->
                            when (page) {
                                0 -> HomeContent(
                                    headerPath = headerPath,
                                    avatarPath = avatarPath,
                                    onPickHeader = { pickHeaderLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    onPickAvatar = { pickAvatarLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    onOpenLibrary = ::openLibrary,
                                    onScanTicket = { requestScan(ScanMode.TICKET) },
                                    onScanTable = { requestScan(ScanMode.TABLE) },
                                    onScanBarcode = { requestScan(ScanMode.BARCODE) },
                                    onOpenStock = {
                                        startActivity(
                                            android.content.Intent(
                                                this@MainActivity,
                                                com.example.ticketocr.prep.PrepActivity::class.java,
                                            ),
                                        )
                                    },
                                    onOpenInventory = {
                                        startActivity(
                                            android.content.Intent(
                                                this@MainActivity,
                                                com.example.ticketocr.ui.inventory.InventoryActivity::class.java,
                                            ),
                                        )
                                        AnimUtil.enterForward(this@MainActivity)
                                    },
                                    onOpenExpiryInventory = {
                                        startActivity(
                                            android.content.Intent(
                                                this@MainActivity,
                                                com.example.ticketocr.ui.inventory.InventoryActivity::class.java,
                                            ).putExtra(
                                                com.example.ticketocr.ui.inventory.InventoryActivity.EXTRA_OPEN_EXPIRY,
                                                true,
                                            ),
                                        )
                                        AnimUtil.enterForward(this@MainActivity)
                                    },
                                    onOpenDictionary = {
                                        startActivity(
                                            android.content.Intent(
                                                this@MainActivity,
                                                com.example.ticketocr.ui.dictionary.DictionaryActivity::class.java,
                                            ),
                                        )
                                        AnimUtil.enterForward(this@MainActivity)
                                    },
                                )

                                1 -> HistoryScreen(
                                    app = app,
                                    refreshKey = refreshKey,
                                    scrollToTopSignal = historyScrollTopSignal,
                                    innerPagerState = innerPagerState,
                                    onBarVisibilityChange = { bottomBarVisible = it },
                                    onCanScrollTopChange = { canScrollTop = it },
                                )

                                2 -> ProvideCouiMenuBackdrop(backdrop = navBackdrop) {
                                    SettingsScreen(embedded = true)
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = bottomBarVisible,
                            modifier = Modifier.align(Alignment.BottomCenter),
                            enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 4 },
                            exit = fadeOut(tween(220)) + slideOutVertically(tween(220)) { it / 4 },
                        ) {
                            HomeBottomBar(
                                selectedIndex = pagerState.currentPage,
                                onTabSelect = { idx ->
                                    scope.launch { pagerState.animateScrollToPage(idx) }
                                },
                                showTopButton = historyVisible && canScrollTop,
                                onScrollTop = { historyScrollTopSignal++ },
                                onOpenAlbum = { requestAlbum() },
                                onOpenSell = { showSellSheet = true },
                                onOpenSettings = {
                                    scope.launch { pagerState.animateScrollToPage(2) }
                                },
                                backdrop = navBackdrop,
                            )
                        }
                    }
                    ProvideCouiMenuBackdrop(backdrop = navBackdrop) {
                        com.example.ticketocr.ui.inventory.SellInventorySheet(
                            visible = showSellSheet,
                            onDismiss = { showSellSheet = false },
                        )
                    }
                    if (showCloudDialog) {
                        val store = (application as TicketOcrApp).cloudCredential
                        CloudCredentialDialog(
                            initialId = store.secretId,
                            initialKey = store.secretKey,
                            onSave = { id, key ->
                                store.secretId = id
                                store.secretKey = key
                                showCloudDialog = false
                                Toast.makeText(this, "云端识别已启用", Toast.LENGTH_SHORT).show()
                                pendingCloudMode?.let { startCapture(it) }
                                pendingCloudMode = null
                            },
                            onDismiss = {
                                showCloudDialog = false
                                pendingCloudMode = null
                            },
                        )
                    }
                    if (modelDialogMissing.isNotEmpty()) {
                        ModelDownloadDialog(
                            missing = modelDialogMissing,
                            onDismiss = {
                                modelDialogMissing = emptyList()
                                pendingModelAction = null
                            },
                            onDownloaded = {
                                modelDialogMissing = emptyList()
                                val action = pendingModelAction
                                pendingModelAction = null
                                action?.invoke()
                            },
                        )
                    }
                    if (albumImporting) {
                        val scheme = CouiTheme.colorScheme
                        val dark = scheme.onSurface.luminance() > 0.5f
                        LoadingDialog(
                            visible = true,
                            message = "正在准备识别…",
                            onDismissRequest = {},
                            dark = dark,
                            colors = CouiDialogDefaults.themeColors(dark).copy(dimAmount = 0.35f),
                            material = CouiDialogDefaults.material(dark),
                            backdrop = rememberAppBackdrop(),
                            dismissOnClickOutside = false,
                        )
                    }
                    if (exporting) {
                        val scheme = CouiTheme.colorScheme
                        val dark = scheme.onSurface.luminance() > 0.5f
                        LoadingDialog(
                            visible = true,
                            message = "正在导出日志…",
                            onDismissRequest = {},
                            dark = dark,
                            colors = CouiDialogDefaults.themeColors(dark).copy(dimAmount = 0f),
                            material = CouiDialogDefaults.material(dark),
                            backdrop = rememberAppBackdrop(),
                            dismissOnClickOutside = false,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedIntent(intent)
        handleShortcutIntent(intent)
    }

    /** 扫描类入口：先确认本地离线模型就绪，再检查云端配置，全部完成后继续拍照。 */
    private fun requestScan(mode: ScanMode) {
        val missing = ModelStore.missing(this)
        if (missing.isNotEmpty()) {
            pendingModelAction = { requestScan(mode) }
            modelDialogMissing = missing
            return
        }
        val credential = (application as TicketOcrApp).cloudCredential
        if (!credential.has) {
            pendingCloudMode = mode
            showCloudDialog = true
            return
        }
        startCapture(mode)
    }

    /** 相册多选导入同样属于扫描类入口：缺少本地模型时先弹确认下载，完成后继续选图。 */
    private fun requestAlbum() {
        val missing = ModelStore.missing(this)
        if (missing.isNotEmpty()) {
            pendingModelAction = { requestAlbum() }
            modelDialogMissing = missing
            return
        }
        pickAlbumLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    private fun startCapture(mode: ScanMode) {
        pendingMode = mode
        val file = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
        pendingCapture = file
        val uri = runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        }.getOrElse {
            pendingCapture = null
            Toast.makeText(this, "无法启动系统相机", Toast.LENGTH_SHORT).show()
            return
        }
        takePictureLauncher.launch(uri)
    }

    private fun openGallery(mode: ScanMode, paths: List<String>) {
        val intent = Intent(this, GalleryActivity::class.java)
            .putStringArrayListExtra(GalleryActivity.EXTRA_PATHS, ArrayList(paths))
            .putExtra(GalleryActivity.EXTRA_MODE, mode)
        startActivity(intent)
        AnimUtil.enterForward(this)
    }

    private fun openLibrary() {
        startActivity(Intent(this, com.example.ticketocr.ui.library.LibraryActivity::class.java))
        AnimUtil.enterForward(this)
    }

    private fun onExportLogClick() {
        if (PermissionUtil.hasAllFilesAccess()) {
            exportLogs()
        } else {
            runCatching { allFilesLauncher.launch(PermissionUtil.allFilesAccessIntent(this)) }
                .onFailure { Toast.makeText(this, "无法打开文件访问设置", Toast.LENGTH_LONG).show() }
            Toast.makeText(this, "请授予文件访问权限（仅需一次）", Toast.LENGTH_LONG).show()
        }
    }

    private fun exportLogs() {
        if (exporting) return
        exporting = true
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { LogExporter.export(this@MainActivity, LogExporter.Kind.SCAN) }
            exporting = false
            when (result) {
                is LogExporter.Result.Success ->
                    Toast.makeText(this@MainActivity, "日志已导出：${result.file.absolutePath}", Toast.LENGTH_LONG).show()
                is LogExporter.Result.Failure ->
                    Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** 解析外部应用分享的单张 / 多张图片，复制到缓存后直达追溯码预览。 */
    /** 桌面快捷方式直达：解析 extra_mode，有权限直接拉系统相机，否则先申请相机权限。 */
    private fun handleShortcutIntent(intent: Intent?) {
        val modeName = intent?.getStringExtra("extra_mode") ?: return
        // 销库存快捷方式：不拉相机，直接回到首页并弹出销库存半屏面板。
        if (modeName == "sell") {
            requestHome = true
            showSellSheet = true
            return
        }
        val mode = when (modeName) {
            "ticket" -> ScanMode.TICKET
            "table" -> ScanMode.TABLE
            "barcode" -> ScanMode.BARCODE
            else -> return
        }
        requestScan(mode)
    }

    private fun handleSharedIntent(intent: Intent?) {
        val uris = extractSharedUris(intent)
        if (uris.isEmpty()) return
        val copied = uris.mapNotNull { copyUriToCache(it) }
        if (copied.isEmpty()) {
            Toast.makeText(this, "未读取到分享的照片", Toast.LENGTH_LONG).show()
            return
        }
        openGallery(ScanMode.BARCODE, copied.map { it.absolutePath })
    }

    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> {
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                    ?: intent.clipData?.let { cd ->
                        (0 until cd.itemCount).map { cd.getItemAt(it).uri }
                    }.orEmpty()
            }
            Intent.ACTION_SEND -> listOfNotNull(
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            )
            else -> emptyList()
        }.filterNotNull()
    }

    private fun copyUriToCache(uri: Uri): File? = runCatching {
        val out = File(cacheDir, "import_${System.currentTimeMillis()}_${importSeq.incrementAndGet()}.jpg")
        contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        out.takeIf { it.exists() && it.length() > 0 }
    }.getOrNull()

    /**
     * 头图/头像属长期资料，落到 filesDir 持久目录（profile/），不进 cacheDir——
     * 后者会被 [cleanupCacheTemp] 按 24h 临时件规则清理，导致满一天后冷启动丢图。
     */
    private fun copyUriToProfile(uri: Uri): File? = runCatching {
        val dir = File(filesDir, "profile").apply { mkdirs() }
        val out = File(dir, "import_${System.currentTimeMillis()}_${importSeq.incrementAndGet()}.jpg")
        contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        out.takeIf { it.exists() && it.length() > 0 }
    }.getOrNull()

    override fun onResume() {
        super.onResume()
        // 从详情/识别页返回后，通知内嵌历史页重新拉取仓储。
        refreshKey++
        // 从设置页返回：字体或深浅模式变化时重建，让 AppTheme 重新读取配置。
        val signature = "${com.example.ticketocr.settings.AppSettings.fontIndex(this)}-" +
            com.example.ticketocr.settings.AppSettings.darkMode(this)
        if (appliedSettings.isEmpty()) {
            appliedSettings = signature
        } else if (appliedSettings != signature) {
            appliedSettings = signature
            recreate()
        }
    }

    override fun onBackPressed() {
        if (historyVisible) {
            // 历史页非选择/搜索态时，系统返回先退回首页，而不是直接退出 App。
            requestHome = true
        } else {
            super.onBackPressed()
            AnimUtil.exitBack(this)
        }
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    private fun HomeContent(
        headerPath: String,
        avatarPath: String,
        onPickHeader: () -> Unit,
        onPickAvatar: () -> Unit,
        onOpenLibrary: () -> Unit,
        onScanTicket: () -> Unit,
        onScanTable: () -> Unit,
        onScanBarcode: () -> Unit,
        onOpenStock: () -> Unit,
        onOpenInventory: () -> Unit,
        onOpenExpiryInventory: () -> Unit,
        onOpenDictionary: () -> Unit,
    ) {
        val colors = CouiTheme.colorScheme
        val greeting = remember {
            when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) {
                in 5..11 -> "上午好"
                in 12..13 -> "中午好"
                in 14..17 -> "下午好"
                else -> "晚上好"
            }
        }
        val monthKey = remember {
            val now = java.util.Calendar.getInstance()
            "%04d-%02d".format(
                now.get(java.util.Calendar.YEAR),
                now.get(java.util.Calendar.MONTH) + 1,
            )
        }
        var showMonthlyExpiryReminder by remember {
            val today = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH)
            val dismissed = pref.getString(KEY_EXPIRY_REMINDER_DISMISSED_MONTH, "") == monthKey
            val shownBefore = pref.getString(KEY_EXPIRY_REMINDER_SHOWN_MONTH, "") == monthKey
            // 月初首次展示后记下本月已触发；之后即使跨天重建也保留到用户点击“去查看”为止。
            if (today == 1 && !dismissed && !shownBefore) {
                pref.edit().putString(KEY_EXPIRY_REMINDER_SHOWN_MONTH, monthKey).apply()
            }
            mutableStateOf(!dismissed && (today == 1 || shownBefore))
        }
        val homeScroll = rememberScrollState()
        val appBarBehavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(
            canScroll = { homeScroll.canScrollForward || homeScroll.canScrollBackward },
        )

        // 使用 COUI Scaffold 自动录制正文源，给首页大标题顶栏提供原生渐变模糊采样；
        // 顶栏直接读取 Scaffold 正文源，不传空 backdrop，避免自采样黑块或冷启动闪退。
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(appBarBehavior.nestedScrollConnection),
            containerColor = colors.background,
            topBar = {
                AppLargeTopBar(
                    title = "青柴药库",
                    scrollBehavior = appBarBehavior,
                    useScaffoldBackdrop = true,
                )
            },
        ) { contentPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(homeScroll)
                .padding(top = contentPadding.calculateTopPadding())
                .padding(horizontal = 16.dp)
                .padding(bottom = contentPadding.calculateBottomPadding() + 96.dp),
        ) {
            // 头图横幅：点击换图；左下角叠头像与问候语。
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.container)
                    .clickable(onClick = onPickHeader)
                    .aspectRatio(16f / 9f),
            ) {
                if (headerPath.isNotBlank()) {
                    AsyncImage(
                        model = File(headerPath),
                        contentDescription = "头图",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                Row(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(colors.container)
                            .clickable(onClick = onPickAvatar),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (avatarPath.isNotBlank()) {
                            AsyncImage(
                                model = File(avatarPath),
                                contentDescription = "头像",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Text("青", color = colors.onSurface, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Column {
                        Text(
                            greeting,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                        Text(
                            "青柴药库 · 资料 / 票据 / 表格",
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }

            if (showMonthlyExpiryReminder) {
                ExpiryReminderBanner(onClick = {
                    // 只有用户主动点“去查看”才标记本月已读并收起提醒；
                    // 切页、退后台或重建页面都不会让提醒自行消失。
                    pref.edit().putString(KEY_EXPIRY_REMINDER_DISMISSED_MONTH, monthKey).apply()
                    showMonthlyExpiryReminder = false
                    onOpenExpiryInventory()
                })
            }

            // 功能宫格：字典/库存一行、三个扫一扫一行（倒数第二行）、查资料与导出日志一行。
            Column(
                Modifier.padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    FunctionCard(
                        modifier = Modifier.weight(1f),
                        icon = R.drawable.ic_dictionary,
                        accent = Color(0xFF7C5CFF),
                        title = "字典管理",
                        desc = "药品 / 企业",
                        onClick = onOpenDictionary,
                    )
                    FunctionCard(
                        modifier = Modifier.weight(1f),
                        icon = R.drawable.ic_stock,
                        accent = Color(0xFF00A6A6),
                        title = "库存明细",
                        desc = "数量 / 效期",
                        onClick = onOpenInventory,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    FunctionCard(
                        modifier = Modifier.weight(1f),
                        icon = R.drawable.ic_ticket,
                        accent = Color(0xFF2FB57A),
                        title = "扫票据",
                        desc = "药品明细",
                        onClick = onScanTicket,
                        compact = true,
                    )
                    FunctionCard(
                        modifier = Modifier.weight(1f),
                        icon = R.drawable.ic_grid3x3,
                        accent = Color(0xFFF2994A),
                        title = "扫表格",
                        desc = "行列表格",
                        onClick = onScanTable,
                        compact = true,
                    )
                    FunctionCard(
                        modifier = Modifier.weight(1f),
                        icon = R.drawable.ic_barcode,
                        accent = Color(0xFF4A8CF2),
                        title = "扫追溯码",
                        desc = "条码追溯",
                        onClick = onScanBarcode,
                        compact = true,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    FunctionCard(
                        modifier = Modifier.weight(1f),
                        icon = R.drawable.ic_library,
                        accent = Color(0xFF7C5CFF),
                        title = "查资料",
                        desc = "药剂 / 穴位",
                        onClick = onOpenLibrary,
                    )
                    FunctionCard(
                        modifier = Modifier.weight(1f),
                        icon = R.drawable.ic_stock,
                        accent = Color(0xFFE5484D),
                        title = "备货管理",
                        desc = "预警补货",
                        onClick = onOpenStock,
                    )
                }
            }
        }
        }
    }

    @Composable
    private fun HomeBottomBar(
        selectedIndex: Int,
        onTabSelect: (Int) -> Unit,
        showTopButton: Boolean,
        onScrollTop: () -> Unit,
        onOpenAlbum: () -> Unit,
        onOpenSell: () -> Unit,
        onOpenSettings: () -> Unit,
        backdrop: CouiBackdrop,
    ) {
        val colors = CouiTheme.colorScheme
        val unselected = colors.onSurface.copy(alpha = 110f / 255f)
        val topIcon = ImageVector.vectorResource(id = R.drawable.ic_arrow_up)
        val searchIcon = ImageVector.vectorResource(id = R.drawable.ic_search)
        val settingsIcon = ImageVector.vectorResource(id = R.drawable.ic_settings)

        Box(Modifier.fillMaxWidth()) {
            if (Build.VERSION.SDK_INT >= 34) {
                // 3.10.2 原样实现：不使用自绘 Row，也不给 NavigationBar 额外宽度修饰。
                val items = listOf(
                    CouiNavigationItem("首页", CouiIcons.Filled.Grid, CouiIcons.Filled.Grid),
                    CouiNavigationItem("历史记录", CouiIcons.Filled.ListFilter, CouiIcons.Filled.ListFilter),
                    CouiNavigationItem("设置", settingsIcon, settingsIcon),
                )
                val leftAction = CouiNavigationBarAction(
                    icon = CouiIcons.Filled.Album,
                    contentDescription = "从相册选择",
                    onClick = onOpenAlbum,
                    visible = selectedIndex == 0,
                )
                val rightAction = if (selectedIndex == 0) {
                    CouiNavigationBarAction(
                        icon = searchIcon,
                        contentDescription = "销库存",
                        onClick = onOpenSell,
                        visible = true,
                    )
                } else {
                    CouiNavigationBarAction(
                        icon = topIcon,
                        contentDescription = "回到顶部",
                        onClick = onScrollTop,
                        visible = showTopButton,
                    )
                }
                NavigationBar(
                    backdrop = backdrop,
                    items = items,
                    selectedIndex = selectedIndex,
                    leftAction = leftAction,
                    rightAction = rightAction,
                    dark = CouiTheme.isDark,
                    unselectedColor = unselected,
                    hapticFeedbackEnabled = true,
                    // 导航选中胶囊固定关闭，纯图标模式固定开启（两项设置已从设置页移除）。
                    showSelectionIndicator = false,
                    showLabels = false,
                    onSelection = { idx ->
                        if (idx == 2) onOpenSettings() else onTabSelect(idx)
                    },
                )
            } else {
                // 3.10.2 低版本兜底：COUI SegmentedControl + 左右玻璃圆钮。
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selectedIndex == 0) {
                        GlassCircleButton(onClick = onOpenAlbum, backdrop = backdrop) {
                            Icon(painterResource(R.drawable.ic_album), "从相册选择", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                    SegmentedControl(
                        modifier = Modifier.weight(1f),
                        labels = listOf("首页", "历史记录", "设置"),
                        selectedIndex = selectedIndex,
                        onSelected = { idx ->
                            if (idx == 2) onOpenSettings() else onTabSelect(idx)
                        },
                        backdrop = backdrop,
                        dark = CouiTheme.isDark,
                    )
                    if (selectedIndex == 0) {
                        GlassCircleButton(onClick = onOpenSell, backdrop = backdrop) {
                            Icon(painterResource(R.drawable.ic_search), "销库存", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    } else if (showTopButton) {
                        GlassCircleButton(onClick = onScrollTop, backdrop = backdrop) {
                            Icon(topIcon, "回到顶部", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    /** 底部 dock 的圆形侧钮：纯实底 + 描边，不挂 backdrop，避免冷启动采样源为空时透出黑块。 */
    @Composable
    private fun DockCircleButton(onClick: () -> Unit, content: @Composable () -> Unit) {
        val colors = CouiTheme.colorScheme
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(colors.container.copy(alpha = 0.94f))
                .border(0.8.dp, colors.outlineVariant.copy(alpha = 0.55f), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { content() }
    }

    /** 每月一日首页提醒：红字浅红底，点击直达「库存 - 按失效日期」。 */
    @Composable
    private fun ExpiryReminderBanner(onClick: () -> Unit) {
        val reminderRed = Color(0xFFE5484D)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(reminderRed.copy(alpha = if (CouiTheme.isDark) 0.18f else 0.10f))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "月初提醒",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = reminderRed,
                )
                Text(
                    "请核查近效期药品，及时处理避免过期损耗",
                    fontSize = 13.sp,
                    color = reminderRed,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Text("去查看 ›", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = reminderRed)
        }
    }

    @Composable
    private fun FunctionCard(
        modifier: Modifier = Modifier,
        icon: Int,
        title: String,
        desc: String,
        accent: Color,
        onClick: () -> Unit,
        compact: Boolean = false,
    ) {
        val colors = CouiTheme.colorScheme
        Column(
            modifier = modifier
                .clip(RoundedCornerShape(16.dp))
                .background(colors.card)
                .clickable(onClick = onClick)
                .padding(if (compact) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
        ) {
            Box(
                Modifier
                    .size(if (compact) 34.dp else 40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (CouiTheme.isDark) 0.22f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = title,
                    tint = accent,
                    modifier = Modifier.size(if (compact) 19.dp else 22.dp),
                )
            }
            Text(
                title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = if (compact) 2 else 1,
            )
            Text(
                desc,
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
                maxLines = if (compact) 2 else 1,
            )
        }
    }

    companion object {
        private const val KEY_HEADER = "header_path"
        private const val KEY_AVATAR = "avatar_path"
        private const val KEY_EXPIRY_REMINDER_DISMISSED_MONTH = "expiry_reminder_dismissed_month"
        private const val KEY_EXPIRY_REMINDER_SHOWN_MONTH = "expiry_reminder_shown_month"
    }
}

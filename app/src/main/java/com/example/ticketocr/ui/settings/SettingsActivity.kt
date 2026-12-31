package com.example.ticketocr.ui.settings

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ticketocr.model.AppModel
import com.example.ticketocr.model.ModelDownloader
import com.example.ticketocr.model.ModelStore
import com.example.ticketocr.model.ModelUpdateRepository
import com.example.ticketocr.settings.AppSettings
import com.example.ticketocr.settings.BackupManager
import com.example.ticketocr.settings.RecentsHider
import com.example.ticketocr.settings.StorageUsage
import com.example.ticketocr.settings.StorageUsageManager
import com.example.ticketocr.ui.components.AppLargeTopBar
import com.example.ticketocr.ui.components.ConfirmDialog
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.LogExporter
import com.example.ticketocr.util.PermissionUtil
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider as CouiDivider
import com.itos.coui.layout.Group as CouiGroup
import com.itos.coui.layout.Item as CouiItem
import com.itos.coui.layout.Scaffold
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu as CouiMenu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 设置：外观与显示、隐私、数据管理（数据统计/清理、备份导入、分类型导出日志）。 */
class SettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                SettingsScreen(onBack = { finish() })
            }
        }
    }

    override fun onBackPressed() {
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

private enum class StorageConfirm { CLEAR_CACHE, CLEAR_TICKETS, CLEAR_TRACE }

@Composable
internal fun SettingsScreen(onBack: (() -> Unit)? = null, embedded: Boolean = false) {
    val context = LocalContext.current
    val colors = CouiTheme.colorScheme
    val pageColors = CouiPageDefaults.themeColors()
    val backdrop = rememberAppBackdrop()
    val scope = rememberCoroutineScope()
    // 导出/导入/备份/清理用原子开关防重复点击，不驱动整页重组；否则点按钮会让整页闪一下。
    val exportBusy = remember { AtomicBoolean(false) }
    val importBusy = remember { AtomicBoolean(false) }
    val backupLock = remember { AtomicBoolean(false) }
    val clearLock = remember { AtomicBoolean(false) }
    val settingsScroll = rememberScrollState()
    val appBarBehavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(
        canScroll = { settingsScroll.canScrollForward || settingsScroll.canScrollBackward },
    )
    var usage by remember { mutableStateOf(StorageUsage()) }
    var usageLoaded by remember { mutableStateOf(false) }
    var backups by remember { mutableStateOf<List<File>>(emptyList()) }
    var highContrast by remember { mutableStateOf(AppSettings.highContrast(context)) }
    var hideRecents by remember { mutableStateOf(AppSettings.hideInRecents(context)) }
    var backupBusy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<StorageConfirm?>(null) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var modelReady by remember { mutableStateOf(ModelStore.readyIds(context)) }
    val modelProgress = remember { mutableStateMapOf<String, Int>() }
    val modelDownloading = remember { mutableStateMapOf<String, Boolean>() }
    val modelChecking = remember { mutableStateMapOf<String, Boolean>() }

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    }

    suspend fun loadStats() {
        val loaded = withContext(Dispatchers.IO) { StorageUsageManager.load(context) }
        val loadedBackups = withContext(Dispatchers.IO) { BackupManager.listBackups() }
        usage = loaded
        backups = loadedBackups
        usageLoaded = true
    }

    fun reloadStats() {
        scope.launch { runCatching { loadStats() } }
    }

    LaunchedEffect(Unit) {
        modelReady = withContext(Dispatchers.IO) { ModelStore.readyIds(context) }
        runCatching { loadStats() }
    }

    var pendingExport by remember { mutableStateOf(LogExporter.Kind.SCAN) }

    fun doExport(kind: LogExporter.Kind) {
        if (!exportBusy.compareAndSet(false, true)) return
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { LogExporter.export(context, kind) }
                when (result) {
                    is LogExporter.Result.Success -> toast("已导出：${result.file.absolutePath}")
                    is LogExporter.Result.Failure -> toast(result.message)
                }
            } finally {
                exportBusy.set(false)
            }
        }
    }

    val exportPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (PermissionUtil.hasAllFilesAccess()) doExport(pendingExport)
        else toast("未授予文件访问权限，无法导出")
    }

    fun requestExport(kind: LogExporter.Kind) {
        if (PermissionUtil.hasAllFilesAccess()) {
            doExport(kind)
        } else {
            pendingExport = kind
            runCatching { exportPermission.launch(PermissionUtil.allFilesAccessIntent(context)) }
                .onFailure { toast("无法打开文件访问设置") }
        }
    }

    fun runClear(action: StorageConfirm) {
        if (!clearLock.compareAndSet(false, true)) return
        scope.launch {
            try {
                val message = withContext(Dispatchers.IO) {
                    when (action) {
                        StorageConfirm.CLEAR_CACHE -> {
                            StorageUsageManager.clearAllCaches(context)
                            "缓存已清理"
                        }
                        StorageConfirm.CLEAR_TICKETS -> {
                            StorageUsageManager.clearTicketRecords(context)
                            "票据记录已清理"
                        }
                        StorageConfirm.CLEAR_TRACE -> {
                            StorageUsageManager.clearTraceRecords(context)
                            "追溯码记录已清理"
                        }
                    }
                }
                loadStats()
                toast(message)
            } catch (t: Throwable) {
                toast("清理失败：${t.message ?: "未知错误"}")
            } finally {
                clearLock.set(false)
            }
        }
    }

    fun doBackup() {
        if (!backupLock.compareAndSet(false, true)) return
        backupBusy = true
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { BackupManager.backup(context) }
                if (file != null) loadStats()
                toast(if (file != null) "已备份到 ${file.absolutePath}" else "备份失败，请检查存储权限")
            } catch (t: Throwable) {
                toast("备份失败：${t.message ?: "未知错误"}")
            } finally {
                backupBusy = false
                backupLock.set(false)
            }
        }
    }

    fun downloadModel(model: AppModel) {
        if (model.id in modelDownloading || model.id in modelChecking) return
        modelDownloading[model.id] = true
        modelProgress[model.id] = 0
        scope.launch {
            val main = Handler(Looper.getMainLooper())
            val result = runCatching {
                ModelDownloader.download(context, model) { p, _, _ ->
                    main.post { if (model.id in modelProgress) modelProgress[model.id] = p }
                }
            }
            modelDownloading.remove(model.id)
            modelProgress.remove(model.id)
            result.onSuccess {
                modelReady = modelReady + model.id
                toast("已下载：${model.title}")
            }.onFailure {
                toast("下载失败：${it.message ?: "未知错误"}")
            }
        }
    }

    /** 检测 GitHub 模型源的最新 models-v* 版本；发现新版后直接下载并替换本地模型。 */
    fun checkModelUpdate(model: AppModel) {
        if (model.id in modelChecking || model.id in modelDownloading) return
        modelChecking[model.id] = true
        scope.launch {
            val result = runCatching { ModelUpdateRepository.findUpdate(context, model) }
            modelChecking.remove(model.id)
            result.onSuccess { target ->
                if (target == null) {
                    toast("${model.title} 已是最新版本（${ModelStore.installedTag(context, model)}）")
                    return@launch
                }
                modelDownloading[model.id] = true
                modelProgress[model.id] = 0
                val main = Handler(Looper.getMainLooper())
                val update = runCatching {
                    ModelDownloader.update(context, model, target) { p, _, _ ->
                        main.post { if (model.id in modelProgress) modelProgress[model.id] = p }
                    }
                }
                modelDownloading.remove(model.id)
                modelProgress.remove(model.id)
                update.onSuccess {
                    modelReady = modelReady + model.id
                    toast("已更新 ${model.title} 至 ${target.tag}")
                }.onFailure {
                    toast("更新失败：${it.message ?: "未知错误"}")
                }
            }.onFailure {
                toast("检测更新失败：${it.message ?: "网络不可用"}")
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || !importBusy.compareAndSet(false, true)) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching { BackupManager.importFrom(context, uri) }
                }
                result.onSuccess {
                    toast("导入完成：库存 ${it.items} 条、流水 ${it.logs} 条、资料 ${it.libraryKeys} 项")
                    reloadStats()
                }.onFailure {
                    toast("导入失败：${it.message ?: "文件无法解析"}")
                }
            } finally {
                importBusy.set(false)
            }
        }
    }

    // 使用 COUI Scaffold 自动录制正文源，给 AppLargeTopBar 提供真实渐变模糊采样；
    // 顶栏放进 topBar 槽位且不传空 backdrop，避免透明自采样、黑块或冷启动闪退。
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(appBarBehavior.nestedScrollConnection),
        containerColor = colors.background,
        topBar = {
            AppLargeTopBar(
                title = "设置",
                onBack = onBack,
                scrollBehavior = appBarBehavior,
                useScaffoldBackdrop = true,
            )
        },
    ) { contentPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(settingsScroll)
                .padding(
                    top = contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding() + 16.dp + if (embedded) 96.dp else 0.dp,
                ),
        ) {
            CouiGroup(title = "外观与显示") {
                SettingMenuRow(
                    title = "字体大小",
                    icon = { FontSizeIcon() },
                    value = AppSettings.FONT_LABELS[AppSettings.fontIndex(context)],
                    options = AppSettings.FONT_LABELS,
                    selectedIndex = AppSettings.fontIndex(context),
                    onSelect = { idx ->
                        AppSettings.setFontIndex(context, idx)
                        (context as? android.app.Activity)?.recreate()
                    },
                )
                CouiDivider()
                SettingMenuRow(
                    title = "深色模式",
                    icon = { SettingsIcon(CouiIcons.Filled.DarkLight) },
                    value = listOf("跟随系统", "浅色", "深色")[AppSettings.darkMode(context)],
                    options = listOf("跟随系统", "浅色", "深色"),
                    selectedIndex = AppSettings.darkMode(context),
                    onSelect = { idx ->
                        AppSettings.setDarkMode(context, idx)
                        (context as? android.app.Activity)?.recreate()
                    },
                )
                if (CouiTheme.isDark) {
                    CouiDivider()
                    SettingSwitchRow(
                        title = "高对比度模式",
                        icon = { SettingsIcon(CouiIcons.Filled.Sun) },
                        desc = "开启后页面背景为纯黑色，关闭时为莫奈取色的深色背景。",
                        checked = highContrast,
                        onCheckedChange = {
                            highContrast = it
                            AppSettings.setHighContrast(context, it)
                            (context as? android.app.Activity)?.recreate()
                        },
                    )
                }
            }

            CouiGroup(title = "隐私") {
                SettingSwitchRow(
                    title = "在最近任务内隐藏应用",
                    icon = { SettingsIcon(CouiIcons.Filled.SquareEyeClosed) },
                    desc = "开启后，多任务切换界面不再显示本应用的任务卡片。",
                    checked = hideRecents,
                    onCheckedChange = {
                        hideRecents = it
                        AppSettings.setHideInRecents(context, it)
                        RecentsHider.apply(context)
                    },
                )
            }

            CouiGroup(title = "数据管理") {
                val warnRed = if (CouiTheme.isDark) Color(0xFFFF6266) else Color(0xFFE5484D)
                val ticketColor = Color(0xFF4056FF)
                val traceColor = Color(0xFF0B86FF)
                val cacheColor = Color(0xFFA15AF0)
                val backupColor = Color(0xFFFF8A34)

                StorageHeaderRow(
                    totalBytes = usage.totalBytes,
                    loaded = usageLoaded,
                    warnRed = warnRed,
                    onClearAll = {
                        if (usage.cacheBytes <= 0L) toast("缓存已为空")
                        else confirm = StorageConfirm.CLEAR_CACHE
                    },
                )
                StorageUsageBar(
                    ticketBytes = usage.ticketBytes,
                    traceBytes = usage.traceBytes,
                    imageBytes = usage.cacheBytes,
                    backupBytes = usage.backupBytes,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = CouiPageDefaults.rowPadding,
                            end = CouiPageDefaults.rowPadding,
                            top = 2.dp,
                            bottom = 10.dp,
                        ),
                )
                CouiDivider()
                StorageDataRow(
                    title = "票据记录",
                    summary = if (usage.ticketCount == 0) "暂无票据记录 · 7 天自动清理"
                    else "${usage.ticketCount} 条 · 7 天自动清理",
                    dotColor = ticketColor,
                    size = StorageUsageManager.formatBytes(usage.ticketBytes),
                    action = "清理",
                    actionColor = pageColors.accent,
                    onAction = {
                        if (usage.ticketCount == 0) toast("暂无票据记录")
                        else confirm = StorageConfirm.CLEAR_TICKETS
                    },
                )
                CouiDivider()
                StorageDataRow(
                    title = "追溯码记录",
                    summary = if (usage.traceSessions == 0) "暂无追溯码记录 · 7 天自动清理"
                    else "${usage.traceSessions} 次合集 · 7 天自动清理",
                    dotColor = traceColor,
                    size = StorageUsageManager.formatBytes(usage.traceBytes),
                    action = "清理",
                    actionColor = pageColors.accent,
                    onAction = {
                        if (usage.traceSessions == 0) toast("暂无追溯码记录")
                        else confirm = StorageConfirm.CLEAR_TRACE
                    },
                )
                CouiDivider()
                StorageDataRow(
                    title = "图片缓存",
                    summary = "预览图与临时导出文件",
                    dotColor = cacheColor,
                    size = StorageUsageManager.formatBytes(usage.cacheBytes),
                    action = "清理",
                    actionColor = pageColors.accent,
                    onAction = {
                        if (usage.cacheBytes <= 0L) toast("缓存已为空")
                        else runClear(StorageConfirm.CLEAR_CACHE)
                    },
                )
                CouiDivider()
                StorageDataRow(
                    title = "备份文件",
                    summary = if (usage.backupCount == 0) "暂无备份文件"
                    else "${usage.backupCount} 个 · 最近 ${formatBackupTime(usage.latestBackupAt)}",
                    dotColor = backupColor,
                    size = StorageUsageManager.formatBytes(usage.backupBytes),
                    action = "管理",
                    actionColor = pageColors.accent,
                    onAction = {
                        if (backups.isEmpty()) toast("暂无备份文件")
                        else showBackupDialog = true
                    },
                )
                CouiDivider()
                DataActionRow(
                    icon = CouiIcons.Filled.Share,
                    title = "备份数据",
                    summary = "库存、流水、资料系统、备货与价格，打包保留最近 15 天",
                    onClick = { if (!backupBusy) doBackup() },
                    trailing = {
                        CouiText(
                            text = if (backupBusy) "备份中…" else "立即备份",
                            kind = CouiTextKind.ItemValue,
                            color = pageColors.accent,
                        )
                    },
                )
                CouiDivider()
                DataActionRow(
                    icon = CouiIcons.Filled.CloudData,
                    title = "导入数据",
                    summary = "从导出的备份 zip 恢复，会覆盖当前对应的数据",
                    onClick = {
                        if (!backupBusy) {
                            picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        }
                    },
                    trailing = {
                        Icon(
                            imageVector = CouiIcons.Filled.Next,
                            contentDescription = null,
                            tint = pageColors.summary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
                CouiDivider()
                ExportLogRow(onPick = { requestExport(it) })
            }

            CouiGroup(title = "模型下载") {
                ModelStore.ALL.forEachIndexed { index, model ->
                    if (index > 0) CouiDivider()
                    ModelDownloadRow(
                        model = model,
                        ready = model.id in modelReady,
                        progress = modelProgress[model.id],
                        downloading = model.id in modelDownloading,
                        checking = model.id in modelChecking,
                        onDownload = { downloadModel(model) },
                        onCheckUpdate = { checkModelUpdate(model) },
                    )
                }
            }
        }
    }

    val currentConfirm = confirm
    if (currentConfirm != null) {
        val (title, message, confirmText) = when (currentConfirm) {
            StorageConfirm.CLEAR_CACHE -> Triple(
                "清除全部缓存",
                "将清理图片缓存、临时抓拍与导出临时文件。\n票据记录、追溯码记录和备份文件不会被删除。",
                "清除",
            )
            StorageConfirm.CLEAR_TICKETS -> Triple(
                "清理票据记录",
                "将删除全部 ${usage.ticketCount} 条票据记录及关联原图，删除后无法恢复。",
                "清理",
            )
            StorageConfirm.CLEAR_TRACE -> Triple(
                "清理追溯码记录",
                "将删除全部 ${usage.traceSessions} 次追溯码合集及 ${usage.traceImages} 张图片，删除后无法恢复。",
                "清理",
            )
        }
        ConfirmDialog(
            title = title,
            message = message,
            confirmText = confirmText,
            onConfirm = {
                confirm = null
                runClear(currentConfirm)
            },
            onDismiss = { confirm = null },
        )
    }

    if (showBackupDialog) {
        BackupListDialog(backups = backups, onDismiss = { showBackupDialog = false })
    }
}

@Composable
private fun StorageHeaderRow(
    totalBytes: Long,
    loaded: Boolean,
    warnRed: Color,
    onClearAll: () -> Unit,
) {
    val pageColors = CouiPageDefaults.themeColors()
    CouiItem(
        onClick = null,
        icon = {
            Icon(
                imageVector = CouiIcons.Filled.Grid,
                contentDescription = null,
                tint = pageColors.title,
                modifier = Modifier.size(20.dp),
            )
        },
        title = { CouiText(text = "已用空间", kind = CouiTextKind.ItemTitle, color = pageColors.title) },
        summary = {
            CouiText(
                text = (if (loaded) StorageUsageManager.formatBytes(totalBytes) else "统计中…") + " · 本地数据",
                kind = CouiTextKind.ItemSummary,
                color = pageColors.summary,
            )
        },
        trailing = {
            CouiText(
                text = "清除全部缓存",
                kind = CouiTextKind.ItemValue,
                color = warnRed,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onClearAll)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
            )
        },
    )
}

/** 存储空间占比条：四类数据按字节数占比绘制，段间留 2dp 缝。 */
@Composable
private fun StorageUsageBar(
    ticketBytes: Long,
    traceBytes: Long,
    imageBytes: Long,
    backupBytes: Long,
    modifier: Modifier = Modifier,
) {
    val total = ticketBytes + traceBytes + imageBytes + backupBytes
    val dark = CouiTheme.isDark
    val track = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)
    Row(
        modifier = modifier
            .height(10.dp)
            .clip(RoundedCornerShape(50))
            .background(track),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (total > 0L) {
            val parts = listOf(
                ticketBytes to Color(0xFF4056FF),
                traceBytes to Color(0xFF0B86FF),
                imageBytes to Color(0xFFA15AF0),
                backupBytes to Color(0xFFFF8A34),
            ).filter { it.first > 0L }
            val minBytes = (total * 0.008).toLong().coerceAtLeast(1L)
            parts.forEachIndexed { index, (bytes, color) ->
                if (index > 0) Spacer(Modifier.width(2.dp))
                Box(
                    Modifier
                        .weight(bytes.coerceAtLeast(minBytes).toFloat())
                        .fillMaxHeight()
                        .background(color),
                )
            }
        }
    }
}

@Composable
private fun StorageDataRow(
    title: String,
    summary: String,
    dotColor: Color,
    size: String,
    action: String,
    actionColor: Color,
    onAction: () -> Unit,
) {
    val pageColors = CouiPageDefaults.themeColors()
    CouiItem(
        onClick = null,
        icon = {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        },
        title = { CouiText(text = title, kind = CouiTextKind.ItemTitle, color = pageColors.title) },
        summary = { CouiText(text = summary, kind = CouiTextKind.ItemSummary, color = pageColors.summary) },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CouiText(text = size, kind = CouiTextKind.ItemValue, color = pageColors.summary)
                Spacer(Modifier.width(10.dp))
                CouiText(
                    text = action,
                    kind = CouiTextKind.ItemValue,
                    color = actionColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onAction)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                )
            }
        },
    )
}

@Composable
private fun DataActionRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val pageColors = CouiPageDefaults.themeColors()
    CouiItem(
        onClick = onClick,
        icon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = pageColors.title,
                modifier = Modifier.size(20.dp),
            )
        },
        title = { CouiText(text = title, kind = CouiTextKind.ItemTitle, color = pageColors.title) },
        summary = { CouiText(text = summary, kind = CouiTextKind.ItemSummary, color = pageColors.summary) },
        trailing = trailing,
    )
}

@Composable
private fun ModelDownloadRow(
    model: AppModel,
    ready: Boolean,
    progress: Int?,
    downloading: Boolean,
    checking: Boolean,
    onDownload: () -> Unit,
    onCheckUpdate: () -> Unit,
) {
    val context = LocalContext.current
    val pageColors = CouiPageDefaults.themeColors()
    val installedTag = ModelStore.installedTag(context, model)
    val installedSize = ModelStore.installedSizeText(context, model)
    CouiItem(
        onClick = null,
        icon = {
            Icon(
                imageVector = CouiIcons.Filled.CloudData,
                contentDescription = null,
                tint = pageColors.title,
                modifier = Modifier.size(20.dp),
            )
        },
        title = { CouiText(text = model.title, kind = CouiTextKind.ItemTitle, color = pageColors.title) },
        summary = {
            val status = when {
                downloading && ready -> "正在更新"
                downloading -> "正在下载"
                checking -> "正在检测更新"
                ready -> "已下载 · $installedTag"
                else -> model.description
            }
            CouiText(
                text = "$status · $installedSize",
                kind = CouiTextKind.ItemSummary,
                color = pageColors.summary,
            )
        },
        trailing = {
            val label = when {
                downloading -> "${progress ?: 0}%"
                !ready -> "下载"
                checking -> "检测中…"
                else -> "检测更新"
            }
            val clickable = !downloading && !checking
            CouiText(
                text = label,
                kind = CouiTextKind.ItemValue,
                color = pageColors.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = clickable) {
                        if (ready) onCheckUpdate() else onDownload()
                    }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            )
        },
    )
}

/** 导出诊断日志：保留按日志类型分别导出（扫描类 / 其他功能），入口与截图样式一致。 */
@Composable
private fun ExportLogRow(onPick: (LogExporter.Kind) -> Unit) {
    val pageColors = CouiPageDefaults.themeColors()
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().couiMenuAnchor(anchor)) {
        CouiItem(
            onClick = { anchor.open { expanded = true } },
            icon = {
                Icon(
                    imageVector = CouiIcons.Filled.ScanDocument,
                    contentDescription = null,
                    tint = pageColors.title,
                    modifier = Modifier.size(20.dp),
                )
            },
            title = { CouiText(text = "导出诊断日志", kind = CouiTextKind.ItemTitle, color = pageColors.title) },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CouiText(
                        text = "扫描类 / 功能类",
                        kind = CouiTextKind.ItemValue,
                        color = pageColors.summary,
                    )
                    Icon(
                        imageVector = CouiIcons.Filled.Popup,
                        contentDescription = "选择日志类型",
                        tint = pageColors.summary,
                        modifier = Modifier.padding(start = 5.dp).size(18.dp),
                    )
                }
            },
        )
        CouiMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = listOf(
                CouiMenuItem(value = LogExporter.Kind.SCAN, text = "导出扫描类日志"),
                CouiMenuItem(value = LogExporter.Kind.OTHER, text = "导出其他功能日志"),
            ),
            onItemClick = { picked ->
                expanded = false
                onPick(picked.value)
            },
            anchor = anchor,
            showSelectionCheckmark = false,
        )
    }
}

@Composable
private fun BackupListDialog(backups: List<File>, onDismiss: () -> Unit) {
    val dark = CouiTheme.isDark
    val colors = CouiTheme.colorScheme
    CouiDialog(
        onDismissRequest = onDismiss,
        title = "备份文件",
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        confirmAction = CouiDialogAction(text = "关闭", onClick = onDismiss),
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "每天首次启动自动备份一次，只保留最近 15 天。",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = colors.onSurfaceVariant,
            )
            backups.take(6).forEach { file ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = file.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatBackupTime(file.lastModified()) + " · " +
                            StorageUsageManager.formatBytes(file.length()),
                        fontSize = 11.5.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Text(
                "目录：${BackupManager.backupDir().absolutePath}",
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

private fun formatBackupTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(millis))

@Composable
private fun SettingsIcon(icon: ImageVector) {
    val pageColors = CouiPageDefaults.themeColors()
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = pageColors.title,
        modifier = Modifier.size(20.dp),
    )
}

/** 字体大小图标：COUI 图标集没有字号图标，用大小两个字母表示。 */
@Composable
private fun FontSizeIcon() {
    val pageColors = CouiPageDefaults.themeColors()
    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
        Text("Aa", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = pageColors.title, maxLines = 1)
    }
}

@Composable
private fun SettingMenuRow(
    title: String,
    value: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    icon: (@Composable () -> Unit)? = null,
) {
    val colors = CouiTheme.colorScheme
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().couiMenuAnchor(anchor)) {
        CouiItem(
            onClick = { anchor.open { expanded = true } },
            icon = icon,
            title = { Text(title, fontSize = 15.sp, color = colors.onSurface) },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(value, fontSize = 13.sp, color = colors.onSurfaceVariant)
                    Icon(
                        imageVector = CouiIcons.Filled.Popup,
                        contentDescription = "展开选项",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp).size(18.dp),
                    )
                }
            },
        )
        CouiMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = options.mapIndexed { idx, label ->
                CouiMenuItem(value = idx, text = label, selected = idx == selectedIndex)
            },
            onItemClick = { picked ->
                expanded = false
                if (picked.value != selectedIndex) onSelect(picked.value)
            },
            anchor = anchor,
            showSelectionCheckmark = false,
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    desc: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: (@Composable () -> Unit)? = null,
) {
    val colors = CouiTheme.colorScheme
    CouiItem(
        onClick = { onCheckedChange(!checked) },
        icon = icon,
        title = { Text(title, fontSize = 15.sp, color = colors.onSurface) },
        summary = if (desc != null) {
            {
                Text(
                    desc,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = colors.onSurfaceVariant,
                )
            }
        } else null,
        trailing = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
    )
}
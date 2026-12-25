package com.example.ticketocr.ui.settings

import android.os.Bundle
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ticketocr.settings.AppSettings
import com.example.ticketocr.settings.BackupManager
import com.example.ticketocr.settings.RecentsHider
import com.example.ticketocr.ui.components.AppLargeTopBar
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.SecondaryCapsuleButton
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.LogExporter
import com.example.ticketocr.util.PermissionUtil
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider as CouiDivider
import com.itos.coui.layout.Group as CouiGroup
import com.itos.coui.layout.Item as CouiItem
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu as CouiMenu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.switch.Switch
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** 设置：字体大小、深色模式、立即备份与数据导入。 */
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

@Composable
internal fun SettingsScreen(onBack: (() -> Unit)? = null, embedded: Boolean = false) {
    val context = LocalContext.current
    val colors = CouiTheme.colorScheme
    val backdrop = rememberAppBackdrop()
    val scope = rememberCoroutineScope()
    // 导出/导入用原子开关防重复点击，不驱动整页重组；否则点按钮会让整页闪一下。
    val exportBusy = remember { AtomicBoolean(false) }
    val importBusy = remember { AtomicBoolean(false) }
    val settingsScroll = rememberScrollState()
    val appBarBehavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(
        canScroll = { settingsScroll.canScrollForward || settingsScroll.canScrollBackward },
    )
    var backups by remember { mutableStateOf(BackupManager.listBackups()) }
    var highContrast by remember { mutableStateOf(AppSettings.highContrast(context)) }
    var hideRecents by remember { mutableStateOf(AppSettings.hideInRecents(context)) }
    var navCapsule by remember { mutableStateOf(AppSettings.navSelectionCapsule(context)) }
    var navIconOnly by remember { mutableStateOf(AppSettings.navIconOnly(context)) }

    fun toast(text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    }

    var pendingExport by remember { mutableStateOf(LogExporter.Kind.SCAN) }

    fun doExport(kind: LogExporter.Kind) {
        if (!exportBusy.compareAndSet(false, true)) return
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { LogExporter.export(context, kind) }
                when (result) {
                    is LogExporter.Result.Success ->
                        toast("已导出：${result.file.absolutePath}")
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

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || !importBusy.compareAndSet(false, true)) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runCatching { BackupManager.importFrom(context, uri) }
                }
                result.onSuccess {
                    toast("导入完成：库存 ${it.items} 条、流水 ${it.logs} 条、资料 ${it.libraryKeys} 项")
                }.onFailure {
                    toast("导入失败：${it.message ?: "文件无法解析"}")
                }
            } finally {
                importBusy.set(false)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .nestedScroll(appBarBehavior.nestedScrollConnection),
    ) {
        AppLargeTopBar(title = "设置", onBack = onBack, scrollBehavior = appBarBehavior)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(settingsScroll)
                .padding(bottom = 16.dp + if (embedded) 96.dp else 0.dp),
        ) {
            CouiGroup(title = "外观与显示") {
                SettingMenuRow(
                    title = "字体大小",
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
                        desc = "开启后页面背景为纯黑色，关闭时为莫奈取色的深色背景。",
                        checked = highContrast,
                        onCheckedChange = {
                            highContrast = it
                            AppSettings.setHighContrast(context, it)
                            (context as? android.app.Activity)?.recreate()
                        },
                    )
                }
                CouiDivider()
                SettingSwitchRow(
                    title = "导航选中胶囊",
                    desc = "底部导航栏为当前选中项显示半透明胶囊背景。",
                    checked = navCapsule,
                    onCheckedChange = {
                        navCapsule = it
                        AppSettings.setNavSelectionCapsule(context, it)
                    },
                )
                CouiDivider()
                SettingSwitchRow(
                    title = "导航纯图标模式",
                    desc = "底部导航仅显示图标，隐藏文字标签。",
                    checked = navIconOnly,
                    onCheckedChange = {
                        navIconOnly = it
                        AppSettings.setNavIconOnly(context, it)
                    },
                )
            }

            CouiGroup(title = "隐私") {
                SettingSwitchRow(
                    title = "在最近任务内隐藏应用",
                    desc = "开启后，多任务切换界面不再显示本应用的任务卡片。",
                    checked = hideRecents,
                    onCheckedChange = {
                        hideRecents = it
                        AppSettings.setHideInRecents(context, it)
                        RecentsHider.apply(context)
                    },
                )
            }

            CouiGroup(title = "数据备份") {
                var backupBusy by remember { mutableStateOf(false) }
                Column(
                    Modifier.fillMaxWidth().padding(
                        horizontal = CouiPageDefaults.rowPadding,
                        vertical = CouiPageDefaults.contentPadding,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "每天首次启动自动备份一次，只保留最近 15 天。\n" +
                            "备份范围：库存明细、进货销售流水、资料系统（手录与编辑内容）。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        "目录：" + BackupManager.backupDir().absolutePath,
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant,
                    )
                    PrimaryCapsuleButton(
                        text = if (backupBusy) "处理中…" else "立即备份",
                        onClick = {
                            if (backupBusy) return@PrimaryCapsuleButton
                            backupBusy = true
                            scope.launch {
                                try {
                                    val file = withContext(Dispatchers.IO) { BackupManager.backup(context) }
                                    backups = BackupManager.listBackups()
                                    toast(if (file != null) "已备份到 ${file.absolutePath}" else "备份失败，请检查存储权限")
                                } finally {
                                    backupBusy = false
                                }
                            }
                        },
                        enabled = !backupBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SecondaryCapsuleButton(
                        text = "导入数据文件",
                        onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = !backupBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            CouiGroup(title = "导出日志") {
                Column(
                    Modifier.fillMaxWidth().padding(
                        horizontal = CouiPageDefaults.rowPadding,
                        vertical = CouiPageDefaults.contentPadding,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "扫描类日志包含 OCR 诊断、纠错记录、帧率记录和最近票据原图；" +
                            "其他功能日志包含崩溃记录、运行记录与数据规模摘要。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = colors.onSurfaceVariant,
                    )
                    SecondaryCapsuleButton(
                        text = "导出扫描类日志",
                        onClick = { requestExport(LogExporter.Kind.SCAN) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SecondaryCapsuleButton(
                        text = "导出其他功能日志",
                        onClick = { requestExport(LogExporter.Kind.OTHER) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (backups.isNotEmpty()) {
                CouiGroup(title = "最近备份") {
                    Column(
                        Modifier.fillMaxWidth().padding(
                            horizontal = CouiPageDefaults.rowPadding,
                            vertical = CouiPageDefaults.contentPadding,
                        ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        backups.take(5).forEach { file ->
                            Text(
                                file.name + "  ·  " + SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                                    .format(Date(file.lastModified())),
                                fontSize = 12.sp,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingMenuRow(
    title: String,
    value: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().couiMenuAnchor(anchor)) {
        CouiItem(
            onClick = { anchor.open { expanded = true } },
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
) {
    val colors = CouiTheme.colorScheme
    CouiItem(
        onClick = { onCheckedChange(!checked) },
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

package com.example.ticketocr.ui.result

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.PopupProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ticketocr.R
import com.example.ticketocr.data.FuzzyHint
import com.example.ticketocr.data.ScanMode
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.ocr.CompanyDictionary
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.TopBarActionButton
import com.example.ticketocr.ui.components.TopBarMenuAction
import com.example.ticketocr.ui.components.TopBarOverflowButton
import com.example.ticketocr.ui.components.ChevronIcon
import com.example.ticketocr.ui.components.QuantityInputDialog
import com.example.ticketocr.ui.components.SpecInputDialog
import com.example.ticketocr.inventory.InventoryRepository
import com.example.ticketocr.ui.components.QuantityMenuPopup
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.components.trimQtyText
import com.example.ticketocr.ui.components.DestructiveCapsuleButton
import com.example.ticketocr.ui.components.CollapsibleSectionHeader
import com.example.ticketocr.ui.components.ExitConfirmDialog
import com.example.ticketocr.ui.components.FirstBatchDialog
import com.example.ticketocr.ui.components.PhotoStreamAppendButtons
import com.example.ticketocr.ui.components.SecondaryCapsuleButton
import com.example.ticketocr.util.FirstBatchStore
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.PageGlassBackdropSource
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.rememberPageGlassBackdrop
import com.example.ticketocr.ui.gallery.GalleryActivity
import com.example.ticketocr.ui.viewer.ImageViewerActivity
import com.example.ticketocr.util.FramePerfLog
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.checkbox.Checkbox
import com.itos.coui.menu.CouiMenuAnchor
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu as CouiMenu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow

/**
 * 识别结果页与历史记录详情页共用布局（COUI 卡片表单）：
 *  - 上半屏：横向票据照片，当前表单对应照片高亮主题色边框；单击切换表单，长按查看原图；
 *  - 下半屏：双层横向分页——外层按票据左右滑动，内层按药品左右滑动；顶部标签快捷跳转；
 *  - 底部：大圆角矩形导出按钮（详情页可隐藏）。
 *
 * 可见字段在首次展示时一次性确定；必填字段（供应商 / 失效日期 / 数量 / 单价 / 总价）为空时红框提醒。
 *
 * @param editable 为 true 时字段值在渲染态直接编辑，不退回 Markdown 纯文本。
 * @param dirty 矩阵是否存在未保存修改；为 true 时顶栏显示保存按钮，退出前弹确认框。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TicketResultScreen(
    title: String,
    record: TicketRecord,
    matrix: List<List<MutableList<String>>>,
    editable: Boolean,
    dirty: Boolean = false,
    /** 有未保存修改时，返回是否先弹确认框；历史详情返回即自动落盘，不拦截。 */
    confirmOnExit: Boolean = true,
    onCellChange: ((itemIndex: Int, drugIndex: Int, fieldIndex: Int, value: String, live: Boolean) -> Unit)?,
    onDeleteDrug: ((itemIndex: Int, drugIndex: Int) -> Unit)? = null,
    /** 标题栏「+」：为指定票据补录一张空明细卡。 */
    onAddDrug: ((itemIndex: Int) -> Unit)? = null,
    onSave: (() -> Unit)? = null,
    onDiscard: (() -> Unit)? = null,
    onBack: () -> Unit,
    showExport: Boolean = true,
    onExport: (() -> Unit)? = null,
    /** 底部「导入库存」：把当前明细写入本地库存库。 */
    onImportInventory: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    onDeleteImage: ((itemIndex: Int) -> Unit)? = null,
    /** 西药明细卡「添加追溯码」：扫码返回后把码值并入指定分图 / 药品列。 */
    onBindTraceCodes: ((itemIndex: Int, drugIndex: Int, codes: List<String>) -> Unit)? = null,
    /** 搜索跳转锚点文本：滚动到命中药品卡并高亮；null 表示无定位要求。 */
    anchor: String? = null,
    /** 照片流最右侧「添加图片」：从系统相册选图后进入预览页。 */
    onAddImage: (() -> Unit)? = null,
    /** 照片流最右侧「再拍一张」：调用系统相机拍照后进入预览页。 */
    onRetakePhoto: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var traceBindTarget by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val traceCodeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val target = traceBindTarget
        traceBindTarget = null
        if (result.resultCode == Activity.RESULT_OK && target != null) {
            val codes = result.data
                ?.getStringArrayListExtra(GalleryActivity.EXTRA_RESULT_TRACE_CODES)
                .orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            if (codes.isEmpty()) {
                Toast.makeText(context, "未识别到追溯码", Toast.LENGTH_SHORT).show()
            } else {
                onBindTraceCodes?.invoke(target.first, target.second, codes)
                Toast.makeText(context, "已绑定 ${codes.size} 个追溯码", Toast.LENGTH_SHORT).show()
            }
        }
    }
    FramePerfLog.reset(context)
    FramePerfLog.d("page", "进入结果页 票据数=${matrix.size}")
    DisposableEffect(Unit) {
        FramePerfLog.startFrameProbe()
        onDispose { FramePerfLog.stopFrameProbe() }
    }
    val colors = CouiTheme.colorScheme
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    // 药品删除模式：进入后所有标签均显示删除角标。
    var deleteMode by remember { mutableStateOf(false) }
    // 图片选择模式：进入后照片可勾选，底部出现删除胶囊按钮。
    var selectMode by remember { mutableStateOf(false) }
    var selectedImages by remember { mutableStateOf<Set<Int>>(emptySet()) }
    // 照片流末尾追加按钮：必须作为 pageBlur 录制子树的兄弟节点叠加，不能放进正文内自采样。
    val showPhotoAppend = !selectMode && (onAddImage != null || onRetakePhoto != null)
    var photoRowTopPx by remember { mutableStateOf(0) }
    var photoRowHeightPx by remember { mutableStateOf(0) }
    var appendButtonHeightPx by remember { mutableStateOf(0) }
    val allSelected = selectedImages.isNotEmpty() &&
        selectedImages.size == record.imagePaths.size
    // 上下布局：当前聚焦的票据区块，用于照片边框高亮。
    var currentItem by remember { mutableStateOf(0) }
    // 每张票据当前选中的药品下标，用于药品 tab 主题色高亮。
    val selectedDrugs = remember { mutableStateMapOf<Int, Int>() }
    // 每张票据的折叠状态：true 表示明细已折叠。
    val collapsed = remember { mutableStateMapOf<Int, Boolean>() }
    // 退出前未保存修改的确认弹窗。
    var showExitDialog by remember { mutableStateOf(false) }

    // 字典形近 / 音近替换提示（瞬态内存数据，不落盘）；撤销即回填 OCR 原文并移除提示。
    val hintsState = remember { record.items.map { it.fuzzyHints.toMutableList() } }

    // 库存系统里同名药已用过的规格列表：西药规格字段点选复用；点击时才读取库存文件，避免每张卡组合都读盘。
    val inventorySpecsOf: (String) -> List<String> = remember(context) {
        { rawName ->
            val n = rawName.trim()
            if (n.isEmpty()) {
                emptyList()
            } else {
                runCatching {
                    InventoryRepository.load(context)
                        .filter { it.name.trim() == n && it.spec.isNotBlank() }
                        .map { it.spec.trim() }
                        .distinct()
                }.getOrDefault(emptyList())
            }
        }
    }

    fun fieldKeyOf(fieldIndex: Int): String? = when (fieldIndex) {
        MatrixSupport.F_NAME -> "name"
        MatrixSupport.F_ORIGIN -> "origin"
        MatrixSupport.F_SUPPLIER -> "supplier"
        else -> null
    }

    fun undoHint(itemIndex: Int, drugIndex: Int, fieldIndex: Int) {
        val key = fieldKeyOf(fieldIndex) ?: return
        val list = hintsState.getOrElse(itemIndex) { return }
        val hint = list.firstOrNull { it.fieldKey == key && it.rowIndex == drugIndex }
            ?: list.firstOrNull { it.fieldKey == key && it.rowIndex == -1 } ?: return
        onCellChange?.invoke(
            itemIndex,
            if (hint.rowIndex == -1) 0 else drugIndex,
            fieldIndex,
            hint.raw,
            false,
        )
        list.remove(hint)
        Toast.makeText(context, "已还原为识别原文，未加入字典", Toast.LENGTH_SHORT).show()
    }

    // 必填项（供应商 / 失效日期 / 数量 / 单价 / 总价）任一为空时，导出按钮置灰不可点。
    val requiredFilled = record.items.indices.all { ii ->
        val drugs = matrix.getOrElse(ii) { emptyList() }
        val fallbackSupplier = record.items.getOrElse(ii) { null }
            ?.fields?.get("供应商").orEmpty()
        drugs.isNotEmpty() && drugs.all { col ->
            val supplier = col.getOrElse(MatrixSupport.F_SUPPLIER) { "" }.ifBlank { fallbackSupplier }
            val originOk = MatrixSupport.isHerb(col) ||
                !isBlankValue(col.getOrElse(MatrixSupport.F_ORIGIN) { "" })
            !isBlankValue(supplier) &&
                originOk &&
                !isBlankValue(col.getOrElse(MatrixSupport.F_EXPIRY) { "" }) &&
                !isBlankValue(col.getOrElse(MatrixSupport.F_QTY) { "" }) &&
                !isBlankValue(col.getOrElse(MatrixSupport.F_PRICE) { "" }) &&
                !isBlankValue(col.getOrElse(MatrixSupport.F_AMOUNT) { "" })
        }
    }

    BackHandler {
        when {
            selectMode -> {
                selectMode = false
                selectedImages = emptySet()
            }
            deleteMode -> deleteMode = false
            confirmOnExit && dirty -> showExitDialog = true
            else -> onBack()
        }
    }

    Box(Modifier.fillMaxSize()) {
    val glassBackdrop = rememberPageGlassBackdrop(colors.background)
    PageGlassBackdropSource(glassBackdrop)
    // 正文层录制给底部浮动按钮做原生模糊采样；按钮作为外层兄弟节点，避免自采样。
    // 结果页内菜单/弹窗的材质源同样使用本页正文录制源，避免依赖 AppTheme 外层全屏录制源造成嵌套采样闪退。
    ProvideCouiMenuBackdrop(backdrop = glassBackdrop.backdrop) {
    Box(Modifier.fillMaxSize().capturePageBlur(glassBackdrop.blur)) {
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        AppTopBar(
            title = title,
            onBack = onBack,
            actions = {
            if (selectMode) {
                // 选择模式下右上角仅保留 COUI 复选框代表全选，其他动作钮全部隐藏。
                Box(
                    Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            selectedImages = if (allSelected) emptySet() else record.imagePaths.indices.toSet()
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Checkbox(checked = allSelected)
                }
            } else {
                    // 顺序：保存 ✓ → 更多（重新识别 / 选择）。
                    if (dirty && onSave != null) {
                        TopBarActionButton(
                            onClick = {
                                focusManager.clearFocus()
                                onSave()
                            },
                        ) {
                            Text(
                                text = "✓",
                                color = colors.accent,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 18.sp,
                            )
                        }
                    }
                    val moreActions = buildList {
                        if (onRefresh != null) add(TopBarMenuAction("refresh", "重新识别"))
                        if (onDeleteImage != null && !selectMode) add(TopBarMenuAction("select", "选择"))
                    }
                    if (moreActions.isNotEmpty()) {
                        TopBarOverflowButton(
                            actions = moreActions,
                            onAction = { key ->
                                when (key) {
                                    "refresh" -> {
                                        focusManager.clearFocus()
                                        onRefresh?.invoke()
                                    }
                                    "select" -> {
                                        selectMode = true
                                        selectedImages = emptySet()
                                    }
                                }
                            },
                        )
                    }
                }
            },
        )

        // 上下布局：LazyColumn 原生 stickyHeader 吸顶；定位用 LazyListState 的 item 索引。
        val listState = rememberLazyListState()
        // 滑动性能诊断：可见首项 / 偏移变化时打点，便于对齐录屏里的卡顿时刻。
        var perfFirstVisible by remember { mutableStateOf(-1) }
        LaunchedEffect(listState) {
            snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                .collect { (idx, off) ->
                    if (idx != perfFirstVisible) {
                        perfFirstVisible = idx
                        FramePerfLog.d("scroll", "可见首项切换 index=$idx offset=$off")
                    }
                }
        }
        // 每组在 LazyColumn 里的 stickyHeader item 索引，用于点击票据 / 药品 tab 定位。
        // 布局：每组 = 1 个 stickyHeader + 若干卡片 item，header 索引前缀累加得到。
        val groupHeaderIndex = remember(matrix) {
            val map = mutableMapOf<Int, Int>()
            var idx = 0
            matrix.forEachIndexed { i, cols ->
                if (cols.isEmpty()) return@forEachIndexed
                map[i] = idx
                idx += 1 + cols.size // stickyHeader + 每药品一个卡片 item
            }
            map
        }

        // 把 LazyColumn 线性 item 索引映射回 (票据下标, 药品下标)；落在组头时药品下标为 -1。
        fun locateItem(linear: Int): Pair<Int, Int>? {
            matrix.forEachIndexed { ii, cols ->
                if (cols.isEmpty()) return@forEachIndexed
                val h = groupHeaderIndex[ii] ?: return@forEachIndexed
                if (linear == h) return ii to -1
                if (linear in (h + 1)..(h + cols.size)) return ii to (linear - h - 1)
            }
            return null
        }

        // 滑动列表时反向联动：当前可见票据同步高亮照片条；可见药品同步选中对应 tab。
        // 滚动过程中不回写选中态，等列表停止滚动后再按当前可见项判定，避免自动滚动经过前一张卡时
        // tab 选中态先回切到第一个、再跳到目标 tab。
        LaunchedEffect(listState, matrix) {
            snapshotFlow {
                Triple(
                    listState.isScrollInProgress,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset,
                )
            }.collect { (scrolling, idx, off) ->
                if (scrolling) return@collect
                if (idx != perfFirstVisible) {
                    perfFirstVisible = idx
                    FramePerfLog.d("scroll", "滚动停止，可见首项 index=$idx offset=$off")
                }
                locateItem(idx)?.let { (ii, di) ->
                    currentItem = ii
                    if (di >= 0) selectedDrugs[ii] = di
                }
            }
        }

        // 搜索锚点命中的药品列（分图下标, 药品下标）。
        val anchorTarget: Pair<Int, Int>? = remember(matrix, anchor) {
            val a = anchor?.trim().orEmpty()
            if (a.isEmpty()) return@remember null
            outer@ for (ii in matrix.indices) {
                for (di in matrix[ii].indices) {
                    if (matrix[ii][di].any { it.contains(a, ignoreCase = true) }) {
                        return@remember ii to di
                    }
                }
            }
            null
        }
        LaunchedEffect(anchorTarget) {
            val (ii, di) = anchorTarget ?: return@LaunchedEffect
            kotlinx.coroutines.delay(100)
            val header = groupHeaderIndex[ii] ?: return@LaunchedEffect
            // 滚到该药品对应的卡片 item（header + 1 + di），让其进入视口。
            listState.animateScrollToItem(header + 1 + di)
        }

        // 上半屏：票据照片条，当前票据高亮；单击滚到对应单据，长按看原图。懒加载只组合可见缩略图。
        if (record.imagePaths.isNotEmpty()) {
            val photoScroll = rememberLazyListState()
            LaunchedEffect(currentItem) {
                photoScroll.animateScrollToItem(currentItem)
            }
            LazyRow(
                state = photoScroll,
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned {
                        photoRowTopPx = it.positionInRoot().y.toInt()
                        photoRowHeightPx = it.size.height
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(record.imagePaths) { index, path ->
                    val isCurrent = index == currentItem
                    val isSelected = selectedImages.contains(index)
                    Box(
                        modifier = Modifier
                            .border(
                                if (selectMode && isSelected) 2.dp
                                else if (isCurrent) 2.dp else 1.dp,
                                if (selectMode && isSelected) colors.accent
                                else if (isCurrent) colors.accent else colors.outlineVariant,
                                RoundedCornerShape(16.dp),
                            )
                            .padding(if (isCurrent || isSelected) 2.dp else 1.dp)
                            .combinedClickable(
                                onClick = {
                                    when {
                                        selectMode -> {
                                            selectedImages = if (isSelected) selectedImages - index
                                            else selectedImages + index
                                        }
                                        isCurrent -> ImageViewerActivity.launch(
                                            context, record.imagePaths, index,
                                        )
                                        else -> {
                                            currentItem = index
                                            val header = groupHeaderIndex[index]
                                            if (header != null) {
                                                scope.launch {
                                                    listState.animateScrollToItem(header)
                                                }
                                            }
                                        }
                                    }
                                },
                                onLongClick = {
                                    if (isCurrent && !selectMode) {
                                        selectMode = true
                                        selectedImages = selectedImages + index
                                    } else {
                                        ImageViewerActivity.launch(context, record.imagePaths, index)
                                    }
                                },
                            ),
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(path)
                                .size(280, 208)
                                .crossfade(false)
                                .build(),
                            contentDescription = "票据照片",
                            modifier = Modifier
                                .width(140.dp)
                                .height(104.dp)
                                .clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop,
                        )
                        if (selectMode) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp),
                            ) {
                                Checkbox(checked = isSelected)
                            }
                        }
                    }
                }
                if (showPhotoAppend) {
                    // 给右侧悬浮追加按钮预留滚动空间，滑到底时最后一张缩略图不被遮挡。
                    item(key = "photo_append_inset") { Spacer(Modifier.width(144.dp)) }
                }
            }
        }

        // 下半屏：LazyColumn 原生 stickyHeader 吸顶，框架处理吸顶与推挤，无自绘悬浮条、无抖动。
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = 104.dp,
            ),
        ) {
            record.items.forEachIndexed { itemIndex, item ->
                val drugCols = matrix.getOrElse(itemIndex) { emptyList() }
                if (drugCols.isEmpty()) return@forEachIndexed
                val isCollapsed = collapsed[itemIndex] == true
                val supplier = drugCols.firstOrNull()
                    ?.getOrElse(MatrixSupport.F_SUPPLIER) { "" }.orEmpty()
                    .ifBlank { item.fields?.get("供应商").orEmpty() }

                // 组头：标题 + tab，原生吸顶；带页面底色避免下方内容透出。
                stickyHeader(key = "header_$itemIndex") {
                    FramePerfLog.d("header", "组合 吸顶头 票$itemIndex")
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(colors.background),
                    ) {
                        TicketSectionHeader(
                            title = sectionTitle(itemIndex, supplier),
                            collapsed = isCollapsed,
                            onToggle = { collapsed[itemIndex] = !isCollapsed },
                            onAdd = onAddDrug?.let { add -> { add(itemIndex) } },
                        )
                        if (drugCols.size > 1) {
                            Spacer(Modifier.height(8.dp))
                            DrugSwitchBar(
                                titles = drugCols.mapIndexed { di, col -> MatrixSupport.title(col, di) },
                                selected = selectedDrugs[itemIndex] ?: 0,
                                deleteMode = deleteMode,
                                onToggleDeleteMode = { deleteMode = !deleteMode },
                                onSelect = { di ->
                                    selectedDrugs[itemIndex] = di
                                    val header = groupHeaderIndex[itemIndex]
                                    if (header != null) {
                                        scope.launch {
                                            listState.animateScrollToItem(header + 1 + di)
                                        }
                                    }
                                },
                                onDelete = { di -> onDeleteDrug?.invoke(itemIndex, di) },
                            )
                        }
                        // 吸顶头底部 8dp 底色间隔，避免 tab 直接贴着下方明细卡片。
                        Spacer(Modifier.height(8.dp))
                    }
                }

                // 药品卡片：每药品一个 item，保留展开 / 收起伸缩动画。
                drugCols.forEachIndexed { di, col ->
                    item(key = "card_${itemIndex}_$di") {
                        val perfName = col.getOrElse(MatrixSupport.F_NAME) { "未命名" }.ifBlank { "未命名" }
                        FramePerfLog.d("item", "组合 card 票$itemIndex 药$di [$perfName]")
                        AnimatedVisibility(
                            visible = !isCollapsed,
                            enter = expandVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                            exit = shrinkVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                        ) {
                            Box(Modifier.padding(top = if (di == 0) 16.dp else 0.dp, bottom = 16.dp)) {
                                DrugCard(
                                    col = col,
                                    drugIndex = di,
                                    hints = hintsState.getOrElse(itemIndex) { emptyList() },
                                    onUndoHint = { fieldIndex -> undoHint(itemIndex, di, fieldIndex) },
                                    editable = editable,
                                    highlight = anchorTarget?.let { it.first == itemIndex && it.second == di } == true,
                                    inventorySpecsOf = inventorySpecsOf,
                                    onCellChange = { fieldIndex, value, live ->
                                        onCellChange?.invoke(itemIndex, di, fieldIndex, value, live)
                                    },
                                    traceCodes = MatrixSupport.traceCodesOf(col),
                                    onAddTraceCode = if (
                                        editable && onBindTraceCodes != null && !MatrixSupport.isHerb(col)
                                    ) {
                                        {
                                            traceBindTarget = itemIndex to di
                                            traceCodeLauncher.launch(
                                                Intent(context, GalleryActivity::class.java)
                                                    .putExtra(GalleryActivity.EXTRA_MODE, ScanMode.BARCODE)
                                                    .putExtra(GalleryActivity.EXTRA_TRACE_BIND, true)
                                                    .putExtra(GalleryActivity.EXTRA_AUTO_CAMERA, true)
                                            )
                                        }
                                    } else null,
                                )
                            }
                        }
                    }
                }
            }
        }

    }
    }

    // 照片流追加按钮：挂在正文录制子树之外，作为兄弟节点消费 pageBlur 源，既有真实模糊又不自采样。
    if (showPhotoAppend && record.imagePaths.isNotEmpty() && photoRowTopPx > 0) {
        PhotoStreamAppendButtons(
            backdrop = glassBackdrop.backdrop,
            onAddImage = onAddImage ?: {},
            onRetakePhoto = onRetakePhoto ?: {},
            modifier = Modifier
                .align(Alignment.TopEnd)
                .onSizeChanged { appendButtonHeightPx = it.height }
                .offset {
                    // 整组按钮与照片流垂直中线对齐。
                    val centered = photoRowTopPx + (photoRowHeightPx - appendButtonHeightPx) / 2
                    IntOffset(0, centered)
                }
                .padding(end = 16.dp),
        )
    }

    // 底部操作区叠在正文之上，不铺不透明底色；正文可滚到按钮后方供原生模糊采样。
    if (selectMode && onDeleteImage != null) {
        val hasSelection = selectedImages.isNotEmpty()
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            DestructiveCapsuleButton(
                text = if (hasSelection) "删除所选照片（${selectedImages.size}）"
                else "选择要删除的照片",
                enabled = hasSelection,
                onClick = {
                    selectedImages.sortedDescending().forEach { onDeleteImage(it) }
                    selectMode = false
                    selectedImages = emptySet()
                },
                backdrop = glassBackdrop.backdrop,
            )
        }
    } else if (showExport && onImportInventory != null) {
        // 票据结果页只保留“导入库存”，作为整页一级操作；导出 txt 已移除。
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            PrimaryCapsuleButton(
                text = "导入库存",
                onClick = { onImportInventory?.invoke() },
                modifier = Modifier.fillMaxWidth(),
                backdrop = glassBackdrop.backdrop,
            )
        }
    }
    }
    }

    if (showExitDialog) {
        ExitConfirmDialog(
            onSave = {
                showExitDialog = false
                onSave?.invoke()
                onBack()
            },
            onDiscard = {
                showExitDialog = false
                onDiscard?.invoke()
                onBack()
            },
            onCancel = { showExitDialog = false },
        )
    }
}

/**
 * 单张票据的分组标题栏：标题 + 折叠箭头，点击折叠 / 展开本组明细。
 * 主体复用 [CollapsibleSectionHeader]，历史页按日分组也用同一套交互。
 */
@Composable
private fun TicketSectionHeader(
    title: String,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onAdd: (() -> Unit)? = null,
) {
    val colors = CouiTheme.colorScheme
    CollapsibleSectionHeader(
        title = title,
        collapsed = collapsed,
        onToggle = onToggle,
        trailing = {
            if (onAdd != null) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onAdd() }
                        .padding(8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "+",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accent,
                    )
                }
            }
        },
    )
}

/** 同一票据内多张药品的顶部标签切换条；长按进入删除模式，所有标签均显示删除角标。 */
@Composable
private fun DrugSwitchBar(
    titles: List<String>,
    selected: Int,
    deleteMode: Boolean,
    onToggleDeleteMode: () -> Unit,
    onSelect: (Int) -> Unit,
    onDelete: (Int) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val scrollState = rememberScrollState()
    // 每个标签在滚动内容里的起止 x，用于把当前选中标签自动滚进可视区。
    val tabBounds = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }

    LaunchedEffect(selected, titles.size) {
        val bounds = tabBounds[selected] ?: return@LaunchedEffect
        val viewport = scrollState.viewportSize
        if (viewport <= 0) return@LaunchedEffect
        val center = (bounds.first + bounds.second) / 2
        val target = (center - viewport / 2).coerceIn(0, scrollState.maxValue)
        if (target != scrollState.value) scrollState.animateScrollTo(target)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        titles.forEachIndexed { index, title ->
            val isSel = index == selected
            Box(
                modifier = Modifier
                    .onGloballyPositioned { coords ->
                        val start = coords.positionInParent().x.toInt()
                        val bounds = start to (start + coords.size.width)
                        if (tabBounds[index] != bounds) tabBounds[index] = bounds
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (isSel) colors.accent.copy(alpha = 0.14f) else colors.container,
                    )
                    .border(
                        if (isSel) 1.5.dp else 0.dp,
                        if (isSel) colors.accent else Color.Transparent,
                        RoundedCornerShape(16.dp),
                    )
                    .combinedClickable(
                        onClick = { onSelect(index) },
                        onLongClick = onToggleDeleteMode,
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSel) colors.accent else colors.onSurface,
                    modifier = Modifier.padding(end = if (deleteMode) 10.dp else 0.dp),
                )
                if (deleteMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-4).dp)
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(DeleteRed)
                            .clickable { onDelete(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "×",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/** 单张药品卡片：卡头药名 + 副标，卡内纵向可编辑字段行。 */
@Composable
private fun DrugCard(
    col: List<String>,
    drugIndex: Int,
    hints: List<FuzzyHint>,
    onUndoHint: (fieldIndex: Int) -> Unit,
    editable: Boolean,
    highlight: Boolean = false,
    inventorySpecsOf: (String) -> List<String> = { emptyList() },
    onCellChange: ((fieldIndex: Int, value: String, live: Boolean) -> Unit)?,
    traceCodes: List<String> = emptyList(),
    onAddTraceCode: (() -> Unit)? = null,
) {
    val colors = CouiTheme.colorScheme
    // 饮片 / 成药判定随药名编辑实时重算：饮片显示产地，成药切换为生产厂商（必填）。
    val herb = MatrixSupport.isHerb(col)
    val name = col.getOrElse(MatrixSupport.F_NAME) { "" }.ifBlank { "未命名药品" }
    // 组合序号：普通数组计数，元素自增不触发 Compose 重组（切忌用 mutableState 在组合体内读改写，会自调度循环重组）。
    val composeCounter = remember { intArrayOf(0) }
    composeCounter[0] += 1
    FramePerfLog.d("card", "DrugCard 进入 [$name] herb=$herb 第${composeCounter[0]}次组合")

    // 供应商 / 失效日期 / 数量 / 单价 / 金额、药品名称始终展示（药名必填，清空也保留输入框）；
    // 产地字段：饮片填产地，成品药恢复显示为生产厂家；其余字段按当前值是否为空显隐。
    val visibleFields = FORM_FIELDS.filter { (fieldIndex, _) ->
        when (fieldIndex) {
            MatrixSupport.F_SUPPLIER, MatrixSupport.F_EXPIRY,
            MatrixSupport.F_QTY, MatrixSupport.F_PRICE, MatrixSupport.F_AMOUNT,
            MatrixSupport.F_NAME -> true
            // 西药显示规格（必填）；中药饮片规格固定 kg，不展示。
            MatrixSupport.F_SPEC -> !herb
            MatrixSupport.F_ORIGIN -> !herb
            else -> !isBlankValue(col.getOrElse(fieldIndex) { "" })
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        border = if (highlight) androidx.compose.foundation.BorderStroke(1.5.dp, colors.accent) else null,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(
                name,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )

            Spacer(Modifier.height(4.dp))
            FramePerfLog.d("card", "[$name] 字段数=${visibleFields.size}")
            visibleFields.forEach { (fieldIndex, label) ->
                val kind = MatrixSupport.fieldKind(fieldIndex, col)
                val displayLabel = if (fieldIndex == MatrixSupport.F_ORIGIN) {
                    if (herb) "产地" else "生产厂商"
                } else label
                val hintKey = when (fieldIndex) {
                    MatrixSupport.F_NAME -> "name"
                    MatrixSupport.F_ORIGIN -> "origin"
                    MatrixSupport.F_SUPPLIER -> "supplier"
                    else -> null
                }
                val fieldHint = hintKey?.let { k ->
                    val h = hints.firstOrNull { it.fieldKey == k && it.rowIndex == drugIndex }
                        ?: hints.firstOrNull { it.fieldKey == k && it.rowIndex == -1 }
                    // 用户已手动改过该字段（值不再是标准名），不再展示撤销提示。
                    if (h != null && col.getOrElse(fieldIndex) { "" } != h.standard) null else h
                }
                // 字段会随饮片 / 西药切换增减，必须按字段下标固定 key，避免输入框状态串到别的字段。
                key(fieldIndex) {
                    FieldRow(
                        fieldIndex = fieldIndex,
                        label = displayLabel,
                        value = col.getOrElse(fieldIndex) { "" },
                        col = col,
                        kind = kind,
                        editable = editable,
                        hint = fieldHint,
                        onUndoHint = { onUndoHint(fieldIndex) },
                        inventorySpecsOf = inventorySpecsOf,
                        onLiveChange = { value -> onCellChange?.invoke(fieldIndex, value, true) },
                        onCommit = { value -> onCellChange?.invoke(fieldIndex, value, false) },
                    )
                }
            }
            if (onAddTraceCode != null) {
                Spacer(Modifier.height(8.dp))
                if (traceCodes.isNotEmpty()) {
                    Text(
                        text = "已绑定 ${traceCodes.size} 个追溯码",
                        fontSize = 11.sp,
                        color = colors.accent,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                // 卡片正文参与整页模糊录制，不能再用整页采样源，否则会自采样；
                // 用药品卡自身底色作为局部源，COUI 原生按钮的玻璃表面与按压反馈照常生效。
                val cardBackdrop = rememberCouiBackdrop(drawSource = { drawRect(colors.card) })
                PrimaryCapsuleButton(
                    text = "添加追溯码",
                    onClick = onAddTraceCode,
                    modifier = Modifier.fillMaxWidth(),
                    backdrop = cardBackdrop,
                )
            }
        }
    }
}

@Composable
private fun FieldRow(
    fieldIndex: Int,
    label: String,
    value: String,
    col: List<String>,
    kind: MatrixSupport.FieldKind,
    editable: Boolean,
    hint: FuzzyHint? = null,
    onUndoHint: (() -> Unit)? = null,
    inventorySpecsOf: (String) -> List<String> = { emptyList() },
    onLiveChange: (String) -> Unit,
    onCommit: (String) -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val required = MatrixSupport.isRequired(fieldIndex, col)
    FramePerfLog.d("field", "字段[$label] kind=$kind value=\"$value\"")
    val dictBound = kind != MatrixSupport.FieldKind.PLAIN
    var text by remember { mutableStateOf(if (isBlankValue(value)) "" else value) }
    var focused by remember { mutableStateOf(false) }
    // 点选候选 / 新增后置起；只有再次增删字符才重新展开联想。
    var dismissed by remember { mutableStateOf(false) }
    val menuAnchor = rememberCouiMenuAnchor()
    // 新增企业后待确认首营材料的企业名；非空时弹出确认框。
    var firstBatchCompany by remember { mutableStateOf<String?>(null) }
    // 打开弹窗时的药品名快照：用户先改药名、再新增供货商时，待收清单必须写改后的名称。
    var firstBatchDrugName by remember { mutableStateOf("") }
    fun askFirstBatch(company: String) {
        firstBatchDrugName = col.getOrElse(MatrixSupport.F_NAME) { "" }.trim()
            .ifBlank { "未命名药品" }
        firstBatchCompany = company
    }

    LaunchedEffect(value) { if (!focused) text = if (isBlankValue(value)) "" else value }

    val query = text.trim()
    // 候选只在聚焦后才遍历字典；未聚焦（卡片滑入 / 滚动经过）时直接空列表，避免每张卡滑入都跑两次字典检索。
    val candidates = remember(query, kind, focused) {
        if (!focused) {
            emptyList()
        } else {
            FramePerfLog.measure("search", "候选查询 kind=$kind q=\"$query\"") {
                when (kind) {
                    MatrixSupport.FieldKind.NAME -> DrugDictionary.search(query)
                    MatrixSupport.FieldKind.COMPANY -> CompanyDictionary.search(query)
                    MatrixSupport.FieldKind.PLAIN -> emptyList()
                }
            }
        }
    }
    // 字典中已有与输入完全同名的项时，不再显示“新增到字典”。
    val exactMatched = candidates.any { it.equals(query, ignoreCase = true) }
    val missing = required && isBlankValue(text)
    val showSuggest = dictBound && focused && query.isNotEmpty() && !dismissed
    val showAdd = dictBound && focused && query.length >= 2 && !dismissed && !exactMatched

    // 失效日期的必填红字由 DateFieldRow 内部统一绘制，外层不再重复一行。
    // 失效日期有自身“点按补全”提示，数量与西药规格有菜单行内的必填提示，不再叠加外层通用提示。
    val showOuterMissing = missing &&
        fieldIndex != MatrixSupport.F_EXPIRY &&
        fieldIndex != MatrixSupport.F_QTY &&
        fieldIndex != MatrixSupport.F_SPEC

    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        // 第一行：字段名只与输入框本体中线对齐。
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
                color = CouiTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(96.dp),
            )
            Box(Modifier.weight(1f)) {
                when {
                    !editable -> Text(
                        text = value,
                        fontSize = 14.sp,
                        color = CouiTheme.colorScheme.onSurface,
                    )

                    fieldIndex == MatrixSupport.F_EXPIRY -> DateMenuRow(
                        value = value,
                        required = required,
                        onLiveChange = onLiveChange,
                        onCommit = onCommit,
                    )

                    fieldIndex == MatrixSupport.F_QTY -> QtyMenuRow(
                        value = value,
                        herb = MatrixSupport.isHerb(col),
                        required = required,
                        onCommit = onCommit,
                    )

                    // 西药规格：点选库存同名药已有规格，或走自定义输入弹窗。
                    fieldIndex == MatrixSupport.F_SPEC -> SpecMenuRow(
                        value = value,
                        drugName = col.getOrElse(MatrixSupport.F_NAME) { "" },
                        required = required,
                        specsOf = inventorySpecsOf,
                        onCommit = onCommit,
                    )

                    else -> DictBody(
                        text = text,
                        focused = focused,
                        missing = missing,
                        anchor = menuAnchor,
                        keyboardType = if (fieldIndex == MatrixSupport.F_QTY ||
                            fieldIndex == MatrixSupport.F_PRICE ||
                            fieldIndex == MatrixSupport.F_AMOUNT
                        ) KeyboardType.Decimal else KeyboardType.Text,
                        onValueChange = { raw ->
                            text = raw
                            dismissed = false
                            onLiveChange(raw)
                        },
                        onFocusChange = { state ->
                            focused = state
                            if (!state) onCommit(text)
                        },
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    )
                }
            }
        }

        // 附属层：红字提示与候选列表缩进至输入框左缘，不参与第一行中线对齐。
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Spacer(Modifier.width(96.dp))
            Column(Modifier.weight(1f)) {
                if (showOuterMissing) {
                    Text(
                        text = "必填，请填写",
                        fontSize = 11.sp,
                        color = DateError,
                    )
                }

                if (hint != null) {
                    Text(
                        text = "根据“${hint.raw}”由形近字匹配而来，仍然使用“${hint.raw}”？",
                        fontSize = 11.sp,
                        color = CouiTheme.colorScheme.accent,
                        modifier = Modifier.clickable { onUndoHint?.invoke() },
                    )
                }

                // 企业名新增项带后缀二级子菜单（COUI menu children）；药品名新增项无子菜单，点击直接入库。
                val suffixChildren: List<CouiMenuItem<SuggestionEntry>> =
                    if (kind == MatrixSupport.FieldKind.COMPANY) {
                        CompanyDictionary.SUFFIX_PRESETS.map { suffix ->
                            val full = appendSuffix(query, suffix)
                            CouiMenuItem(
                                value = SuggestionEntry(full, false, full, persist = true),
                                // 二级菜单只列后缀本身，已输入的字号由弹层上方的输入框承担。
                                text = suffix,
                                enabled = true,
                            )
                        } + CouiMenuItem(
                            value = SuggestionEntry("不选后缀，直接新增", true, query, persist = true),
                            text = "不选后缀，直接新增",
                            enabled = true,
                        )
                    } else {
                        emptyList()
                    }

                // 药品名新增项带四类子菜单（常用 / 普通 × 西药 / 中药），为库存管理分档；
                // 原始清单带“*”前缀的药品已标记为常用药。
                val categoryChildren: List<CouiMenuItem<SuggestionEntry>> =
                    if (kind == MatrixSupport.FieldKind.NAME) {
                        DRUG_CATEGORIES.mapIndexed { i, c ->
                            CouiMenuItem(
                                value = SuggestionEntry(c.label, false, query, categoryPick = i),
                                text = c.label,
                                enabled = true,
                            )
                        }
                    } else {
                        emptyList()
                    }

                val menuItems = buildList {
                    candidates.forEach {
                        add(CouiMenuItem(value = SuggestionEntry(it, false, it), text = it, enabled = true))
                    }
                    if (showAdd) {
                        add(
                            CouiMenuItem(
                                value = SuggestionEntry("新增「$query」", true, query, persist = true),
                                text = "新增「$query」",
                                enabled = true,
                                children = suffixChildren + categoryChildren,
                            ),
                        )
                    }
                }
                // 候选浮层只在聚焦且有候选时才组合；未聚焦 / 未展开时跳过菜单节点，
                // 避免 LazyColumn 滑过卡片时每张卡片都挂载多个菜单 anchor 浮层造成首帧掉帧。
                if (showSuggest) {
                    CouiMenu(
                        expanded = showSuggest,
                        onDismissRequest = { dismissed = true },
                        items = menuItems,
                        onItemClick = { picked ->
                            // 带子菜单的父级项：由库展开二级面板，不在此入库。
                            if (picked.children.isNotEmpty()) return@CouiMenu
                            val entry = picked.value
                            when {
                                // 药品四分类子项：按所选类别写入字典并打上常用 / 饮片标签。
                                entry.categoryPick >= 0 -> {
                                    val c = DRUG_CATEGORIES[entry.categoryPick]
                                    val added = DrugDictionary.add(entry.value, herb = c.herb, common = c.common)
                                    dismissed = true
                                    onCommit(entry.value)
                                    Toast.makeText(
                                        context,
                                        if (added) "已加入字典（${c.label}）" else "字典中已有该药品",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                                entry.accent -> {
                                    val added = when (kind) {
                                        MatrixSupport.FieldKind.NAME -> DrugDictionary.add(entry.value)
                                        MatrixSupport.FieldKind.COMPANY -> CompanyDictionary.add(entry.value)
                                        MatrixSupport.FieldKind.PLAIN -> false
                                    }
                                    if (added) {
                                        dismissed = true
                                        onCommit(entry.value)
                                        if (kind == MatrixSupport.FieldKind.COMPANY &&
                                            fieldIndex == MatrixSupport.F_SUPPLIER
                                        ) {
                                            askFirstBatch(entry.value)
                                        }
                                        Toast.makeText(context, "已加入字典", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                entry.persist -> {
                                    CompanyDictionary.add(entry.value)
                                    text = entry.value
                                    dismissed = true
                                    onCommit(entry.value)
                                    // 供应商字段新增企业：询问是否已收到首营材料。
                                    if (kind == MatrixSupport.FieldKind.COMPANY &&
                                        fieldIndex == MatrixSupport.F_SUPPLIER
                                    ) {
                                        askFirstBatch(entry.value)
                                    }
                                }
                                else -> {
                                    text = entry.value
                                    dismissed = true
                                    onCommit(entry.value)
                                }
                            }
                        },
                        anchor = menuAnchor,
                        offset = DpOffset(0.dp, 8.dp),
                        properties = PopupProperties(focusable = false),
                        showSelectionCheckmark = false,
                    )
                }
            }
        }

        // 首营材料确认：新增企业名后询问，未收到则写入待收清单。
        firstBatchCompany?.let { company ->
            FirstBatchDialog(
                company = company,
                onReceived = { firstBatchCompany = null },
                onMissing = {
                    val file = FirstBatchStore.append(context, firstBatchDrugName, company)
                    firstBatchCompany = null
                    Toast.makeText(
                        context,
                        if (file != null) "已记入待收首营资料清单" else "写入待收清单失败",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onCancel = { firstBatchCompany = null },
            )
        }
    }
}

/** 字典联想输入框本体：仅渲染输入框，候选与提示由 [FieldRow] 放在内容列内。 */
@Composable
private fun DictBody(
    text: String,
    focused: Boolean,
    missing: Boolean,
    keyboardType: KeyboardType = KeyboardType.Text,
    anchor: CouiMenuAnchor? = null,
    onValueChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onNext: (() -> Unit)? = null,
) {
    val colors = CouiTheme.colorScheme
    val valueState = remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    LaunchedEffect(text) {
        if (valueState.value.text != text) {
            valueState.value = TextFieldValue(text, TextRange(text.length))
        }
    }
    Row(
        Modifier
            .then(if (anchor != null) Modifier.couiMenuAnchor(anchor) else Modifier)
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.container)
            .border(
                1.dp,
                when {
                    missing -> DateError
                    focused -> colors.accent
                    else -> colors.outlineVariant
                },
                RoundedCornerShape(16.dp),
            )
            .onFocusChanged { state ->
                if (state.isFocused) {
                    val cur = valueState.value
                    valueState.value = cur.copy(selection = TextRange(cur.text.length))
                }
                onFocusChange(state.isFocused)
            }
            .padding(start = 12.dp, end = 0.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = valueState.value,
            onValueChange = {
                valueState.value = it
                onValueChange(it.text)
            },
            modifier = Modifier.weight(1f),
            textStyle = TextStyle(fontSize = 14.sp, color = colors.onSurface),
            cursorBrush = SolidColor(colors.onSurface),
            singleLine = false,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { onNext?.invoke() }),
        )
        if (text.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clickable {
                        valueState.value = TextFieldValue("", TextRange(0))
                        onValueChange("")
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = com.itos.coui.icons.CouiIcons.Filled.Close,
                    contentDescription = "清空",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 联想候选 / 新增条目：[accent] 为新增到字典项，[value] 为回填到输入框的实际值。 */
/** 联想候选 / 新增条目：[accent] 为新增到字典项，[value] 回填到输入框的实际值；[persist] 提交时是否写入字典。 */
private data class SuggestionEntry(
    val label: String,
    val accent: Boolean,
    val value: String,
    val persist: Boolean = false,
    /** 药品新增二级菜单的类别下标（0 常用西药 / 1 常用中药 / 2 普通西药 / 3 普通中药）；-1 表示非药品分类项。 */
    val categoryPick: Int = -1,
)

/** 药品新增的分类选项：常用 / 普通与西药 / 中药交叉四类，供库存管理分档预警。 */
private data class DrugCategory(val label: String, val herb: Boolean, val common: Boolean)

private val DRUG_CATEGORIES = listOf(
    DrugCategory("常用西药", herb = false, common = true),
    DrugCategory("常用中药", herb = true, common = true),
    DrugCategory("普通西药", herb = false, common = false),
    DrugCategory("普通中药", herb = true, common = false),
)

/** 把后缀拼接到企业字号后；字号已以该后缀结尾时不重复追加。 */
private fun appendSuffix(name: String, suffix: String): String {
    val base = name.trim()
    if (base.isEmpty()) return suffix
    if (base.endsWith(suffix)) return base
    return base + suffix
}

/**
 * 失效日期：年 / 月 / 日三段下拉选择，不再手输。
 *  - 年份菜单只列今年起五年；日期菜单把当月月末日排在最前；
 *  - 识别值为空时以当前真实日期兜底并立即回写，保证必填项可用。
 */
@Composable
private fun DateMenuRow(
    value: String,
    required: Boolean = false,
    onLiveChange: (String) -> Unit = {},
    onCommit: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val cal = remember { java.util.Calendar.getInstance() }
    val thisYear = remember { cal.get(java.util.Calendar.YEAR) }
    val thisMonth = remember { cal.get(java.util.Calendar.MONTH) + 1 }
    val thisDay = remember { cal.get(java.util.Calendar.DAY_OF_MONTH) }

    val init = remember(value) { splitDate(if (isBlankValue(value)) "" else value) }
    var year by remember { mutableStateOf(init.first.toIntOrNull()?.takeIf { it >= thisYear } ?: thisYear) }
    var month by remember { mutableStateOf(init.second.toIntOrNull()?.takeIf { it in 1..12 } ?: thisMonth) }
    var day by remember { mutableStateOf(init.third.toIntOrNull()?.takeIf { it in 1..31 } ?: thisDay) }

    fun commit() {
        val maxDay = daysInMonth(year, month)
        if (day > maxDay) day = maxDay
        onCommit("%04d-%02d-%02d".format(year, month, day))
    }

    LaunchedEffect(value) {
        val v = if (isBlankValue(value)) "" else value
        if (v.isBlank()) return@LaunchedEffect
        val (y, m, d) = splitDate(v)
        y.toIntOrNull()?.takeIf { it >= thisYear }?.let { year = it }
        m.toIntOrNull()?.takeIf { it in 1..12 }?.let { month = it }
        d.toIntOrNull()?.takeIf { it in 1..31 }?.let { day = it.coerceAtMost(daysInMonth(year, month)) }
    }
    // 识别为空 → 用当前日期兜底并落值（按实时写入处理，不把整张票据标成已编辑）。
    LaunchedEffect(Unit) {
        if (isBlankValue(value)) {
            val maxDay = daysInMonth(year, month)
            if (day > maxDay) day = maxDay
            onLiveChange("%04d-%02d-%02d".format(year, month, day))
        }
    }

    val missing = required && isBlankValue(value)
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            DatePickSegment(
                text = "%04d".format(year),
                suffix = "年",
                weight = 1.35f,
                invalid = missing,
                items = (thisYear..thisYear + 5).map {
                    CouiMenuItem(value = it, text = "${it} 年", enabled = true, selected = it == year)
                },
                onPick = { year = it; commit() },
            )
            Text("-", color = colors.onSurfaceVariant)
            DatePickSegment(
                text = "%02d".format(month),
                suffix = "月",
                weight = 1f,
                invalid = missing,
                items = (1..12).map {
                    CouiMenuItem(value = it, text = "%02d 月".format(it), enabled = true, selected = it == month)
                },
                onPick = { month = it; commit() },
            )
            Text("-", color = colors.onSurfaceVariant)
            DatePickSegment(
                text = "%02d".format(day),
                suffix = "日",
                weight = 1f,
                invalid = missing,
                items = dayMenuItems(year, month, selectedDay = day),
                onPick = { day = it; commit() },
            )
        }
        if (missing) {
            Text(
                text = "必填，请选择",
                fontSize = 11.sp,
                color = DateError,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}


/** 数量字段：点击弹 COUI 菜单快速选量，或「自定义」走 COUI 下划线输入框；识别值直接兜底显示。 */
@Composable
private fun QtyMenuRow(
    value: String,
    herb: Boolean,
    required: Boolean,
    onCommit: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val unit = if (herb) "kg" else "盒"
    val presets = if (herb) {
        listOf(0.25, 0.5, 1.0, 1.5, 2.0)
    } else {
        listOf(3.0, 5.0, 10.0, 15.0, 20.0, 30.0, 50.0)
    }
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    var customOpen by remember { mutableStateOf(false) }
    val missing = required && isBlankValue(value)

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .couiMenuAnchor(anchor)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.container)
                .border(
                    1.dp,
                    if (missing) DateError else colors.outlineVariant,
                    RoundedCornerShape(12.dp),
                )
                .clickable { anchor.open { expanded = true } }
                .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                if (isBlankValue(value)) "请选择" else value,
                fontSize = 14.sp,
                color = if (isBlankValue(value)) colors.onSurfaceVariant else colors.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(unit, fontSize = 11.sp, color = colors.onSurfaceVariant)
                Icon(
                    painter = painterResource(R.drawable.ic_type_arrow),
                    contentDescription = "选择数量",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp).size(14.dp),
                )
            }
        }
        if (missing) {
            Text(
                "必填，请选择或输入",
                fontSize = 11.sp,
                color = DateError,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }

    QuantityMenuPopup(
        expanded = expanded,
        anchor = anchor,
        unit = unit,
        presets = presets,
        onDismiss = { expanded = false },
        onPick = { q -> onCommit(trimQtyText(q)) },
        onCustom = { customOpen = true },
        selectedQty = value.trim().toDoubleOrNull(),
    )

    if (customOpen) {
        QuantityInputDialog(
            unit = unit,
            stockLabel = null,
            decimals = 2,
            onDismiss = { customOpen = false },
            onConfirm = { raw ->
                customOpen = false
                onCommit(raw)
            },
        )
    }
}

/**
 * 西药规格字段：默认显示识别到的规格；点击弹 COUI 菜单，列出库存系统里同名药已有规格（可直接点选复用）
 * 与「自定义…」项，点自定义弹出 COUI 输入型确认弹窗。
 */
@Composable
private fun SpecMenuRow(
    value: String,
    drugName: String,
    required: Boolean,
    specsOf: (String) -> List<String>,
    onCommit: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    var customOpen by remember { mutableStateOf(false) }
    var inventorySpecs by remember { mutableStateOf<List<String>>(emptyList()) }
    val missing = required && isBlankValue(value)
    val cur = if (isBlankValue(value)) "" else value.trim()
    val menuItems = buildList {
        inventorySpecs.forEach { s ->
            add(CouiMenuItem(value = s, text = s, selected = s == cur, enabled = true))
        }
        add(CouiMenuItem(value = CUSTOM_SPEC_VALUE, text = "自定义…", enabled = true))
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .couiMenuAnchor(anchor)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.container)
                .border(
                    1.dp,
                    if (missing) DateError else colors.outlineVariant,
                    RoundedCornerShape(12.dp),
                )
                .clickable {
                    // 点击时才读库存：拿到同名药已用规格（排除自定义项本身）。
                    inventorySpecs = specsOf(drugName).filter { it != CUSTOM_SPEC_VALUE }
                    anchor.open { expanded = true }
                }
                .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                if (cur.isEmpty()) "请选择或自定义" else cur,
                fontSize = 14.sp,
                color = if (cur.isEmpty()) colors.onSurfaceVariant else colors.onSurface,
            )
            Icon(
                painter = painterResource(R.drawable.ic_type_arrow),
                contentDescription = "选择规格",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
        }
        if (missing) {
            Text(
                text = "必填，请选择或自定义",
                fontSize = 11.sp,
                color = DateError,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
    CouiMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        items = menuItems,
        onItemClick = { picked ->
            expanded = false
            if (picked.value == CUSTOM_SPEC_VALUE) {
                customOpen = true
            } else {
                onCommit(picked.value)
            }
        },
        anchor = anchor,
        offset = DpOffset(0.dp, 6.dp),
        properties = PopupProperties(focusable = false),
        showSelectionCheckmark = false,
    )
    if (customOpen) {
        SpecInputDialog(
            initial = cur,
            onDismiss = { customOpen = false },
            onConfirm = { v ->
                customOpen = false
                if (v.isNotBlank()) onCommit(v.trim())
            },
        )
    }
}

private const val CUSTOM_SPEC_VALUE = "\u0000custom_spec"

/** 单段日期选择框：数值 + 上下箭头，点击弹 COUI 菜单。 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.DatePickSegment(
    text: String,
    suffix: String,
    weight: Float,
    invalid: Boolean,
    items: List<CouiMenuItem<Int>>,
    onPick: (Int) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier
            .weight(weight)
            .couiMenuAnchor(anchor)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.container)
            .border(
                1.dp,
                if (invalid) DateError else colors.outlineVariant,
                RoundedCornerShape(12.dp),
            )
            .clickable { anchor.open { expanded = true } }
            .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, fontSize = 14.sp, color = colors.onSurface)
            Text(suffix, fontSize = 10.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 1.dp))
        }
        Icon(
            painter = painterResource(R.drawable.ic_type_arrow),
            contentDescription = "选择$suffix",
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
    }
    CouiMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        items = items,
        onItemClick = { picked ->
            // 带子菜单的父级项（上旬 / 中旬 / 下旬）由 COUI 展开二级菜单，不直接选中日期。
            if (picked.children.isNotEmpty()) return@CouiMenu
            expanded = false
            onPick(picked.value)
        },
        anchor = anchor,
        offset = DpOffset(0.dp, 6.dp),
        properties = PopupProperties(focusable = false),
        showSelectionCheckmark = false,
    )
}

/** 某年某月的天数。 */
private fun daysInMonth(year: Int, month: Int): Int {
    val cal = java.util.Calendar.getInstance()
    cal.clear()
    cal.set(year, month - 1, 1)
    return cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
}

/**
 * 日期菜单项：顶层四项 —— 详细的月末日期（具体到日）、上旬（父菜单，1–10 日）、
 * 中旬（父菜单，11–20 日）、下旬（父菜单，21 日至月末）；点击父菜单由 COUI menu 展开对应日期。
 */
private fun dayMenuItems(year: Int, month: Int, selectedDay: Int? = null): List<CouiMenuItem<Int>> {
    val max = daysInMonth(year, month)
    val monthEnd = CouiMenuItem(
        value = max,
        text = "%04d-%02d-%02d（月末）".format(year, month, max),
        enabled = true,
        selected = selectedDay == max,
    )
    fun group(label: String, range: IntRange): CouiMenuItem<Int> = CouiMenuItem(
        value = -1,
        text = label,
        enabled = true,
        selected = selectedDay != null && selectedDay in range,
        children = range.map { d ->
            CouiMenuItem(
                value = d,
                text = "%02d 日".format(d),
                enabled = true,
                selected = d == selectedDay,
            )
        },
    )
    return listOf(
        monthEnd,
        group("上旬（01–10 日）", 1..10),
        group("中旬（11–20 日）", 11..20),
        group("下旬（21–%d 日）".format(max), 21..max),
    )
}

/** 卡片表单展示字段：下标与 [TemplateModel.COLUMNS] 对齐。
 *  规格仅西药展示（必填），中药饮片固定 kg 不展示；购入单位 / 批号仅参与解析与导出。 */
private val FORM_FIELDS: List<Pair<Int, String>> = listOf(
    MatrixSupport.F_NAME to "药品名称",
    MatrixSupport.F_SPEC to "规格",
    MatrixSupport.F_QTY to "数量",
    MatrixSupport.F_PRICE to "单价",
    MatrixSupport.F_AMOUNT to "总价",
    MatrixSupport.F_EXPIRY to "失效日期",
    15 to "批准文号",
    MatrixSupport.F_ORIGIN to "产地",
    MatrixSupport.F_SUPPLIER to "供应商",
)

private val DateError = Color(0xFFE5484D)
private val DeleteRed = Color(0xFFE5484D)

/** 年 4 位、月 1–12、日 1–31；允许月日单位数。 */
/** 失效日期允许的最大年份：当前年份 +5（如 2026 年最多到 2031 年）。 */
private val MAX_EXPIRY_YEAR: Int
    get() = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 5

private fun isValidParts(year: String, month: String, day: String): Boolean {
    if (year.length != 4) return false
    val yi = year.toIntOrNull() ?: return false
    if (yi > MAX_EXPIRY_YEAR) return false
    val mi = month.toIntOrNull() ?: return false
    val di = day.toIntOrNull() ?: return false
    return month.isNotEmpty() && day.isNotEmpty() && mi in 1..12 && di in 1..31
}

/** 部分录入合法：已填片段各自格式合法，至少填了一段；允许月 / 日暂缺。 */
private fun isValidPartial(year: String, month: String, day: String): Boolean {
    if (year.isNotEmpty() && (year.length != 4 || year.toIntOrNull() == null)) return false
    if (month.isNotEmpty()) {
        val mi = month.toIntOrNull() ?: return false
        if (mi !in 1..12) return false
    }
    if (day.isNotEmpty()) {
        val di = day.toIntOrNull() ?: return false
        if (di !in 1..31) return false
    }
    return year.isNotEmpty() || month.isNotEmpty() || day.isNotEmpty()
}

private fun joinDate(year: String, month: String, day: String): String =
    "$year-${month.padStart(2, '0')}-${day.padStart(2, '0')}"

/** 从任意日期串（横杠 / 斜杠 / 点 / 残片）按数字位拆出年、月、日。 */
private fun splitDate(text: String): Triple<String, String, String> {
    val digits = text.filter { it.isDigit() }
    val y = digits.substring(0, minOf(4, digits.length))
    val m = if (digits.length > 4) digits.substring(4, minOf(6, digits.length)) else ""
    val d = if (digits.length > 6) digits.substring(6, minOf(8, digits.length)) else ""
    return Triple(y, m, d)
}

private fun isBlankValue(value: String): Boolean = value.isBlank() || value == "无"

private fun sectionTitle(index: Int, supplier: String): String {
    val prefix = if (index == 0) "票据" else "票据 ${index + 1}"
    return if (supplier.isBlank()) prefix else "$prefix · $supplier"
}

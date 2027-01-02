package com.example.ticketocr.ui.result

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.ticketocr.R
import com.example.ticketocr.data.ItemResult
import com.example.ticketocr.data.TableRow
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.TopBarActionButton
import com.example.ticketocr.ui.components.TopBarMenuAction
import com.example.ticketocr.ui.components.TopBarOverflowButton
import com.example.ticketocr.ui.components.ChevronIcon
import com.example.ticketocr.ui.components.DestructiveCapsuleButton
import com.example.ticketocr.ui.components.ExitConfirmDialog
import com.example.ticketocr.ui.components.PhotoStreamAppendButtons
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.PageGlassBackdropSource
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.rememberPageGlassBackdrop
import com.example.ticketocr.ui.viewer.ImageViewerActivity
import com.example.ticketocr.util.FramePerfLog
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.theme.CouiTheme
import com.itos.coui.checkbox.Checkbox
import kotlinx.coroutines.launch

/** 一张可编辑表格：单路本地离线识别结果。 */
data class TableDraft(
    val header: List<String>,
    val rows: MutableList<MutableList<String>>,
    val headerSpans: List<Int> = emptyList(),
    val rowSpans: MutableList<MutableList<Int>> = mutableListOf(),
) {
    fun setCell(row: Int, col: Int, value: String) {
        rows.getOrNull(row)?.let { if (col in it.indices) it[col] = value }
    }
}

/** 由记录构建分表编辑副本；每图一表，单路本地结果。 */
fun buildTableDrafts(record: TicketRecord): List<TableDraft> =
    record.items.map { item ->
        val header = item.header.ifEmpty { record.header }
        val rows = item.rows.map { it.cells.toMutableList() }.toMutableList()
        val spans = item.rows.map { it.colspans.toMutableList() }.toMutableList()
        TableDraft(header = header, rows = rows, headerSpans = item.headerSpans, rowSpans = spans)
    }

/** 删除指定分图及其所属表格；删完无剩余分图时返回 null。 */
fun deleteTableImage(record: TicketRecord, drafts: List<TableDraft>, index: Int): TicketRecord? {
    val edited = applyTableDrafts(record, drafts)
    val items = edited.items.filterIndexed { i, _ -> i != index }
    if (items.isEmpty()) return null
    return edited.copy(
        items = items,
        rows = items.flatMap { it.rows },
        imagePaths = items.map { it.imagePath },
        imageHashes = items.map { it.imageHash },
    )
}

/** 把编辑后的分表副本回写为记录。 */
fun applyTableDrafts(record: TicketRecord, drafts: List<TableDraft>): TicketRecord {
    val newItems = record.items.mapIndexed { i, item ->
        val draft = drafts.getOrElse(i) { return@mapIndexed item }
        ItemResult(
            imagePath = item.imagePath,
            imageHash = item.imageHash,
            fields = item.fields,
            rows = draft.rows.mapIndexed { ri, row ->
                TableRow(row.toList(), draft.rowSpans.getOrNull(ri)?.toList().orEmpty())
            },
            header = draft.header,
            headerSpans = draft.headerSpans,
            originalCells = item.originalCells,
        )
    }
    return record.copy(
        items = newItems,
        rows = newItems.flatMap { it.rows },
        imagePaths = newItems.map { it.imagePath },
        imageHashes = newItems.map { it.imageHash },
    )
}

/**
 * 普通表格识别结果页：每图一表独立卡片，不跨图合并。
 *  - 表格只走本地离线识别，不保留云端一路；
 *  - 顶部照片条：单击选中并滚动定位到对应表卡，长按查看原图；选择模式下勾选删图；
 *  - 顶栏：重新识别 / 保存✓ / 选择；底部导出 Word（以页面当前展示数据为准）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TableResultScreen(
    title: String,
    record: TicketRecord,
    drafts: List<TableDraft>,
    editable: Boolean,
    dirty: Boolean,
    confirmOnExit: Boolean = true,
    onCellChange: (tableIndex: Int, rowIndex: Int, colIndex: Int, value: String) -> Unit,
    onSave: (() -> Unit)? = null,
    onBack: () -> Unit,
    onExport: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    onDeleteImage: ((index: Int) -> Unit)? = null,
    /** 搜索跳转锚点文本：滚动到命中表卡并高亮命中行；null 表示无定位要求。 */
    anchor: String? = null,
    /** 照片流最右侧「添加图片」：从系统相册选图后进入预览页。 */
    onAddImage: (() -> Unit)? = null,
    /** 照片流最右侧「再拍一张」：调用系统相机拍照后进入预览页。 */
    onRetakePhoto: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    FramePerfLog.reset(context)
    FramePerfLog.d("page", "进入表格页 表数=${drafts.size}")
    val colors = CouiTheme.colorScheme
    val scope = rememberCoroutineScope()

    var selectMode by remember { mutableStateOf(false) }
    var selectedImages by remember { mutableStateOf<Set<Int>>(emptySet()) }
    // 照片流末尾追加按钮：作为 pageBlur 录制子树的兄弟节点叠加，避免在正文内自采样。
    val showPhotoAppend = !selectMode && (onAddImage != null || onRetakePhoto != null)
    var photoRowTopPx by remember { mutableStateOf(0) }
    var photoRowHeightPx by remember { mutableStateOf(0) }
    var appendButtonHeightPx by remember { mutableStateOf(0) }
    val allSelected = selectedImages.isNotEmpty() &&
        selectedImages.size == record.imagePaths.size
    var currentItem by remember { mutableStateOf(0) }
    // 每张表的折叠状态：true 表示明细已折叠。
    val collapsed = remember { mutableStateMapOf<Int, Boolean>() }
    var showExitDialog by remember { mutableStateOf(false) }

    val rowCount = drafts.sumOf { it.rows.size }

    BackHandler {
        when {
            selectMode -> {
                selectMode = false
                selectedImages = emptySet()
            }
            confirmOnExit && dirty -> showExitDialog = true
            else -> onBack()
        }
    }

    val listState = rememberLazyListState()
    var perfFirstVisible by remember { mutableStateOf(-1) }
    LaunchedEffect(listState) {
        androidx.compose.runtime.snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (idx, off) ->
                if (idx != perfFirstVisible) {
                    perfFirstVisible = idx
                    FramePerfLog.d("scroll", "可见首项切换 index=$idx offset=$off")
                }
            }
    }

    // 搜索锚点命中的（表下标, 行下标）。
    val anchorTarget: Pair<Int, Int>? = remember(drafts, anchor) {
        val a = anchor?.trim().orEmpty()
        if (a.isEmpty()) return@remember null
        outer@ for (ti in drafts.indices) {
            for (ri in drafts[ti].rows.indices) {
                if (drafts[ti].rows[ri].any { it.contains(a, ignoreCase = true) }) {
                    return@remember ti to ri
                }
            }
        }
        null
    }
    LaunchedEffect(anchorTarget) {
        val (ti, _) = anchorTarget ?: return@LaunchedEffect
        kotlinx.coroutines.delay(100)
        // 每组 = stickyHeader + 卡片，卡片 item 索引 = ti*2+1。
        listState.animateScrollToItem(ti * 2 + 1)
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
                    if (dirty && onSave != null) {
                        TopBarActionButton(onClick = { onSave() }) {
                            Text("✓", color = colors.accent, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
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
                                    "refresh" -> onRefresh?.invoke()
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

        Text(
            text = "照片 ${record.imagePaths.size} 张 · ${drafts.size} 张表 · 共 $rowCount 行",
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        // 照片条：选中高亮，单击定位表卡，长按看原图。
        if (record.imagePaths.isNotEmpty()) {
            val photoScroll = rememberScrollState()
            val density = LocalDensity.current
            val itemPx = with(density) { 140.dp.toPx() }
            val gapPx = with(density) { 12.dp.toPx() }
            LaunchedEffect(currentItem) {
                photoScroll.animateScrollTo((currentItem * (itemPx + gapPx)).toInt())
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned {
                        photoRowTopPx = it.positionInRoot().y.toInt()
                        photoRowHeightPx = it.size.height
                    }
                    .horizontalScroll(photoScroll)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                record.imagePaths.forEachIndexed { index, path ->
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
                                            scope.launch { listState.animateScrollToItem(index * 2) }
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
                            model = path,
                            contentDescription = "表格照片",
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
                    Spacer(Modifier.width(144.dp))
                }
            }
        }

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
            drafts.forEachIndexed { tableIndex, draft ->
                val isCollapsed = collapsed[tableIndex] == true

                // 组头：表 N 标题，原生吸顶；带页面底色避免下方内容透出。
                stickyHeader(key = "theader_$tableIndex") {
                    FramePerfLog.d("header", "组合 吸顶头 表$tableIndex")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.background)
                            .clickable { collapsed[tableIndex] = !isCollapsed }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(
                            text = "表 ${tableIndex + 1}",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .padding(8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            ChevronIcon(expanded = !isCollapsed, tint = colors.onSurfaceVariant)
                        }
                    }
                }

                // 表格卡片：保留折叠 / 展开伸缩动画。
                item(key = "tcard_$tableIndex") {
                    FramePerfLog.d("item", "组合 表格卡 表$tableIndex")
                    AnimatedVisibility(
                        visible = !isCollapsed,
                        enter = expandVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                        exit = shrinkVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                    ) {
                        Box(Modifier.padding(top = 16.dp, bottom = 16.dp)) {
                            TableCard(
                                index = tableIndex,
                                draft = draft,
                                editable = editable,
                                anchorRow = anchorTarget?.takeIf { it.first == tableIndex }?.second,
                                onCellChange = { row, col, value ->
                                    onCellChange(tableIndex, row, col, value)
                                },
                            )
                        }
                    }
                }
            }
        }

    }
    }

    // 照片流追加按钮：位于正文录制子树之外，消费 pageBlur 源获得真实模糊而不自采样。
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
    } else if (onExport != null) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            PrimaryCapsuleButton(
                text = "导出为 Word",
                onClick = onExport,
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
                onBack()
            },
            onCancel = { showExitDialog = false },
        )
    }
}

@Composable
private fun TableCard(
    index: Int,
    draft: TableDraft,
    editable: Boolean,
    anchorRow: Int? = null,
    onCellChange: (row: Int, col: Int, value: String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val columns = draft.header.size.coerceAtLeast(
        draft.rows.maxOfOrNull { it.size } ?: 0,
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .width(22.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.container)
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(String.format("%02d", index + 1), fontSize = 11.sp, color = colors.onSurfaceVariant)
                }
                Text("对应照片 ${index + 1}", fontSize = 11.sp, color = colors.onSurfaceVariant)
            }

            // 表头行（支持横向合并单元格）
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                var col = 0
                while (col < columns) {
                    val span = draft.headerSpans.getOrNull(col)?.let { if (it <= 0) 1 else it } ?: 1
                    val weight = span.coerceAtMost(columns - col)
                    TableCell(
                        text = draft.header.getOrElse(col) { "" },
                        header = true,
                        editable = false,
                        modifier = Modifier.weight(weight.toFloat()),
                        onValueChange = { },
                    )
                    col += weight
                }
            }
            draft.rows.forEachIndexed { rowIndex, row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                    val spans = draft.rowSpans.getOrNull(rowIndex)
                    var col = 0
                    while (col < columns) {
                        val colIndex = col
                        val raw = spans?.getOrNull(colIndex)
                        if (raw != null && raw <= 0) { col++; continue }
                        val weight = (raw ?: 1).coerceAtMost(columns - colIndex).coerceAtLeast(1)
                        TableCell(
                            text = row.getOrElse(colIndex) { "" },
                            header = false,
                            editable = editable,
                            highlight = rowIndex == anchorRow,
                            modifier = Modifier.weight(weight.toFloat()),
                            onValueChange = { value ->
                                // 必须捕获本轮列号快照：Kotlin 闭包共享 while 的 col 变量，
                                // 若直接捕获 col，回调触发时它已递增到 columns，setCell 越界被丢弃，
                                // 导致界面看似改了、dirty 也为 true，实际保存的仍是旧表格。
                                draft.setCell(rowIndex, colIndex, value)
                                onCellChange(rowIndex, colIndex, value)
                            },
                        )
                        col += weight
                    }
                }
            }
        }
    }
}

@Composable
private fun TableCell(
    text: String,
    header: Boolean,
    editable: Boolean,
    highlight: Boolean = false,
    modifier: Modifier,
    onValueChange: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxHeight()
            .background(
                when {
                    highlight -> colors.accent.copy(alpha = 0.12f)
                    header -> colors.container
                    else -> colors.card
                },
            )
            .border(1.dp, colors.outlineVariant)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        if (header || !editable) {
            Text(
                text = text,
                fontSize = 12.sp,
                fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                color = colors.onSurface,
                lineHeight = 16.sp,
            )
        } else {
            val valueState = remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
            LaunchedEffect(text) {
                if (valueState.value.text != text) {
                    valueState.value = TextFieldValue(text, TextRange(text.length))
                }
            }
            BasicTextField(
                value = valueState.value,
                onValueChange = {
                    valueState.value = it
                    onValueChange(it.text)
                },
                textStyle = TextStyle(color = colors.onSurface, lineHeight = 16.sp, fontSize = 12.sp),
                singleLine = false,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private val DeleteRed = androidx.compose.ui.graphics.Color(0xFFE5484D)

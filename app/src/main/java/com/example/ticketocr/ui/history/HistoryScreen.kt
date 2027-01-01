package com.example.ticketocr.ui.history

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import com.example.ticketocr.R
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.ScanSession
import com.example.ticketocr.data.SearchMatcher
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.export.DocxExporter
import com.example.ticketocr.export.TicketTxtExporter
import com.example.ticketocr.scan.ScanExporter
import com.example.ticketocr.ui.components.AppLargeTopBar
import com.example.ticketocr.ui.components.CollapsibleSectionHeader
import com.example.ticketocr.ui.components.StickyHeaderBackground
import com.example.ticketocr.ui.components.ConfirmDialog
import com.example.ticketocr.ui.components.DestructiveCapsuleButton
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.PageGlassBackdropSource
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.rememberPageGlassBackdrop
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.scan.ScanResultActivity
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.TimeFormat
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.checkbox.Checkbox
import com.itos.coui.icons.CouiIcons
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.topappbar.CouiTopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll

/**
 * 历史记录内嵌页：顶部「票据 / 表格 / 追溯码」三分类 Tab，聚合票据仓储与扫码仓储。
 * 长按任意条目进入选择模式，底部支持批量导出与批量删除；选择模式退出后回到本列表。
 * 由 MainActivity 的两页横向 Pager 承载：首页左滑进入，本页票据列表右滑返回首页。
 *
 * @param refreshKey 变化时重新拉取仓储（Activity onResume 通知内嵌页刷新）。
 */
@Composable
fun HistoryScreen(
    app: TicketOcrApp,
    refreshKey: Int,
    onBarVisibilityChange: (Boolean) -> Unit,
    /** 当前分类列表是否已向下滚动超过阈值：通知外层底栏左侧回顶钮显隐。 */
    onCanScrollTopChange: (Boolean) -> Unit,
    /** 内层三分类 Pager 状态，由外层统一手势层持有并驱动翻页。 */
    innerPagerState: androidx.compose.foundation.pager.PagerState,
    initialFilter: Filter = Filter.TICKET,
    /** 回顶信号：自增时当前分类列表动画滚回顶部。 */
    scrollToTopSignal: Int = 0,
) {
    val context = LocalContext.current
    val activity = remember(context) {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return@remember ctx
            ctx = ctx.baseContext
        }
        null
    }
    var records by remember { mutableStateOf<List<TicketRecord>>(emptyList()) }
    var sessions by remember { mutableStateOf<List<ScanSession>>(emptyList()) }
    var filter by remember { mutableStateOf(initialFilter) }
    var selectMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingDelete by remember { mutableStateOf<List<Item>>(emptyList()) }
    var searchActive by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }

    // 各分类列表的滚动状态，按内层 Pager 页索引登记；回顶时取当前分类的状态。
    val scrollStates = remember { mutableStateMapOf<Int, ScrollState>() }
    // 追溯码分类改用 LazyColumn（原生吸顶），滚动状态单独登记，回顶 / 阈值判定两套都兼容。
    val lazyStates = remember { mutableStateMapOf<Int, LazyListState>() }
    val listScope = rememberCoroutineScope()

    fun reload() {
        // 自动清理空壳：票据/表格无照片即清；追溯码合集照片与码都为空才清。
        app.repository.listAll().forEach { rec ->
            if (rec.imagePaths.isEmpty()) runCatching { app.repository.delete(rec.id) }
        }
        app.scanRepository.listSessions().forEach { session ->
            if (session.imagePaths.isEmpty() && session.codes.isEmpty()) {
                app.scanRepository.deleteSession(session.id)
            }
        }
        records = app.repository.listAll()
        sessions = app.scanRepository.listSessions()
    }

    LaunchedEffect(refreshKey) { reload() }

    // 进入选择模式或搜索态时，通知外层隐藏底部导航胶囊；其余状态显示。
    LaunchedEffect(selectMode, searchActive) {
        onBarVisibilityChange(!(selectMode || searchActive))
        // 选择/搜索态不展示回顶钮，复位滚动可回顶标记。
        if (selectMode || searchActive) onCanScrollTopChange(false)
    }

    fun buildItems(filter: Filter): List<Item> {
        val seen = mutableSetOf<String>()
        return when (filter) {
            Filter.TICKET -> records.filter { !it.isTableOnly }.map { Item.Ticket(it) }
                .distinctBy { ticketDedupKey(it.record) }
            Filter.TABLE -> records.filter { it.isTableOnly }.map { Item.Ticket(it) }
                .distinctBy { ticketDedupKey(it.record) }
            Filter.SCAN -> sessions.map { Item.Scan(it) }
                .distinctBy { scanDedupKey(it.session) }
        }.filter { seen.add(it.dedupKey()) }
    }

    fun itemsSelected(): List<Item> = buildItems(filter).filter { selected.contains(it.key) }

    fun enterSelect(item: Item) {
        selectMode = true
        selected = setOf(item.key)
    }

    fun toggleSelect(item: Item) {
        selected = if (item.key in selected) selected - item.key else selected + item.key
    }

    fun exitSelect() {
        selectMode = false
        selected = emptySet()
    }

    fun openDetail(item: Item) {
        when (item) {
            is Item.Ticket -> context.startActivity(
                Intent(context, HistoryDetailActivity::class.java)
                    .putExtra(HistoryDetailActivity.EXTRA_ID, item.record.id)
            )

            is Item.Scan -> context.startActivity(
                Intent(context, ScanResultActivity::class.java)
                    .putExtra(ScanResultActivity.EXTRA_SESSION_ID, item.session.id)
            )
        }
        activity?.let { AnimUtil.enterForward(it) }
    }

    /** 搜索结果条目跳转：与全局搜索页一致，携带定位锚点。 */
    fun openHit(hit: SearchMatcher.Hit) {
        when (hit.type) {
            SearchMatcher.Type.SCAN -> context.startActivity(
                Intent(context, ScanResultActivity::class.java)
                    .putExtra(ScanResultActivity.EXTRA_SESSION_ID, hit.recordId)
                    .putExtra(ScanResultActivity.EXTRA_ANCHOR_CODE, hit.anchor),
            )

            SearchMatcher.Type.TICKET, SearchMatcher.Type.TABLE -> context.startActivity(
                Intent(context, HistoryDetailActivity::class.java)
                    .putExtra(HistoryDetailActivity.EXTRA_ID, hit.recordId)
                    .putExtra(HistoryDetailActivity.EXTRA_ANCHOR, hit.anchor),
            )
        }
        activity?.let { AnimUtil.enterForward(it) }
    }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    fun share(intent: Intent, tip: String) {
        context.startActivity(Intent.createChooser(intent, "选择打开方式"))
        Toast.makeText(context, tip, Toast.LENGTH_LONG).show()
    }

    /** 按当前 Tab 的导出逻辑，把选中记录合并导出到对应公共目录；Word 表格仍走系统分享。 */
    fun exportSelected() {
        val targets = itemsSelected()
        if (targets.isEmpty()) return
        when (filter) {
            Filter.TICKET -> {
                val list = targets.filterIsInstance<Item.Ticket>().map { it.record }
                when (val result = TicketTxtExporter(context).exportRecords(list)) {
                    is TicketTxtExporter.Result.Success ->
                        Toast.makeText(context, "已导出：${result.file.absolutePath}", Toast.LENGTH_LONG).show()
                    is TicketTxtExporter.Result.Failure -> toast(result.message)
                }
            }
            Filter.TABLE -> {
                val list = targets.filterIsInstance<Item.Ticket>().map { it.record }
                when (val result = DocxExporter(context).exportRecords(list)) {
                    is DocxExporter.Result.Success -> share(
                        DocxExporter(context).shareIntent(result.file), "已生成 Word 文档，请选择应用打开"
                    )
                    is DocxExporter.Result.Failure -> toast(result.message)
                }
            }
            Filter.SCAN -> {
                val list = targets.filterIsInstance<Item.Scan>().map { it.session }
                when (val result = ScanExporter(context).exportSessions(list)) {
                    is ScanExporter.Result.Success ->
                        Toast.makeText(context, "已导出：${result.file.absolutePath}", Toast.LENGTH_LONG).show()
                    is ScanExporter.Result.Failure -> toast(result.message)
                }
            }
        }
    }

    fun deleteSelected(targets: List<Item>) {
        targets.forEach { item ->
            when (item) {
                is Item.Ticket -> runCatching { app.repository.delete(item.record.id) }
                is Item.Scan -> app.scanRepository.deleteSession(item.session.id)
            }
        }
        selected = selected - targets.map { it.key }.toSet()
        if (selected.isEmpty()) exitSelect()
        reload()
        Toast.makeText(context, "已删除所选记录", Toast.LENGTH_SHORT).show()
    }

    BackHandler(enabled = selectMode || searchActive) {
        when {
            searchActive -> {
                searchActive = false
                query = ""
                submitted = ""
            }
            selectMode -> exitSelect()
        }
    }

    val colors = CouiTheme.colorScheme
    val appBarBehavior = CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val items = buildItems(filter)
    val allSelected = selectMode && items.isNotEmpty() && selected.size == items.size
    val hits = remember(submitted, records, sessions) {
        SearchMatcher.match(records, sessions, submitted)
    }

    // 列表直接铺到页面底部：导航胶囊 / 选择操作栏都是浮动控件叠在正文上，
    // 列表滚动时从控件后方透出，由 COUI 原生模糊材质采样；底部避让改由列表 contentPadding 承担。
    val glassBackdrop = rememberPageGlassBackdrop(colors.background)
    Box(Modifier.fillMaxSize()) {
        PageGlassBackdropSource(glassBackdrop)
        // 正文层录制给选择模式底部按钮做原生模糊采样；按钮作为外层兄弟节点，避免自采样。
        Box(Modifier.fillMaxSize().capturePageBlur(glassBackdrop.blur)) {
        Column(
            Modifier
                .fillMaxSize()
                // 历史页自身必须有实底：导航胶囊的模糊采样层只录页面内容，
                // 透明根节点会让采样层出现黑块（首页/设置页都有各自的实底）。
                .background(colors.background)
                .statusBarsPadding(),
        ) {
        AnimatedContent(
            targetState = searchActive,
            modifier = Modifier.weight(1f),
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) },
            label = "historySearch",
        ) { active ->
            if (active) {
                Column(Modifier.fillMaxSize()) {
                    val searchState = rememberCouiSearchBarState(true)
                    SearchBar(
                        state = searchState,
                        query = query,
                        onQueryChange = { query = it },
                        onExpandedChange = { expanded ->
                            searchActive = expanded
                            if (!expanded) {
                                query = ""
                                submitted = ""
                            }
                        },
                        placeholder = "药品名 / 供货商 / 批号 / 追溯码 / 备注",
                        cancelText = "取消",
                        clearDescription = "清空",
                        backdrop = rememberAppBackdrop(),
                        onSearch = { submitted = query.trim() },
                    )

                    when {
                        submitted.isBlank() -> EmptyGuide(Modifier.weight(1f))
                        hits.isEmpty() -> NoResult(Modifier.weight(1f), submitted)
                        else -> Card(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        ) {
                            val searchScroll = rememberScrollState()
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(searchScroll)
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                            ) {
                                hits.forEachIndexed { index, hit ->
                                    SearchRow(
                                        hit = hit,
                                        query = submitted,
                                        showDivider = index < hits.lastIndex,
                                        onClick = { openHit(hit) },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().nestedScroll(appBarBehavior.nestedScrollConnection)) {
                    AppLargeTopBar(
                        title = if (selectMode) "已选 ${selected.size}" else context.getString(R.string.history),
                        scrollBehavior = appBarBehavior,
                        actions = {
                            if (!selectMode) {
                                TopAppBarButton(onClick = { searchActive = true }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_search),
                                        contentDescription = "搜索",
                                        tint = colors.onSurface,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                Box(
                                    Modifier
                                        .clickable {
                                            selected = if (allSelected) {
                                                emptySet()
                                            } else {
                                                items.map { it.key }.toSet()
                                            }
                                        },
                                ) {
                                    Checkbox(checked = allSelected)
                                }
                            }
                        },
                    )

                    val scope = rememberCoroutineScope()
                    val pagerState = innerPagerState

                    LaunchedEffect(pagerState.currentPage) {
                        filter = Filter.values()[pagerState.currentPage]
                    }

                    // 底栏再次点「历史记录」：当前分类列表平滑动画回顶，避免硬跳。
                    LaunchedEffect(scrollToTopSignal) {
                        if (scrollToTopSignal > 0) {
                            val page = pagerState.currentPage
                            scrollStates[page]?.let { state ->
                                listScope.launch { state.animateScrollTo(0) }
                            } ?: lazyStates[page]?.let { state ->
                                listScope.launch { state.animateScrollToItem(0) }
                            }
                        }
                    }

                    // 监听当前分类列表滚动偏移：向下滚动超过阈值时通知外层显示左侧回顶钮。
                    val density = LocalDensity.current
                    val topThresholdPx = with(density) { 40.dp.toPx() }
                    LaunchedEffect(pagerState.currentPage, scrollStates, lazyStates) {
                        val page = pagerState.currentPage
                        val scrollState = scrollStates[page]
                        val lazyState = lazyStates[page]
                        snapshotFlow {
                            when {
                                scrollState != null -> scrollState.value
                                lazyState != null ->
                                    if (lazyState.firstVisibleItemIndex > 0) Int.MAX_VALUE / 2
                                    else lazyState.firstVisibleItemScrollOffset
                                else -> 0
                            }
                        }.collect { offset ->
                            onCanScrollTopChange(offset > topThresholdPx)
                        }
                    }

                    FilterTabRow(
                        selected = filter,
                        onSelect = { f ->
                            val idx = Filter.values().indexOf(f)
                            scope.launch {
                                // 与全局 420ms 转场一致：先快后慢、无弹簧回弹，避免点切时平移快而生硬。
                                pagerState.animateScrollToPage(
                                    idx,
                                    animationSpec = tween(420, easing = FastOutSlowInEasing),
                                )
                            }
                        },
                    )

                    // 内层三分类 Pager：内置拖拽关闭，水平手势由 MainActivity 最外层统一手势层分流。
                    androidx.compose.foundation.pager.HorizontalPager(
                        state = pagerState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        // 预组合当前页与两侧页，避免点切到相邻分类时目标页在动画启动前才首帧 measure 造成停顿。
                        beyondViewportPageCount = 2,
                        userScrollEnabled = false,
                    ) { page ->
                        val pageFilter = Filter.values()[page]
                        val pageItems = remember(pageFilter, records, sessions) { buildItems(pageFilter) }
                        if (pageFilter == Filter.SCAN && pageItems.isNotEmpty()) {
                            ScanDateList(
                                page = page,
                                pageItems = pageItems,
                                selected = selected,
                                selectMode = selectMode,
                                onStateReady = { lazyStates[page] = it },
                                onClick = { item -> if (selectMode) toggleSelect(item) else openDetail(item) },
                                onLongClick = { item -> enterSelect(item) },
                                onToggleGroup = { keys ->
                                    val allIn = keys.all { it in selected }
                                    selected = if (allIn) selected - keys.toSet() else selected + keys
                                    if (selected.isEmpty()) exitSelect()
                                },
                                bottomInset = if (selectMode) 120.dp else 104.dp,
                            )
                        } else if (pageItems.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("暂无历史记录", color = colors.onSurfaceVariant)
                            }
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = colors.card),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                ) {
                                    val scrollState = rememberScrollState()
                                    SideEffect { scrollStates[page] = scrollState }
                                    // 内容超出页面时再给底部浮动栏预留滚动余量；内容较少时卡片只包住列表自身高度并贴顶。
                                    val scrollable by remember { derivedStateOf { scrollState.maxValue > 0 } }
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .verticalScroll(scrollState)
                                            .padding(horizontal = 16.dp)
                                            .padding(
                                                top = 4.dp,
                                                bottom = if (scrollable) (if (selectMode) 120.dp else 104.dp) else 0.dp,
                                            ),
                                    ) {
                                        pageItems.forEachIndexed { index, item ->
                                            HistoryRow(
                                                item = item,
                                                checked = selected.contains(item.key),
                                                selectMode = selectMode,
                                                showDivider = index < pageItems.lastIndex,
                                                onClick = {
                                                    if (selectMode) toggleSelect(item) else openDetail(item)
                                                },
                                                onLongClick = { enterSelect(item) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                }
            }
        }
        }
        }

        if (selectMode) {
            SelectionBar(
                count = selected.size,
                onExport = { exportSelected() },
                onDelete = { pendingDelete = itemsSelected() },
                backdrop = glassBackdrop.backdrop,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
            )
        }
    }

    pendingDelete.takeIf { it.isNotEmpty() }?.let { targets ->
        ConfirmDialog(
            title = "删除所选记录",
            message = "确定删除选中的 ${targets.size} 条记录吗？删除后不可恢复。",
            confirmText = "删除",
            onConfirm = {
                deleteSelected(targets)
                pendingDelete = emptyList()
            },
            onDismiss = { pendingDelete = emptyList() },
        )
    }
}

/**
 * 追溯码分类列表：按「扫描日期」分组，分组标题栏复用票据结果页同一套 [CollapsibleSectionHeader]，
 * 放进 LazyColumn 的 stickyHeader 得到原生吸顶 + 推挤；组内容用与结果页相同的展开 / 收起动画。
 * 选择模式下分组标题右侧提供「一键全选本日追溯码」。
 */
@Composable
private fun ScanDateList(
    page: Int,
    pageItems: List<Item>,
    selected: Set<String>,
    selectMode: Boolean,
    onStateReady: (LazyListState) -> Unit,
    onClick: (Item) -> Unit,
    onLongClick: (Item) -> Unit,
    onToggleGroup: (List<String>) -> Unit,
    bottomInset: androidx.compose.ui.unit.Dp = 104.dp,
) {
    val colors = CouiTheme.colorScheme
    val state = rememberLazyListState()
    SideEffect { onStateReady(state) }
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val groups = remember(pageItems) {
        pageItems.filterIsInstance<Item.Scan>()
            .groupBy { TimeFormat.formatDate(it.session.startedAt) }
            .toSortedMap(compareByDescending { it })
    }

    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomInset),
    ) {
        groups.forEach { (date, groupItems) ->
            val isCollapsed = collapsed[date] == true
            val keys = groupItems.map { it.key }
            val allIn = selectMode && keys.isNotEmpty() && keys.all { it in selected }
            stickyHeader(key = "scan_date_$date") {
                StickyHeaderBackground {
                    CollapsibleSectionHeader(
                        title = TimeFormat.dateLabel(date),
                        subtitle = "${groupItems.size} 条追溯码",
                        collapsed = isCollapsed,
                        onToggle = { collapsed[date] = !isCollapsed },
                        trailing = {
                            if (selectMode) {
                                Box(
                                    Modifier
                                        .padding(end = 4.dp)
                                        .clickable { onToggleGroup(keys) },
                                ) {
                                    Checkbox(checked = allIn)
                                }
                            }
                        },
                    )
                }
            }
            item(key = "scan_body_$date") {
                AnimatedVisibility(
                    visible = !isCollapsed,
                    enter = expandVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                        fadeIn(tween(220)),
                    exit = shrinkVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                        fadeOut(tween(200)),
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.card),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            groupItems.forEachIndexed { index, item ->
                                HistoryRow(
                                    item = item,
                                    checked = selected.contains(item.key),
                                    selectMode = selectMode,
                                    showDivider = index < groupItems.lastIndex,
                                    onClick = { onClick(item) },
                                    onLongClick = { onLongClick(item) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTabRow(selected: Filter, onSelect: (Filter) -> Unit) {
    val dark = CouiTheme.isDark
    val backdrop = rememberAppBackdrop()
    val values = Filter.values()
    SegmentedControl(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        labels = values.map { it.label },
        selectedIndex = values.indexOf(selected),
        onSelected = { idx -> values.getOrNull(idx)?.let(onSelect) },
        backdrop = backdrop,
        dark = dark,
    )
}

@Composable
private fun HistoryRow(
    item: Item,
    checked: Boolean,
    selectMode: Boolean,
    showDivider: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (item) {
                is Item.Ticket -> AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(item.record.imagePaths.firstOrNull())
                        .size(144, 144)
                        .crossfade(false)
                        .build(),
                    contentDescription = "缩略图",
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Crop,
                )

                is Item.Scan -> {
                    val thumb = item.session.imagePaths.firstOrNull()
                    if (thumb != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(thumb)
                                .size(144, 144)
                                .crossfade(false)
                                .build(),
                            contentDescription = "缩略图",
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(colors.container),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(colors.accent),
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.timeText(),
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                Text(
                    text = item.subtitle(),
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                )
            }

            if (selectMode) {
                Checkbox(checked = checked)
            } else {
                Icon(
                    imageVector = CouiIcons.Filled.Next,
                    contentDescription = "查看",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (showDivider) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 60.dp, end = 30.dp)
                    .height(1.dp)
                    .background(colors.outlineVariant),
            )
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    backdrop: CouiBackdrop,
    modifier: Modifier = Modifier,
) {
    val enabled = count > 0
    Row(
        modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(1f)) {
            PrimaryCapsuleButton(
                text = "导出（$count）",
                enabled = enabled,
                onClick = onExport,
                backdrop = backdrop,
            )
        }
        Box(Modifier.weight(1f)) {
            DestructiveCapsuleButton(
                text = "删除（$count）",
                enabled = enabled,
                onClick = onDelete,
                backdrop = backdrop,
            )
        }
    }
}

enum class Filter(val label: String) {
    TICKET("票据"),
    TABLE("表格"),
    SCAN("追溯码"),
}

sealed interface Item {
    val key: String
    fun dedupKey(): String

    data class Ticket(val record: TicketRecord) : Item {
        override val key: String = "ticket-${record.id}"
        override fun dedupKey(): String = ticketDedupKey(record)
    }

    data class Scan(val session: ScanSession) : Item {
        override val key: String = "scan-${session.id}"
        override fun dedupKey(): String = scanDedupKey(session)
    }
}

private fun Item.timeText(): String = when (this) {
    is Item.Ticket -> TimeFormat.formatDateTime(record.createdAt)
    is Item.Scan -> TimeFormat.formatDateTime(session.startedAt)
}

private fun Item.subtitle(): String = when (this) {
    is Item.Ticket -> if (record.isTableOnly) {
        "${record.items.size} 张表 · 共 ${record.rows.size} 行"
    } else {
        "照片 ${record.imagePaths.size} 张 · 明细 ${record.rows.size} 条"
    }

    is Item.Scan -> "本次合集 · ${session.codes.size} 个码"
}

private fun ticketDedupKey(record: TicketRecord): String {
    val parts = (record.imageHashes.ifEmpty { record.imagePaths })
        .filter { it.isNotBlank() }.sorted()
    return if (parts.isEmpty()) "id-${record.id}" else parts.joinToString("|")
}

private fun scanDedupKey(session: ScanSession): String {
    val parts = session.imagePaths.filter { it.isNotBlank() }.sorted()
    return if (parts.isEmpty()) "id-${session.id}" else parts.joinToString("|")
}

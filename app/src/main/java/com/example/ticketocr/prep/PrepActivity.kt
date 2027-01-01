package com.example.ticketocr.prep

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.example.ticketocr.R
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.CollapsibleSectionHeader
import com.example.ticketocr.ui.components.PageGlassBackdropSource
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.rememberPageGlassBackdrop
import com.example.ticketocr.ui.components.QuantityInputDialog
import com.example.ticketocr.ui.components.StickyHeaderBackground
import com.example.ticketocr.ui.components.TopBarActionButton
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.inventory.HerbLocationTag
import com.example.ticketocr.ui.inventory.SellInventorySheet
import com.example.ticketocr.ui.inventory.matchesDrug
import com.example.ticketocr.ui.inventory.qtyText
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.itos.coui.button.Button as CouiButton
import com.itos.coui.chip.CouiChipTabItem
import com.itos.coui.chip.ChipTabRow
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.LoadingDialog
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.button.CouiButtonDefaults
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.icons.CouiIcons
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu as CouiMenu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBarButton
import java.util.Locale
import kotlin.math.round
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 备货管理：未备货按库存总量分组，已备货分未执行/已执行。
 * 页面布局、分段器、搜索过渡和库存明细保持一致。
 */
class PrepActivity : ComponentActivity() {

    private var items by mutableStateOf<List<PrepRepository.Item>>(emptyList())
    private var prices by mutableStateOf<Map<String, PrepRepository.Price>>(emptyMap())
    private var searchable by mutableStateOf<List<PrepRepository.Drug>>(emptyList())
    private var loading by mutableStateOf(true)

    private val overlayPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(this)) startFloatService()
        else Toast.makeText(this, "未授予悬浮窗权限，无法显示备货悬浮球", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme(menuBackdrop = false) {
                var showSellSheet by remember { mutableStateOf(false) }
                var sellQuery by remember { mutableStateOf("") }
                PrepScreen(
                    items = items,
                    prices = prices,
                    searchable = searchable,
                    loading = loading,
                    onBack = { finish() },
                    onSearch = { q -> reloadSearch(q) },
                    onPick = { name, list, qty -> update(name, list, qty) },
                    onUndo = { name -> update(name, PrepRepository.PENDING, null, clearQty = true) },
                    onRemove = { name -> update(name, PrepRepository.REMOVED, null) },
                    onAdd = { drug, qty ->
                        PrepRepository.addPlanned(this, drug, qty)
                        reload()
                        reloadSearch("")
                    },
                    onExecute = ::execute,
                    onSellInventory = { name ->
                        sellQuery = name.orEmpty()
                        showSellSheet = true
                    },
                )
                SellInventorySheet(
                    visible = showSellSheet,
                    initialQuery = sellQuery,
                    onDismiss = {
                        showSellSheet = false
                        reload()
                    },
                )
            }
        }
        reload()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        loading = true
        // 先清空旧列表，保证加载弹窗出现时不会透出上一帧的备货列表。
        items = emptyList()
        lifecycleScope.launch {
            val (loaded, priceMap) = withContext(Dispatchers.IO) {
                PrepRepository.scan(this@PrepActivity) to PrepRepository.prices(this@PrepActivity)
            }
            items = loaded
            prices = priceMap
            loading = false
        }
    }

    private fun reloadSearch(query: String) {
        if (query.isBlank()) {
            searchable = emptyList()
            return
        }
        lifecycleScope.launch {
            searchable = withContext(Dispatchers.IO) {
                PrepRepository.searchable(this@PrepActivity, query)
            }
        }
    }

    private fun update(name: String, list: String?, qty: Double?, clearQty: Boolean = false) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                PrepRepository.update(this@PrepActivity, name, list, qty, clearQty)
            }
            reload()
        }
    }

    private fun execute() {
        val planned = items.count { it.list == PrepRepository.PLANNED }
        if (planned == 0) {
            Toast.makeText(this, "没有待执行的备货项目", Toast.LENGTH_SHORT).show()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            overlayPermission.launch(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            )
            return
        }
        startFloatService()
        openYsBang()
    }

    private fun startFloatService() {
        runCatching { startService(Intent(this, PrepFloatService::class.java)) }
            .onFailure { Toast.makeText(this, "悬浮球启动失败：${it.message}", Toast.LENGTH_LONG).show() }
    }

    private fun openYsBang() {
        val component = ComponentName("ysbang.cn", "ysbang.cn.main.WelcomeActivity")
        val intent = Intent().apply {
            this.component = component
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }.onFailure {
            val launch = packageManager.getLaunchIntentForPackage("ysbang.cn")
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(launch) }
            } else {
                Toast.makeText(this, "未安装药师帮，悬浮球已保留", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onBackPressed() {
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

@Composable
private fun PrepScreen(
    items: List<PrepRepository.Item>,
    prices: Map<String, PrepRepository.Price>,
    searchable: List<PrepRepository.Drug>,
    loading: Boolean,
    onBack: () -> Unit,
    onSearch: (String) -> Unit,
    onPick: (String, String, Double?) -> Unit,
    onUndo: (String) -> Unit,
    onRemove: (String) -> Unit,
    onAdd: (PrepRepository.Drug, Double) -> Unit,
    onExecute: () -> Unit,
    onSellInventory: (String?) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val backdrop = rememberAppBackdrop()
    var tab by remember { mutableIntStateOf(0) }
    var searchActive by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var customIsSearch by remember { mutableStateOf(false) }
    var customSearchDrug by remember { mutableStateOf<PrepRepository.Drug?>(null) }
    val pagerState = rememberPagerState(initialPage = tab) { 2 }

    // 搜索态系统返回：先收起搜索回到备货管理，不直接退出页面。
    BackHandler(enabled = searchActive) {
        searchActive = false
        query = ""
        submitted = ""
        onSearch("")
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            if (tab != page) tab = page
        }
    }
    LaunchedEffect(tab) {
        if (pagerState.currentPage != tab) pagerState.animateScrollToPage(tab)
    }

    val pending = items.filter { it.list == PrepRepository.PENDING }
    val planned = items.filter { it.list == PrepRepository.PLANNED }
    val done = items.filter { it.list == PrepRepository.DONE }
    val now = System.currentTimeMillis()
    val recentPending = pending.filter { item ->
        val since = item.lowSince ?: return@filter false
        now - since <= PrepRepository.RECENT_LOW_MS
    }

    val glassBackdrop = rememberPageGlassBackdrop(colors.background)
    Box(Modifier.fillMaxSize()) {
        PageGlassBackdropSource(glassBackdrop)
        ProvideCouiMenuBackdrop(backdrop = glassBackdrop.backdrop) {
        Box(Modifier.fillMaxSize().capturePageBlur(glassBackdrop.blur)) {
        Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        AnimatedContent(
            targetState = searchActive,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                (fadeIn(tween(220)) togetherWith fadeOut(tween(220)))
                    .using(SizeTransform(clip = false) { _, _ -> tween(0) })
            },
            label = "prepSearch",
        ) { active ->
            if (active) {
                Column(Modifier.fillMaxSize()) {
                    SearchBar(
                        state = rememberCouiSearchBarState(true),
                        query = query,
                        onQueryChange = { query = it },
                        onSearch = {
                            submitted = query.trim()
                            onSearch(submitted)
                        },
                        onExpandedChange = { expanded ->
                            searchActive = expanded
                            if (!expanded) {
                                query = ""
                                submitted = ""
                                onSearch("")
                            }
                        },
                        placeholder = "搜索药品字典 / 拼音首字母",
                        cancelText = "取消",
                        clearDescription = "清空",
                        backdrop = backdrop,
                    )
                    SearchResults(
                        query = submitted,
                        results = searchable,
                        prices = prices,
                        onPick = { drug, qty ->
                            if (qty > 0) {
                                onAdd(drug, qty)
                                query = ""
                                submitted = ""
                                onSearch("")
                            }
                        },
                        onCustom = { drug ->
                            customSearchDrug = drug
                            customIsSearch = true
                            custom = drug.name to drug.herb
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    AppTopBar(
                        title = "备货管理",
                        onBack = onBack,
                        actions = {
                            TopBarActionButton(onClick = { searchActive = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_search),
                                    contentDescription = "搜索",
                                    tint = colors.onSurface,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                    SegmentedControl(
                        labels = listOf("未备货 ${pending.size}", "已备货 ${planned.size + done.size}"),
                        selectedIndex = tab,
                        onSelected = { tab = it },
                        backdrop = backdrop,
                        dark = CouiTheme.isDark,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.weight(1f),
                        beyondViewportPageCount = 1,
                        userScrollEnabled = true,
                    ) { page ->
                        if (page == 0) {
                            PendingList(
                                items = pending,
                                recent = recentPending,
                                prices = prices,
                                backdrop = backdrop,
                                onPick = { item, qty -> onPick(item.name, PrepRepository.PLANNED, qty) },
                                onCustom = { item ->
                                    customIsSearch = false
                                    customSearchDrug = null
                                    custom = item.name to item.herb
                                },
                                onRemove = { item -> onRemove(item.name) },
                                onSellInventory = { item -> onSellInventory(item.name) },
                            )
                        } else {
                            PlannedList(
                                planned = planned,
                                done = done,
                                prices = prices,
                                onUndo = { item -> onUndo(item.name) },
                                onRemove = { item -> onRemove(item.name) },
                                onSellInventory = { item -> onSellInventory(item.name) },
                            )
                        }
                    }
                }
            }
        }
        }
        }
        }
        if (!searchActive) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CouiButton(
                    modifier = Modifier.weight(0.36f),
                    onClick = { onSellInventory(null) },
                    backdrop = glassBackdrop.backdrop,
                    dark = CouiTheme.isDark,
                    style = CouiButtonStyle.Secondary,
                    colors = CouiButtonDefaults.secondaryColors(),
                ) {
                    CouiText(text = "销库存", kind = CouiTextKind.Button)
                }
                CouiButton(
                    modifier = Modifier.weight(0.64f),
                    onClick = onExecute,
                    enabled = planned.isNotEmpty(),
                    backdrop = glassBackdrop.backdrop,
                    dark = CouiTheme.isDark,
                    style = CouiButtonStyle.Primary,
                    themeTint = colors.accent,
                    colors = CouiButtonDefaults.primaryColors(colors.accent),
                ) {
                    CouiText(
                        text = if (planned.isEmpty()) "暂无可执行备货" else "执行备货  ·  ${planned.size} 项",
                        kind = CouiTextKind.Button,
                    )
                }
            }
        }
    }

    if (loading) {
        val dark = CouiTheme.isDark
        LoadingDialog(
            visible = true,
            message = "正在扫描药品字典…",
            onDismissRequest = {},
            dark = dark,
            colors = CouiDialogDefaults.themeColors(dark).copy(dimAmount = 0f),
            material = CouiDialogDefaults.material(dark),
            backdrop = backdrop,
            dismissOnClickOutside = false,
        )
    }

    custom?.let { (name, herb) ->
        val decimals = if (herb) 3 else 2
        val unit = if (herb) "kg" else "盒"
        QuantityInputDialog(
            unit = unit,
            stockLabel = null,
            decimals = decimals,
            title = "备货数量",
            onDismiss = { custom = null; customSearchDrug = null },
            onConfirm = { raw ->
                val qty = (raw.toDoubleOrNull() ?: 0.0).takeIf { it > 0 }
                custom = null
                if (qty != null) {
                    val drug = customSearchDrug
                    if (customIsSearch && drug != null) onAdd(drug, qty)
                    else onPick(name, PrepRepository.PLANNED, qty)
                }
                customSearchDrug = null
            },
        )
    }
}

private enum class PendingBoard(val key: String) { RECENT("r"), COMMON("c"), NORMAL("n") }

@Composable
private fun PendingList(
    items: List<PrepRepository.Item>,
    recent: List<PrepRepository.Item>,
    prices: Map<String, PrepRepository.Price>,
    backdrop: CouiBackdrop,
    onPick: (PrepRepository.Item, Double) -> Unit,
    onCustom: (PrepRepository.Item) -> Unit,
    onRemove: (PrepRepository.Item) -> Unit,
    onSellInventory: (PrepRepository.Item) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState { 3 }
    // 近期缺货 / 常用 / 普通各自维护滚动位置，横划切换时不互相带入库存位置。
    val recentListState = rememberLazyListState()
    val commonListState = rememberLazyListState()
    val normalListState = rememberLazyListState()
    val boards = listOf(PendingBoard.RECENT, PendingBoard.COMMON, PendingBoard.NORMAL)

    Column(Modifier.fillMaxSize()) {
        ChipTabRow(
            items = listOf(
                CouiChipTabItem(key = "recent", label = "近期缺货"),
                CouiChipTabItem(key = "common", label = "常用"),
                CouiChipTabItem(key = "normal", label = "普通"),
            ),
            selectedKey = boards.getOrElse(pagerState.currentPage) { PendingBoard.COMMON }.let {
                when (it) {
                    PendingBoard.RECENT -> "recent"
                    PendingBoard.COMMON -> "common"
                    PendingBoard.NORMAL -> "normal"
                }
            },
            onSelectedKeyChange = { key ->
                val page = when (key) {
                    "recent" -> 0
                    "normal" -> 2
                    else -> 1
                }
                scope.launch { pagerState.animateScrollToPage(page) }
            },
            backdrop = backdrop,
            dark = CouiTheme.isDark,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f),
            beyondViewportPageCount = 1,
            userScrollEnabled = true,
        ) { page ->
            val board = boards.getOrElse(page) { PendingBoard.COMMON }
            PendingPage(
                items = if (board == PendingBoard.RECENT) recent else items,
                board = board,
                listState = when (board) {
                    PendingBoard.RECENT -> recentListState
                    PendingBoard.COMMON -> commonListState
                    PendingBoard.NORMAL -> normalListState
                },
                prices = prices,
                onPick = onPick,
                onCustom = onCustom,
                onRemove = onRemove,
                onSellInventory = onSellInventory,
            )
        }
    }
}

@Composable
private fun PendingPage(
    items: List<PrepRepository.Item>,
    board: PendingBoard,
    listState: androidx.compose.foundation.lazy.LazyListState,
    prices: Map<String, PrepRepository.Price>,
    onPick: (PrepRepository.Item, Double) -> Unit,
    onCustom: (PrepRepository.Item) -> Unit,
    onRemove: (PrepRepository.Item) -> Unit,
    onSellInventory: (PrepRepository.Item) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val filtered = remember(items, board) {
        when (board) {
            PendingBoard.RECENT -> items
            PendingBoard.COMMON -> items.filter { PrepRepository.isCommon(it.name) }
            PendingBoard.NORMAL -> items.filter { !PrepRepository.isCommon(it.name) }
        }
    }
    val groups = remember(filtered) {
        filtered.groupBy { round(it.stock * 1000) / 1000 to it.unit }
            .map { (key, rows) ->
                key to rows.sortedWith(
                    compareByDescending<PrepRepository.Item> { PrepRepository.isCommon(it.name) }
                        .thenBy { it.name },
                )
            }
            .sortedBy { it.first.first }
    }
    if (filtered.isEmpty()) {
        Empty(
            when (board) {
                PendingBoard.RECENT -> "近七天没有新近缺货的药品"
                PendingBoard.COMMON -> "没有低于预警值的常用药品，或全部已备货"
                PendingBoard.NORMAL -> "没有低于预警值的普通药品，或全部已备货"
            },
            Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 104.dp),
    ) {
        groups.forEach { (key, rows) ->
            val title = "库存 ${qtyText(key.first, key.second)}"
            val isCollapsed = collapsed[title] == true
            stickyHeader(key = "pg_${board.key}_$title") {
                StickyHeaderBackground {
                    CollapsibleSectionHeader(
                        title = title,
                        subtitle = "${rows.size} 种药品",
                        collapsed = isCollapsed,
                        onToggle = { collapsed[title] = !isCollapsed },
                    )
                }
            }
            item(key = "p_body_${board.key}_$title") {
                AnimatedVisibility(
                    visible = !isCollapsed,
                    enter = expandVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                        fadeIn(tween(220)),
                    exit = shrinkVertically(animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                        fadeOut(tween(200)),
                ) {
                    Card(
                        Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.card),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .animateContentSize()
                                .padding(vertical = 4.dp),
                        ) {
                            rows.forEachIndexed { index, item ->
                                PrepRow(
                                    item = item,
                                    price = PrepRepository.priceOf(prices, item),
                                    showDivider = index < rows.lastIndex,
                                    onPick = { onPick(item, it) },
                                    onCustom = { onCustom(item) },
                                    onRemove = { onRemove(item) },
                                    onSellInventory = { onSellInventory(item) },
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
private fun PlannedList(
    planned: List<PrepRepository.Item>,
    done: List<PrepRepository.Item>,
    prices: Map<String, PrepRepository.Price>,
    onUndo: (PrepRepository.Item) -> Unit,
    onRemove: (PrepRepository.Item) -> Unit,
    onSellInventory: (PrepRepository.Item) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val plannedSorted = remember(planned) {
        planned.sortedWith(compareByDescending<PrepRepository.Item> { PrepRepository.isCommon(it.name) }.thenBy { it.name })
    }
    val doneSorted = remember(done) {
        done.sortedWith(compareByDescending<PrepRepository.Item> { PrepRepository.isCommon(it.name) }.thenBy { it.name })
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 104.dp),
    ) {
        if (plannedSorted.isNotEmpty()) {
            item { SectionHeader("未执行", plannedSorted.size) }
            item {
                Card(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .animateContentSize()
                            .padding(vertical = 4.dp),
                    ) {
                        plannedSorted.forEachIndexed { index, item ->
                            StockedRow(
                                item = item,
                                price = PrepRepository.priceOf(prices, item),
                                done = false,
                                showDivider = index < plannedSorted.lastIndex,
                                onUndo = { onUndo(item) },
                                onRemove = { onRemove(item) },
                                onSellInventory = { onSellInventory(item) },
                            )
                        }
                    }
                }
            }
        }
        if (doneSorted.isNotEmpty()) {
            item { SectionHeader("已执行", doneSorted.size) }
            item {
                Card(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.card),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .animateContentSize()
                            .padding(vertical = 4.dp),
                    ) {
                        doneSorted.forEachIndexed { index, item ->
                            StockedRow(
                                item = item,
                                price = PrepRepository.priceOf(prices, item),
                                done = true,
                                showDivider = index < doneSorted.lastIndex,
                                onUndo = { onUndo(item) },
                                onRemove = { onRemove(item) },
                                onSellInventory = { onSellInventory(item) },
                            )
                        }
                    }
                }
            }
        }
        if (plannedSorted.isEmpty() && doneSorted.isEmpty()) {
            item { EmptyInline("还没有已备货药品") }
        }
    }
}

@Composable
private fun SectionHeader(title: String, count: Int) {
    val colors = CouiTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        Text(
            "  $count",
            fontSize = 11.sp,
            color = colors.accent,
            modifier = Modifier
                .padding(start = 6.dp)
                .background(colors.accent.copy(alpha = 0.14f), RoundedCornerShape(7.dp))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** 历史记录页同款列表行：无卡片、无箭头，整行点按，底部细分隔线。 */
@Composable
private fun PrepListRow(
    name: String,
    herb: Boolean,
    detail: String,
    price: PrepRepository.Price?,
    unit: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    trailingColor: Color? = null,
    showDivider: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (herb) "🍀 " else "💊 ") + name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    HerbLocationTag(name)
                }
                Text(detail, fontSize = 12.5.sp, color = colors.onSurfaceVariant)
                PriceLine(price, unit)
            }
            if (trailing != null) {
                Text(
                    trailing,
                    fontSize = 10.sp,
                    color = trailingColor ?: colors.onSurfaceVariant,
                    modifier = Modifier
                        .background(
                            (trailingColor ?: colors.container).copy(alpha = 0.10f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
        if (showDivider) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(colors.outlineVariant),
            )
        }
    }
}

@Composable
private fun PrepRow(
    item: PrepRepository.Item,
    price: PrepRepository.Price?,
    showDivider: Boolean = true,
    onPick: (Double) -> Unit,
    onCustom: () -> Unit,
    onRemove: () -> Unit,
    onSellInventory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CouiTheme.colorScheme
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    val presets = (if (item.herb) listOf(0.25, 0.5, 1.0, 1.5, 2.0) else listOf(1.0, 3.0, 5.0, 10.0, 15.0, 20.0, 30.0, 50.0))
    Box(modifier.fillMaxWidth().couiMenuAnchor(anchor)) {
        PrepListRow(
            name = item.name,
            herb = item.herb,
            detail = "库存 ${qtyText(item.stock, item.unit)}" +
                if (item.qty == null) " · 数量待定" else " · 备货 ${qtyText(item.qty, item.unit)}",
            price = price,
            unit = item.unit,
            showDivider = showDivider,
            onClick = { anchor.open { expanded = true } },
        )
        CouiMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = presets.map { q ->
                CouiMenuItem(
                    value = q,
                    text = qtyText(q, item.unit),
                    selected = item.qty != null && kotlin.math.abs(q - item.qty) < 1e-9,
                )
            } + listOf(
                CouiMenuItem(value = -1.0, text = "自定义…"),
                CouiMenuItem(value = -2.0, text = "移除"),
                CouiMenuItem(value = -3.0, text = "销库存"),
            ),
            onItemClick = { picked ->
                expanded = false
                when {
                    picked.value == -1.0 -> onCustom()
                    picked.value == -2.0 -> onRemove()
                    picked.value == -3.0 -> onSellInventory()
                    else -> onPick(picked.value)
                }
            },
            anchor = anchor,
            showSelectionCheckmark = false,
        )
    }
}

@Composable
private fun StockedRow(
    item: PrepRepository.Item,
    price: PrepRepository.Price?,
    done: Boolean,
    showDivider: Boolean = true,
    onUndo: () -> Unit,
    onRemove: () -> Unit,
    onSellInventory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CouiTheme.colorScheme
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().couiMenuAnchor(anchor)) {
        PrepListRow(
            name = item.name,
            herb = item.herb,
            detail = (if (item.qty == null) "数量待定" else "备货 ${qtyText(item.qty, item.unit)}") +
                " · 库存 ${qtyText(item.stock, item.unit)}",
            price = price,
            unit = item.unit,
            trailing = if (done) "已执行" else "待执行",
            trailingColor = if (done) {
                if (CouiTheme.isDark) Color(0xFF8FE0B4) else Color(0xFF1F6B52)
            } else colors.onSurfaceVariant,
            showDivider = showDivider,
            onClick = { anchor.open { expanded = true } },
        )
        CouiMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = listOf(
                CouiMenuItem(value = 1.0, text = "撤销备货"),
                CouiMenuItem(value = 2.0, text = "移除"),
                CouiMenuItem(value = 3.0, text = "销库存"),
            ),
            onItemClick = { picked ->
                expanded = false
                when (picked.value) {
                    2.0 -> onRemove()
                    3.0 -> onSellInventory()
                    else -> onUndo()
                }
            },
            anchor = anchor,
            showSelectionCheckmark = false,
        )
    }
}

@Composable
private fun PriceLine(price: PrepRepository.Price?, unit: String) {
    val colors = CouiTheme.colorScheme
    val parts = buildList {
        price?.market?.let { add("市场均价 ¥${"%.2f".format(Locale.CHINA, it)}/$unit") }
        price?.li?.let { add("李燚峰 ¥${"%.2f".format(Locale.CHINA, it)}/$unit") }
    }
    if (parts.isEmpty()) return
    Text(
        parts.joinToString("  ·  "),
        fontSize = 10.5.sp,
        color = colors.accent.copy(alpha = 0.92f),
    )
}

@Composable
private fun SearchResults(
    query: String,
    results: List<PrepRepository.Drug>,
    prices: Map<String, PrepRepository.Price>,
    onPick: (PrepRepository.Drug, Double) -> Unit,
    onCustom: (PrepRepository.Drug) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CouiTheme.colorScheme
    if (query.trim().isEmpty()) {
        Empty("输入药品名或拼音首字母，搜索药品字典中的全部药品", modifier)
        return
    }
    if (results.isEmpty()) {
        Empty("没有找到「$query」", modifier)
        return
    }
    val sorted = remember(results) {
        results.sortedWith(compareByDescending<PrepRepository.Drug> { PrepRepository.isCommon(it.name) }.thenBy { it.name })
    }
    Card(
        modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        val scroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(vertical = 4.dp),
        ) {
            Text(
                "药品字典 · ${sorted.size} 种",
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
            )
            sorted.forEachIndexed { index, drug ->
                SearchRow(
                    drug = drug,
                    price = PrepRepository.priceOf(prices, drug.name, drug.unit),
                    showDivider = index < sorted.lastIndex,
                    onPick = { onPick(drug, it) },
                    onCustom = { onCustom(drug) },
                )
            }
        }
    }
}

@Composable
private fun SearchRow(
    drug: PrepRepository.Drug,
    price: PrepRepository.Price?,
    showDivider: Boolean = true,
    onPick: (Double) -> Unit,
    onCustom: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    val presets = if (drug.herb) listOf(0.25, 0.5, 1.0, 1.5, 2.0) else listOf(1.0, 3.0, 5.0, 10.0, 15.0, 20.0, 30.0, 50.0)
    Box(Modifier.fillMaxWidth().couiMenuAnchor(anchor)) {
        PrepListRow(
            name = drug.name,
            herb = drug.herb,
            detail = "当前库存 ${qtyText(drug.stock, drug.unit)}",
            price = price,
            unit = drug.unit,
            trailing = "＋ 备货",
            trailingColor = colors.accent,
            showDivider = showDivider,
            onClick = { anchor.open { expanded = true } },
        )
        CouiMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = presets.map { q -> CouiMenuItem(value = q, text = qtyText(q, drug.unit)) } +
                CouiMenuItem(value = -1.0, text = "自定义…"),
            onItemClick = { picked ->
                expanded = false
                if (picked.value == -1.0) onCustom() else onPick(picked.value)
            },
            anchor = anchor,
            showSelectionCheckmark = false,
        )
    }
}

@Composable
private fun Empty(text: String, modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier.padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 13.sp, lineHeight = 21.sp, color = CouiTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyInline(text: String) {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 13.sp, color = CouiTheme.colorScheme.onSurfaceVariant)
    }
}

package com.example.ticketocr.ui.inventory

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.example.ticketocr.R
import com.example.ticketocr.inventory.InventoryRepository
import com.example.ticketocr.ocr.CompanyDictionary
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.CodedTag
import com.example.ticketocr.ui.components.CollapsibleSectionHeader
import com.example.ticketocr.ui.components.StickyHeaderBackground
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.CompanyNames
import com.example.ticketocr.util.TimeFormat
import com.itos.coui.chip.CouiChipTabItem
import com.itos.coui.chip.ChipTabRow
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBarButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 库存明细：顶栏下分段切换「库存 / 记录」，支持横划翻页与搜索。
 *
 * 库存面板：默认按剩余数量从低到高分组（仅剩 1 盒一类…），可切到按失效日期（按月折叠）。
 * 记录面板：默认销售记录，可切入库记录；同一次销售可整单撤回，也可单条药品撤回。
 */
class InventoryActivity : ComponentActivity() {

    companion object {
        /** 首页月初提醒直达到「按失效日期」库存列表。 */
        const val EXTRA_OPEN_EXPIRY = "extra_open_expiry"
    }

    private var items by mutableStateOf<List<InventoryRepository.Item>>(emptyList())
    private var logs by mutableStateOf<List<InventoryRepository.LogEntry>>(emptyList())
    private var updatedAt by mutableStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val openExpiry = intent.getBooleanExtra(EXTRA_OPEN_EXPIRY, false)
        setContent {
            AppTheme {
                var editingItem by remember { mutableStateOf<InventoryRepository.Item?>(null) }
                InventoryScreen(
                    items = items,
                    logs = logs,
                    updatedAt = updatedAt,
                    initialByExpiry = openExpiry,
                    onBack = { finish() },
                    onUndoEntry = { entry -> undoEntry(entry) },
                    onUndoBatch = { saleId -> undoBatch(saleId) },
                    onEditItem = { editingItem = it },
                )
                editingItem?.let { item ->
                    InventoryEditSheet(
                        item = item,
                        onDismiss = { editingItem = null },
                        onSave = { edited -> saveItem(item, edited) },
                    )
                }
            }
        }
        reload()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            val (loadedItems, loadedLogs, stamp) = withContext(Dispatchers.IO) {
                Triple(
                    InventoryRepository.load(this@InventoryActivity),
                    InventoryRepository.logs(this@InventoryActivity),
                    InventoryRepository.lastModified(this@InventoryActivity),
                )
            }
            items = loadedItems
            logs = loadedLogs
            updatedAt = stamp
        }
    }

    private fun saveItem(original: InventoryRepository.Item, edited: InventoryRepository.Item) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { InventoryRepository.updateItem(this@InventoryActivity, original, edited) }
                    .getOrDefault(false)
            }
            android.widget.Toast.makeText(
                this@InventoryActivity,
                if (ok) "库存信息已保存" else "保存失败：名称、规格、来源、批号或效期与已有记录重复",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            if (ok) reload()
        }
    }

    private fun undoEntry(entry: InventoryRepository.LogEntry) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { InventoryRepository.undoLogEntry(this@InventoryActivity, entry) }.getOrDefault(false)
            }
            android.widget.Toast.makeText(
                this@InventoryActivity,
                if (ok) "已撤回这笔销售" else "撤回失败：记录已失效",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            reload()
        }
    }

    private fun undoBatch(saleId: String) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { InventoryRepository.undoSale(this@InventoryActivity, saleId) }.getOrDefault(false)
            }
            android.widget.Toast.makeText(
                this@InventoryActivity,
                if (ok) "已整单撤回" else "撤回失败：记录已失效",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            reload()
        }
    }

    override fun onBackPressed() {
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

@Composable
private fun InventoryScreen(
    items: List<InventoryRepository.Item>,
    logs: List<InventoryRepository.LogEntry>,
    updatedAt: Long,
    initialByExpiry: Boolean,
    onBack: () -> Unit,
    onUndoEntry: (InventoryRepository.LogEntry) -> Unit,
    onUndoBatch: (String) -> Unit,
    onEditItem: (InventoryRepository.Item) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var searchActive by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val pager = rememberPagerState(initialPage = 0) { 2 }

    LaunchedEffect(pager.currentPage) { tab = pager.currentPage }

    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        // 搜索进出复用历史记录页的整屏淡入淡出（220ms），保持全 App 搜索过渡一致。
        AnimatedContent(
            targetState = searchActive,
            modifier = Modifier.weight(1f),
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) },
            label = "inventorySearch",
        ) { active ->
            Column(Modifier.fillMaxSize()) {
                if (active) {
                    SearchBar(
                        state = rememberCouiSearchBarState(true),
                        query = query,
                        onQueryChange = { query = it },
                        onExpandedChange = { expanded ->
                            if (!expanded) { searchActive = false; query = "" }
                        },
                        placeholder = "药品名 / 厂家，库存与记录一起搜",
                        cancelText = "取消",
                        clearDescription = "清空",
                        backdrop = rememberAppBackdrop(),
                    )
                } else {
                    AppTopBar(
                        title = "库存明细",
                        onBack = onBack,
                        actions = {
                            TopAppBarButton(onClick = { searchActive = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_search),
                                    contentDescription = "搜索",
                                    tint = colors.onSurface,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                }
                SegmentedControl(
                    labels = listOf("库存", "记录"),
                    selectedIndex = tab,
                    onSelected = { idx -> scope.launch { pager.animateScrollToPage(idx) } },
                    backdrop = rememberAppBackdrop(),
                    dark = CouiTheme.isDark,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.weight(1f),
                    key = { it },
                ) { page ->
                    if (page == 0) {
                        StockPanel(
                            items = items,
                            query = query,
                            updatedAt = updatedAt,
                            initialByExpiry = initialByExpiry,
                            onEditItem = onEditItem,
                        )
                    } else {
                        RecordPanel(
                            logs = logs,
                            query = query,
                            onUndoEntry = onUndoEntry,
                            onUndoBatch = onUndoBatch,
                        )
                    }
                }
            }
        }
    }
}

/** 同名药品聚合：总量用于分组，明细按来源逐行展示。 */
private data class DrugStock(
    val name: String,
    val herb: Boolean,
    val unit: String,
    val total: Double,
    val rows: List<InventoryRepository.Item>,
)

/** 饮片药柜位置：小一号、浅一档，跟在药名后面。 */
@Composable
internal fun HerbLocationTag(name: String) {
    val loc = com.example.ticketocr.ocr.DrugDictionary.locationOf(name) ?: return
    Text(
        " " + loc,
        fontSize = 11.sp,
        color = CouiTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
    )
}

/* ------------------------------- 库存面板 ------------------------------- */

@Composable
private fun StockPanel(
    items: List<InventoryRepository.Item>,
    query: String,
    updatedAt: Long,
    initialByExpiry: Boolean = false,
    onEditItem: (InventoryRepository.Item) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    var byExpiry by remember { mutableStateOf(initialByExpiry) }
    // 两个排序视图各自维护浏览位置，切换排序不把列表位置带过去。
    val qtyListState = rememberLazyListState()
    val expiryListState = rememberLazyListState()
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val backdrop = rememberAppBackdrop()
    val currentMonth = remember {
        java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.CHINA).format(java.util.Date())
    }

    val filtered = remember(items, query) {
        val q = query.trim()
        if (q.isEmpty()) items
        else items.filter {
            DrugDictionary.matches(it.name, q) ||
                CompanyDictionary.matches(it.manufacturer, q) ||
                CompanyDictionary.matches(it.supplier, q)
        }
    }

    // 低库存按“同名药总库存”判断；单个厂家低于阈值、但同名药总量充足时不标红。
    val lowByName = remember(items) {
        items.groupBy { it.name.trim() }.mapValues { (_, rows) ->
            rows.sumOf { it.stock } < rows.maxOf { it.threshold }
        }
    }

    if (filtered.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                if (items.isEmpty()) "还没有导入库存。\n\n到票据结果页点底部的「导入库存」，成功后会提示条数。"
                else "没有匹配的库存",
                fontSize = 14.sp,
                lineHeight = 22.sp,
                color = colors.onSurfaceVariant,
            )
        }
        return
    }

    // 按数量视图：同名药先合并总量，再按总量分桶；明细行仍按来源逐条列出。
    val drugs = remember(filtered) {
        filtered.groupBy { it.name.trim() }
            .map { (name, rows) ->
                val first = rows.first()
                DrugStock(
                    name = name,
                    herb = rows.all { it.herb },
                    unit = first.displayUnit,
                    total = rows.sumOf { it.stock },
                    rows = rows.sortedWith(compareBy({ it.expiry.ifBlank { "9999" } }, { it.stock })),
                )
            }
            .sortedBy { it.name }
    }

    val groups = remember(drugs) {
        drugs
            .groupBy { kotlin.math.round(it.total * 1000) / 1000 to it.unit }
            .entries
            .sortedBy { it.key.first }
            .map { entry ->
                Triple(
                    "仅剩 ${qtyText(entry.key.first, entry.key.second)}",
                    "${entry.value.size} 种",
                    entry.value.sortedBy { it.name },
                )
            }
    }

    // 按失效日期视图：不合并同名药，各厂商来源独立，按月归组。
    val expiryGroups = remember(filtered) {
        filtered
            .groupBy { it.expiry.trim().take(7).ifBlank { "无失效日期" } }
            .toList()
            .sortedBy { it.first }
            .map { (month, rows) ->
                Triple(month, "${rows.size} 个来源", rows.sortedBy { it.expiry.ifBlank { "9999" } })
            }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChipTabRow(
                items = listOf(
                    CouiChipTabItem(key = "qty", label = "数量从低到高"),
                    CouiChipTabItem(key = "expiry", label = "按失效日期"),
                ),
                selectedKey = if (byExpiry) "expiry" else "qty",
                onSelectedKeyChange = { key -> byExpiry = key == "expiry" },
                backdrop = backdrop,
                dark = CouiTheme.isDark,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (updatedAt > 0 && query.isBlank()) {
                Text(
                    "更新 " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                        .format(java.util.Date(updatedAt)),
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        LazyColumn(
            state = if (byExpiry) expiryListState else qtyListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            if (byExpiry) {
                expiryGroups.forEach { (month, subtitle, rows) ->
                    // 比当前月份更早的分组默认折叠；用户点开后用 collapsed 记录覆盖默认值。
                    val defaultCollapsed = month != "无失效日期" && month < currentMonth
                    val isCollapsed = collapsed["exp_$month"] ?: defaultCollapsed
                    stickyHeader(key = "exp_$month") {
                        StickyHeaderBackground {
                            CollapsibleSectionHeader(
                                title = month,
                                subtitle = subtitle,
                                collapsed = isCollapsed,
                                onToggle = { collapsed["exp_$month"] = !isCollapsed },
                            )
                        }
                    }
                    item(key = "exp_body_$month") {
                        AnimatedVisibility(
                            visible = !isCollapsed,
                            enter = expandVertically(tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                            exit = shrinkVertically(tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                                rows.forEach { item ->
                                    ExpiryStockRow(
                                        item = item,
                                        lowStock = lowByName[item.name.trim()] == true,
                                        onEdit = { onEditItem(item) },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                groups.forEach { (title, subtitle, rows) ->
                    val isCollapsed = collapsed[title] == true
                    stickyHeader(key = "stock_$title") {
                        StickyHeaderBackground {
                            CollapsibleSectionHeader(
                                title = title,
                                subtitle = subtitle,
                                collapsed = isCollapsed,
                                onToggle = { collapsed[title] = !isCollapsed },
                            )
                        }
                    }
                    item(key = "stock_body_$title") {
                        AnimatedVisibility(
                            visible = !isCollapsed,
                            enter = expandVertically(tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                            exit = shrinkVertically(tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                                rows.forEach { drug ->
                                    DrugStockCard(
                                        drug = drug,
                                        lowStock = lowByName[drug.name.trim()] == true,
                                        onEdit = onEditItem,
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

/** 效期预警：剩余不足 6 个月（或已过期）视为临期。 */
private fun nearExpiry(expiry: String): Boolean {
    val text = expiry.trim()
    if (text.isBlank()) return false
    val date = runCatching {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
        fmt.isLenient = false
        fmt.parse(text)
    }.getOrNull() ?: return false
    val days = (date.time - System.currentTimeMillis()) / 86_400_000.0
    return days < 182.5
}

/** 按失效日期视图的单条来源行：不聚合厂商，效期与库存分别独立预警。 */
@Composable
private fun ExpiryStockRow(
    item: InventoryRepository.Item,
    lowStock: Boolean,
    onEdit: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val expiryWarn = nearExpiry(item.expiry)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    drugLabel(item.name, item.herb),
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                HerbLocationTag(item.name)
                StockEditIcon(item.name, onEdit)
            }
            val companies = buildList {
                if (!item.herb && item.manufacturer.isNotBlank()) add(CompanyNames.shortName(item.manufacturer))
                if (item.supplier.isNotBlank()) add("供货商 " + CompanyNames.shortName(item.supplier))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    companies.joinToString(" · ").ifBlank { "未填写来源" },
                    modifier = Modifier.weight(1f, fill = false),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.hasCodes) {
                    CodedTag(Modifier.padding(start = 6.dp))
                }
            }
            Text(
                listOfNotNull(
                    item.spec.takeIf { it.isNotBlank() },
                    "进货价 ¥${"%.2f".format(item.costPrice)} / ${item.displayUnit}",
                ).joinToString(" · "),
                fontSize = 12.sp,
                color = colors.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("效期 ", fontSize = 11.sp, color = colors.onSurfaceVariant)
                Text(
                    item.expiry.ifBlank { "—" },
                    fontSize = 11.sp,
                    color = if (expiryWarn) StockWarn else colors.onSurfaceVariant,
                )
                Text(" · 库存 ", fontSize = 11.sp, color = colors.onSurfaceVariant)
                Text(
                    qtyText(item.stock, item.displayUnit),
                    fontSize = 11.sp,
                    color = if (lowStock) StockWarn else colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DrugStockCard(
    drug: DrugStock,
    lowStock: Boolean,
    onEdit: (InventoryRepository.Item) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.card),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    drugLabel(drug.name, drug.herb),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                HerbLocationTag(drug.name)
                Spacer(Modifier.weight(1f))
                Text(
                    "合计 ${qtyText(drug.total, drug.unit)}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.accent,
                )
            }
            drug.rows.forEachIndexed { index, item ->
                if (index > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .height(1.dp)
                            .background(colors.outlineVariant),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    // 第一行：生产厂家（西药）+ 供货商；饮片只显示供货商。
                    val companies = buildList {
                        if (!item.herb) {
                            if (item.manufacturer.isNotBlank()) add(CompanyNames.shortName(item.manufacturer))
                            if (item.supplier.isNotBlank()) add("供货商 " + CompanyNames.shortName(item.supplier))
                        } else {
                            if (item.supplier.isNotBlank()) add(CompanyNames.shortName(item.supplier))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                companies.joinToString(" · ").ifBlank { "未填写来源" },
                                modifier = Modifier.weight(1f, fill = false),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.hasCodes) {
                                CodedTag(Modifier.padding(start = 6.dp))
                            }
                        }
                        StockEditIcon(item.name) { onEdit(item) }
                    }
                    // 第二行：规格 + 进货价（统一两位小数并带单位）。
                    Text(
                        listOfNotNull(
                            item.spec.takeIf { it.isNotBlank() },
                            "进货价 ¥${"%.2f".format(item.costPrice)} / ${item.displayUnit}",
                        ).joinToString(" · "),
                        fontSize = 12.sp,
                        color = colors.onSurface,
                    )
                    // 第三行：效期 + 该来源库存；库存低、临期各自独立标红，双低才同时红。
                    val expiryWarn = nearExpiry(item.expiry)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("效期 ", fontSize = 11.sp, color = colors.onSurfaceVariant)
                        Text(
                            item.expiry.ifBlank { "—" },
                            fontSize = 11.sp,
                            color = if (expiryWarn) StockWarn else colors.onSurfaceVariant,
                        )
                        Text(" · 库存 ", fontSize = 11.sp, color = colors.onSurfaceVariant)
                        Text(
                            qtyText(item.stock, item.displayUnit),
                            fontSize = 11.sp,
                            color = if (lowStock) StockWarn else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** 库存明细每行的编辑入口：轻量图标，右侧统一对齐。 */
@Composable
private fun StockEditIcon(name: String, onClick: () -> Unit) {
    val colors = CouiTheme.colorScheme
    Icon(
        painter = painterResource(R.drawable.ic_edit),
        contentDescription = "编辑 $name",
        tint = colors.onSurfaceVariant,
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
    )
}

/* ------------------------------- 记录面板 ------------------------------- */

@Composable
private fun RecordPanel(
    logs: List<InventoryRepository.LogEntry>,
    query: String,
    onUndoEntry: (InventoryRepository.LogEntry) -> Unit,
    onUndoBatch: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    var salesOnly by remember { mutableStateOf(true) }
    // 销售记录 / 入库记录各自记住浏览位置，切换分类不串台。
    val salesListState = rememberLazyListState()
    val inListState = rememberLazyListState()
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }

    val filtered = remember(logs, salesOnly, query) {
        val q = query.trim()
        logs.filter { entry ->
            val typeOk = if (salesOnly) !entry.isIn else entry.isIn
            val queryOk = q.isEmpty() ||
                DrugDictionary.matches(entry.name, q) ||
                CompanyDictionary.matches(entry.manufacturer, q) ||
                CompanyDictionary.matches(entry.supplier, q)
            typeOk && queryOk
        }
    }
    val groups = remember(filtered) {
        filtered.groupBy { TimeFormat.formatDate(it.at) }.toSortedMap(compareByDescending { it })
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChipTabRow(
                items = listOf(
                    CouiChipTabItem(key = "out", label = "销售记录"),
                    CouiChipTabItem(key = "in", label = "入库记录"),
                ),
                selectedKey = if (salesOnly) "out" else "in",
                onSelectedKeyChange = { key -> salesOnly = key == "out" },
                backdrop = rememberAppBackdrop(),
                dark = CouiTheme.isDark,
            )
        }
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (query.isBlank()) "还没有${if (salesOnly) "销售" else "入库"}记录。" else "没有匹配的记录",
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            return
        }
        LazyColumn(
            state = if (salesOnly) salesListState else inListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            groups.forEach { (date, entries) ->
                val isCollapsed = collapsed[date] == true
                stickyHeader(key = "rec_$date") {
                    StickyHeaderBackground {
                        CollapsibleSectionHeader(
                            title = TimeFormat.dateLabel(date),
                            subtitle = "${entries.size} 条",
                            collapsed = isCollapsed,
                            onToggle = { collapsed[date] = !isCollapsed },
                        )
                    }
                }
                item(key = "rec_body_$date") {
                    AnimatedVisibility(
                        visible = !isCollapsed,
                        enter = expandVertically(tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                        exit = shrinkVertically(tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                    ) {
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                                entries.forEachIndexed { index, entry ->
                                    if (index > 0) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 6.dp)
                                                .height(1.dp)
                                                .background(colors.outlineVariant),
                                        )
                                    }
                                    LogRow(entry, onUndoEntry, onUndoBatch)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogRow(
    entry: InventoryRepository.LogEntry,
    onUndoEntry: (InventoryRepository.LogEntry) -> Unit,
    onUndoBatch: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val tint = if (entry.isIn) Color(0xFF1F6B52) else Color(0xFFE07B39)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (entry.isIn) "进货" else "销售",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = tint,
        )
        Column(Modifier.weight(1f)) {
            Text(
                drugLabel(entry.name, entry.unit == "kg") + if (entry.spec.isNotBlank()) " · ${entry.spec}" else "",
                fontSize = 14.sp,
                color = if (entry.undone) colors.onSurfaceVariant else colors.onSurface,
            )
            val meta = buildList {
                add(TimeFormat.formatDateTime(entry.at))
                if (entry.supplier.isNotBlank()) add(CompanyNames.shortName(entry.supplier))
                if (entry.manufacturer.isNotBlank()) add(CompanyNames.shortName(entry.manufacturer))
            }
            Text(
                meta.joinToString(" · "),
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "× " + qtyText(entry.qty, entry.unit) + if (entry.undone) " · 已撤销" else "",
                fontSize = 13.sp,
                color = if (entry.undone) colors.onSurfaceVariant else colors.onSurface,
            )
            if (!entry.isIn && !entry.undone) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "撤回",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.accent,
                        modifier = Modifier.clickable { onUndoEntry(entry) },
                    )
                    if (entry.saleId.isNotBlank()) {
                        Text(
                            "整单撤回",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.accent,
                            modifier = Modifier.clickable { onUndoBatch(entry.saleId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SortChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = CouiTheme.colorScheme
    Text(
        text,
        fontSize = 12.sp,
        color = if (selected) colors.accent else colors.onSurfaceVariant,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .background(
                if (selected) colors.accent.copy(alpha = 0.16f) else colors.container,
                RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

/** 药品名前缀：饮片 🍀，西药 💊。 */
private fun drugLabel(name: String, herb: Boolean): String =
    (if (herb) "🍀 " else "💊 ") + name

private val StockWarn = Color(0xFFE5484D)

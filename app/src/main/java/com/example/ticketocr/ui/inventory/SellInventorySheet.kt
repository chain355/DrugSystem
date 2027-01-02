package com.example.ticketocr.ui.inventory

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ticketocr.inventory.InventoryRepository
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ocr.PinyinInitials
import com.example.ticketocr.prep.PrepRepository
import com.example.ticketocr.ui.components.CodedTag
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.QuantityInputDialog
import com.example.ticketocr.ui.components.QuantityMenuPopup
import com.example.ticketocr.ui.components.SecondaryCapsuleButton
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.components.trimQtyText
import com.example.ticketocr.ui.theme.sheetCard
import com.example.ticketocr.ui.theme.sheetContainer
import com.example.ticketocr.util.CompanyNames
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.chip.CouiChipTabItem
import com.itos.coui.chip.ChipTabRow
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.sheet.BottomSheet as CouiBottomSheet
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.ticketocr.ui.components.SheetGlassBox
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.effect.CouiGlassPanelDefaults
import com.itos.coui.effect.couiGlassPanel
import com.itos.coui.shape.CouiShape
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

/** 一次销售的目标药品（跨全部来源聚合）。 */
private data class SellTarget(
    val name: String,
    val unit: String,
    val total: Double,
    val herb: Boolean,
    val common: Boolean = false,
    val done: Boolean = false,
) {
    /** 同名药总量低于阈值：用于标红合计库存；已执行备货不标预警。 */
    val lowStock: Boolean
        get() = !done && total < targetThreshold(this)
}

/** 与库存页一致的四档预警阈值。 */
private fun targetThreshold(target: SellTarget): Double = when {
    target.herb && target.common -> 1.0
    target.herb -> 0.5
    target.common -> 10.0
    else -> 5.0
}

/** 明细行唯一键：药名 + 规格 + 供货商 + 厂家 + 批号 + 效期。 */
internal fun rowKeyOf(item: InventoryRepository.Item): String =
    item.name + "|" + item.spec + "|" + item.supplier + "|" + item.manufacturer +
        "|" + item.batch + "|" + item.expiry

/** 已选（未确认）的销售：确认按钮据此点亮，执行后清空。 */
private data class PendingSale(
    val target: SellTarget,
    val qty: Double,
    val rowKey: String,
    val item: InventoryRepository.Item,
)

/** 已完成的销售行：保留在面板内，可单独撤回或整单撤回。 */
private data class SoldLine(val target: SellTarget, val qty: Double, val saleId: String)

/**
 * 销库存半屏面板：搜索 → 药品总量 + 明细 → 选数量（暂存，支持多种药品） → 底部确认扣减。
 * 全部使用 COUI 组件（BottomSheet / SearchBar / Menu / Dialog / UnderlinedTextField / 胶囊按钮）。
 */
@Composable
fun SellInventorySheet(
    visible: Boolean,
    initialQuery: String = "",
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val backdrop = rememberAppBackdrop()

    val sheetVisible = remember { mutableStateOf(false) }
    LaunchedEffect(visible) { sheetVisible.value = visible }

    var query by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<InventoryRepository.Item>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var sortByStock by remember { mutableStateOf(false) }
    // 近效期优先 / 库存量优先各自记住浏览位置，切换排序不串台。
    val expiryListState = rememberLazyListState()
    val stockListState = rememberLazyListState()
    var sold by remember { mutableStateOf<List<SoldLine>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var doneNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var customTarget by remember { mutableStateOf<SellTarget?>(null) }
    var customRowKey by remember { mutableStateOf("") }
    var customItem by remember { mutableStateOf<InventoryRepository.Item?>(null) }
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    /** 待确认清单：按药品名累积，同名覆盖，支持一次销售多种药品。 */
    val pending = remember { mutableStateMapOf<String, PendingSale>() }

    suspend fun reload() {
        loading = true
        DrugDictionary.load(context)
        val (loadedItems, loadedDone) = withContext(Dispatchers.IO) {
            InventoryRepository.load(context) to PrepRepository.load(context)
                .filter { it.list == PrepRepository.DONE }
                .map { it.name }
        }
        items = loadedItems
        doneNames = loadedDone
        loading = false
    }

    // 每次打开都清空上一次的搜索与待确认，避免残留。
    LaunchedEffect(visible, initialQuery) {
        if (visible) {
            query = initialQuery
            pending.clear()
            collapsed.clear()
            sold = emptyList()
            customTarget = null
            customItem = null
            doneNames = emptyList()
            reload()
        }
    }

    fun close() {
        sheetVisible.value = false
        onDismiss()
    }

    fun executeAll(sales: List<PendingSale>) {
        if (sales.isEmpty() || busy) return
        busy = true
        scope.launch {
            val done = mutableListOf<SoldLine>()
            var failed = 0
            sales.forEach { sale ->
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        // 只扣用户点选的那一条来源；当前版本不支持跨来源分摊。
                        InventoryRepository.sellExact(context, sale.item, sale.qty)
                    }.getOrNull()
                }
                if (result != null) done += SoldLine(sale.target, sale.qty, result.saleId) else failed++
            }
            busy = false
            pending.clear()
            sold = sold + done
            android.widget.Toast.makeText(
                context,
                if (failed == 0) "已扣减 ${sales.size} 种药品库存" else "部分扣减失败（$failed 种）",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            reload()
        }
    }

    /** 确认按钮：只按用户选中的来源逐条扣减，不再做跨来源分摊确认。 */
    fun confirmAll() {
        val sales = pending.values.toList()
        if (sales.isEmpty()) return
        executeAll(sales)
    }

    val terms = remember(query) {
        query.split('，', ',', '、', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    }
    val groups = remember(items, terms, sortByStock, doneNames) {
        if (terms.isEmpty()) emptyList()
        else items
            .filter { it.stock > 0 }
            .filter { item -> terms.any { matchesDrug(item.name, it) } }
            .groupBy { it.name.trim() }
            .map { (name, rows) ->
                Triple(
                    name,
                    rows,
                    rows.sortedWith(
                        if (sortByStock) compareByDescending { it.stock }
                        else compareBy({ expiryValue(it.expiry) }, { it.expiry }),
                    ),
                )
            }
            .sortedBy { it.first }
    }

    // 库存总量为 0 但已执行备货的药：搜索命中时在空态提示“正在送来”。
    val incoming = remember(items, terms, doneNames) {
        if (terms.isEmpty()) emptyList()
        else doneNames.filter { name ->
            terms.any { matchesDrug(name, it) } &&
                items.filter { it.name.trim() == name }.sumOf { it.stock } <= 1e-9
        }.distinct()
    }

    CouiBottomSheet(
        visible = sheetVisible,
        onDismissRequest = { close() },
        sheetHeight = 680.dp,
        dark = dark,
        draggable = true,
        fullPageOverscroll = false,
        dismissOnClickOutside = true,
        colors = CouiDialogDefaults.themeColors(dark),
        backdrop = backdrop,
        material = CouiDialogDefaults.material(dark),
        titleContent = {
            Text("销库存", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        },
    ) {
        // Sheet 原生表面材质照常透出；局部采样层只给浮层按钮/已销售卡/菜单消费，隐藏预览不盖回面板。
        val sheetBackground = CouiDialogDefaults.themeColors(dark).surface
        val glassRenderer = remember {
            if (Build.VERSION.SDK_INT >= 34) {
                runCatching { CouiFloatingRenderer.standalone() }.getOrNull()
            } else null
        }
        val soldShape = remember { CouiShape(14.dp, 2f) }
        // 小面积悬浮卡背后是深色药品列表，默认深色玻璃材质（blurRadius 120px + 70% 深色叠加）
        // 会把列表内容压成不透明深色块；这里沿用 COUI 原生玻璃着色器，仅降低着色/模糊强度让底层内容可见。
        val soldGlassMaterial = CouiGlassPanelDefaults.material(dark).let { base ->
            base.copy(
                firstColor = base.firstColor.copy(alpha = 0.12f),
                secondColor = base.secondColor.copy(alpha = 0.24f),
                blurRadius = 44f,
            )
        }
        SheetGlassBox(
            background = sheetBackground,
            // 固定高度：sheet 内容槽按 wrap 测量，内部 weight 列表必须有界，否则列表高度会塌成 0。
            modifier = Modifier.fillMaxWidth().height(620.dp),
        ) { sheetContentModifier, sheetBackdrop ->
            Box(sheetContentModifier) {
            Column(Modifier.fillMaxSize()) {
            // 搜索栏固定在面板顶部，不随下方结果滚动；复用历史页搜索栏展开态组件。
            val searchState = rememberCouiSearchBarState(true)
            SearchBar(
                state = searchState,
                query = query,
                onQueryChange = { query = it },
                onExpandedChange = { expanded -> if (!expanded) close() },
                placeholder = "药品名或首字母缩写，多种用「，」分隔",
                cancelText = "取消",
                clearDescription = "清空",
                backdrop = backdrop,
            )
            // 有搜索结果时才展示排序方式，无结果 / 未输入时隐藏，避免空态下多一排无意义控件。
            if (!loading && terms.isNotEmpty() && groups.isNotEmpty()) {
                ChipTabRow(
                    items = listOf(
                        CouiChipTabItem(key = "expiry", label = "近效期优先"),
                        CouiChipTabItem(key = "stock", label = "库存量优先"),
                    ),
                    selectedKey = if (sortByStock) "stock" else "expiry",
                    onSelectedKeyChange = { key -> sortByStock = key == "stock" },
                    backdrop = backdrop,
                    dark = CouiTheme.isDark,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            when {
                loading -> SellSkeleton()
                terms.isEmpty() -> SellHint()
                groups.isEmpty() -> SellEmpty(query, incoming)
                else -> LazyColumn(
                    state = if (sortByStock) stockListState else expiryListState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = if (sold.isNotEmpty()) 196.dp else 88.dp,
                        top = 4.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(groups, key = { it.first }) { (name, allRows, rows) ->
                        val total = rows.sumOf { it.stock }
                        val target = SellTarget(
                            name = name,
                            unit = rows.firstOrNull()?.displayUnit ?: "",
                            total = total,
                            herb = rows.firstOrNull()?.herb == true,
                            common = rows.firstOrNull()?.common == true,
                            done = doneNames.any { it.trim() == name },
                        )
                        val expanded = collapsed[name] != true
                        // 同名药可能跨多个来源同时选量：在总数下方汇总已选总量。
                        val selectedTotal = rows.sumOf { r ->
                            pending[rowKeyOf(r)]?.takeIf { it.target.name == name }?.qty ?: 0.0
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(colors.sheetCard, RoundedCornerShape(16.dp))
                                .padding(vertical = 8.dp),
                        ) {
                            if (allRows.size > 1) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { collapsed[name] = expanded }
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                drugLabel(name, target.herb),
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.onSurface,
                                            )
                                            HerbLocationTag(name)
                                        }
                                        Text(
                                            "${allRows.size} 个来源 · 最近效期 " +
                                                (allRows.map { it.expiry }.filter { it.isNotBlank() }.minOrNull() ?: "—"),
                                            fontSize = 11.sp,
                                            color = colors.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (target.done && target.total < targetThreshold(target)) {
                                            Text(
                                                "已备货",
                                                fontSize = 10.sp,
                                                color = colors.accent,
                                                modifier = Modifier
                                                    .background(colors.accent.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                                                    .padding(end = 5.dp),
                                            )
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                qtyText(total, target.unit),
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (target.lowStock) Warn else colors.accent,
                                            )
                                            if (selectedTotal > 0) {
                                                Text(
                                                    "已选 ${qtyText(selectedTotal, target.unit)}",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = colors.accent,
                                                    modifier = Modifier.padding(top = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                AnimatedVisibility(
                                    visible = expanded,
                                    enter = expandVertically(tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                                    exit = shrinkVertically(tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                                ) {
                                    Column {
                                        rows.forEachIndexed { i, row ->
                                            if (i > 0) RowDivider()
                                            SellDetailRow(
                                                row = row,
                                                showName = false,
                                                onPick = { qty ->
                                                    val key = rowKeyOf(row)
                                                    pending[key] = PendingSale(target, qty, key, row)
                                                },
                                                onCustom = {
                                                    customTarget = target
                                                    customRowKey = rowKeyOf(row)
                                                    customItem = row
                                                },
                                                onClear = { pending.remove(rowKeyOf(row)) },
                                                selectedQty = pending[rowKeyOf(row)]?.takeIf { it.target.name == name }?.qty,
                                                lowStock = target.lowStock,
                                            )
                                        }
                                    }
                                }
                            } else {
                                rows.forEach { row ->
                                    SellDetailRow(
                                        row = row,
                                        showName = true,
                                        onPick = { qty ->
                                            val key = rowKeyOf(row)
                                            pending[key] = PendingSale(target, qty, key, row)
                                        },
                                        onCustom = {
                                            customTarget = target
                                            customRowKey = rowKeyOf(row)
                                            customItem = row
                                        },
                                        onClear = { pending.remove(rowKeyOf(row)) },
                                        selectedQty = pending[rowKeyOf(row)]?.takeIf { it.target.name == name }?.qty,
                                        lowStock = target.lowStock,
                                        showDoneTag = target.done && target.total < targetThreshold(target),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            }
            }
            // 底部浮层：已销售玻璃卡与操作按钮不铺不透明底色，也不参与面板正文录制。
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AnimatedVisibility(visible = sold.isNotEmpty()) {
                    val soldModifier = if (glassRenderer != null) {
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .couiGlassPanel(
                                backdrop = sheetBackdrop,
                                renderer = glassRenderer,
                                dark = dark,
                                shape = soldShape,
                                material = soldGlassMaterial,
                            )
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .background(colors.sheetContainer.copy(alpha = 0.72f), RoundedCornerShape(14.dp))
                    }
                    Column(
                        modifier = soldModifier
                            .heightIn(max = 132.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "已销售：",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "整单撤回",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.accent,
                            modifier = Modifier.clickable {
                                val ids = sold.map { it.saleId }
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        ids.forEach { id ->
                                            runCatching { InventoryRepository.undoSale(context, id) }
                                        }
                                    }
                                    sold = emptyList()
                                    android.widget.Toast.makeText(context, "已整单撤回", android.widget.Toast.LENGTH_SHORT).show()
                                    reload()
                                }
                            },
                        )
                    }
                    sold.forEach { line ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                drugLabel(line.target.name, line.target.herb) + " " +
                                    qtyText(line.qty, line.target.unit),
                                fontSize = 12.sp,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "撤回",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.accent,
                                modifier = Modifier.clickable {
                                    val id = line.saleId
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching { InventoryRepository.undoSale(context, id) }.getOrDefault(false)
                                        }
                                        if (ok) {
                                            sold = sold.filterNot { it.saleId == id }
                                            android.widget.Toast.makeText(context, "已撤回", android.widget.Toast.LENGTH_SHORT).show()
                                            reload()
                                        }
                                    }
                                },
                            )
                        }
                    }
                    }
                }

                // 底部固定操作栏：叠在面板正文之上，不铺底色，按钮使用面板正文录制源的原生模糊材质。
                Row(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SecondaryCapsuleButton(
                        text = "取消",
                        onClick = { close() },
                        modifier = Modifier.weight(1f),
                        backdrop = sheetBackdrop,
                    )
                    PrimaryCapsuleButton(
                        text = "确认",
                        onClick = { confirmAll() },
                        modifier = Modifier.weight(1f),
                        enabled = pending.isNotEmpty() && !busy,
                        backdrop = sheetBackdrop,
                    )
                }
            }
        }
    }
    // 自定义数量
    customTarget?.let { target ->
        val limit = customItem?.stock ?: target.total
        QuantityInputDialog(
            unit = target.unit,
            stockLabel = qtyText(limit, target.unit),
            decimals = if (target.herb) 3 else 2,
            onDismiss = { customTarget = null; customItem = null },
            onConfirm = { raw ->
                val item = customItem
                customTarget = null
                customItem = null
                val qty = raw.toDoubleOrNull() ?: return@QuantityInputDialog
                if (item == null) return@QuantityInputDialog
                if (qty > item.stock + 1e-9) {
                    android.widget.Toast.makeText(
                        context,
                        "超过该来源可用库存 ${qtyText(item.stock, target.unit)}",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    pending[customRowKey] = PendingSale(target, qty, customRowKey, item)
                }
            },
        )
    }
}

/** 药品名前缀：饮片 🍀，西药 💊。 */
private fun drugLabel(name: String, herb: Boolean): String =
    (if (herb) "🍀 " else "💊 ") + name

/** 扣减来源标识：饮片看供货商，西药看生产厂家（缺失回落到供货商）。 */
private fun sourceKey(item: InventoryRepository.Item): String =
    if (item.herb) item.supplier.trim()
    else item.manufacturer.trim().ifBlank { item.supplier.trim() }

/** 药品名匹配：全名包含 + 拼音首字母缩写（含混合输入，如 amxljn / 阿莫xl）。 */
internal fun matchesDrug(itemName: String, term: String): Boolean {
    val name = itemName.filterNot { it.isWhitespace() }
    val q = term.filterNot { it.isWhitespace() }
    if (q.isEmpty()) return false
    // 字典别称 / 拼音首字母全局生效：搜“氨加黄敏胶囊”也能命中正式名。
    if (DrugDictionary.matches(itemName, term)) return true
    if (name.contains(q, ignoreCase = true)) return true
    if (q.all { it.isLetterOrDigit() }) {
        val abbr = PinyinInitials.abbrev(name)
        if (abbr.contains(q, ignoreCase = true)) return true
        if (DrugDictionary.abbrevOf(name).contains(q, ignoreCase = true)) return true
    }
    return false
}

@Composable
private fun RowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .height(1.dp)
            .background(CouiTheme.colorScheme.outlineVariant),
    )
}

/** 单条来源明细：点击任意位置以手指落点为锚点弹数量菜单；单来源时在行内显示药名。 */
@Composable
private fun SellDetailRow(
    row: InventoryRepository.Item,
    showName: Boolean,
    onPick: (Double) -> Unit,
    onCustom: () -> Unit,
    onClear: () -> Unit,
    selectedQty: Double? = null,
    lowStock: Boolean = false,
    showDoneTag: Boolean = false,
) {
    val colors = CouiTheme.colorScheme
    val anchor = rememberCouiMenuAnchor()
    var expanded by remember { mutableStateOf(false) }
    val unit = row.displayUnit
    val presets = (if (row.herb) {
        listOf(0.125, 0.25, 0.5, 1.0, 1.5, 2.0)
    } else {
        listOf(1.0, 2.0, 3.0, 4.0, 5.0, 10.0)
    }).filter { it <= row.stock + 1e-9 }
    val source = CompanyNames.shortName(
        if (row.herb) row.supplier else row.manufacturer.ifBlank { row.supplier },
    ).ifBlank { "未填写来源" }
    val expired = row.expiry.isNotBlank() && row.expiry < today()
    val near = row.expiry.isNotBlank() && !expired && daysUntil(row.expiry) <= 90

    Box(Modifier.fillMaxWidth().couiMenuAnchor(anchor)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = row.stock > 0) { anchor.open { expanded = true } }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (showName) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        drugLabel(row.name, row.herb),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    HerbLocationTag(row.name)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        source,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (expired) colors.onSurfaceVariant else colors.onSurface,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (row.hasCodes) {
                        CodedTag(Modifier.padding(start = 6.dp))
                    }
                }
                if (showDoneTag) {
                    Text(
                        "已备货",
                        fontSize = 10.sp,
                        color = colors.accent,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .background(colors.accent.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Text(
                    qtyText(row.stock, unit),
                    fontSize = 13.sp,
                    color = if (row.stock > 0 && lowStock) Warn
                    else if (expired) colors.onSurfaceVariant else colors.onSurface,
                )
                if (expired) Tag("已过期", colors.onSurfaceVariant)
                else if (near) Tag("临期 ${daysUntil(row.expiry)} 天", Warn)
            }
            val meta = buildList {
                if (row.spec.isNotBlank()) add(row.spec)
                add("进货价 ¥${"%.2f".format(row.costPrice)} / $unit")
                if (row.herb && row.retail50 > 0) {
                    add("建议零售 ¥${"%.2f".format(row.retail50)} / 50g · ¥${"%.2f".format(row.retail10)} / 10g")
                }
            }
            // 明细可能很长：规格/价格单独占行自动换行，效期另起一行，避免横向挤压成竖排。
            Text(
                meta.joinToString(" · "),
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("效期 ", fontSize = 11.sp, color = colors.onSurfaceVariant)
                Text(
                    row.expiry.ifBlank { "—" },
                    fontSize = 11.sp,
                    color = if (near && row.stock > 0) Warn else colors.onSurfaceVariant,
                )
            }
            if (selectedQty != null && selectedQty > 0) {
                Text(
                    "已选 " + qtyText(selectedQty, unit),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.accent,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
        QuantityMenuPopup(
            expanded = expanded,
            anchor = anchor,
            unit = unit,
            presets = presets,
            onDismiss = { expanded = false },
            onPick = onPick,
            onCustom = onCustom,
            stockLimit = row.stock,
            onClearSelection = if (selectedQty != null && selectedQty > 0) onClear else null,
            selectedQty = selectedQty?.takeIf { it > 0 },
        )
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text,
        fontSize = 10.sp,
        color = color,
        modifier = Modifier
            .padding(start = 6.dp)
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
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

@Composable
private fun SellHint() {
    val colors = CouiTheme.colorScheme
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            "输入药品名或首字母缩写后可查库存，支持一次输入多种药品",
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun SellEmpty(query: String, incoming: List<String>) {
    val colors = CouiTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(if (incoming.isNotEmpty()) "📦" else "🌱", fontSize = 40.sp)
        if (incoming.isNotEmpty()) {
            Text(
                "库存虽然为 0，但已经订货，正在送来的路上",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.padding(top = 10.dp),
            )
            Text(
                incoming.joinToString("、"),
                fontSize = 12.sp,
                color = colors.accent,
                modifier = Modifier.padding(top = 6.dp),
            )
            return
        }
        Text(
            "没有找到「$query」的库存",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
            modifier = Modifier.padding(top = 10.dp),
        )
        Text(
            "换个药名或首字母试试，或先到票据结果页点「导入库存」",
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** 加载骨架屏：固定几块灰条，避免列表闪烁。 */
@Composable
private fun SellSkeleton() {
    val colors = CouiTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(3) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(colors.sheetCard, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.fillMaxWidth(0.42f).height(14.dp).background(colors.container, RoundedCornerShape(7.dp)))
                Box(Modifier.fillMaxWidth(0.7f).height(11.dp).background(colors.container, RoundedCornerShape(6.dp)))
                Box(Modifier.fillMaxWidth(0.55f).height(11.dp).background(colors.container, RoundedCornerShape(6.dp)))
            }
        }
    }
}

private val Warn = Color(0xFFFFB020)

/** 数量 + 单位：数字与单位之间留一个空格，避免贴在一起。 */
internal fun qtyText(v: Double, unit: String): String =
    if (unit.isBlank()) trimQtyText(v) else "${trimQtyText(v)} $unit"

private fun today(): String =
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).format(java.util.Date())

private fun expiryValue(expiry: String): Long {
    if (expiry.isBlank()) return Long.MAX_VALUE
    return runCatching {
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).parse(expiry)?.time ?: Long.MAX_VALUE
    }.getOrDefault(Long.MAX_VALUE)
}

private fun daysUntil(expiry: String): Long {
    val t = expiryValue(expiry)
    if (t == Long.MAX_VALUE) return Long.MAX_VALUE
    return (t - System.currentTimeMillis()) / (24L * 60 * 60 * 1000)
}

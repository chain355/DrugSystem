package com.example.ticketocr.ui.dictionary

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.example.ticketocr.R
import com.example.ticketocr.inventory.InventoryRepository
import com.example.ticketocr.ocr.CompanyDictionary
import com.example.ticketocr.ocr.DictionaryStore
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ocr.PinyinInitials
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.CollapsibleSectionHeader
import com.example.ticketocr.ui.components.ConfirmDialog
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.StickyHeaderBackground
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.components.rememberPageGlassBackdrop
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.PageGlassBackdropSource
import com.example.ticketocr.ui.components.trimQtyText
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.sheet.BottomSheet as CouiBottomSheet
import com.itos.coui.switch.Switch
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBarButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 字典管理：与库存明细同款布局（顶栏 + 覆盖式搜索 + 分段器 + 横划）。
 *
 * 药品板块：名称带 💊/🍀 前缀，名称下副标题展示别名 / 常用属性 / 预警值；右侧编辑 / 删除两行按钮；
 * 编辑走半屏 sheet（改名、常用属性、预警值、药柜行列）。
 * 企业板块：名称 + 编辑 / 删除。保存后同步改写库存与流水。
 * 两个板块的列表均复用历史记录 - 追溯码页的分组布局：按首字母分组、折叠 / 展开、原生吸顶。
 */
class DictionaryActivity : ComponentActivity() {

    private var drugs by mutableStateOf<List<DrugDictionary.Entry>>(emptyList())
    private var companies by mutableStateOf<List<String>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                DictionaryScreen(
                    drugs = drugs,
                    companies = companies,
                    onBack = { finish() },
                    onSaveDrug = { old, new, herb, common, row, col, alias, threshold ->
                        saveDrug(old, new, herb, common, row, col, alias, threshold)
                    },
                    onDeleteDrug = { name -> deleteDrug(name) },
                    onSaveCompany = { old, new -> saveCompany(old, new) },
                    onDeleteCompany = { name -> deleteCompany(name) },
                )
            }
        }
        reload()
    }

    override fun onBackPressed() {
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }

    private fun reload() {
        lifecycleScope.launch {
            val (d, c) = withContext(Dispatchers.IO) {
                DrugDictionary.load(this@DictionaryActivity)
                CompanyDictionary.load(this@DictionaryActivity)
                DrugDictionary.entries() to CompanyDictionary.entries()
            }
            drugs = d
            companies = c
        }
    }

    private fun saveDrug(
        old: String,
        new: String,
        herb: Boolean,
        common: Boolean,
        row: Int,
        col: Int,
        alias: String,
        threshold: Double?,
    ) {
        lifecycleScope.launch {
            val changed = withContext(Dispatchers.IO) {
                val ok = DrugDictionary.update(old, new, herb, common, row, col, alias, threshold)
                if (ok) InventoryRepository.replaceDrug(this@DictionaryActivity, old, new, herb, common) else 0
            }
            android.widget.Toast.makeText(
                this@DictionaryActivity,
                if (changed > 0) "已更新字典，并同步 $changed 条库存" else "字典已更新",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            reload()
        }
    }

    private fun deleteDrug(name: String) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { DrugDictionary.delete(name) }
            android.widget.Toast.makeText(this@DictionaryActivity, "已从字典删除", android.widget.Toast.LENGTH_SHORT).show()
            reload()
        }
    }

    private fun saveCompany(old: String, new: String) {
        lifecycleScope.launch {
            val changed = withContext(Dispatchers.IO) {
                val ok = CompanyDictionary.update(old, new)
                if (ok) InventoryRepository.replaceCompany(this@DictionaryActivity, old, new) else 0
            }
            android.widget.Toast.makeText(
                this@DictionaryActivity,
                if (changed > 0) "已更新企业名，并同步 $changed 条库存" else "企业名已更新",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            reload()
        }
    }

    private fun deleteCompany(name: String) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { CompanyDictionary.delete(name) }
            android.widget.Toast.makeText(this@DictionaryActivity, "已从字典删除", android.widget.Toast.LENGTH_SHORT).show()
            reload()
        }
    }
}

/** 警示红，与库存页保持一致。 */
private val WarnRed = Color(0xFFE5484D)

@Composable
private fun DictionaryScreen(
    drugs: List<DrugDictionary.Entry>,
    companies: List<String>,
    onBack: () -> Unit,
    onSaveDrug: (String, String, Boolean, Boolean, Int, Int, String, Double?) -> Unit,
    onDeleteDrug: (String) -> Unit,
    onSaveCompany: (String, String) -> Unit,
    onDeleteCompany: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var searchActive by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val pager = rememberPagerState(initialPage = 0) { 2 }
    var editingDrug by remember { mutableStateOf<DrugDictionary.Entry?>(null) }
    var editingCompany by remember { mutableStateOf<String?>(null) }
    var pendingDeleteDrug by remember { mutableStateOf<String?>(null) }
    var pendingDeleteCompany by remember { mutableStateOf<String?>(null) }
    val backdrop = rememberAppBackdrop()
    val drugCollapsed = remember { mutableStateMapOf<String, Boolean>() }
    val companyCollapsed = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(pager.currentPage) { tab = pager.currentPage }

    // 搜索态系统返回：先收起搜索回到字典列表，不直接退出页面（否则会被退回首页）。
    BackHandler(enabled = searchActive) {
        searchActive = false
        query = ""
    }

    val q = query.trim()
    val filteredDrugs = remember(drugs, q) {
        if (q.isEmpty()) drugs else drugs.filter { DrugDictionary.matches(it.name, q) }
    }
    val filteredCompanies = remember(companies, q) {
        if (q.isEmpty()) companies else companies.filter { CompanyDictionary.matches(it, q) }
    }

    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        // 与历史记录页保持一致：搜索进出整屏 220ms 淡入淡出。
        AnimatedContent(
            targetState = searchActive,
            modifier = Modifier.weight(1f),
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(220)) },
            label = "dictionarySearch",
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
                        placeholder = if (tab == 0) "搜索药品名" else "搜索企业名",
                        cancelText = "取消",
                        clearDescription = "清空",
                        backdrop = backdrop,
                    )
                } else {
                    AppTopBar(
                        title = "字典管理",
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
                    labels = listOf("药品", "企业"),
                    selectedIndex = tab,
                    onSelected = { idx -> scope.launch { pager.animateScrollToPage(idx) } },
                    backdrop = backdrop,
                    dark = CouiTheme.isDark,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                    if (page == 0) {
                        DrugGroupedList(
                            entries = filteredDrugs,
                            emptyText = if (q.isEmpty()) "暂无药品" else "没有找到「$q」",
                            collapsed = drugCollapsed,
                            onEdit = { editingDrug = it },
                            onDelete = { pendingDeleteDrug = it },
                        )
                    } else {
                        CompanyGroupedList(
                            companies = filteredCompanies,
                            emptyText = if (q.isEmpty()) "暂无企业" else "没有找到「$q」",
                            collapsed = companyCollapsed,
                            onEdit = { editingCompany = it },
                            onDelete = { pendingDeleteCompany = it },
                        )
                    }
                }
            }
        }
    }

    editingDrug?.let { entry ->
        DrugEditSheet(
            entry = entry,
            onDismiss = { editingDrug = null },
            onSave = { newName, herb, common, row, col, alias, threshold ->
                onSaveDrug(entry.name, newName, herb, common, row, col, alias, threshold)
            },
        )
    }

    editingCompany?.let { name ->
        CompanyEditDialog(
            original = name,
            onDismiss = { editingCompany = null },
            onConfirm = { newName ->
                editingCompany = null
                onSaveCompany(name, newName)
            },
        )
    }

    pendingDeleteDrug?.let { name ->
        ConfirmDialog(
            title = "删除药品",
            message = "从字典中删除「$name」？库存记录会保留，但之后识别不会再匹配到这个名称。",
            confirmText = "删除",
            onConfirm = { pendingDeleteDrug = null; onDeleteDrug(name) },
            onDismiss = { pendingDeleteDrug = null },
        )
    }

    pendingDeleteCompany?.let { name ->
        ConfirmDialog(
            title = "删除企业",
            message = "从字典中删除「$name」？",
            confirmText = "删除",
            onConfirm = { pendingDeleteCompany = null; onDeleteCompany(name) },
            onDismiss = { pendingDeleteCompany = null },
        )
    }
}

/** 药品名 / 企业名的首字母分组键：汉字取拼音首字母，英文取首字符大写，数字与符号统一归「#」。 */
private fun firstLetterOf(name: String, abbrev: String? = null): String {
    val t = name.trim()
    if (t.isEmpty()) return "#"
    val c = t.first()
    // 数字开头统一归入 #，避免散成 0 / 5 / 7 等小分组。
    if (c.isDigit()) return "#"
    // 汉字：优先用字典缩写（assets 提供、准确），兜底离线拼音。
    if (c.code in 0x4E00..0x9FFF) {
        abbrev?.firstOrNull { it.isLetter() }?.uppercaseChar()?.let { return it.toString() }
        PinyinInitials.firstLetter(c)?.let { return it.uppercaseChar().toString() }
        return "#"
    }
    return if (c.isLetter()) c.uppercaseChar().toString() else "#"
}

/** 历史记录 - 追溯码页同款分组列表：按首字母 stickyHeader + 折叠 / 展开动画 + 卡片承载行。 */
@Composable
private fun DrugGroupedList(
    entries: List<DrugDictionary.Entry>,
    emptyText: String,
    collapsed: MutableMap<String, Boolean>,
    onEdit: (DrugDictionary.Entry) -> Unit,
    onDelete: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    if (entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyText, color = colors.onSurfaceVariant)
        }
        return
    }
    val groups = remember(entries) {
        entries.groupBy { firstLetterOf(it.name, DrugDictionary.abbrevOf(it.name)) }
            .toSortedMap(compareBy { it })
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
    ) {
        groups.forEach { (letter, group) ->
            val isCollapsed = collapsed[letter] == true
            stickyHeader(key = "drug_$letter") {
                StickyHeaderBackground {
                    CollapsibleSectionHeader(
                        title = letter,
                        subtitle = "${group.size} 种药品",
                        collapsed = isCollapsed,
                        onToggle = { collapsed[letter] = !isCollapsed },
                    )
                }
            }
            item(key = "drug_body_$letter") {
                AnimatedVisibility(
                    visible = !isCollapsed,
                    enter = expandVertically(tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                    exit = shrinkVertically(tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                ) {
                    Card(
                        Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.card),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                            group.forEachIndexed { index, entry ->
                                DrugRow(
                                    entry = entry,
                                    showDivider = index < group.lastIndex,
                                    onEdit = { onEdit(entry) },
                                    onDelete = { onDelete(entry.name) },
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
private fun CompanyGroupedList(
    companies: List<String>,
    emptyText: String,
    collapsed: MutableMap<String, Boolean>,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    if (companies.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyText, color = colors.onSurfaceVariant)
        }
        return
    }
    val groups = remember(companies) {
        companies.groupBy { firstLetterOf(it, CompanyDictionary.abbrevOf(it)) }
            .toSortedMap(compareBy { it })
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
    ) {
        groups.forEach { (letter, group) ->
            val isCollapsed = collapsed[letter] == true
            stickyHeader(key = "company_$letter") {
                StickyHeaderBackground {
                    CollapsibleSectionHeader(
                        title = letter,
                        subtitle = "${group.size} 家企业",
                        collapsed = isCollapsed,
                        onToggle = { collapsed[letter] = !isCollapsed },
                    )
                }
            }
            item(key = "company_body_$letter") {
                AnimatedVisibility(
                    visible = !isCollapsed,
                    enter = expandVertically(tween(300, easing = FastOutSlowInEasing)) + fadeIn(tween(220)),
                    exit = shrinkVertically(tween(300, easing = FastOutSlowInEasing)) + fadeOut(tween(200)),
                ) {
                    Card(
                        Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.card),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                            group.forEachIndexed { index, name ->
                                CompanyRow(
                                    name = name,
                                    showDivider = index < group.lastIndex,
                                    onEdit = { onEdit(name) },
                                    onDelete = { onDelete(name) },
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
private fun DrugRow(
    entry: DrugDictionary.Entry,
    showDivider: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val threshold = entry.threshold ?: DrugDictionary.defaultThreshold(entry.herb, entry.common)
    val unit = if (entry.herb) "kg" else "盒"
    val subtitle = buildList {
        if (entry.alias.isNotBlank()) add("别名 ${entry.alias}")
        add(if (entry.common) "常用" else "普通")
        add("预警值 ${trimQtyText(threshold)} $unit")
    }.joinToString(" · ")
    DictRow(
        title = (if (entry.herb) "🍀 " else "💊 ") + entry.name,
        subtitle = subtitle,
        location = if (entry.herb) DictionaryStore.locationOf(entry.name) else null,
        showDivider = showDivider,
        twoLineActions = true,
        onEdit = onEdit,
        onDelete = onDelete,
    )
}

@Composable
private fun CompanyRow(
    name: String,
    showDivider: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    DictRow(
        title = name,
        showDivider = showDivider,
        twoLineActions = false,
        onEdit = onEdit,
        onDelete = onDelete,
    )
}

/** 字典条目行：左侧名称 + 副标题，右侧「编辑 / 删除」；药品页两行、企业页同一行。 */
@Composable
private fun DictRow(
    title: String,
    subtitle: String? = null,
    location: String? = null,
    showDivider: Boolean,
    twoLineActions: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                    )
                    if (!location.isNullOrBlank()) {
                        Text(
                            " $location",
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                        )
                    }
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, fontSize = 11.sp, color = colors.onSurfaceVariant)
                }
            }
            if (twoLineActions) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "编辑",
                        fontSize = 13.sp,
                        color = colors.accent,
                        modifier = Modifier.clickable(onClick = onEdit).padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                    Text(
                        "删除",
                        fontSize = 13.sp,
                        color = WarnRed,
                        modifier = Modifier.clickable(onClick = onDelete).padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "编辑",
                        fontSize = 13.sp,
                        color = colors.accent,
                        modifier = Modifier.clickable(onClick = onEdit).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        "删除",
                        fontSize = 13.sp,
                        color = WarnRed,
                        modifier = Modifier.clickable(onClick = onDelete).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        if (showDivider) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant))
        }
    }
}

/** 药品编辑半屏 sheet：名称、常用属性、预警值、饮片行列（西药不显示行列）。 */
@Composable
private fun DrugEditSheet(
    entry: DrugDictionary.Entry,
    onDismiss: () -> Unit,
    onSave: (String, Boolean, Boolean, Int, Int, String, Double?) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val backdrop = rememberAppBackdrop()
    val sheetVisible = remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { sheetVisible.value = true }
    // 先让 sheet 播完退场动画，再把宿主状态清掉，避免直接消失。
    LaunchedEffect(closing) {
        if (closing) {
            delay(320)
            onDismiss()
        }
    }

    fun requestClose() {
        if (closing) return
        closing = true
        sheetVisible.value = false
    }

    val loc = DictionaryStore.locationOf(entry.name)
    var name by remember { mutableStateOf(entry.name) }
    var alias by remember { mutableStateOf(entry.alias) }
    var common by remember { mutableStateOf(entry.common) }
    var row by remember { mutableStateOf(loc?.substringBefore("行")?.filter { it.isDigit() }.orEmpty()) }
    var col by remember {
        mutableStateOf(loc?.substringAfter("行")?.substringBefore("列")?.filter { it.isDigit() }.orEmpty())
    }
    val effectiveThreshold = entry.threshold ?: DrugDictionary.defaultThreshold(entry.herb, entry.common)
    var thresholdText by remember { mutableStateOf(trimQtyText(effectiveThreshold)) }
    val labelColor = colors.onSurfaceVariant

    CouiBottomSheet(
        visible = sheetVisible,
        onDismissRequest = { requestClose() },
        sheetHeight = 620.dp,
        dark = dark,
        draggable = true,
        fullPageOverscroll = false,
        dismissOnClickOutside = true,
        colors = CouiDialogDefaults.themeColors(dark),
        backdrop = backdrop,
        material = CouiDialogDefaults.material(dark),
        titleContent = {
            Text("编辑药品", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        },
    ) {
        // 面板内底部按钮的原生模糊采样源来自面板正文录制层，不铺不透明底栏。
        val sheetSurface = CouiDialogDefaults.themeColors(dark).surface
        val sheetGlass = rememberPageGlassBackdrop(sheetSurface)
        Box(Modifier.fillMaxWidth().height(560.dp)) {
            PageGlassBackdropSource(sheetGlass)
            Box(Modifier.fillMaxSize().capturePageBlur(sheetGlass.blur)) {
            Column(
                Modifier.fillMaxSize().background(sheetSurface).padding(horizontal = 16.dp).padding(bottom = 76.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("药品名称", fontSize = 13.sp, color = labelColor)
                UnderlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = name,
                    onValueChange = { name = it },
                    title = "",
                    clearable = true,
                    minLines = 1,
                    maxLines = 1,
                )
                Text("别称（多个用逗号分隔）", fontSize = 13.sp, color = labelColor)
                UnderlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = alias,
                    onValueChange = { alias = it },
                    title = "",
                    clearable = true,
                    minLines = 1,
                    maxLines = 1,
                )
                Text(
                    if (entry.herb) "中药饮片" else "西药",
                    fontSize = 12.sp,
                    color = labelColor,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("常用属性", fontSize = 13.sp, color = colors.onSurface)
                        Text(
                            if (common) "常用" else "普通",
                            fontSize = 11.sp,
                            color = labelColor,
                        )
                    }
                    Switch(checked = common, onCheckedChange = { common = it })
                }
                Text("预警值（留空按默认规则）", fontSize = 13.sp, color = colors.onSurface, modifier = Modifier.padding(top = 4.dp))
                UnderlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = thresholdText,
                    onValueChange = { thresholdText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(7) },
                    title = "",
                    clearable = true,
                    minLines = 1,
                    maxLines = 1,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Text(
                    "默认 ${trimQtyText(DrugDictionary.defaultThreshold(entry.herb, entry.common))} ${if (entry.herb) "kg" else "盒"}",
                    fontSize = 11.sp,
                    color = labelColor,
                )
                if (entry.herb) {
                    Text("药柜位置", fontSize = 13.sp, color = colors.onSurface, modifier = Modifier.padding(top = 4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("行", fontSize = 12.sp, color = labelColor)
                            UnderlinedTextField(
                                modifier = Modifier.fillMaxWidth(),
                                value = row,
                                onValueChange = { row = it.filter { ch -> ch.isDigit() }.take(2) },
                                title = "",
                                clearable = true,
                                minLines = 1,
                                maxLines = 1,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text("列", fontSize = 12.sp, color = labelColor)
                            UnderlinedTextField(
                                modifier = Modifier.fillMaxWidth(),
                                value = col,
                                onValueChange = { col = it.filter { ch -> ch.isDigit() }.take(2) },
                                title = "",
                                clearable = true,
                                minLines = 1,
                                maxLines = 1,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }
                    }
                }
            }
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                PrimaryCapsuleButton(
                    text = "保存",
                    onClick = {
                        if (name.isNotBlank()) {
                            onSave(
                                name.trim(),
                                entry.herb,
                                common,
                                row.toIntOrNull() ?: 0,
                                col.toIntOrNull() ?: 0,
                                alias.trim(),
                                thresholdText.toDoubleOrNull()?.takeIf { it > 0 },
                            )
                            requestClose()
                        }
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    backdrop = sheetGlass.backdrop,
                )
            }
        }
    }
}

/** 企业编辑：输入型确认弹窗，默认填入原名称。 */
@Composable
private fun CompanyEditDialog(
    original: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    var name by remember { mutableStateOf(original) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(200)
        focusRequester.requestFocus()
        keyboard?.show()
    }

    CouiDialog(
        onDismissRequest = onDismiss,
        title = "编辑企业",
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = rememberAppBackdrop(),
        confirmAction = CouiDialogAction(
            text = "保存",
            onClick = { onConfirm(name.trim()) },
            enabled = name.isNotBlank(),
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
        ),
        dismissAction = CouiDialogAction(text = "取消", onClick = onDismiss),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("企业名称", fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
            UnderlinedTextField(
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                value = name,
                onValueChange = { name = it },
                title = "",
                clearable = true,
                minLines = 1,
                maxLines = 1,
            )
        }
    }
}

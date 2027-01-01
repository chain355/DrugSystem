package com.example.ticketocr.ui.library

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ticketocr.R
import coil.compose.AsyncImage
import com.example.ticketocr.library.LibraryEntry
import com.example.ticketocr.library.LibraryPointImages
import com.example.ticketocr.library.LibraryRepository
import com.example.ticketocr.library.LibraryResult
import com.example.ticketocr.library.LibrarySection
import com.example.ticketocr.library.LibrarySub
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.SecondaryCapsuleButton
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.ui.theme.sheetContainer
import com.example.ticketocr.util.AnimUtil
import com.itos.coui.chip.CouiChipTabItem
import com.itos.coui.chip.ChipTabRow
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.effect.couiGlassPanel
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.Scaffold
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu as CouiMenu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.search.SearchBar
import com.itos.coui.search.rememberCouiSearchBarState
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.shape.CouiShape
import com.itos.coui.sheet.BottomSheet as CouiBottomSheet
import com.itos.coui.textfield.UnderlinedTextField
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.example.ticketocr.ui.components.PageGlassBackdropSource
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.rememberPageGlassBackdrop
import com.itos.coui.dialog.CouiDialogDefaults

private val LIBRARY_TABS = listOf(
    LibraryEntry.KIND_HERB to "中药",
    LibraryEntry.KIND_FORMULA to "方剂",
    LibraryEntry.KIND_POINT to "穴位",
)

/**
 * 查资料：内置中药 / 方剂 / 穴位离线资料库。
 *
 * 进入即聚焦搜索框；仅按标题项检索。结果复用历史记录页同款简洁列表，点击条目滑入详情卡，
 * 打开详情时才累计搜索次数。方剂 / 中药同时命中顶部分段器横划切换；穴位独立成区。
 */
class LibraryActivity : ComponentActivity() {

    private var submitted by mutableStateOf("")
    private var result by mutableStateOf(LibraryResult())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val colors = CouiTheme.colorScheme
                val browsePagerState = rememberPagerState(pageCount = { LIBRARY_TABS.size })
                var browseTab by rememberSaveable { mutableIntStateOf(0) }
                LaunchedEffect(browsePagerState.currentPage) { browseTab = browsePagerState.currentPage }
                var query by remember { mutableStateOf("") }
                var sheetVisible by remember { mutableStateOf(false) }
                var detail by remember { mutableStateOf<LibraryEntry?>(null) }
                var editTarget by remember { mutableStateOf<LibraryEntry?>(null) }
                var editVisible by remember { mutableStateOf(false) }
                // 未提交搜索词时的首屏：全量主条目按搜索次数从高到低展示，由 ChipTab 分类切换。
                var browse by remember { mutableStateOf<List<LibraryEntry>>(emptyList()) }
                var browseLoaded by remember { mutableStateOf(false) }
                var browseRevision by remember { mutableIntStateOf(0) }

                LaunchedEffect(browseRevision) {
                    browse = LibraryRepository.all(context).filter { it.parentTitle.isBlank() }
                    browseLoaded = true
                }

                // 提交新关键词：先清掉上一条详情，再按最新结果检索；仅命中一条时直达详情卡。
                LaunchedEffect(submitted) {
                    detail = null
                    result = if (submitted.isBlank()) LibraryResult()
                    else LibraryRepository.search(context, submitted)
                    val flat = result.points + result.formulas + result.herbs
                    if (submitted.isNotBlank() && flat.size == 1) {
                        val entry = flat.first()
                        LibraryRepository.recordView(context, entry)
                        browseRevision++
                        detail = entry
                    }
                }

                BackHandler(enabled = detail != null) { detail = null }

                val openDetail: (LibraryEntry) -> Unit = { entry ->
                    scope.launch {
                        LibraryRepository.recordView(context, entry)
                        browseRevision++
                    }
                    detail = entry
                }

                // 使用 COUI 原生 Scaffold：由 Scaffold 自动录制正文源，
                // 顶栏（AppTopBar，useScaffoldBackdrop = true）、搜索框和 ChipTab 都直接消费该源，
                // 与设置页/详情页同一套原生渐变模糊和搜索栏模糊材质路径。
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = colors.background,
                    topBar = {
                        LibraryHeader(
                            query = query,
                            onQueryChange = { query = it },
                            onCancel = { finish() },
                            onSearch = { submitted = query.trim() },
                            onBack = {
                                if (submitted.isNotBlank()) {
                                    submitted = ""
                                    query = ""
                                } else {
                                    finish()
                                }
                            },
                            showTabs = submitted.isBlank(),
                            selectedTabIndex = browseTab,
                            onTabSelected = { index ->
                                browseTab = index
                                scope.launch { browsePagerState.animateScrollToPage(index) }
                            },
                        )
                    },
                ) { innerPadding ->
                    val topInset = innerPadding.calculateTopPadding()
                    when {
                        submitted.isBlank() -> if (browseLoaded) {
                            BrowsePager(
                                entries = browse,
                                pagerState = browsePagerState,
                                topInset = topInset,
                                onOpenDetail = openDetail,
                                onAdd = { sheetVisible = true },
                            )
                        } else {
                            LibraryLoading(Modifier.fillMaxSize().padding(top = topInset))
                        }
                        result.isEmpty -> NoResult(
                            Modifier.fillMaxSize().padding(top = topInset),
                            submitted,
                            onAdd = { sheetVisible = true },
                        )
                        else -> ResultList(
                            result = result,
                            modifier = Modifier.fillMaxSize().padding(top = topInset),
                            onOpenDetail = openDetail,
                            onAdd = { sheetVisible = true },
                        )
                    }
                }

                DetailOverlay(
                    detail = detail,
                    onBack = { detail = null },
                    onOpenSub = { sub ->
                        scope.launch {
                            val parent = detail
                            val child = parent?.let {
                                LibraryRepository.findSub(context, it.title, sub.title, it.kind)
                            }
                            if (child != null) {
                                LibraryRepository.recordView(context, child)
                                detail = child
                            }
                        }
                    },
                    onEdit = { entry ->
                        editTarget = entry
                        editVisible = true
                    },
                )
                AddEntrySheet(visible = sheetVisible, onDismiss = { sheetVisible = false })
                EditEntrySheet(
                    visible = editVisible,
                    entry = editTarget,
                    onDismiss = { editVisible = false },
                    onConfirm = { entry, text, images ->
                        scope.launch {
                            LibraryRepository.saveOverride(context, entry, text)
                            if (entry.kind == LibraryEntry.KIND_POINT) {
                                LibraryRepository.savePointImages(context, entry, images)
                            }
                            val refreshed = LibraryRepository.all(context)
                                .firstOrNull { it.kind == entry.kind && it.title == entry.title && it.parentTitle == entry.parentTitle }
                            detail = refreshed ?: entry
                            editVisible = false
                        }
                    },
                )
            }
        }
    }

    override fun onBackPressed() {
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

@Composable
private fun LibraryLoading(modifier: Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("正在加载资料…", fontSize = 13.sp, color = CouiTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * 首屏资料列表：三个分类页横向排列，列表内左/右滑动即可切换分类；
 * 当前分类内按搜索次数从高到低排序（次数相同按标题稳定排序）。
 */
@Composable
private fun BrowsePager(
    entries: List<LibraryEntry>,
    pagerState: PagerState,
    topInset: Dp,
    onOpenDetail: (LibraryEntry) -> Unit,
    onAdd: () -> Unit,
) {
    val sortedByPage = remember(entries) {
        LIBRARY_TABS.map { (kind, _) ->
            entries.filter { it.kind == kind }
                .sortedWith(compareByDescending<LibraryEntry> { it.frequency }.thenBy { it.title })
        }
    }
    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        val sorted = sortedByPage[page]
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = topInset + 8.dp,
                bottom = 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(sorted, key = { "${it.kind}-${it.title}-${it.parentTitle}" }) { entry ->
                LibraryRow(
                    entry = entry,
                    onClick = { onOpenDetail(entry) },
                    showDivider = entry !== sorted.last(),
                )
            }
            item(key = "add_entry") {
                SecondaryCapsuleButton(
                    text = "录入新条目",
                    onClick = onAdd,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp),
                )
            }
        }
    }
}

/**
 * 查资料首屏顶栏：TopAppBarSurface 原生渐变模糊覆盖整块头部，搜索框与 ChipTabRow
 * 都使用同一份正文采样源；头部容器不铺不透明底色，滚动的列表从下方透出。
 */
@Composable
private fun LibraryHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit,
    showTabs: Boolean,
    selectedTabIndex: Int,
    onTabSelected: (Int) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val searchState = rememberCouiSearchBarState(true)
    val glassRenderer = remember {
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { CouiFloatingRenderer.standalone() }.getOrNull()
        } else {
            null
        }
    }
    Column(Modifier.fillMaxWidth()) {
        // 与设置页/详情页相同：顶层无显式 backdrop，读取 Scaffold 自动录制的正文源。
        AppTopBar(title = "查资料", onBack = onBack, useScaffoldBackdrop = true)
        if (Build.VERSION.SDK_INT >= 34 && glassRenderer != null) {
            GlassSearchBar(
                query = query,
                onQueryChange = onQueryChange,
                onSearch = onSearch,
                placeholder = "搜索中药 / 方剂 / 穴位 / 经络",
                renderer = glassRenderer,
            )
        } else {
            SearchBar(
                state = searchState,
                query = query,
                onQueryChange = onQueryChange,
                onExpandedChange = { expanded ->
                    if (!expanded) onCancel()
                },
                placeholder = "搜索中药 / 方剂 / 穴位 / 经络",
                cancelText = "取消",
                clearDescription = "清空",
                onSearch = { onSearch() },
            )
        }
        if (showTabs) {
            if (Build.VERSION.SDK_INT >= 34) {
                ChipTabRow(
                    items = LIBRARY_TABS.map { (kind, label) -> CouiChipTabItem(key = kind, label = label) },
                    selectedKey = LIBRARY_TABS[selectedTabIndex.coerceIn(0, LIBRARY_TABS.lastIndex)].first,
                    onSelectedKeyChange = { key ->
                        val index = LIBRARY_TABS.indexOfFirst { it.first == key }
                        if (index >= 0 && index != selectedTabIndex) onTabSelected(index)
                    },
                    dark = dark,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LIBRARY_TABS.forEachIndexed { index, (_, label) ->
                        FilterChip(
                            selected = index == selectedTabIndex,
                            onClick = { onTabSelected(index) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 搜索栏胶囊底板。
 *
 * COUI 17.0.3 的 SearchBar 虽然走 couiFloatingPair，但其 themedMaterial 的 blurRadius 为 0，
 * 只会染色而不会真正模糊背后的正文。这里直接用 COUI 原生 couiGlassPanel（默认 blurRadius 120）
 * 承接 Scaffold 正文源，内部的搜索输入框保持透明，避免再叠一层会盖住模糊层的原生材质。
 */
@Composable
private fun GlassSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    placeholder: String,
    renderer: CouiFloatingRenderer,
) {
    val colors = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val capsuleShape = remember { CouiShape(20.dp, 2f) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .couiGlassPanel(
                    renderer = renderer,
                    dark = dark,
                    shape = capsuleShape,
                )
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = "搜索",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 15.sp,
                        color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = colors.onSurface, fontSize = 15.sp),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable { onQueryChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = CouiIcons.Filled.Close,
                        contentDescription = "清空",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NoResult(modifier: Modifier, query: String, onAdd: () -> Unit) {
    val colors = CouiTheme.colorScheme
    Column(
        modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("未找到「$query」", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        Text("可手动录入该条目", fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        SecondaryCapsuleButton(
            text = "添加中药 / 方剂 / 穴位",
            onClick = onAdd,
            modifier = Modifier
                .padding(top = 20.dp)
                .padding(horizontal = 16.dp)
                .fillMaxWidth(),
        )
    }
}

@Composable
private fun ResultList(
    result: LibraryResult,
    modifier: Modifier,
    onOpenDetail: (LibraryEntry) -> Unit,
    onAdd: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val showSegment = result.formulas.isNotEmpty() && result.herbs.isNotEmpty()
    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val state0 = rememberLazyListState()
    val state1 = rememberLazyListState()

    if (showSegment) {
        // 分段模式：每个分段各自是一个可滚动整页，页面内任意位置横划都能切换列表。
        LaunchedEffect(pagerState.currentPage) {
            val list = if (pagerState.currentPage == 0) result.formulas else result.herbs
            if (list.size == 1) onOpenDetail(list.first())
        }
        Column(
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            // 分段选择器固定在列表上方，不随横划 / 滚动移动，避免出现「两个分段器」的错觉。
            SegmentedControl(
                labels = listOf("方剂", "中药"),
                selectedIndex = pagerState.currentPage,
                onSelected = { target -> scope.launch { pagerState.animateScrollToPage(target) } },
                backdrop = rememberAppBackdrop(),
                dark = CouiTheme.isDark,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
            )
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { page ->
                val entries = if (page == 0) result.formulas else result.herbs
                LibraryLazyList(
                    modifier = Modifier.fillMaxSize(),
                    state = if (page == 0) state0 else state1,
                    points = result.points,
                    entries = entries,
                    sectionTitle = null,
                    onOpenDetail = onOpenDetail,
                    onAdd = onAdd,
                )
            }
        }
        return
    }

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        LibraryLazyList(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = state0,
            points = result.points,
            entries = if (result.formulas.isNotEmpty()) result.formulas else result.herbs,
            sectionTitle = if (result.formulas.isNotEmpty()) "方剂" else "中药",
            onOpenDetail = onOpenDetail,
            onAdd = onAdd,
        )
    }
}

/**
 * 资料库结果列表：穴位段 + （分段器）+ 当前列表 + 底部录入按钮放在同一个 LazyColumn，
 * 保证条目再多也能整体上下滑动；分段模式下分段器吸顶。
 */
@Composable
private fun LibraryLazyList(
    modifier: Modifier,
    state: LazyListState,
    points: List<LibraryEntry>,
    entries: List<LibraryEntry>,
    sectionTitle: String?,
    onOpenDetail: (LibraryEntry) -> Unit,
    onAdd: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    LazyColumn(
        state = state,
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (points.isNotEmpty()) {
            item(key = "section_point") { SectionHeader("穴位", points.size) }
            items(points, key = { "p-${it.title}-${it.parentTitle}" }) { entry ->
                LibraryRow(
                    entry = entry,
                    onClick = { onOpenDetail(entry) },
                    showDivider = entry !== points.last(),
                )
            }
        }

        if (sectionTitle != null) {
            item(key = "section_$sectionTitle") { SectionHeader(sectionTitle, entries.size) }
        }

        items(entries, key = { "${it.kind}-${it.title}-${it.parentTitle}" }) { entry ->
            LibraryRow(entry = entry, onClick = { onOpenDetail(entry) })
        }

        item(key = "add_entry") {
            SecondaryCapsuleButton(
                text = "录入新条目",
                onClick = onAdd,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp),
            )
        }
    }
}

/** 历史记录页同款简洁列表行：左侧类型容器 + 标题 / 优先内容副标题 + 右侧箭头 + 分割线。 */
@Composable
private fun LibraryRow(
    entry: LibraryEntry,
    onClick: () -> Unit,
    showDivider: Boolean = true,
) {
    val colors = CouiTheme.colorScheme
    // 副标题统一展示细分层级（穴位再额外带上特殊定义），层级缺失时才回退到功效 / 定位等内容摘要。
    val snippet = entry.prioritySnippet()
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.container),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_library),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(entry.title, fontWeight = FontWeight.SemiBold, color = colors.onSurface, fontSize = 16.sp)
                // 副标题两段：细分层级（穴位含特殊定义）+ 内容摘要（功效 / 方歌 / 定位）。
                if (entry.categoryLabel.isNotBlank()) {
                    Text(
                        entry.categoryLabel,
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (snippet.isNotBlank()) {
                    Text(
                        snippet,
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = CouiIcons.Filled.Next,
                contentDescription = "查看",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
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

/** 详情直达叠层：不显示额外标题栏，由系统返回键 / 手势退出；外层负责滑入滑出。 */
@Composable
private fun DetailOverlay(
    detail: LibraryEntry?,
    onBack: () -> Unit,
    onOpenSub: (LibrarySub) -> Unit,
    onEdit: (LibraryEntry) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    var lastDetail by remember { mutableStateOf<LibraryEntry?>(null) }
    LaunchedEffect(detail) { if (detail != null) lastDetail = detail }

    AnimatedVisibility(
        visible = detail != null,
        enter = fadeIn() + slideInHorizontally { it },
        exit = fadeOut() + slideOutHorizontally { it },
        modifier = Modifier.fillMaxSize(),
    ) {
        lastDetail?.let { entry ->
            // 用 COUI Scaffold 给顶栏提供正文采样源：顶栏透出并模糊下方滚动内容，
            // 顶栏不传空采样源，改为读取 Scaffold 的本地正文源，走 COUI 原生渐变模糊。
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = colors.background,
                topBar = {
                    AppTopBar(title = entry.title, onBack = onBack, useScaffoldBackdrop = true)
                },
            ) { padding ->
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        end = 16.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item { LibraryEntryCard(entry = entry, onViewed = { onBack() }, onOpenSub = onOpenSub, onEdit = { onEdit(entry) }) }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, count: Int) {
    val colors = CouiTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
        Text("$count", fontSize = 13.sp, color = colors.onSurfaceVariant)
    }
}

// ---------------- 手录半屏 sheet ----------------

private val KIND_LABELS = listOf("中药", "方剂", "穴位")

@Composable
private fun AddEntrySheet(visible: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kindIndex by remember { mutableStateOf(0) }
    var text by remember { mutableStateOf("") }
    val menuAnchor = rememberCouiMenuAnchor()
    var menuExpanded by remember { mutableStateOf(false) }
    val sheetState = remember { mutableStateOf(false) }
    LaunchedEffect(visible) { sheetState.value = visible }

    CouiBottomSheet(
        visible = sheetState,
        onDismissRequest = { sheetState.value = false; onDismiss() },
        sheetHeight = androidx.compose.ui.unit.Dp(520f),
        dark = CouiTheme.isDark,
        draggable = true,
        fullPageOverscroll = false,
        dismissOnClickOutside = true,
        titleContent = {
            Text("录入条目", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = CouiTheme.colorScheme.onSurface)
        },
        trailingButton = null,
    ) {
        // 面板正文录制层同时作为菜单与底部按钮的模糊采样源；按钮作为录制层外兄弟节点，不铺不透明底栏。
        val sheetSurface = CouiDialogDefaults.themeColors(CouiTheme.isDark).surface
        val sheetGlass = rememberPageGlassBackdrop(sheetSurface)
        ProvideCouiMenuBackdrop(backdrop = sheetGlass.backdrop) {
        Box(Modifier.fillMaxWidth().fillMaxHeight()) {
        PageGlassBackdropSource(sheetGlass)
        Box(Modifier.fillMaxSize().capturePageBlur(sheetGlass.blur)) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .background(sheetSurface)
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 类型选择：单条列表行，左侧标题，右侧当前值 + 上下箭头；菜单锚定点击行弹出。
            val colors = CouiTheme.colorScheme
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.sheetContainer)
                    .couiMenuAnchor(menuAnchor)
                    .clickable { menuAnchor.open { menuExpanded = true } }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("类型", fontSize = 15.sp, color = colors.onSurface)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(KIND_LABELS[kindIndex], fontSize = 15.sp, color = colors.onSurfaceVariant)
                    Icon(
                        painter = painterResource(R.drawable.ic_type_arrow),
                        contentDescription = "选择类型",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            CouiMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                items = KIND_LABELS.mapIndexed { i, label ->
                    CouiMenuItem(
                        value = i,
                        text = label,
                        enabled = true,
                        selected = i == kindIndex,
                    )
                },
                onItemClick = { picked ->
                    kindIndex = picked.value
                    menuExpanded = false
                },
                anchor = menuAnchor,
                showSelectionCheckmark = false,
            )

            // 输入区：固定 8 行高度（约 176dp），超出框内滚动；类型行与底部按钮固定。
            UnderlinedTextField(
                modifier = Modifier.fillMaxWidth().heightIn(min = 176.dp),
                value = text,
                onValueChange = { text = it },
                title = "名称与内容（首行为名称，其余为说明）",
                clearable = true,
                minLines = 8,
                maxLines = 8,
            )

        }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        ) {
            SecondaryCapsuleButton("取消", onClick = onDismiss, modifier = Modifier.weight(1f), backdrop = sheetGlass.backdrop)
            PrimaryCapsuleButton("确认", onClick = {
                val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) {
                    Toast.makeText(context, "请先填写名称与内容", Toast.LENGTH_SHORT).show()
                    return@PrimaryCapsuleButton
                }
                val title = lines.first()
                val body = lines.drop(1).joinToString("\n")
                val kind = when (kindIndex) {
                    1 -> LibraryEntry.KIND_FORMULA
                    2 -> LibraryEntry.KIND_POINT
                    else -> LibraryEntry.KIND_HERB
                }
                scope.launch {
                    LibraryRepository.addCustom(
                        context,
                        LibraryEntry(
                            kind = kind,
                            title = title,
                            category = listOf(KIND_LABELS[kindIndex]),
                            summary = body.lineSequence().firstOrNull().orEmpty(),
                            sections = listOf(LibrarySection("备注", body)),
                            subs = emptyList(),
                            custom = true,
                        ),
                    )
                    onDismiss()
                    Toast.makeText(context, "已保存到资料库", Toast.LENGTH_SHORT).show()
                }
            }, modifier = Modifier.weight(1f), backdrop = sheetGlass.backdrop)
        }
        }
        }
    }
}

// ---------------- 条目编辑半屏 sheet ----------------

/** 条目原始正文：按【标签】分段拼接，供编辑面板回填。 */
private fun entryRawText(entry: LibraryEntry): String = buildList {
    entry.sections.forEach { s ->
        val body = com.example.ticketocr.library.LibraryText.stripMarkup(s.text)
        if (s.label.isNotBlank()) add("【${s.label}】$body") else add(body)
    }
}.filter { it.isNotBlank() }.joinToString("\n\n")

@Composable
private fun EditEntrySheet(
    visible: Boolean,
    entry: LibraryEntry?,
    onDismiss: () -> Unit,
    onConfirm: (LibraryEntry, String, List<String>) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var images by remember { mutableStateOf<List<String>>(emptyList()) }
    val sheetState = remember { mutableStateOf(false) }
    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val copied = withContext(Dispatchers.IO) { LibraryPointImages.import(context, uris) }
            if (copied.isEmpty()) {
                Toast.makeText(context, "图片读取失败", Toast.LENGTH_SHORT).show()
            } else {
                images = (images + copied).distinct()
            }
        }
    }
    LaunchedEffect(visible, entry) {
        if (visible) {
            text = entry?.let { entryRawText(it) }.orEmpty()
            images = entry?.images.orEmpty()
            sheetState.value = true
        } else {
            sheetState.value = false
        }
    }

    CouiBottomSheet(
        visible = sheetState,
        onDismissRequest = { sheetState.value = false; onDismiss() },
        sheetHeight = androidx.compose.ui.unit.Dp(560f),
        dark = CouiTheme.isDark,
        draggable = true,
        fullPageOverscroll = false,
        dismissOnClickOutside = true,
        titleContent = {
            Text("编辑条目", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = CouiTheme.colorScheme.onSurface)
        },
        trailingButton = null,
    ) {
        // 底部按钮使用面板正文录制源的原生模糊材质，不铺不透明底栏。
        val sheetSurface = CouiDialogDefaults.themeColors(CouiTheme.isDark).surface
        val sheetGlass = rememberPageGlassBackdrop(sheetSurface)
        Box(Modifier.fillMaxWidth().fillMaxHeight()) {
        PageGlassBackdropSource(sheetGlass)
        Box(Modifier.fillMaxSize().capturePageBlur(sheetGlass.blur)) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .background(sheetSurface)
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 输入区留出定位图选择区高度；文本超出框内滚动，底部按钮固定。
            UnderlinedTextField(
                modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
                value = text,
                onValueChange = { text = it },
                title = "原始内容（按【标签】分段）",
                clearable = true,
                minLines = 10,
                maxLines = 10,
            )

            if (entry?.kind == LibraryEntry.KIND_POINT) {
                PointImagePicker(
                    images = images,
                    onPick = {
                        pickImages.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onRemove = { path -> images = images.filterNot { it == path } },
                )
            }

        }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        ) {
            SecondaryCapsuleButton("取消", onClick = onDismiss, modifier = Modifier.weight(1f), backdrop = sheetGlass.backdrop)
            PrimaryCapsuleButton("确认", onClick = {
                val target = entry ?: return@PrimaryCapsuleButton
                onConfirm(target, text, images)
            }, modifier = Modifier.weight(1f), backdrop = sheetGlass.backdrop)
        }
        }
        }
    }


/** 穴位定位图选择区：浅灰描边圆角方块 + 多图缩略图，未选择时沿用内置定位图。 */
@Composable
private fun PointImagePicker(
    images: List<String>,
    onPick: () -> Unit,
    onRemove: (String) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("穴位定位图", fontSize = 13.sp, color = colors.onSurface)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, colors.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .clickable(onClick = onPick),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(width = 26.dp, height = 2.dp).background(colors.onSurfaceVariant.copy(alpha = 0.35f)))
                Box(Modifier.size(width = 2.dp, height = 26.dp).background(colors.onSurfaceVariant.copy(alpha = 0.35f)))
            }
            images.forEach { path ->
                Box(Modifier.size(92.dp)) {
                    AsyncImage(
                        model = File(path),
                        contentDescription = "穴位定位图",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.container),
                        contentScale = ContentScale.Crop,
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(20.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.onSurface.copy(alpha = 0.68f))
                            .clickable { onRemove(path) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("×", color = colors.background, fontSize = 13.sp)
                    }
                }
            }
        }
        Text(
            if (images.isEmpty()) "未选择时沿用原穴位定位图" else "可选多张；点右上角 × 移除",
            fontSize = 11.sp,
            color = colors.onSurfaceVariant,
        )
    }
}

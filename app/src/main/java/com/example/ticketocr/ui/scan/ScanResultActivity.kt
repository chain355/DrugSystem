package com.example.ticketocr.ui.scan

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.example.ticketocr.R
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.ScanCode
import com.example.ticketocr.data.ScanMode
import com.example.ticketocr.data.ScanPurpose
import com.example.ticketocr.data.ScanSession
import com.example.ticketocr.model.AppModel
import com.example.ticketocr.model.ModelStore
import com.example.ticketocr.scan.BarcodeDecoder
import com.example.ticketocr.scan.TraceRegionDecoder
import com.example.ticketocr.ocr.CodeTextExtractor
import com.example.ticketocr.scan.ScanExporter
import com.example.ticketocr.ui.components.AppTopBar
import com.example.ticketocr.ui.components.TopBarActionButton
import com.example.ticketocr.ui.components.TopBarMenuAction
import com.example.ticketocr.ui.components.TopBarOverflowButton
import com.example.ticketocr.ui.components.ConfirmDialog
import com.example.ticketocr.ui.components.DestructiveCapsuleButton
import com.example.ticketocr.ui.components.ExitConfirmDialog
import com.example.ticketocr.ui.components.ModelDownloadDialog
import com.example.ticketocr.ui.components.PrimaryCapsuleButton
import com.example.ticketocr.ui.components.PageGlassBackdropSource
import com.example.ticketocr.ui.components.PhotoStreamAppendButtons
import com.example.ticketocr.ui.components.capturePageBlur
import com.example.ticketocr.ui.components.rememberPageGlassBackdrop
import com.example.ticketocr.ui.components.SecondaryCapsuleButton
import com.example.ticketocr.ui.components.rememberAppBackdrop
import com.example.ticketocr.ui.result.RecognizeLoadingPanel
import com.example.ticketocr.ui.gallery.GalleryActivity
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.ui.viewer.ImageViewerActivity
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.OcrDebugLog
import com.example.ticketocr.util.TimeFormat
import com.itos.coui.menu.ProvideCouiMenuBackdrop
import com.itos.coui.theme.CouiTheme
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.checkbox.Checkbox
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.InputDialog
import com.itos.coui.floatingactionbutton.CouiFabDefaults
import com.itos.coui.floatingactionbutton.Fab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 追溯码合集详情：与票据 / 表格结果页同款骨架——顶部照片条（上图），
 * 下方单张卡片内逐行展示追溯码（下结果），底部单个大圆角导出按钮。
 * 支持：码值编辑保存、照片选择删图、重新解码、长按删单条、长按照片看原图。
 */
class ScanResultActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_PATHS = "extra_paths"
        /** 搜索跳转带来的定位锚点码值：进入后滚动到该码行并高亮。 */
        const val EXTRA_ANCHOR_CODE = "extra_anchor_code"
        /** 绑定模式：底部「销库存」换为「绑定追溯码」，返回时把当前码值回传给调用方。 */
        const val EXTRA_BIND_TRACE = "extra_bind_trace"
        const val EXTRA_RESULT_CODES = "extra_result_codes"
    }

    private var bindMode = false

    private var state by mutableStateOf<UiState>(UiState.Loading())
    private var codesDraft by mutableStateOf<List<ScanCode>>(emptyList())
    private var dirty by mutableStateOf(false)
    private var selectMode by mutableStateOf(false)
    private var selectedImages by mutableStateOf<Set<Int>>(emptySet())
    private var currentPhoto by mutableStateOf(0)
    private var anchorCode by mutableStateOf<String?>(null)
    private var showExitDialog by mutableStateOf(false)
    private var pendingDeleteIndex by mutableStateOf<Int?>(null)
    private var pendingAddPhoto by mutableStateOf<Int?>(null)
    private var modelDialogMissing by mutableStateOf<List<AppModel>>(emptyList())
    private var pendingModelAction by mutableStateOf<(() -> Unit)?>(null)

    /** 预览页追加识别完成后回到本结果页，重新读取合集刷新照片条与码列表。 */
    private val appendPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val sessionId = (state as? UiState.Success)?.session?.id ?: return@registerForActivityResult
            val refreshed = (application as TicketOcrApp).scanRepository.getSession(sessionId)
            if (refreshed != null) {
                codesDraft = refreshed.codes
                dirty = false
                state = UiState.Success(refreshed)
                currentPhoto = (refreshed.imagePaths.size - 1).coerceAtLeast(0)
                Toast.makeText(this, "已添加并识别新照片", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private sealed interface UiState {
        data class Loading(val progress: Int = 0, val stage: String = "") : UiState
        data class Success(val session: ScanSession) : UiState
        data class Error(val message: String) : UiState
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
        val paths = intent.getStringArrayListExtra(EXTRA_PATHS).orEmpty()
        anchorCode = intent.getStringExtra(EXTRA_ANCHOR_CODE)
        bindMode = intent.getBooleanExtra(EXTRA_BIND_TRACE, false)

        if (paths.isNotEmpty()) {
            recognize(paths)
        } else {
            val session = sessionId?.let { (application as TicketOcrApp).scanRepository.getSession(it) }
            if (session != null) {
                codesDraft = session.codes
                state = UiState.Success(session)
            } else {
                state = UiState.Error("记录不存在或已删除")
            }
        }

        setContent {
            AppTheme(menuBackdrop = false) {
                when (val s = state) {
                    is UiState.Loading -> RecognizeLoadingPanel(
                        progress = s.progress,
                        stage = s.stage,
                    )

                    is UiState.Error -> Box(
                        Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(s.message, color = CouiTheme.colorScheme.onSurfaceVariant) }

                    is UiState.Success -> SuccessScreen(
                        session = s.session,
                        codes = codesDraft,
                        dirty = dirty,
                        selectMode = selectMode,
                        selectedImages = selectedImages,
                        currentPhoto = currentPhoto,
                        anchorCode = anchorCode,
                        onSelectPhoto = { currentPhoto = it },
                        onToggleSelectMode = {
                            selectMode = !selectMode
                            if (!selectMode) selectedImages = emptySet()
                        },
                        onToggleImage = { index ->
                            selectedImages = if (index in selectedImages) selectedImages - index
                            else selectedImages + index
                        },
                        onToggleSelectAll = {
                            val total = (state as? UiState.Success)?.session?.imagePaths?.size ?: 0
                            selectedImages = if (selectedImages.size == total) emptySet()
                            else (0 until total).toSet()
                        },
                        onDeleteImages = { deleteSelectedImages() },
                        onCodeChange = { index, value ->
                            codesDraft = codesDraft.toMutableList()
                                .also { it[index] = it[index].copy(value = value) }
                            dirty = true
                        },
                        onDeleteCode = { pendingDeleteIndex = it },
                        onRequestAddPhoto = { pendingAddPhoto = it },
                        onAddImage = if (bindMode) null else { { launchAppendPhoto(autoPick = true) } },
                        onRetakePhoto = if (bindMode) null else { { launchAppendPhoto(autoPick = false) } },
                        onSave = { saveEdits() },
                        onRefresh = { refresh() },
                        onExport = { exportXlsx() },
                        onBack = {
                            if (bindMode) returnBindCodes(save = false) else finish()
                        },
                        bindMode = bindMode,
                        onBindConfirm = { returnBindCodes(save = true) },
                    )
                }

                pendingDeleteIndex?.let { idx ->
                    val current = (state as? UiState.Success)?.session ?: return@let
                    val target = current.codes.getOrNull(idx)?.value.orEmpty()
                    ConfirmDialog(
                        title = "删除该条记录",
                        message = "确定删除「$target」吗？删除后不可恢复。",
                        confirmText = "删除",
                        onConfirm = {
                            deleteCode(idx)
                            pendingDeleteIndex = null
                        },
                        onDismiss = { pendingDeleteIndex = null },
                    )
                }

                pendingAddPhoto?.let { photoIndex ->
                    AddCodeDialog(
                        onConfirm = { value -> addManualCode(photoIndex, value) },
                        onDismiss = { pendingAddPhoto = null },
                    )
                }

                if (modelDialogMissing.isNotEmpty()) {
                    ModelDownloadDialog(
                        missing = modelDialogMissing,
                        onDismiss = {
                            modelDialogMissing = emptyList()
                            pendingModelAction = null
                            if (state is UiState.Loading) {
                                state = UiState.Error("缺少离线模型，请先在设置页下载")
                            }
                        },
                        onDownloaded = {
                            modelDialogMissing = emptyList()
                            val action = pendingModelAction
                            pendingModelAction = null
                            action?.invoke()
                        },
                    )
                }
            }
        }
    }

    /** 从结果页发起追加照片：先静默保存当前码值编辑，再进预览页自动拉起相册或系统相机。 */
    private fun launchAppendPhoto(autoPick: Boolean) {
        val current = state as? UiState.Success ?: return
        if (dirty) {
            (application as TicketOcrApp).scanRepository.updateCodes(
                current.session.id, codesDraft.map { it.value },
            )
            dirty = false
        }
        val intent = Intent(this, GalleryActivity::class.java).apply {
            putExtra(GalleryActivity.EXTRA_MODE, ScanMode.BARCODE)
            putExtra(GalleryActivity.EXTRA_APPEND_SESSION_ID, current.session.id)
            if (autoPick) putExtra(GalleryActivity.EXTRA_AUTO_PICK, true)
            else putExtra(GalleryActivity.EXTRA_AUTO_CAMERA, true)
        }
        appendPhotoLauncher.launch(intent)
    }

    /** 手动补录一条追溯码归属到指定照片；写入成功后回写合集并刷新列表。 */
    private fun addManualCode(photoIndex: Int, rawValue: String) {
        val current = (state as? UiState.Success) ?: return
        val app = application as TicketOcrApp
        val ok = app.scanRepository.addCode(current.session.id, photoIndex, rawValue)
        val refreshed = app.scanRepository.getSession(current.session.id)
        if (ok && refreshed != null) {
            codesDraft = refreshed.codes
            dirty = false
            state = UiState.Success(refreshed)
            Toast.makeText(this, "已添加追溯码", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "该追溯码已存在或写入失败", Toast.LENGTH_SHORT).show()
        }
        pendingAddPhoto = null
    }

    /** 后台逐张解码提交的照片；条码失败的图再走 OCR 文本兜底，汇总去重后落盘。 */
    private fun recognize(paths: List<String>) {
        val missing = ModelStore.missing(this)
        if (missing.isNotEmpty()) {
            pendingModelAction = { recognize(paths) }
            modelDialogMissing = missing
            return
        }
        val app = application as TicketOcrApp
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    app.ocrEngine.ensureInitialized()
                    val codes = mutableListOf<Pair<String, Int>>()
                    paths.forEachIndexed { index, path ->
                        updateLoading((index * 100) / paths.size, "${index + 1}/${paths.size}")
                        decodeWithFallback(app, path).forEach { codes += it to index }
                    }
                    updateLoading(100, "${paths.size}/${paths.size}")
                    app.scanRepository.saveBatch(
                        paths,
                        codes,
                        if (bindMode) ScanPurpose.BIND else ScanPurpose.NORMAL,
                    )
                }
            }
            result.onSuccess { session ->
                codesDraft = session.codes
                dirty = false
                state = UiState.Success(session)
            }.onFailure {
                state = UiState.Error("识别失败：${it.message ?: "未知错误"}")
            }
        }
    }

    /** 重新解码当前合集的照片，条码失败的图走 OCR 兜底，回写码列表。 */
    private fun refresh() {
        val current = (state as? UiState.Success) ?: return
        val paths = current.session.imagePaths
        if (paths.isEmpty()) return
        val missing = ModelStore.missing(this)
        if (missing.isNotEmpty()) {
            pendingModelAction = { refresh() }
            modelDialogMissing = missing
            return
        }
        val app = application as TicketOcrApp
        state = UiState.Loading(0, "正在重新识别…")
        lifecycleScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    app.ocrEngine.ensureInitialized()
                    val codes = mutableListOf<Pair<String, Int>>()
                    paths.forEachIndexed { index, path ->
                        updateLoading((index * 100) / paths.size, "${index + 1}/${paths.size}")
                        decodeWithFallback(app, path).forEach { codes += it to index }
                    }
                    codes
                }.getOrDefault(emptyList())
            }
            @Suppress("UNUSED_VARIABLE")
            val decodedTyped: List<Pair<String, Int>> = decoded
            app.scanRepository.replaceCodes(current.session.id, decodedTyped)
            val refreshed = app.scanRepository.getSession(current.session.id)
            if (refreshed != null) {
                codesDraft = refreshed.codes
                dirty = false
                state = UiState.Success(refreshed)
            }
        }
    }

    /** 纯本地识别：ZXing 离线解码与本地 OCR 文本抽码双路互补，结果合并去重；不调用云端模型。 */
    private suspend fun decodeWithFallback(app: TicketOcrApp, path: String): List<String> {
        val barcode = runCatching { BarcodeDecoder.decodeFile(path) }
            .onFailure {
                OcrDebugLog.d("trace", "本地条码解码失败 [${it::class.java.name}]：${it.message}")
            }
            .getOrDefault(emptyList())
        var page: com.example.ticketocr.ocr.OcrPage? = null
        val ocr = runCatching {
            page = app.localOcr.recognizeTrace(File(path), null, barcode.size)
            CodeTextExtractor.extract(page)
        }.onFailure {
            OcrDebugLog.d("trace", "本地 OCR 失败 [${it::class.java.name}]：${it.message}")
        }.getOrDefault(emptyList())
        // 条码 + 文字仍少于药盒标签数时，才按标签裁切放大快速补解（内部自己判断要不要跑）。
        val region = if (page != null) {
            runCatching { TraceRegionDecoder.decode(path, page, barcode.size) }
                .onFailure {
                    OcrDebugLog.d("trace", "区域补解失败 [${it::class.java.name}]：${it.message}")
                }
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val merged = (barcode + ocr + region).distinct()
        OcrDebugLog.d(
            "trace",
            "条码=${barcode.size} ${barcode.joinToString(",")} OCR=${ocr.size} ${ocr.joinToString(",")} " +
                "区域补解=${region.size} 合并=${merged.size}",
        )
        return merged
    }

    private suspend fun updateLoading(progress: Int, stage: String) {
        withContext(Dispatchers.Main) { state = UiState.Loading(progress, stage) }
    }

    /** 保存码值编辑并落盘。 */
    private fun saveEdits() {
        val current = (state as? UiState.Success) ?: return
        (application as TicketOcrApp).scanRepository.updateCodes(
            current.session.id, codesDraft.map { it.value },
        )
        dirty = false
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
    }

    private fun deleteSelectedImages() {
        val current = (state as? UiState.Success) ?: return
        if (selectedImages.isEmpty()) return
        (application as TicketOcrApp).scanRepository.deleteImages(current.session.id, selectedImages)
        val refreshed = (application as TicketOcrApp).scanRepository.getSession(current.session.id)
        if (refreshed != null) {
            codesDraft = refreshed.codes
            val last = (refreshed.imagePaths.size - 1).coerceAtLeast(0)
            currentPhoto = currentPhoto.coerceIn(0, last)
            state = UiState.Success(refreshed)
        }
        selectMode = false
        selectedImages = emptySet()
        Toast.makeText(this, "已删除所选照片", Toast.LENGTH_SHORT).show()
    }

    private fun deleteCode(index: Int) {
        val current = (state as? UiState.Success) ?: return
        (application as TicketOcrApp).scanRepository.deleteCode(current.session.id, index)
        val refreshed = (application as TicketOcrApp).scanRepository.getSession(current.session.id)
        if (refreshed != null) {
            codesDraft = refreshed.codes
            state = UiState.Success(refreshed)
        } else {
            state = UiState.Error("记录已删除")
        }
        Toast.makeText(this, "已删除该条记录", Toast.LENGTH_SHORT).show()
    }

    /** 绑定模式返回当前码值给调用方（票据结果页 / 库存编辑面板）。 */
    private fun returnBindCodes(save: Boolean) {
        val values = codesDraft
            .map { it.value.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (save) {
            (state as? UiState.Success)?.let { current ->
                (application as TicketOcrApp).scanRepository.updateCodes(
                    current.session.id,
                    codesDraft.map { it.value },
                )
            }
            dirty = false
        }
        setResult(
            Activity.RESULT_OK,
            Intent().putStringArrayListExtra(EXTRA_RESULT_CODES, ArrayList(values)),
        )
        finish()
        AnimUtil.exitBack(this)
    }

    private fun exportXlsx() {
        val current = (state as? UiState.Success) ?: return
        // 先落盘未保存的码值编辑，再按最新合集导出。
        (application as TicketOcrApp).scanRepository.updateCodes(
            current.session.id, codesDraft.map { it.value },
        )
        val refreshed = (application as TicketOcrApp).scanRepository.getSession(current.session.id) ?: current.session
        dirty = false
        when (val result = ScanExporter(this).exportXlsx(refreshed)) {
            is ScanExporter.Result.Success ->
                Toast.makeText(this, "已导出：${result.file.absolutePath}", Toast.LENGTH_LONG).show()
            is ScanExporter.Result.Failure ->
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
        }
    }

    override fun onBackPressed() {
        if (bindMode && state is UiState.Success) {
            returnBindCodes(save = false)
            return
        }
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

@Composable
private fun SuccessScreen(
    session: ScanSession,
    codes: List<ScanCode>,
    dirty: Boolean,
    selectMode: Boolean,
    selectedImages: Set<Int>,
    currentPhoto: Int,
    anchorCode: String?,
    onSelectPhoto: (Int) -> Unit,
    onToggleSelectMode: () -> Unit,
    onToggleImage: (Int) -> Unit,
    onToggleSelectAll: () -> Unit,
    onDeleteImages: () -> Unit,
    onCodeChange: (Int, String) -> Unit,
    onDeleteCode: (Int) -> Unit,
    onRequestAddPhoto: (Int) -> Unit,
    onAddImage: (() -> Unit)? = null,
    onRetakePhoto: (() -> Unit)? = null,
    onSave: () -> Unit,
    onRefresh: () -> Unit,
    onExport: () -> Unit,
    onBack: () -> Unit,
    bindMode: Boolean = false,
    onBindConfirm: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = CouiTheme.colorScheme
    // “+”按钮的 COUI 材质必须有已录制的采样源，否则空 backdrop 会退化成黑块。
    // 这里用页面底色做一个 1dp 源节点，既不采样按钮自身，也不改变按钮的 COUI 样式。
    val fabBackdrop = rememberCouiBackdrop(drawSource = { drawRect(colors.background) })
    val listState = rememberLazyListState()
    var showExitDialog by remember { mutableStateOf(false) }
    var showSellSheet by remember { mutableStateOf(false) }
    // 照片流末尾追加按钮：作为 pageBlur 录制子树之外的兄弟节点，避免在正文内自采样。
    val showPhotoAppend = !selectMode && !bindMode && (onAddImage != null || onRetakePhoto != null)
    var photoRowTopPx by remember { mutableStateOf(0) }
    var photoRowHeightPx by remember { mutableStateOf(0) }
    var appendButtonHeightPx by remember { mutableStateOf(0) }
    val allSelected = selectedImages.isNotEmpty() &&
        selectedImages.size == session.imagePaths.size

    // 单击切换照片后，列表定位到该照片首个归属码所在行。
    val rowHeightPx = with(LocalDensity.current) { CODE_ROW_HEIGHT.toPx() + 1.dp.toPx() }
    LaunchedEffect(currentPhoto, codes.size) {
        if (codes.isEmpty()) return@LaunchedEffect
        val first = codes.indexOfFirst { it.imageIndex == currentPhoto }
        if (first >= 0) {
            listState.scrollToItem(0, (first * rowHeightPx).toInt())
        }
    }

    // 搜索跳转锚点：定位到命中码行并高亮。
    val anchorIndex = remember(codes, anchorCode) {
        val anchor = anchorCode?.trim().orEmpty()
        if (anchor.isEmpty()) -1
        else codes.indexOfFirst { it.value.trim() == anchor || it.value.contains(anchor, ignoreCase = true) }
    }
    LaunchedEffect(anchorIndex, codes.size) {
        if (anchorIndex >= 0) {
            listState.scrollToItem(0, (anchorIndex * rowHeightPx).toInt())
        }
    }

    BackHandler {
        when {
            selectMode -> onToggleSelectMode()
            dirty -> showExitDialog = true
            else -> onBack()
        }
    }

    Box(Modifier.fillMaxSize()) {
        val glassBackdrop = rememberPageGlassBackdrop(colors.background)
        PageGlassBackdropSource(glassBackdrop)
        // 源节点必须覆盖整屏：Fab 的材质会按模糊半径采样周边，1dp 源会把周边采成透明黑边。
        Box(Modifier.matchParentSize().couiBackdrop(fabBackdrop))
        // 正文层录制给底部浮动按钮做原生模糊采样；按钮作为外层兄弟节点，避免自采样。
        ProvideCouiMenuBackdrop(backdrop = glassBackdrop.backdrop) {
        Box(Modifier.fillMaxSize().capturePageBlur(glassBackdrop.blur)) {
        Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        AppTopBar(
            title = "扫码结果",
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
                            onToggleSelectAll()
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Checkbox(checked = allSelected)
                }
            } else {
                    if (dirty) {
                        TopBarActionButton(onClick = { onSave() }) {
                            Text("✓", color = colors.accent, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        }
                    }
                    val moreActions = buildList {
                        add(TopBarMenuAction("refresh", "重新识别"))
                        if (!selectMode) add(TopBarMenuAction("select", "选择"))
                    }
                    TopBarOverflowButton(
                        actions = moreActions,
                        onAction = { key ->
                            when (key) {
                                "refresh" -> onRefresh()
                                "select" -> onToggleSelectMode()
                            }
                        },
                    )
                }
            },
        )

        Text(
            text = "${TimeFormat.formatDateTime(session.startedAt)} · ${codes.size} 个码",
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        if (session.imagePaths.isNotEmpty()) {
            val photoScroll = rememberScrollState()
            val density = LocalDensity.current
            val itemPx = with(density) { 140.dp.toPx() }
            val gapPx = with(density) { 12.dp.toPx() }
            LaunchedEffect(currentPhoto) {
                photoScroll.animateScrollTo((currentPhoto * (itemPx + gapPx)).toInt())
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
                session.imagePaths.forEachIndexed { index, path ->
                    val isCurrent = index == currentPhoto
                    val isSelected = selectedImages.contains(index)
                    val hasCode = codes.any { it.imageIndex == index }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                if (selectMode && isSelected) 2.dp
                                else if (isCurrent) 2.dp else 1.dp,
                                if (selectMode && isSelected) colors.accent
                                else if (isCurrent) colors.accent else colors.outlineVariant,
                                RoundedCornerShape(16.dp),
                            )
                            .combinedClickable(
                                onClick = {
                                    when {
                                        selectMode -> onToggleImage(index)
                                        isCurrent -> ImageViewerActivity.launch(
                                            context, session.imagePaths, index,
                                        )
                                        else -> onSelectPhoto(index)
                                    }
                                },
                                onLongClick = {
                                    if (isCurrent && !selectMode) {
                                        onToggleSelectMode()
                                        onToggleImage(index)
                                    } else {
                                        ImageViewerActivity.launch(context, session.imagePaths, index)
                                    }
                                },
                            ),
                    ) {
                        AsyncImage(
                            model = path,
                            contentDescription = "追溯码照片",
                            modifier = Modifier
                                .width(140.dp)
                                .height(104.dp)
                                .clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop,
                        )
                        if (!hasCode) {
                            Box(
                                modifier = Modifier
                                    .width(140.dp)
                                    .height(104.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFFE5484D).copy(alpha = 0.30f)),
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                Text(
                                    text = "未识别到码",
                                    color = Color(0xFFE5484D),
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                            }
                        }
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
                    if (!selectMode) {
                        Fab(
                            modifier = Modifier.size(36.dp),
                            backdrop = fabBackdrop,
                            onClick = { onRequestAddPhoto(index) },
                            dark = CouiTheme.isDark,
                            shape = CircleShape,
                            material = CouiFabDefaults.material(colors.accent, CouiTheme.isDark, 0),
                            contentColor = colors.onAccent,
                        ) {
                            Text(
                                "+",
                                color = colors.onAccent,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 18.sp,
                            )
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
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 16.dp, bottom = 104.dp),
        ) {
            if (codes.isEmpty()) {
                item {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "未识别到追溯码，请重新拍摄清晰照片",
                            fontSize = 14.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            } else {
                item {
                    CodeCard(
                        codes = codes,
                        currentPhoto = currentPhoto,
                        anchorIndex = anchorIndex,
                        onCodeChange = onCodeChange,
                        onLongClick = onDeleteCode,
                    )
                }
            }
        }

        }
        }
        }
        // 照片流追加按钮：放在正文录制子树之外，消费 pageBlur 源，既有真实模糊又不自采样。
        if (showPhotoAppend && session.imagePaths.isNotEmpty() && photoRowTopPx > 0) {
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
        if (selectMode) {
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
                    onClick = onDeleteImages,
                    backdrop = glassBackdrop.backdrop,
                )
            }
        } else if (bindMode) {
            PrimaryCapsuleButton(
                text = "绑定追溯码（${codes.size}）",
                enabled = codes.isNotEmpty(),
                onClick = onBindConfirm,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                backdrop = glassBackdrop.backdrop,
            )
        } else {
            PrimaryCapsuleButton(
                text = "销库存",
                onClick = { showSellSheet = true },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                backdrop = glassBackdrop.backdrop,
            )
            com.example.ticketocr.ui.inventory.SellInventorySheet(
                visible = showSellSheet,
                onDismiss = { showSellSheet = false },
            )
        }
    }

    if (showExitDialog) {
        ExitConfirmDialog(
            onSave = {
                showExitDialog = false
                onSave()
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
private fun CodeCard(
    codes: List<ScanCode>,
    currentPhoto: Int,
    anchorIndex: Int,
    onCodeChange: (Int, String) -> Unit,
    onLongClick: (Int) -> Unit,
) {
    val colors = CouiTheme.colorScheme
    // 按照片归属分组：同一张照片的码进同一卡片，组内以灰色分隔线隔开。
    val groups = remember(codes) {
        codes.withIndex().groupBy { it.value.imageIndex }.values.toList()
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        groups.forEach { group ->
            val photoIndex = group.first().value.imageIndex
            val isCurrent = photoIndex == currentPhoto
            val title = if (photoIndex >= 0) {
                "照片 ${photoIndex + 1} · 追溯码 ${group.size} 个"
            } else {
                "未归属 · 追溯码 ${group.size} 个"
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.card),
                border = if (isCurrent) androidx.compose.foundation.BorderStroke(1.5.dp, colors.accent) else null,
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(
                        text = title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCurrent) colors.accent else colors.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                    group.forEachIndexed { gi, entry ->
                        if (gi > 0) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(colors.outlineVariant),
                            )
                        }
                        Box(Modifier.height(CODE_ROW_HEIGHT)) {
                            CodeRow(
                                index = entry.index,
                                code = entry.value,
                                currentPhoto = currentPhoto,
                                anchor = entry.index == anchorIndex,
                                onValueChange = { onCodeChange(entry.index, it) },
                                onLongClick = { onLongClick(entry.index) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeRow(
    index: Int,
    code: ScanCode,
    currentPhoto: Int,
    anchor: Boolean,
    onValueChange: (String) -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = CouiTheme.colorScheme
    val attached = code.imageIndex >= 0
    val dim = attached && code.imageIndex != currentPhoto
    val value = code.value
    Row(
        Modifier
            .fillMaxSize()
            .alpha(if (dim && !anchor) 0.45f else 1f)
            .combinedClickable(onClick = {}, onLongClick = onLongClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .width(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.container)
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = String.format("%02d", index + 1),
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
            )
        }
        val valueState = remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
        LaunchedEffect(value) {
            if (valueState.value.text != value) {
                valueState.value = TextFieldValue(value, TextRange(value.length))
            }
        }
        BasicTextField(
            value = valueState.value,
            onValueChange = {
                valueState.value = it
                onValueChange(it.text)
            },
            textStyle = TextStyle(
                fontSize = 15.sp,
                color = if (anchor) colors.accent else colors.onSurface,
            ),
            cursorBrush = SolidColor(if (anchor) colors.accent else colors.onSurface),
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 手动补录追溯码：走 COUI 原生输入型弹窗，保留模糊材质与按钮凝光/轮廓光。 */
@Composable
private fun AddCodeDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val dark = scheme.onSurface.luminance() > 0.5f
    val backdrop = rememberAppBackdrop()
    val state = remember { androidx.compose.foundation.text.input.TextFieldState("") }
    val valid = state.text.length == CODE_LENGTH
    // 输入 / 粘贴时即时过滤非数字并截断到 20 位，输入框里只留纯数字。
    val digitsOnly = remember {
        InputTransformation {
            val raw = asCharSequence()
            val filtered = buildString(raw.length) {
                for (c in raw) if (c.isDigit()) append(c)
            }.take(CODE_LENGTH)
            if (filtered.length != length) replace(0, length, filtered)
        }
    }

    InputDialog(
        state = state,
        onDismissRequest = onDismiss,
        title = "添加追溯码",
        placeholder = "仅保留数字，20 位追溯码",
        clearContentDescription = "清空",
        inputTransformation = digitsOnly,
        confirmAction = CouiDialogAction(
            text = "确认添加",
            onClick = {
                val raw = state.text.toString().filter { it.isDigit() }.take(CODE_LENGTH)
                onConfirm(raw)
            },
            enabled = valid,
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(scheme.accent),
        ),
        dismissAction = CouiDialogAction(
            text = "取消",
            onClick = onDismiss,
        ),
        dark = dark,
        material = CouiDialogDefaults.material(dark),
        backdrop = backdrop,
        autoFocus = true,
    )
}

private val DeleteRed = Color(0xFFE5484D)

/** 单个追溯码行固定高度，保证左侧计数列与右侧码行逐行对齐。 */
private val CODE_ROW_HEIGHT = 54.dp

/** 药品追溯码固定 20 位纯数字。 */
private const val CODE_LENGTH = 20

package com.example.ticketocr.ui.result

import android.content.Intent
import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.ticketocr.R
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.ScanMode
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.export.DocxExporter
import com.example.ticketocr.export.TicketTxtExporter
import com.example.ticketocr.inventory.InventoryImporter
import com.example.ticketocr.model.AppModel
import com.example.ticketocr.model.ModelStore
import com.example.ticketocr.ocr.Normalize
import com.example.ticketocr.ui.components.ImportResultDialog
import com.example.ticketocr.ui.components.InventoryCompanyDialog
import com.example.ticketocr.ui.components.ModelDownloadDialog
import com.example.ticketocr.ui.gallery.GalleryActivity
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import com.example.ticketocr.util.CorrectionLog
import com.example.ticketocr.util.OcrDebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ResultActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PATHS = "extra_paths"
        /** 已完成识别的记录 id：相机页内弹窗识别成功后直入详情，不再重跑识别。 */
        const val EXTRA_RECORD_ID = "extra_record_id"
    }

    private var state by mutableStateOf<UiState>(UiState.Loading())
    private var dirty by mutableStateOf(false)
    // 当前编辑矩阵的可变引用，供刷新 / 删除图片后同步更新。
    private var matrixState: MutableState<List<List<MutableList<String>>>>? = null
    private var tableDraftsState: MutableState<List<TableDraft>>? = null
    // 刷新重识别前的矩阵，用于比对提取结果是否发生变动。
    private var pendingOldMatrix: List<List<MutableList<String>>>? = null
    // 「导入库存」结论弹窗；非空即展示。
    private var importOutcome by mutableStateOf<InventoryImporter.Outcome?>(null)
    // 导入前待确认的未收录企业；非空时展示确认弹窗。
    private var pendingImport by mutableStateOf<PendingImport?>(null)
    private var modelDialogMissing by mutableStateOf<List<AppModel>>(emptyList())
    private var pendingModelAction by mutableStateOf<(() -> Unit)?>(null)
    private var draftSaveJob: Job? = null

    private data class PendingImport(
        val record: TicketRecord,
        val matrix: List<List<MutableList<String>>>,
        val companies: List<InventoryImporter.PendingCompany>,
    )

    private sealed interface UiState {
        data class Loading(val progress: Int = 0, val stage: String = "") : UiState
        data class Success(
            val record: TicketRecord,
            val matrix: List<List<MutableList<String>>>,
        ) : UiState
        data class Error(val message: String) : UiState
    }

    /** 预览页追加识别完成后回到原结果页，重新读取落盘记录刷新页面。 */
    private val appendPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val recordId = (state as? UiState.Success)?.record?.id
            if (recordId != null) {
                loadById(recordId)
                Toast.makeText(this, "已添加并识别新照片", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val recordId = intent.getStringExtra(EXTRA_RECORD_ID)
        val paths = intent.getStringArrayListExtra(EXTRA_PATHS).orEmpty()
        setContent {
            AppTheme(menuBackdrop = false) {
                Box(Modifier.fillMaxSize()) {
                    when (val s = state) {
                        is UiState.Loading -> RecognizeLoadingPanel(progress = s.progress, stage = s.stage)

                        is UiState.Error -> Box(
                            Modifier.fillMaxSize().padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(s.message, color = Color(0xFFE5484D)) }

                        is UiState.Success -> key(s.record.id, s.record.imagePaths.size, s.record.items.size) {
                            if (s.record.isTableOnly) {
                                val draftsMem = remember(s.record) {
                                    mutableStateOf(buildTableDrafts(s.record))
                                }
                                tableDraftsState = draftsMem
                                TableResultScreen(
                                    title = getString(R.string.result),
                                    record = s.record,
                                    drafts = draftsMem.value,
                                    editable = true,
                                    dirty = dirty,
                                    onCellChange = { _, _, _, _ ->
                                        dirty = true
                                    },
                                    onSave = { saveTableEdits(s.record, draftsMem.value) },
                                    onBack = { finish() },
                                    onExport = { exportTable(applyTableDrafts(s.record, draftsMem.value)) },
                                    onRefresh = { refreshRecognize() },
                                    onDeleteImage = { index -> removeTableImage(index, draftsMem.value) },
                                    onAddImage = { launchAppendPhoto(autoPick = true) },
                                    onRetakePhoto = { launchAppendPhoto(autoPick = false) },
                                )
                            } else {
                            val matrixMem = remember(s.record) { mutableStateOf(s.matrix) }
                            matrixState = matrixMem
                            TicketResultScreen(
                                title = getString(R.string.result),
                                record = s.record,
                                matrix = matrixMem.value,
                                editable = true,
                                dirty = dirty,
                                onCellChange = { itemIndex, drugIndex, fieldIndex, value, live ->
                                    // 失效日期的空值兜底由组件实时写入，不算用户修改。
                                    if (!(live && fieldIndex == MatrixSupport.F_EXPIRY)) dirty = true
                                    matrixMem.value = matrixMem.value.mapIndexed { ii, drugs ->
                                        if (ii != itemIndex) drugs
                                        else MatrixSupport.applyCellEdit(drugs, drugIndex, fieldIndex, value, live)
                                    }
                                    if (!(live && fieldIndex == MatrixSupport.F_EXPIRY)) {
                                        scheduleDraftSave(s.record.id, matrixMem.value)
                                    }
                                },
                                onDeleteDrug = { itemIndex, drugIndex ->
                                    dirty = true
                                    val item = s.record.items.getOrNull(itemIndex)
                                    matrixMem.value = matrixMem.value.mapIndexed { ii, drugs ->
                                        if (ii != itemIndex) drugs
                                        else {
                                            val survivors = MatrixSupport.reclaimAfterDelete(drugs, drugIndex)
                                            item?.let { MatrixSupport.backfillExpiry(it, survivors) }
                                            survivors
                                        }
                                    }
                                    scheduleDraftSave(s.record.id, matrixMem.value)
                                },
                                onAddDrug = { itemIndex ->
                                    dirty = true
                                    val recordItem = s.record.items.getOrNull(itemIndex)
                                    matrixMem.value = matrixMem.value.mapIndexed { ii, drugs ->
                                        if (ii != itemIndex) drugs
                                        else {
                                            // 新增空白明细卡：供应商自动继承本票据的公司名。
                                            val supplier = drugs
                                                .map { it.getOrElse(MatrixSupport.F_SUPPLIER) { "" }.trim() }
                                                .firstOrNull { it.isNotBlank() && it != "无" }
                                                .orEmpty()
                                                .ifBlank { recordItem?.fields?.get("供应商").orEmpty() }
                                            drugs.toMutableList()
                                                .apply { add(MatrixSupport.emptyDrugCol(supplier)) }
                                        }
                                    }
                                    scheduleDraftSave(s.record.id, matrixMem.value)
                                },
                                onSave = { saveEdits(s.record, matrixMem.value) },
                                onDiscard = {
                                    draftSaveJob?.cancel()
                                    ResultDraftStore.clear(this@ResultActivity, s.record.id)
                                    dirty = false
                                },
                                onBack = { finish() },
                                onExport = { export(s.record, matrixMem.value) },
                                onImportInventory = { importInventory(s.record, matrixMem.value) },
                                onRefresh = { refreshRecognize() },
                                onDeleteImage = { index -> deleteImage(index) },
                                onBindTraceCodes = { itemIndex, drugIndex, codes ->
                                    dirty = true
                                    matrixMem.value = matrixMem.value.mapIndexed { ii, drugs ->
                                        if (ii != itemIndex) {
                                            drugs
                                        } else {
                                            drugs.mapIndexed { di, col ->
                                                if (di != drugIndex) col
                                                else MatrixSupport.withTraceCodes(col, codes)
                                            }
                                        }
                                    }
                                    scheduleDraftSave(s.record.id, matrixMem.value)
                                },
                                onAddImage = { launchAppendPhoto(autoPick = true) },
                                onRetakePhoto = { launchAppendPhoto(autoPick = false) },
                            )
                        }
                    }
                }
                    pendingImport?.let { pending ->
                        InventoryCompanyDialog(
                            companies = pending.companies,
                            onConfirm = { decisions ->
                                pendingImport = null
                                runImport(pending, decisions)
                            },
                            onCancel = {
                                pendingImport = null
                                Toast.makeText(this@ResultActivity, "已取消导入", Toast.LENGTH_SHORT).show()
                            },
                        )
                    }
                    importOutcome?.let { outcome ->
                        ImportResultDialog(
                            title = if (outcome.success) "导入完成" else "导入未完成",
                            message = outcome.message,
                            success = outcome.success,
                            onDismiss = { importOutcome = null },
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
        if (!recordId.isNullOrBlank()) {
            loadById(recordId)
        } else {
            recognize(paths)
        }
    }

    /**
     * 从结果页发起追加照片：先静默保存当前未提交的编辑，再打开预览页自动拉起相册或系统相机；
     * 预览页识别完成后回到本页刷新，新结果追加到末尾。
     */
    private fun launchAppendPhoto(autoPick: Boolean) {
        val current = state as? UiState.Success ?: return
        persistEditsBeforeAppend(current)
        val mode = if (current.record.isTableOnly) ScanMode.TABLE else ScanMode.TICKET
        val intent = Intent(this, GalleryActivity::class.java).apply {
            putExtra(GalleryActivity.EXTRA_MODE, mode)
            putExtra(GalleryActivity.EXTRA_APPEND_RECORD_ID, current.record.id)
            if (autoPick) putExtra(GalleryActivity.EXTRA_AUTO_PICK, true)
            else putExtra(GalleryActivity.EXTRA_AUTO_CAMERA, true)
        }
        appendPhotoLauncher.launch(intent)
    }

    /** 追加图片前把当前页面编辑落盘，避免返回刷新时丢掉已改内容。 */
    private fun persistEditsBeforeAppend(current: UiState.Success) {
        val app = application as TicketOcrApp
        if (current.record.isTableOnly) {
            val drafts = tableDraftsState?.value ?: buildTableDrafts(current.record)
            val edited = applyTableDrafts(current.record, drafts)
            runCatching { app.repository.update(edited) }
        } else {
            val matrix = matrixState?.value ?: current.matrix
            val edited = MatrixSupport.applyMatrix(current.record, matrix)
            runCatching { app.repository.update(edited) }
        }
        draftSaveJob?.cancel()
        ResultDraftStore.clear(this, current.record.id)
        dirty = false
    }

    /** 按记录 id 直接加载已落盘结果（相机页内识别成功后直入），不重跑 OCR。 */
    private fun loadById(id: String) {
        val app = application as TicketOcrApp
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { app.repository.get(id) }
            }.onSuccess { record ->
                withContext(Dispatchers.Main) {
                    if (record == null) {
                        state = UiState.Error("记录不存在或已清理")
                    } else {
                        val draft = if (record.isTableOnly) null else withContext(Dispatchers.IO) {
                            ResultDraftStore.load(this@ResultActivity, record.id)
                        }
                        if (draft != null) dirty = true
                        state = UiState.Success(record, draft ?: MatrixSupport.build(record))
                    }
                }
            }.onFailure { throwable ->
                withContext(Dispatchers.Main) {
                    state = UiState.Error("加载失败：${throwable.message ?: "未知错误"}")
                }
            }
        }
    }

    private fun recognize(paths: List<String>, force: Boolean = false) {
        if (paths.isEmpty()) {
            state = UiState.Error("未收到照片")
            return
        }
        val missing = ModelStore.missing(this)
        if (missing.isNotEmpty()) {
            pendingModelAction = { recognize(paths, force) }
            modelDialogMissing = missing
            return
        }
        val app = application as TicketOcrApp
        lifecycleScope.launch {
            runCatching {
                RecognizeCoordinator.runRecognize(
                    context = this@ResultActivity,
                    app = app,
                    paths = paths,
                    force = force,
                ) { progress, stage ->
                    state = UiState.Loading(progress, stage)
                }
            }.onSuccess { record ->
                withContext(Dispatchers.Main) {
                    val draft = if (!force && !record.isTableOnly) {
                        withContext(Dispatchers.IO) { ResultDraftStore.load(this@ResultActivity, record.id) }
                    } else {
                        null
                    }
                    val newMatrix = draft ?: MatrixSupport.build(record)
                    // 刷新后提取数据有变动即视为已编辑，右上角显示保存按钮。
                    pendingOldMatrix?.let { old -> dirty = dirty || !MatrixSupport.matrixEquals(old, newMatrix) }
                    pendingOldMatrix = null
                    if (draft != null) dirty = true
                    if (force) ResultDraftStore.clear(this@ResultActivity, record.id)
                    state = UiState.Success(record, newMatrix)
                    if (dirty && !record.isTableOnly) scheduleDraftSave(record.id, newMatrix)
                }
            }.onFailure { throwable ->
                OcrDebugLog.flush(this@ResultActivity)
                withContext(Dispatchers.Main) {
                    state = UiState.Error("识别失败：${throwable.message ?: "未知错误"}")
                }
            }
        }
    }

    /** 点击刷新：用当前照片重新走一遍识别并智能整理，复用识别中动画。 */
    private fun refreshRecognize() {
        val current = state as? UiState.Success ?: return
        val paths = current.record.imagePaths
        if (paths.isEmpty()) {
            finish()
            return
        }
        pendingOldMatrix = matrixState?.value ?: current.matrix
        recognize(paths, force = true)
    }

    /** 删除某张票据照片及其所属明细数据。 */
    private fun deleteImage(index: Int) {
        val current = state as? UiState.Success ?: return
        val currentMatrix = matrixState?.value ?: current.matrix
        val newRecord = MatrixSupport.deleteImage(current.record, currentMatrix, index)
        if (newRecord == null) {
            runCatching { (application as TicketOcrApp).repository.delete(current.record.id) }
            finish()
            return
        }
        runCatching { (application as TicketOcrApp).repository.update(newRecord) }
        draftSaveJob?.cancel()
        ResultDraftStore.clear(this, current.record.id)
        dirty = false
        state = UiState.Success(newRecord, MatrixSupport.build(newRecord))
    }

    /** 保存编辑后的矩阵并落盘；清除未保存标记。 */
    private fun saveEdits(record: TicketRecord, matrix: List<List<MutableList<String>>>) {
        val edited = MatrixSupport.applyMatrix(record, matrix)
        CorrectionLog.reportEdits(this, record, edited)
        runCatching { (application as TicketOcrApp).repository.update(edited) }
        draftSaveJob?.cancel()
        ResultDraftStore.clear(this, record.id)
        dirty = false
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
    }

    /** 保存表格分表编辑并落盘；清除未保存标记。 */
    private fun saveTableEdits(record: TicketRecord, drafts: List<TableDraft>) {
        val edited = applyTableDrafts(record, drafts)
        CorrectionLog.reportEdits(this, record, edited)
        runCatching { (application as TicketOcrApp).repository.update(edited) }
        draftSaveJob?.cancel()
        ResultDraftStore.clear(this, record.id)
        dirty = false
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
    }

    /** 删除指定表格照片及其所属分表；删完无剩余分图时关闭详情页。 */
    private fun removeTableImage(index: Int, drafts: List<TableDraft>) {
        val current = state as? UiState.Success ?: return
        val newRecord = deleteTableImage(current.record, drafts, index)
        if (newRecord == null) {
            runCatching { (application as TicketOcrApp).repository.delete(current.record.id) }
            finish()
            return
        }
        runCatching { (application as TicketOcrApp).repository.update(newRecord) }
        dirty = true
        state = UiState.Success(newRecord, emptyList())
    }

    /** 表格模式：按内置 Word 模板导出 .docx，每图一表分节，走系统分享。 */
    private fun exportTable(record: TicketRecord) {
        CorrectionLog.reportEdits(this, record, record)
        runCatching { (application as TicketOcrApp).repository.update(record) }
        dirty = false
        when (val result = DocxExporter(this).export(record)) {
            is DocxExporter.Result.Success -> {
                val intent = DocxExporter(this).shareIntent(result.file)
                startActivity(Intent.createChooser(intent, "选择打开方式"))
                Toast.makeText(this, "已生成 Word 文档，请选择应用打开", Toast.LENGTH_LONG).show()
            }
            is DocxExporter.Result.Failure ->
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
        }
    }

    /** 导入库存：把当前明细写入本地库存库（比价 / 预警等功能的元数据来源）。 */
    private fun importInventory(record: TicketRecord, matrix: List<List<MutableList<String>>>) {
        val edited = MatrixSupport.applyMatrix(record, matrix)
        // 先检查企业字典：有未收录的供货商 / 厂家就先让用户确认，避免静默写入半套字典。
        val companies = InventoryImporter.pendingCompanies(this, edited, matrix)
        if (companies.isEmpty()) {
            runImport(PendingImport(edited, matrix, emptyList()), emptyMap())
        } else {
            pendingImport = PendingImport(edited, matrix, companies)
        }
    }

    private fun runImport(
        pending: PendingImport,
        decisions: Map<String, InventoryImporter.CompanyDecision>,
    ) {
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    if (pending.companies.isNotEmpty()) {
                        InventoryImporter.applyDecisions(this@ResultActivity, pending.companies, decisions)
                    }
                    val result = InventoryImporter.import(this@ResultActivity, pending.record, pending.matrix)
                    if (result.success) {
                        runCatching { (application as TicketOcrApp).repository.update(pending.record) }
                    }
                    result
                }.getOrElse { e ->
                    InventoryImporter.Outcome(
                        success = false,
                        added = 0,
                        updated = 0,
                        skipped = 0,
                        message = "导入失败：${e.message ?: e.javaClass.simpleName}",
                    )
                }
            }
            if (outcome.success) {
                val current = state as? UiState.Success
                val rid = current?.record?.id ?: pending.record.id
                draftSaveJob?.cancel()
                ResultDraftStore.clear(this@ResultActivity, rid)
                dirty = false
            }
            importOutcome = outcome
        }
    }

    private fun export(record: TicketRecord, matrix: List<List<MutableList<String>>>) {
        // 先把编辑后的矩阵回写记录，再导出 txt 并落盘保存编辑结果。
        val edited = MatrixSupport.applyMatrix(record, matrix)
        CorrectionLog.reportEdits(this, record, edited)
        runCatching { (application as TicketOcrApp).repository.update(edited) }
        draftSaveJob?.cancel()
        ResultDraftStore.clear(this, record.id)
        dirty = false
        when (val result = TicketTxtExporter(this).export(edited)) {
            is TicketTxtExporter.Result.Success ->
                Toast.makeText(this, "已导出：${result.file.absolutePath}", Toast.LENGTH_LONG).show()
            is TicketTxtExporter.Result.Failure ->
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
        }
    }

    /** 编辑后延迟落盘草稿，避免逐字输入时频繁写文件；onStop 时再同步兜底。 */
    private fun scheduleDraftSave(
        recordId: String,
        matrix: List<List<MutableList<String>>>,
    ) {
        val snapshot = matrix.map { drugs -> drugs.map { it.toList() } }
        draftSaveJob?.cancel()
        draftSaveJob = lifecycleScope.launch {
            delay(350)
            withContext(Dispatchers.IO) { ResultDraftStore.save(this@ResultActivity, recordId, snapshot) }
        }
    }

    override fun onStop() {
        // 小窗 / 切后台时 Activity 可能被系统回收，离开前同步保存未提交的编辑。
        val current = state as? UiState.Success
        val m = matrixState?.value
        if (current != null && m != null && !current.record.isTableOnly) {
            if (dirty) {
                ResultDraftStore.save(this, current.record.id, m.map { drugs -> drugs.map { it.toList() } })
            } else {
                ResultDraftStore.clear(this, current.record.id)
            }
        }
        super.onStop()
    }

    override fun onBackPressed() {
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

package com.example.ticketocr.ui.history

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.ScanMode
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.export.DocxExporter
import com.example.ticketocr.export.TicketTxtExporter
import com.example.ticketocr.inventory.InventoryImporter
import com.example.ticketocr.model.AppModel
import com.example.ticketocr.model.ModelStore
import com.example.ticketocr.ui.gallery.GalleryActivity
import com.example.ticketocr.ui.result.MatrixSupport
import com.example.ticketocr.ui.result.RecognizeCoordinator
import com.example.ticketocr.ui.result.RecognizeLoadingPanel
import com.example.ticketocr.ui.result.TableDraft
import com.example.ticketocr.ui.result.TableResultScreen
import com.example.ticketocr.ui.result.applyTableDrafts
import com.example.ticketocr.ui.result.buildTableDrafts
import com.example.ticketocr.ui.result.deleteTableImage
import com.example.ticketocr.ui.result.TicketResultScreen
import com.example.ticketocr.ui.components.ImportResultDialog
import com.example.ticketocr.ui.components.InventoryCompanyDialog
import com.example.ticketocr.ui.components.ModelDownloadDialog
import com.example.ticketocr.ui.theme.AppTheme
import com.example.ticketocr.util.AnimUtil
import kotlinx.coroutines.launch

class HistoryDetailActivity : ComponentActivity() {

    companion object {
        const val EXTRA_ID = "extra_id"
        /** 搜索跳转带来的定位锚点文本：进入后滚动到命中药品卡 / 表格行并高亮。 */
        const val EXTRA_ANCHOR = "extra_anchor"
    }

    private var record by mutableStateOf<TicketRecord?>(null)
    private var anchor by mutableStateOf<String?>(null)
    private var matrix by mutableStateOf<List<List<MutableList<String>>>>(emptyList())
    private var tableDrafts by mutableStateOf<List<TableDraft>>(emptyList())
    private var dirty by mutableStateOf(false)
    /** 「导入库存」结论；非空即弹出结果弹窗。 */
    private var importOutcome by mutableStateOf<InventoryImporter.Outcome?>(null)
    // 导入前待确认的未收录企业；非空时展示确认弹窗。
    private var pendingImport by mutableStateOf<PendingImport?>(null)
    private var modelDialogMissing by mutableStateOf<List<AppModel>>(emptyList())
    private var pendingModelAction by mutableStateOf<(() -> Unit)?>(null)

    private data class PendingImport(
        val record: TicketRecord,
        val matrix: List<List<MutableList<String>>>,
        val companies: List<InventoryImporter.PendingCompany>,
    )
    // 刷新重识别中的进度状态；非空时复用结果页同一套识别中动画。
    private var loading by mutableStateOf<RecognizeLoading?>(null)

    private data class RecognizeLoading(val progress: Int, val stage: String)

    /** 预览页追加照片识别完成后回到详情页，重新读取落盘记录刷新页面。 */
    private val appendPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val id = record?.id ?: return@registerForActivityResult
            val refreshed = (application as TicketOcrApp).repository.get(id)
            if (refreshed != null) {
                record = refreshed
                matrix = MatrixSupport.build(refreshed)
                tableDrafts = buildTableDrafts(refreshed)
                dirty = false
                Toast.makeText(this, "已添加并识别新照片", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_ID)
        val current = id?.let { (application as TicketOcrApp).repository.get(it) }
        if (current == null) {
            finish()
            return
        }
        record = current
        anchor = intent.getStringExtra(EXTRA_ANCHOR)
        matrix = MatrixSupport.build(current)
        tableDrafts = buildTableDrafts(current)

        setContent {
            // 结果页模板自带 PageGlassBackdropSource + ProvideCouiMenuBackdrop 局部采样源；
            // 关闭 AppTheme 的整窗录制层，避免与页面采样/模糊按钮叠层导致进入详情页崩溃。
            AppTheme(menuBackdrop = false) {
                val currentRecord = record
                when {
                    loading != null -> RecognizeLoadingPanel(
                        progress = loading?.progress ?: 0,
                        stage = loading?.stage.orEmpty(),
                    )

                    currentRecord != null -> {
                        if (currentRecord.isTableOnly) {
                            TableResultScreen(
                                title = "记录详情",
                                record = currentRecord,
                                drafts = tableDrafts,
                                anchor = anchor,
                                editable = true,
                                dirty = dirty,
                                confirmOnExit = false,
                                onCellChange = { _, _, _, _ ->
                                    dirty = true
                                },
                                onSave = { persistTableEdits() },
                                onBack = { finish() },
                                onExport = { exportTable() },
                                onRefresh = { refresh() },
                                onDeleteImage = { index -> removeTableImage(index) },
                                onAddImage = { launchAppendPhoto(autoPick = true) },
                                onRetakePhoto = { launchAppendPhoto(autoPick = false) },
                            )
                        } else {
                        TicketResultScreen(
                        title = "记录详情",
                        record = currentRecord,
                        matrix = matrix,
                        anchor = anchor,
                        editable = true,
                        dirty = dirty,
                        confirmOnExit = false,
                        onCellChange = { itemIndex, drugIndex, fieldIndex, value, live ->
                            if (!(live && fieldIndex == MatrixSupport.F_EXPIRY)) dirty = true
                            matrix = matrix.mapIndexed { ii, drugs ->
                                if (ii != itemIndex) drugs
                                else MatrixSupport.applyCellEdit(drugs, drugIndex, fieldIndex, value, live)
                            }
                        },
                        onDeleteDrug = { itemIndex, drugIndex ->
                            dirty = true
                            val item = currentRecord.items.getOrNull(itemIndex)
                            matrix = matrix.mapIndexed { ii, drugs ->
                                if (ii != itemIndex) drugs
                                else {
                                    val survivors = MatrixSupport.reclaimAfterDelete(drugs, drugIndex)
                                    item?.let { MatrixSupport.backfillExpiry(it, survivors) }
                                    survivors
                                }
                            }
                        },
                        onAddDrug = { itemIndex ->
                            dirty = true
                            matrix = matrix.mapIndexed { ii, drugs ->
                                if (ii != itemIndex) drugs
                                else {
                                    // 新增空白明细卡：供应商自动继承本票据的公司名。
                                    val supplier = drugs
                                        .map { it.getOrElse(MatrixSupport.F_SUPPLIER) { "" }.trim() }
                                        .firstOrNull { it.isNotBlank() && it != "无" }
                                        .orEmpty()
                                        .ifBlank { currentRecord.items.getOrNull(itemIndex)?.fields?.get("供应商").orEmpty() }
                                    drugs.toMutableList().apply { add(MatrixSupport.emptyDrugCol(supplier)) }
                                }
                            }
                        },
                        onSave = { persistEdits() },
                        onBack = { finish() },
                        showExport = true,
                        onExport = { export() },
                        onImportInventory = { importInventory() },
                        onRefresh = { refresh() },
                        onDeleteImage = { index -> deleteImage(index) },
                        onBindTraceCodes = { itemIndex, drugIndex, codes ->
                            dirty = true
                            matrix = matrix.mapIndexed { ii, drugs ->
                                if (ii != itemIndex) {
                                    drugs
                                } else {
                                    drugs.mapIndexed { di, col ->
                                        if (di != drugIndex) col
                                        else MatrixSupport.withTraceCodes(col, codes)
                                    }
                                }
                            }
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
                            Toast.makeText(this@HistoryDetailActivity, "已取消导入", Toast.LENGTH_SHORT).show()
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

    /**
     * 从历史详情发起追加照片：先静默保存当前编辑，再打开预览页自动拉起相册或系统相机；
     * 识别完成后新照片与新结果追加到原记录末尾，不新增重复历史条目。
     */
    private fun launchAppendPhoto(autoPick: Boolean) {
        val current = record ?: return
        persistEditsSilently(current)
        val mode = if (current.isTableOnly) ScanMode.TABLE else ScanMode.TICKET
        val intent = Intent(this, GalleryActivity::class.java).apply {
            putExtra(GalleryActivity.EXTRA_MODE, mode)
            putExtra(GalleryActivity.EXTRA_APPEND_RECORD_ID, current.id)
            if (autoPick) putExtra(GalleryActivity.EXTRA_AUTO_PICK, true)
            else putExtra(GalleryActivity.EXTRA_AUTO_CAMERA, true)
        }
        appendPhotoLauncher.launch(intent)
    }

    /** 追加照片前把当前详情页编辑落盘，避免返回刷新时丢掉已改内容。 */
    private fun persistEditsSilently(current: TicketRecord) {
        runCatching {
            val edited = if (current.isTableOnly) {
                applyTableDrafts(current, tableDrafts)
            } else {
                MatrixSupport.applyMatrix(current, matrix)
            }
            (application as TicketOcrApp).repository.update(edited)
            record = edited
            if (current.isTableOnly) tableDrafts = buildTableDrafts(edited)
            else matrix = MatrixSupport.build(edited)
        }
        dirty = false
    }

    /** 把当前明细写入本地库存库，并用弹窗明确告知成功条数或失败原因。 */
    private fun importInventory() {
        val current = record ?: return
        val edited = MatrixSupport.applyMatrix(current, matrix)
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
            val outcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    if (pending.companies.isNotEmpty()) {
                        InventoryImporter.applyDecisions(this@HistoryDetailActivity, pending.companies, decisions)
                    }
                    val result = InventoryImporter.import(this@HistoryDetailActivity, pending.record, pending.matrix)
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
            importOutcome = outcome
        }
    }

    /** 用当前照片重新识别并整理；结果有变动即标记为已编辑。 */
    private fun refresh() {
        val current = record ?: return
        val paths = current.imagePaths
        if (paths.isEmpty()) return
        val missing = ModelStore.missing(this)
        if (missing.isNotEmpty()) {
            pendingModelAction = { refresh() }
            modelDialogMissing = missing
            return
        }
        val oldMatrix = matrix
        loading = RecognizeLoading(0, "")
        lifecycleScope.launch {
            runCatching {
                RecognizeCoordinator.runRecognize(
                    context = this@HistoryDetailActivity,
                    app = application as TicketOcrApp,
                    paths = paths,
                    force = true,
                ) { progress, stage ->
                    loading = RecognizeLoading(progress, stage)
                }
            }.onSuccess { newRecord ->
                val newMatrix = MatrixSupport.build(newRecord)
                if (!MatrixSupport.matrixEquals(oldMatrix, newMatrix)) dirty = true
                record = newRecord
                matrix = newMatrix
                tableDrafts = buildTableDrafts(newRecord)
                loading = null
            }.onFailure { throwable ->
                loading = null
                Toast.makeText(
                    this@HistoryDetailActivity,
                    "识别失败：${throwable.message ?: "未知错误"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /** 删除指定照片及其所属明细数据；删完无剩余分图时关闭详情页。 */
    private fun deleteImage(index: Int) {
        val current = record ?: return
        val newRecord = MatrixSupport.deleteImage(current, matrix, index)
        if (newRecord == null) {
            runCatching { (application as TicketOcrApp).repository.delete(current.id) }
            finish()
            return
        }
        runCatching { (application as TicketOcrApp).repository.update(newRecord) }
        record = newRecord
        matrix = MatrixSupport.build(newRecord)
        dirty = true
    }

    /** 导出前先把编辑后的矩阵回写记录并落盘，再生成 txt 到公共入库单目录。 */
    private fun export() {
        val current = record ?: return
        val edited = MatrixSupport.applyMatrix(current, matrix)
        runCatching { (application as TicketOcrApp).repository.update(edited) }
        record = edited
        dirty = false
        when (val result = TicketTxtExporter(this).export(edited)) {
            is TicketTxtExporter.Result.Success ->
                Toast.makeText(this, "已导出：${result.file.absolutePath}", Toast.LENGTH_LONG).show()
            is TicketTxtExporter.Result.Failure ->
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
        }
    }

    /** 保存表格分表编辑并落盘，清除未保存标记。 */
    private fun persistTableEdits() {
        val current = record ?: return
        val edited = applyTableDrafts(current, tableDrafts)
        runCatching { (application as TicketOcrApp).repository.update(edited) }
        record = edited
        tableDrafts = buildTableDrafts(edited)
        dirty = false
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
    }

    /** 删除指定表格照片及其所属分表；删完无剩余分图时关闭详情页。 */
    private fun removeTableImage(index: Int) {
        val current = record ?: return
        val newRecord = deleteTableImage(current, tableDrafts, index)
        if (newRecord == null) {
            runCatching { (application as TicketOcrApp).repository.delete(current.id) }
            finish()
            return
        }
        runCatching { (application as TicketOcrApp).repository.update(newRecord) }
        record = newRecord
        tableDrafts = buildTableDrafts(newRecord)
        dirty = true
    }

    /** 表格模式：按内置 Word 模板导出 .docx 并走系统分享。 */
    private fun exportTable() {
        val current = record ?: return
        val edited = applyTableDrafts(current, tableDrafts)
        runCatching { (application as TicketOcrApp).repository.update(edited) }
        record = edited
        tableDrafts = buildTableDrafts(edited)
        dirty = false
        when (val result = DocxExporter(this).export(edited)) {
            is DocxExporter.Result.Success -> {
                val intent = DocxExporter(this).shareIntent(result.file)
                startActivity(Intent.createChooser(intent, "选择打开方式"))
                Toast.makeText(this, "已生成 Word 文档，请选择应用打开", Toast.LENGTH_LONG).show()
            }
            is DocxExporter.Result.Failure ->
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
        }
    }

    /** 把编辑后的矩阵回写记录并落盘，清除未保存标记。 */
    private fun persistEdits() {
        val current = record ?: return
        runCatching {
            val edited = MatrixSupport.applyMatrix(current, matrix)
            (application as TicketOcrApp).repository.update(edited)
            record = edited
        }
        dirty = false
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
    }

    override fun onBackPressed() {
        if (record?.isTableOnly == true) persistTableEdits() else persistEdits()
        super.onBackPressed()
        AnimUtil.exitBack(this)
    }
}

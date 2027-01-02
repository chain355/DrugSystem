package com.example.ticketocr.ui.result

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.cloud.CompositeOcrEngine
import com.example.ticketocr.data.FuzzyHint
import com.example.ticketocr.data.SaveItem
import com.example.ticketocr.data.TableRow
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ocr.MarkdownBuilder
import com.example.ticketocr.ocr.OcrPage
import com.example.ticketocr.ocr.ParsedReceipt
import com.example.ticketocr.ocr.ReceiptParser
import com.example.ticketocr.ocr.TableExtractor
import com.example.ticketocr.util.HashUtil
import com.example.ticketocr.util.OcrDebugLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 识别流程公共协调器：识别结果页与历史详情页复用同一套 OCR 解析、品名归一与落盘逻辑。
 *
 * 分流规则：识别结果元数据中能提取到公司（供应商）名称时，走票据 / 药品结构化整理；
 * 否则判定为普通表格图，跳过字段归类，按行列原样提取表格，供 Markdown 预览与 Word 导出。
 */
object RecognizeCoordinator {

    /** 单张图片的中间结果：同时保留票据整理结果与原样表格结果，按最终模式选用。 */
    private data class PerImage(
        val file: File,
        val hash: String,
        val fields: Map<String, String>,
        val rawText: String,
        val hasSupplier: Boolean,
        val receiptRows: List<TableRow>,
        val tableHeader: List<String>,
        val tableHeaderSpans: List<Int>,
        val tableRows: List<TableRow>,
        val supplierHint: FuzzyHint? = null,
        val rowHints: List<FuzzyHint> = emptyList(),
    )

    /** 已解析出带名称与交易数字的明细行，即使供应商被 OCR 拆碎，也应按票据整理。 */
    private fun hasReceiptRows(rows: List<TableRow>): Boolean = rows.any { row ->
        val c = row.cells
        c.getOrNull(0).orEmpty().isNotBlank() &&
            (c.getOrNull(4).orEmpty().isNotBlank() ||
                c.getOrNull(5).orEmpty().isNotBlank() ||
                c.getOrNull(6).orEmpty().isNotBlank())
    }

    /**
     * 对给定照片重新识别并整理为结构化记录。
     *
     * @param force 为 true 时不复用历史哈希缓存，强制重新走一遍 OCR。
     * @param onProgress 识别进度回调（0–100 与阶段文案）。
     */
    suspend fun runRecognize(
        context: Context,
        app: TicketOcrApp,
        paths: List<String>,
        force: Boolean,
        /** 追加到既有结果页时按原页面类型强制整理：true 表格、false 票据；null 自动判别。 */
        forcedTableOnly: Boolean? = null,
        onProgress: (Int, String) -> Unit,
    ): TicketRecord {
        val mainHandler = Handler(Looper.getMainLooper())
        fun reportProgress(progress: Int, stage: String) {
            if (Looper.myLooper() == Looper.getMainLooper()) onProgress(progress, stage)
            else mainHandler.post { onProgress(progress, stage) }
        }
        return withContext(Dispatchers.IO) {
        app.ocrEngine.ensureInitialized()
        // 结果页照片按颠倒顺序呈现：后拍的排在最前；反转在识别入口完成，
        // 照片条、明细分组与归属映射随之保持一致，预览页顺序不受影响。
        val files = paths.reversed().map { File(it) }
        val total = files.size.coerceAtLeast(1)
        val perImages = mutableListOf<PerImage>()
        val composite = app.ocrEngine as? CompositeOcrEngine

        files.forEachIndexed { index, file ->
            // 按图粒度先推进一步度，避免 composite 本地分支无单图回调时进度一直停在 0%。
            reportProgress((index * 100 / total).coerceIn(0, 99), "${index + 1}/$total")
            val hash = HashUtil.md5(file)
            // 历史已识别过的完全相同图片：直接复用历史结果，跳过 OCR；强制刷新时不复用缓存。
            val cached = if (force) null else app.repository.findItemByHash(hash)
            val per = if (cached != null) {
                PerImage(
                    file = file,
                    hash = hash,
                    fields = cached.fields,
                    rawText = "",
                    hasSupplier = cached.fields["供应商"].orEmpty().isNotBlank() ||
                        hasReceiptRows(cached.rows),
                    receiptRows = cached.rows,
                    tableHeader = cached.header,
                    tableHeaderSpans = cached.headerSpans,
                    tableRows = cached.rows,
                    // 历史缓存复用不落盘原文，不提供撤销提示。
                )
            } else {
                val localPage = if (composite != null) {
                    composite.recognizeLocal(file)
                } else {
                    app.ocrEngine.recognize(file) { localProgress, stage ->
                        val overall = (index * 100 + localProgress) / total
                        reportProgress(overall.coerceIn(0, 99), "${index + 1}/$total")
                    }
                }
                // 本地预判是否票据：表格图只走本地离线、不调云端；票据图再拉云端按明细融合。
                val localReceipt = ReceiptParser.parsePage(localPage)
                val localFields = localPage.fields ?: localReceipt.fields
                val looksReceipt = localFields["供应商"].orEmpty().isNotBlank() ||
                    hasReceiptRows(localReceipt.rows)
                var fused: OcrPage = localPage
                if (composite != null && looksReceipt && forcedTableOnly != true) {
                    composite.recognizeCloud(file)?.let { cloudPage ->
                        fused = composite.fuse(cloudPage, localPage)
                    }
                }
                val receipt = ReceiptParser.parsePage(fused)
                val fields = fused.fields ?: receipt.fields
                val receiptRows = fused.rows ?: receipt.rows
                val rowHints = if (fused.rows != null) emptyList() else receipt.rowHints
                val tableLocal = TableExtractor.extract(localPage)
                PerImage(
                    file = file,
                    hash = hash,
                    fields = fields,
                    rawText = receipt.rawText,
                    hasSupplier = fields["供应商"].orEmpty().isNotBlank() ||
                        hasReceiptRows(receiptRows),
                    receiptRows = receiptRows,
                    tableHeader = tableLocal.header,
                    tableHeaderSpans = tableLocal.headerSpans,
                    tableRows = tableLocal.rows,
                    supplierHint = receipt.supplierHint,
                    rowHints = rowHints,
                )
            }
            perImages.add(per)
            reportProgress(((index + 1) * 100 / total).coerceIn(0, 99), "${index + 1}/$total")
        }

        // 任一图识别到公司名称即按票据整理；全部无公司名才按普通表格提取。
        val tableOnly = forcedTableOnly ?: perImages.none { it.hasSupplier }

        val record = if (tableOnly) {
            buildTableRecord(app, perImages, files.size)
        } else {
            buildReceiptRecord(app, perImages, files.size)
        }
        OcrDebugLog.flush(context)
        record
        }
    }

    /**
     * 把追加照片的识别结果并入原结果页记录的末尾：
     * 照片、分图结果、合并行与 Markdown 均按原顺序追加，保持原记录 id 与类型不变。
     */
    fun appendRecord(existing: TicketRecord, addition: TicketRecord): TicketRecord {
        val items = existing.items + addition.items
        val rows = existing.rows + addition.rows
        val fields = existing.fields + addition.fields
        val rawText = listOf(existing.rawText, addition.rawText)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        val imagePaths = existing.imagePaths + addition.imagePaths
        val imageHashes = existing.imageHashes + addition.imageHashes
        val header = if (existing.isTableOnly) existing.header else ReceiptParser.HEADER
        val markdown = if (existing.isTableOnly) {
            MarkdownBuilder.buildTables(items.map { it.header to it.rows }, items.size)
        } else {
            MarkdownBuilder.build(
                ParsedReceipt(rawText = rawText, fields = fields, header = header, rows = rows),
                items.size,
            )
        }
        return existing.copy(
            imagePaths = imagePaths,
            rawText = rawText,
            fields = fields,
            header = header,
            rows = rows,
            markdown = markdown,
            imageHashes = imageHashes,
            items = items,
        )
    }

    /** 票据模式：品名对照内置药品库标准化，合并字段与明细行。 */
    private fun buildReceiptRecord(
        app: TicketOcrApp,
        perImages: List<PerImage>,
        photoCount: Int,
    ): TicketRecord {
        val allFields = mutableMapOf<String, String>()
        val allRows = mutableListOf<TableRow>()
        val rawParts = mutableListOf<String>()
        val saveItems = mutableListOf<SaveItem>()

        perImages.forEach { per ->
            val (fixedRows, nameHints) = fixDrugNames(per.receiptRows)
            allFields.putAll(per.fields)
            allRows.addAll(fixedRows)
            if (per.rawText.isNotBlank()) rawParts.add(per.rawText)
            val hints = buildList {
                addAll(per.rowHints)
                addAll(nameHints)
                per.supplierHint?.let { add(it) }
            }
            saveItems.add(SaveItem(per.file, per.hash, per.fields, fixedRows, fuzzyHints = hints))
        }

        val merged = ParsedReceipt(
            rawText = rawParts.joinToString("\n"),
            fields = allFields,
            header = ReceiptParser.HEADER,
            rows = allRows,
        )
        val markdown = MarkdownBuilder.build(merged, photoCount)
        return app.repository.save(
            items = saveItems,
            rawText = merged.rawText,
            fields = allFields,
            header = ReceiptParser.HEADER,
            rows = allRows,
            markdown = markdown,
            isTableOnly = false,
        )
    }

    /** 表格模式：每图一表，各自保留表头与行，不做跨图列对齐与合并；不做药品字段归类。 */
    private fun buildTableRecord(
        app: TicketOcrApp,
        perImages: List<PerImage>,
        photoCount: Int,
    ): TicketRecord {
        val columnCount = perImages.maxOfOrNull {
            it.tableHeader.size.coerceAtLeast(it.tableRows.maxOfOrNull { r -> r.cells.size } ?: 0)
        } ?: 0
        // 兼容合并视图：表头取最大列首图表头，行扁平拼接；UI 与导出按 items 分表。
        val allRows = mutableListOf<TableRow>()
        val rawParts = mutableListOf<String>()
        val saveItems = perImages.map { per ->
            allRows.addAll(per.tableRows)
            if (per.rawText.isNotBlank()) rawParts.add(per.rawText)
            SaveItem(
                file = per.file,
                hash = per.hash,
                fields = per.fields,
                rows = per.tableRows,
                header = per.tableHeader,
                headerSpans = per.tableHeaderSpans,
            )
        }

        val header = perImages.firstOrNull()?.tableHeader?.padTo(columnCount).orEmpty()
        val tables = perImages.map { it.tableHeader to it.tableRows }
        val markdown = MarkdownBuilder.buildTables(tables, photoCount)
        return app.repository.save(
            items = saveItems,
            rawText = rawParts.joinToString("\n"),
            fields = emptyMap(),
            header = header,
            rows = allRows,
            markdown = markdown,
            isTableOnly = true,
        )
    }

    /**
     * 用内置药品库归一品名（HEADER 第 0 列）；未命中标准名时保留原文。
     * 返回归一后的行与药名字典替换提示（形近 / 音近模糊命中才记提示）。
     */
    private fun fixDrugNames(rows: List<TableRow>): Pair<List<TableRow>, List<FuzzyHint>> {
        val hints = mutableListOf<FuzzyHint>()
        val fixed = rows.mapIndexed { index, row ->
            val cells = row.cells.toMutableList()
            val raw = cells.getOrElse(0) { "" }
            val match = DrugDictionary.matchDetail(raw)
            if (match != null) {
                cells[0] = match.standard
                if (!match.exact) hints.add(FuzzyHint(index, "name", match.raw, match.standard))
            }
            TableRow(cells)
        }
        return fixed to hints
    }

    private fun List<String>.padTo(size: Int): List<String> =
        if (this.size >= size) this else this + List(size - this.size) { "" }
}

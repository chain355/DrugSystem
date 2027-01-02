package com.example.ticketocr.ui.result

import com.example.ticketocr.data.ItemResult
import com.example.ticketocr.data.TableRow
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ocr.Normalize
import com.example.ticketocr.ocr.ReceiptParser
import com.example.ticketocr.ocr.TemplateModel

/**
 * 可编辑矩阵与结构化记录之间的转换。
 *
 * 矩阵维度：[分图 item][药品列][模板字段行]，与转置表一一对应；
 * 导出 / 落盘时再复位为「药品为行、字段为列」的明细结构。
 */
object MatrixSupport {

    /** 模板字段下标（与 [TemplateModel.COLUMNS] 对齐）。 */
    const val F_NAME = 1

    /** 规格：西药必填，中药饮片固定为 kg（表单不展示）。 */
    const val F_SPEC = 2
    const val F_UNIT = 3
    const val F_QTY = 4
    const val F_PRICE = 5
    const val F_AMOUNT = 6
    const val F_ORIGIN = 16
    const val F_SUPPLIER = 13

    /** 模板第 21 列「药品追溯码(UDI)」：一个单元格内可存多个 20 位追溯码（换行分隔）。 */
    const val F_TRACE = 20
    const val TRACE_SEPARATOR = "\n"

    /** 解析矩阵中的追溯码单元格，兼容旧数据里的「无」与中英文逗号 / 换行分隔。 */
    fun parseTraceCodes(raw: String?): List<String> =
        raw.orEmpty()
            .split('\n', '，', ',', '；', ';', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "无" }
            .distinct()

    fun traceCodesOf(col: List<String>): List<String> =
        parseTraceCodes(col.getOrElse(F_TRACE) { "" })

    fun formatTraceCodes(codes: List<String>): String =
        codes.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(TRACE_SEPARATOR)

    /** 把新识别的追溯码并入该药品列（已存在的码去重保序）。 */
    fun withTraceCodes(oldCol: List<String>, newCodes: List<String>): MutableList<String> {
        val col = oldCol.toMutableList()
        while (col.size <= F_TRACE) col.add("")
        val merged = (parseTraceCodes(col[F_TRACE]) + newCodes.map { it.trim() })
            .filter { it.isNotEmpty() }
            .distinct()
        col[F_TRACE] = formatTraceCodes(merged)
        return col
    }

    /** 输入框字典绑定类型：药名字典 / 企业字典 / 普通文本。 */
    enum class FieldKind { NAME, COMPANY, PLAIN }

    /** 判定该列是否为中药饮片：药名字典类别优先，兜底按品名 / 规格 / 产地关键词。 */
    fun isHerb(col: List<String>): Boolean {
        val name = col.getOrElse(F_NAME) { "" }
        if (DrugDictionary.isHerb(name)) return true
        // 饮片 / 成药只按药名、规格判定；厂家 / 产地文本不得反推饮片属性
        // （厂家名含“中药 / 饮片”字样会把成药误判成饮片，导致生产厂家字段被隐藏）。
        return Normalize.isHerb(name, col.getOrElse(2) { "" })
    }

    /** 失效日期在模板列中的下标。 */
    const val F_EXPIRY = 9

    /** 必填字段：药品名称、供应商、失效日期、数量、单价、总价；成药的生产厂商（产地位）同样必填。 */
    fun isRequired(field: Int, col: List<String>? = null): Boolean = when (field) {
        F_NAME, F_SUPPLIER, F_EXPIRY, F_QTY, F_PRICE, F_AMOUNT -> true
        // 西药规格必填；中药饮片规格固定 kg，不要求用户填。
        F_SPEC -> col == null || !isHerb(col)
        F_ORIGIN -> col != null && !isHerb(col)
        else -> false
    }

    /**
     * 字段绑定类型。
     *  - 药品名称 → 药名字典；
     *  - 供应商 → 企业字典；
     *  - 产地：饮片填产地地名（普通文本）；成品药填生产厂商（企业字典）。
     */
    fun fieldKind(field: Int, col: List<String>): FieldKind = when (field) {
        F_NAME -> FieldKind.NAME
        F_SUPPLIER -> FieldKind.COMPANY
        F_ORIGIN -> if (isHerb(col)) FieldKind.PLAIN else FieldKind.COMPANY
        else -> FieldKind.PLAIN
    }

    /**
     * 单元格编辑后生成联动后的新列：
     *  - 药名命中字典时归一为标准名；
     *  - 购销勾稽：金额 = 单价 × 数量，缺失 / 超差项自动反推。
     *
     * 模板无独立“生产日期”列，失效日期以识别期推算 / 用户手填为准，编辑购入日期不回写有效期。
     *
     * @param oldCol 编辑前的整列数据
     * @param field 被编辑的字段下标
     * @param value  用户输入的新值
     */
    /**
     * 输入过程中实时写入：只原样落值，不做字典归一与购销勾稽，
     * 避免逐字输入时被联动回写覆盖、光标跳变。
     */
    fun applyEditLive(oldCol: List<String>, field: Int, value: String): MutableList<String> {
        val col = oldCol.toMutableList()
        if (field in col.indices) col[field] = value.trim()
        // 实时输入时，联动字段按「本次正在编辑的字段」为准重算，且每次都覆盖：
        // 逐字输入 128 时，若只在首次补算，金额会停在 1，导致回车提交后单价算错。
        val qty = Normalize.parseNum(col.getOrElse(F_QTY) { "" })
        val price = Normalize.parseNum(col.getOrElse(F_PRICE) { "" })
        val amount = Normalize.parseNum(col.getOrElse(F_AMOUNT) { "" })
        when (field) {
            F_QTY, F_PRICE -> if (qty != null && qty > 0 && price != null && price > 0) {
                col[F_AMOUNT] = Normalize.formatNum(qty * price)
            }
            F_AMOUNT -> if (qty != null && qty > 0 && amount != null && amount > 0) {
                col[F_PRICE] = Normalize.formatNum(amount / qty)
            }
        }
        return col
    }

    fun applyEdit(oldCol: List<String>, field: Int, value: String): MutableList<String> {
        val col = oldCol.toMutableList()
        if (field in col.indices) col[field] = value.trim()

        if (field == F_NAME) {
            DrugDictionary.match(col.getOrElse(F_NAME) { "" })?.let { std -> col[F_NAME] = std }
        }

        relinkTrade(col, field)
        return col
    }

    /**
     * 购销勾稽：金额 = 单价 × 数量。
     * 已填写的字段一律视为用户确认的正确数据，不做超差回算覆盖；只对仍为空的字段按勾稽补全。
     * 例外：本轮直接编辑了数量或单价时，这两项是新锚点，总价按其重算（覆盖遗留旧值）；
     * 本轮编辑总价时，只反推仍为空的单价 / 数量，不覆盖用户已填项。
     */
    private fun relinkTrade(col: MutableList<String>, editedField: Int) {
        val qty = Normalize.parseNum(col.getOrElse(F_QTY) { "" })
        val price = Normalize.parseNum(col.getOrElse(F_PRICE) { "" })
        val amount = Normalize.parseNum(col.getOrElse(F_AMOUNT) { "" })

        val qtyPriceReady = qty != null && qty > 0 && price != null && price > 0

        // 本轮改了数量或单价：以新的数量 × 单价为准重算总价（总价未被本轮编辑）。
        if ((editedField == F_QTY || editedField == F_PRICE) && qtyPriceReady) {
            col[F_AMOUNT] = Normalize.formatNum(qty!! * price!!)
        } else if (amount == null && qtyPriceReady) {
            col[F_AMOUNT] = Normalize.formatNum(qty!! * price!!)
        }
        // 本轮改了总价：以总价 ÷ 数量 为准重算单价（数量是刚确认的锚点，旧单价不再可信）。
        if (editedField == F_AMOUNT && amount != null && amount > 0 && qty != null && qty > 0) {
            col[F_PRICE] = Normalize.formatNum(amount / qty)
        }
        // 金额、数量在而单价缺失 → 反推单价（单价已填则保留）。
        else if (price == null && amount != null && amount > 0 && qty != null && qty > 0) {
            col[F_PRICE] = Normalize.formatNum(amount / qty)
        }
        // 金额、单价在而数量缺失 → 反推数量（数量已填则保留）。
        if (qty == null && amount != null && amount > 0 && price != null && price > 0) {
            col[F_QTY] = Normalize.formatNum(amount / price)
        }
    }

    /** 构造一张全空的药品列（模板 21 列），供手动补录漏掉识别的药品。 */
    fun emptyDrugCol(): MutableList<String> =
        MutableList(TemplateModel.COLUMNS.size) { "" }

    /** 构造空药品列，并预填单据级供应商（新增明细卡自动继承票据公司名）。 */
    fun emptyDrugCol(supplier: String): MutableList<String> =
        MutableList(TemplateModel.COLUMNS.size) { if (it == F_SUPPLIER) supplier else "" }

    /**
     * 编辑某单元格后，生成同票据整组药品列的新矩阵：
     *  - 供应商是单据级字段，编辑后同票据其余药品列一并同步；
     *  - 其余字段仅更新当前列。
     */
    fun applyCellEdit(
        drugs: List<MutableList<String>>,
        drugIndex: Int,
        fieldIndex: Int,
        value: String,
        live: Boolean,
    ): List<MutableList<String>> = drugs.mapIndexed { di, col ->
        val updated = if (di != drugIndex) col
        else if (live) applyEditLive(col, fieldIndex, value)
        else applyEdit(col, fieldIndex, value)
        if (fieldIndex == F_SUPPLIER) {
            val next = updated.toMutableList()
            if (F_SUPPLIER in next.indices) next[F_SUPPLIER] = value.trim()
            next
        } else updated
    }

    /** 两张矩阵的全部单元格文本是否一致。 */
    fun matrixEquals(
        a: List<List<MutableList<String>>>,
        b: List<List<MutableList<String>>>,
    ): Boolean {
        if (a.size != b.size) return false
        a.forEachIndexed { i, drugsA ->
            val drugsB = b.getOrElse(i) { return false }
            if (drugsA.size != drugsB.size) return false
            drugsA.forEachIndexed { j, colA ->
                val colB = drugsB[j]
                if (colA.size != colB.size) return false
                colA.forEachIndexed { k, v -> if (v != colB[k]) return false }
            }
        }
        return true
    }

    /**
     * 从记录中删除指定分图及其所属明细；删完无剩余分图时返回 null。
     * 编辑后的矩阵先回写记录，再按索引过滤分图并重建合并视图。
     */
    fun deleteImage(
        record: TicketRecord,
        matrix: List<List<MutableList<String>>>,
        index: Int,
    ): TicketRecord? {
        val edited = applyMatrix(record, matrix)
        val items = edited.items.filterIndexed { i, _ -> i != index }
        if (items.isEmpty()) return null
        val rows = items.flatMap { it.rows }
        val fields = mutableMapOf<String, String>()
        items.forEach { fields.putAll(it.fields) }
        return edited.copy(
            items = items,
            imagePaths = items.map { it.imagePath },
            imageHashes = items.map { it.imageHash },
            rows = rows,
            fields = fields,
        )
    }

    /** 由识别记录构建初始矩阵，空值统一填“无”；识别为空的票据也补一行空列，供手动录入。 */
    fun build(record: TicketRecord): List<List<MutableList<String>>> =
        record.items.map { item ->
            // OCR 未提取到任何明细行时，兜底生成一行空模板列，避免该票据在结果页无卡片可填。
            val rows = if (item.rows.isEmpty()) {
                listOf(TableRow(ReceiptParser.HEADER.map { "" }))
            } else {
                item.rows
            }
            rows.mapIndexed { rowIndex, row ->
                val map = rowToMap(record.header, row)
                val col = TemplateModel.COLUMNS.mapIndexed { columnIndex, column ->
                    if (columnIndex == F_TRACE) {
                        formatTraceCodes(item.traceCodes.getOrElse(rowIndex) { emptyList() })
                    } else {
                        TemplateModel.valueFor(column, map, item.fields).ifBlank { "无" }
                    }
                }.toMutableList()
                // 有效期年份超出当前年~+5 窗口（OCR 误识）时清空，交人工填写。
                if (F_EXPIRY in col.indices && !Normalize.isValidExpiryDate(col[F_EXPIRY])) {
                    col[F_EXPIRY] = ""
                }
                col
            }.toMutableList()
        }.toMutableList()

    /**
     * 删除某张药品列后，把被删列中仍可用的明细回填到剩余药品的缺失字段，
     * 避免错误识别行占用的正确明细随删除一并丢失；单据级供应商不参与回填。
     */
    fun reclaimAfterDelete(
        drugCols: List<MutableList<String>>,
        deleteIndex: Int,
    ): List<MutableList<String>> {
        val removed = drugCols.getOrElse(deleteIndex) { return drugCols }
        val survivors = drugCols.filterIndexed { i, _ -> i != deleteIndex }
            .map { it.toMutableList() }
        removed.forEachIndexed { f, v ->
            // 追溯码绑定到具体药品个体，不随被删药品回填给其它药品。
            if (isBlankValue(v) || f == F_SUPPLIER || f == F_TRACE) return@forEachIndexed
            survivors.forEach { col ->
                if (f in col.indices && isBlankValue(col[f])) col[f] = v
            }
        }
        return survivors
    }

    /**
     * 删除药品列后，为剩余仍缺失效日期的列，从该票据原始明细日期池重新匹配回填：
     * 优先取原始行中已识别到的有效期；缺失时按生产日期 + 保质期（饮片默认三年）推算，
     * 避免删除错误识别行后，正确药品的失效日期被一并带走而留空。
     */
    fun backfillExpiry(item: ItemResult, drugCols: List<MutableList<String>>) {
        val prodDates = item.rows.mapNotNull { row ->
            row.cells.getOrElse(8) { "" }.takeIf { it.isNotBlank() }
        }
        val expiryDates = item.rows.mapNotNull { row ->
            row.cells.getOrElse(9) { "" }.takeIf { it.isNotBlank() }
        }
        drugCols.forEach { col ->
            if (!isBlankValue(col.getOrElse(F_EXPIRY) { "" })) return@forEach
            val expiry = expiryDates.maxOrNull() ?: run {
                val prod = prodDates.maxOrNull() ?: return@forEach
                if (isHerb(col)) Normalize.addMonths(prod, 36) else return@forEach
            }
            if (F_EXPIRY in col.indices) col[F_EXPIRY] = expiry
        }
    }

    /** 药品列标题：优先药品名称，兜底「药品 N」。 */
    fun title(column: List<String>, index: Int): String {
        val name = column.getOrElse(1) { "" }.trim()
        return if (name.isBlank() || name == "无") "药品 ${index + 1}" else name
    }

    /**
     * 把编辑后的矩阵写回记录的明细行（单据级 fields 保留原值）。
     * 返回新的记录对象，供导出与落盘使用。
     */
    fun applyMatrix(record: TicketRecord, matrix: List<List<MutableList<String>>>): TicketRecord {
        val newItems = record.items.mapIndexed { itemIndex, item ->
            val drugCols = matrix.getOrElse(itemIndex) { emptyList() }
            val newRows = drugCols.mapIndexed { di, col ->
                // 模板无独立“生产日期”列：生产日期保留识别原值，避免被购进（购入）日期覆盖。
                val oldMap = item.rows.getOrElse(di) { null }
                    ?.let { rowToMap(record.header, it) } ?: emptyMap()
                val std = mutableMapOf(
                    "品名" to col.getOrElse(1) { "" },
                    "规格" to col.getOrElse(2) { "" },
                    "产地" to col.getOrElse(16) { "" },
                    "单位" to col.getOrElse(3) { "" },
                    "数量" to col.getOrElse(4) { "" },
                    "购进价" to col.getOrElse(5) { "" },
                    "购进金额" to col.getOrElse(6) { "" },
                    "批号" to col.getOrElse(14) { "" },
                    "生产日期" to oldMap["生产日期"].orEmpty(),
                    "有效期至" to col.getOrElse(9) { "" },
                    "批准文号" to col.getOrElse(15) { "" },
                )
                TableRow(ReceiptParser.HEADER.map { std[it].orEmpty() })
            }
            // 供应商是单据级字段：取药品列中第一个非空值回写 fields，供导出与落盘同步。
            val editedSupplier = drugCols
                .map { it.getOrElse(F_SUPPLIER) { "" }.trim() }
                .firstOrNull { !isBlankValue(it) }
            val newFields = item.fields.toMutableMap()
            if (editedSupplier != null) newFields["供应商"] = editedSupplier

            ItemResult(
                imagePath = item.imagePath,
                imageHash = item.imageHash,
                fields = newFields,
                rows = newRows,
                header = item.header,
                headerSpans = item.headerSpans,
                originalCells = item.originalCells,
                cloudRows = item.cloudRows,
                cloudHeader = item.cloudHeader,
                localDropped = item.localDropped,
                cloudDropped = item.cloudDropped,
                traceCodes = drugCols.map { traceCodesOf(it) },
            )
        }

        val mergedRows = newItems.flatMap { it.rows }
        val mergedFields = mutableMapOf<String, String>()
        newItems.forEach { mergedFields.putAll(it.fields) }

        return record.copy(
            items = newItems,
            rows = mergedRows,
            fields = mergedFields,
        )
    }

    private fun rowToMap(header: List<String>, row: TableRow): Map<String, String> =
        header.mapIndexed { index, name -> name to row.cells.getOrElse(index) { "" } }
            .associate { it }

    private fun isBlankValue(value: String): Boolean = value.isBlank() || value == "无"
}

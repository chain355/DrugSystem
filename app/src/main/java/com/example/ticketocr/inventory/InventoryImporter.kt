package com.example.ticketocr.inventory

import android.content.Context
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.ocr.CompanyDictionary
import com.example.ticketocr.ocr.Normalize
import com.example.ticketocr.ui.result.MatrixSupport
import com.example.ticketocr.util.FirstBatchStore

/**
 * 结果页 / 历史详情页共用的「导入库存」入口：把当前矩阵明细转成库存记录并落库。
 *
 * 结果页与历史详情页必须走同一套逻辑，否则历史页上的按钮会点了没反应（回调缺失）。
 * 返回可直接展示给用户的结论文案，由调用方用弹窗呈现。
 */
object InventoryImporter {

    /** 导入结论：success=false 时 message 说明原因。 */
    data class Outcome(
        val success: Boolean,
        val added: Int,
        val updated: Int,
        val skipped: Int,
        val message: String,
    )

    /** 导入前发现的企业：同一名称可能既是供货商又是生产厂家，合并成一行。 */
    data class PendingCompany(
        val name: String,
        val supplier: Boolean,
        val manufacturer: Boolean,
        val drugNames: List<String>,
    )

    /** 用户在企业确认弹窗里对一家企业的两个开关选择。 */
    data class CompanyDecision(
        val addToDictionary: Boolean,
        val receivedFirstBatch: Boolean,
    )

    /**
     * 收集本次导入会写入库存、但企业字典里还没有的供货商 / 生产厂家。
     * 只统计真正可导入的行（品名有效、数量为正），避免给被跳过的行补字典或待收记录。
     */
    fun pendingCompanies(
        context: Context,
        record: TicketRecord,
        matrix: List<List<MutableList<String>>>,
    ): List<PendingCompany> {
        CompanyDictionary.load(context)
        val found = LinkedHashMap<String, MutablePending>()
        matrix.forEachIndexed { itemIndex, drugs ->
            val fallbackSupplier = record.items.getOrNull(itemIndex)?.fields?.get("供应商").orEmpty()
            drugs.forEach { col ->
                val drugName = col.getOrElse(MatrixSupport.F_NAME) { "" }.trim()
                if (drugName.isBlank() || drugName == "无") return@forEach
                val qty = Normalize.parseNum(col.getOrElse(MatrixSupport.F_QTY) { "" }) ?: 0.0
                if (!qty.isFinite() || qty <= 0.0) return@forEach

                val supplier = cleanCompany(
                    col.getOrElse(MatrixSupport.F_SUPPLIER) { "" }.trim()
                        .ifBlank { fallbackSupplier },
                )
                val herb = MatrixSupport.isHerb(col)
                val manufacturer = if (herb) "" else cleanCompany(
                    col.getOrElse(MatrixSupport.F_ORIGIN) { "" }.trim(),
                )

                if (supplier.isNotBlank() && !CompanyDictionary.contains(supplier)) {
                    found.getOrPut(supplier) { MutablePending(supplier) }
                        .apply {
                            this.supplier = true
                            drugNames.add(drugName)
                        }
                }
                if (manufacturer.isNotBlank() && !CompanyDictionary.contains(manufacturer)) {
                    found.getOrPut(manufacturer) { MutablePending(manufacturer) }
                        .apply {
                            this.manufacturer = true
                            drugNames.add(drugName)
                        }
                }
            }
        }
        return found.values
            .sortedWith(compareByDescending<MutablePending> { it.supplier }.thenBy { it.name })
            .map { PendingCompany(it.name, it.supplier, it.manufacturer, it.drugNames.distinct()) }
    }

    /**
     * 执行用户在确认弹窗里的选择：勾选的企业写入字典；供货商未收到首营资料时，
     * 按当前药品名逐条写入待收清单（药名必须是本次编辑后的名称）。
     */
    fun applyDecisions(
        context: Context,
        companies: List<PendingCompany>,
        decisions: Map<String, CompanyDecision>,
    ): Int {
        var added = 0
        companies.forEach { company ->
            val decision = decisions[company.name] ?: CompanyDecision(
                addToDictionary = true,
                receivedFirstBatch = false,
            )
            if (decision.addToDictionary && CompanyDictionary.add(company.name)) added += 1
            // “首营资料”是独立事实：即使不加入字典，只要用户选了未收到，也应记入待收清单。
            if (company.supplier && !decision.receivedFirstBatch) {
                company.drugNames.forEach { drug ->
                    FirstBatchStore.append(context, drug, company.name)
                }
            }
        }
        return added
    }

    private class MutablePending(val name: String) {
        var supplier = false
        var manufacturer = false
        val drugNames = LinkedHashSet<String>()
    }

    private fun cleanCompany(value: String): String =
        value.trim().let { if (it == "无") "" else it }

    fun import(
        context: Context,
        record: TicketRecord,
        matrix: List<List<MutableList<String>>>,
    ): Outcome {
        val rows = mutableListOf<InventoryRepository.ImportRow>()
        var skipped = 0
        var skippedQty = 0
        matrix.forEachIndexed { itemIndex, drugs ->
            val fallbackSupplier = record.items.getOrNull(itemIndex)?.fields?.get("供应商").orEmpty()
            drugs.forEach { col ->
                val name = col.getOrElse(MatrixSupport.F_NAME) { "" }.trim()
                if (name.isBlank() || name == "无") {
                    skipped += 1
                    return@forEach
                }
                // 数量必须为正的有限数：挡住 OCR 的负号、NaN、无穷大等脏数据，避免负库存入库。
                val qty = Normalize.parseNum(col.getOrElse(MatrixSupport.F_QTY) { "" }) ?: 0.0
                if (!qty.isFinite() || qty <= 0.0) {
                    skippedQty += 1
                    return@forEach
                }
                val supplier = col.getOrElse(MatrixSupport.F_SUPPLIER) { "" }.trim()
                    .ifBlank { fallbackSupplier }
                    .let { if (it == "无") "" else it }
                val herb = MatrixSupport.isHerb(col)
                val traceCodes = if (herb) emptyList() else MatrixSupport.traceCodesOf(col)
                rows += InventoryRepository.ImportRow(
                    name = name,
                    // 规格是进货价的分键：同供货商同厂家不同规格必须分开记价。
                    // 中药饮片无规格时按 kg；有规格（如 10g/15g 装）保留，避免价格互相覆盖。
                    spec = col.getOrElse(MatrixSupport.F_SPEC) { "" }.trim()
                        .let { if (it == "无") "" else it }
                        .ifBlank { if (herb) "kg" else "" },
                    unit = col.getOrElse(MatrixSupport.F_UNIT) { "" }.trim().let { if (it == "无") "" else it },
                    qty = qty,
                    price = Normalize.parseNum(col.getOrElse(MatrixSupport.F_PRICE) { "" }) ?: 0.0,
                    supplier = supplier,
                    // 规则 C：西药关联生产厂家，中药饮片只关联供货商。
                    manufacturer = if (herb) "" else col.getOrElse(MatrixSupport.F_ORIGIN) { "" }.trim()
                        .let { if (it == "无") "" else it },
                    batch = col.getOrElse(14) { "" }.trim().let { if (it == "无") "" else it },
                    expiry = col.getOrElse(MatrixSupport.F_EXPIRY) { "" }.trim(),
                    codes = traceCodes,
                )
            }
        }

        val skippedReasons = buildList {
            if (skipped > 0) add("$skipped 行品名为空")
            if (skippedQty > 0) add("$skippedQty 行数量无效")
        }
        if (rows.isEmpty()) {
            val why = if (skippedReasons.isNotEmpty()) {
                "共有 ${skipped + skippedQty} 行明细，其中 ${skippedReasons.joinToString("，")}"
            } else {
                "当前票据没有任何药品明细"
            }
            return Outcome(false, 0, 0, skipped + skippedQty, "没有可导入的药品明细：$why。\n先补全品名和数量再点「导入库存」。")
        }

        return runCatching { InventoryRepository.import(context, rows) }.fold(
            onSuccess = { stats ->
                runCatching {
                    com.example.ticketocr.prep.PrepRepository.syncWithStock(context, rows.map { it.name })
                }
                val tail = if (skippedReasons.isNotEmpty()) {
                    "\n另有 ${skipped + skippedQty} 行未导入：${skippedReasons.joinToString("，")}。"
                } else ""
                Outcome(
                    success = true,
                    added = stats.added,
                    updated = stats.updated,
                    skipped = skipped + skippedQty,
                    message = "已导入 ${stats.total} 条明细（新增 ${stats.added} · 更新 ${stats.updated}）。" +
                        tail +
                        "\n数据已写入库存管理，回首页点「库存明细」即可核对。",
                )
            },
            onFailure = { e ->
                Outcome(false, 0, 0, skipped + skippedQty, "导入失败：${e.message ?: e.javaClass.simpleName}")
            },
        )
    }
}

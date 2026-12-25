package com.example.ticketocr.cloud

import com.example.ticketocr.data.TableRow
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ocr.FuzzyScore
import com.example.ticketocr.ocr.Normalize
import com.example.ticketocr.ocr.ReceiptParser
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 云端 / 本地两路识别结果的明细行融合：
 * - 同一药品（字典标准名相同，或品名相似度达标）配对，按「交易三列质量分」择优取一侧为整行主值，
 *   另一侧只补空白字段——不再无条件以云端为主（云端 OCR 只有块级坐标，缺少列槽锚点，
 *   数量 / 单价 / 金额串列时经常整组错位，而本地逐词坐标解析往往更准）；
 * - 任一侧独有的明细行，仅在品名可信（字典精确命中）或带有效交易数字时保留；
 * - 最后按品名去重，同药名合并到字段更全的一条。
 */
object RowMerger {

    /** 库外候选名视为同一药品的品名相似度下限。 */
    private const val NAME_SIM = 0.7

    /** 单行金额超过票面总金额时的重罚分：必为串列 / 粘连误识。 */
    private const val OVER_TOTAL_PENALTY = -5.0

    /** 单据级字段合并：本地先打底，云端非空覆盖。 */
    fun mergeFields(cloud: Map<String, String>, local: Map<String, String>): Map<String, String> {
        val merged = mutableMapOf<String, String>()
        local.forEach { (k, v) -> if (v.isNotBlank()) merged[k] = v }
        cloud.forEach { (k, v) -> if (v.isNotBlank()) merged[k] = v }
        return merged
    }

    /**
     * @param totalAmount 票面总金额（本页金额小计 / 总金额合计），用于校验单行金额是否离谱；
     *                    未知时传 null，跳过总额相关的评分项。
     */
    fun mergeRows(
        cloud: List<TableRow>,
        local: List<TableRow>,
        totalAmount: Double? = null,
    ): List<TableRow> {
        val usedLocal = BooleanArray(local.size)
        val result = mutableListOf<TableRow>()

        for (c in cloud) {
            val cName = nameKey(c)
            var best = -1
            var bestSim = 0.0
            local.forEachIndexed { i, l ->
                if (usedLocal[i]) return@forEachIndexed
                val sim = pairSim(cName, nameKey(l))
                if (sim > bestSim) {
                    bestSim = sim
                    best = i
                }
            }
            if (best >= 0 && bestSim >= NAME_SIM) {
                usedLocal[best] = true
                result.add(mergePair(c, local[best], totalAmount))
            } else if (keepUnpaired(c, totalAmount)) {
                result.add(c)
            }
        }
        local.forEachIndexed { i, l ->
            if (!usedLocal[i] && keepUnpaired(l, totalAmount)) result.add(l)
        }
        return dedup(result)
    }

    /** 配对行择优：两侧各自打分，取高分一侧整行做主值（同分本地优先，本地有逐词列槽坐标）。 */
    private fun mergePair(cloud: TableRow, local: TableRow, total: Double?): TableRow {
        val cloudScore = tradeScore(cloud, total)
        val localScore = tradeScore(local, total)
        val localWins = localScore >= cloudScore
        val primary = if (localWins) local else cloud
        val fallback = if (localWins) cloud else local
        val merged = mergeCells(primary.cells, fallback.cells).toMutableList()
        // 主值一侧缺列、从另一侧补来的数值可能凑不成勾稽，按金额为锚修一次。
        fixInconsistentTrade(merged)
        return TableRow(merged)
    }

    /**
     * 单行交易三列质量分：
     *  - 数量 / 单价 / 金额齐全且有值 +3；
     *  - 三列满足 单价×数量≈金额 +3，明显不成立 -2.5；
     *  - 只有金额（数量、单价都缺）视为残行 -1.5；
     *  - 金额超过票面总金额直接判离谱 -5；单行票金额≈总额 +3；
     *  - 数量形态：饮片须 0.5 整数倍、成药须整数，不合规 -2。
     */
    private fun tradeScore(row: TableRow, total: Double?): Double {
        val cells = row.cells
        val name = cells.getOrNull(0).orEmpty().trim()
        val std = DrugDictionary.match(name)
        val herb = std != null && DrugDictionary.isHerb(std)
        val qty = Normalize.parseNum(cells.getOrNull(4))
        val price = Normalize.parseNum(cells.getOrNull(5))
        val amount = Normalize.parseNum(cells.getOrNull(6))
        val hasQty = qty != null && qty > 0
        val hasPrice = price != null && price > 0
        val hasAmount = amount != null && amount > 0

        var score = 0.0
        if (hasQty) score += 1.0
        if (hasPrice) score += 1.0
        if (hasAmount) score += 1.0
        if (hasQty && hasPrice && hasAmount) {
            val err = abs(qty!! * price!! - amount!!)
            score += if (err <= max(0.02, amount!! * 0.02)) 3.0 else -2.5
        } else if (!hasQty && !hasPrice) {
            score -= 1.5
        }
        if (hasAmount && total != null && total > 0) {
            score += when {
                amount!! > total * 1.02 -> OVER_TOTAL_PENALTY
                abs(amount - total) <= max(0.05, total * 0.01) -> 3.0
                else -> 0.5
            }
        }
        if (hasQty) {
            val plausible = if (herb) {
                abs(qty!! * 2 - (qty!! * 2).roundToInt()) <= 0.01
            } else {
                abs(qty!! - qty!!.roundToInt()) <= 0.01
            }
            score += if (plausible) 0.8 else -2.0
        }
        return score
    }

    /** 三列齐全却不满足勾稽（多为跨侧补列造成）：以金额为锚反推数量，反推不合规则按 数量×单价 回算金额。 */
    private fun fixInconsistentTrade(cells: MutableList<String>) {
        val qty = Normalize.parseNum(cells.getOrNull(4))
        val price = Normalize.parseNum(cells.getOrNull(5))
        val amount = Normalize.parseNum(cells.getOrNull(6))
        if (qty == null || price == null || amount == null) return
        if (qty <= 0 || price <= 0 || amount <= 0) return
        if (abs(qty * price - amount) <= max(0.02, amount * 0.02)) return
        val name = cells.getOrNull(0).orEmpty().trim()
        val herb = DrugDictionary.match(name)?.let { DrugDictionary.isHerb(it) } == true
        val impliedQty = amount / price
        val plausible = if (herb) {
            abs(impliedQty * 2 - (impliedQty * 2).roundToInt()) <= 0.01
        } else {
            abs(impliedQty - impliedQty.roundToInt()) <= 0.01
        }
        if (plausible && impliedQty > 0 && impliedQty <= 100) {
            cells[4] = Normalize.formatNum(impliedQty)
        } else {
            cells[6] = Normalize.formatNum(qty * price)
        }
    }

    /**
     * 单侧独有行是否保留：
     *  - 品名须命中内置药品字典；只有模糊命中（如“购货”→大黄）的行必须有真实交易数字；
     *  - 金额若明显超过票面总金额，必为串列误识（如把 0.5kg×… 读成 680 元），直接丢弃。
     */
    private fun keepUnpaired(row: TableRow, total: Double?): Boolean {
        val raw = row.cells.firstOrNull().orEmpty().trim()
        if (raw.isBlank()) return false
        val detail = DrugDictionary.matchDetail(raw) ?: return false
        val amount = Normalize.parseNum(row.cells.getOrNull(6))
        val price = Normalize.parseNum(row.cells.getOrNull(5))
        val qty = Normalize.parseNum(row.cells.getOrNull(4))
        val hasTrade = (amount != null && amount > 0) || (price != null && price > 0) || (qty != null && qty > 0)
        if (!detail.exact && !hasTrade) return false
        if (total != null && total > 0 && amount != null && amount > total * 1.02) return false
        return true
    }

    /** 品名归一键：命中字典取标准名，否则保留原文。 */
    private fun nameKey(row: TableRow): String {
        val raw = row.cells.firstOrNull().orEmpty().trim()
        return DrugDictionary.match(raw) ?: raw
    }

    private fun pairSim(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0
        return FuzzyScore.charSimilarity(a, b)
    }

    private fun mergeCells(primary: List<String>, fallback: List<String>): List<String> {
        val size = ReceiptParser.HEADER.size
        return (0 until size).map { idx ->
            primary.getOrElse(idx) { "" }.ifBlank { fallback.getOrElse(idx) { "" } }
        }
    }

    private fun dedup(rows: List<TableRow>): List<TableRow> {
        val kept = mutableListOf<TableRow>()
        for (row in rows) {
            val key = nameKey(row)
            val existing = kept.indexOfFirst { nameKey(it) == key }
            if (existing < 0) {
                kept.add(row)
            } else {
                kept[existing] = TableRow(mergeCells(kept[existing].cells, row.cells))
            }
        }
        return kept
    }
}
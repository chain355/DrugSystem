package com.example.ticketocr.ocr

import com.example.ticketocr.data.TableRow

/**
 * 将解析结果渲染为 Markdown：
 *  - 开票公司信息（标注为「供应商」）+ 单据附属键值；
 *  - 药品明细表。
 * 不渲染 OCR 原始长文本。
 */
object MarkdownBuilder {

    /** 供应商区块展示的附属单据字段（按此顺序）。 */
    private val META_FIELDS = listOf("单据编号", "开票日期", "购货单位", "销售员", "联系电话", "仓库", "总金额")

    fun build(receipt: ParsedReceipt, photoCount: Int): String {
        val sb = StringBuilder()

        // 开票公司 / 单据信息
        sb.appendLine("## 供应商")
        sb.appendLine()
        val supplier = receipt.fields["供应商"].orEmpty()
        val meta = META_FIELDS.mapNotNull { key ->
            receipt.fields[key]?.takeIf { it.isNotBlank() }?.let { key to it }
        }
        if (supplier.isBlank() && meta.isEmpty()) {
            sb.appendLine("| 字段 | 内容 |")
            sb.appendLine("| --- | --- |")
            sb.appendLine("| 供应商 | 无 |")
        } else {
            sb.appendLine("| 字段 | 内容 |")
            sb.appendLine("| --- | --- |")
            if (supplier.isNotBlank()) sb.appendLine("| 供应商 | ${escape(supplier)} |")
            meta.forEach { (k, v) -> sb.appendLine("| ${escape(k)} | ${escape(v)} |") }
        }
        sb.appendLine()

        // 药品明细：整行字段均为空 / “无”的伪行不渲染。
        sb.appendLine("## 药品明细")
        sb.appendLine()
        val validRows = receipt.rows.filter { row ->
            row.cells.any { it.isNotBlank() && it != "无" }
        }
        if (receipt.header.isEmpty() || validRows.isEmpty()) {
            sb.appendLine("> 未识别到结构化药品明细。")
        } else {
            sb.appendLine(receipt.header.joinToString(" | ", prefix = "| ", postfix = " |") { escape(it) })
            sb.appendLine(receipt.header.joinToString(" | ", prefix = "| ", postfix = " |") { "---" })
            validRows.forEach { row ->
                sb.appendLine(row.cells.joinToString(" | ", prefix = "| ", postfix = " |") { escape(it) })
            }
        }
        sb.appendLine()
        sb.appendLine("> 照片 $photoCount 张 · 明细 ${receipt.rows.size} 条")
        return sb.toString()
    }

    private fun escape(text: String): String =
        text.replace("|", "\\|").replace("\n", " ").trim()

    /** 多图表格：每图一表分段渲染，表间不合并行。 */
    fun buildTables(tables: List<Pair<List<String>, List<TableRow>>>, photoCount: Int): String {
        if (tables.isEmpty()) return "> 未识别到表格内容。"
        val sb = StringBuilder()
        tables.forEachIndexed { index, (header, rows) ->
            sb.appendLine("## 表 ${index + 1}")
            sb.appendLine()
            sb.appendLine(renderTable(header, rows))
            sb.appendLine()
        }
        sb.appendLine("> 照片 $photoCount 张 · ${tables.size} 张表 · 共 ${tables.sumOf { it.second.size }} 行")
        return sb.toString()
    }

    /** 普通表格模式：原样渲染提取出的表格，不附加供应商 / 药品明细区块。 */
    fun buildTable(header: List<String>, rows: List<TableRow>, photoCount: Int): String {
        val sb = StringBuilder()
        val columns = header.size.coerceAtLeast(rows.maxOfOrNull { it.cells.size } ?: 0)
        if (columns == 0) {
            sb.appendLine("> 未识别到表格内容。")
            return sb.toString()
        }
        sb.appendLine(renderTable(header, rows))
        sb.appendLine()
        sb.appendLine("> 照片 $photoCount 张 · 表格 ${rows.size} 行")
        return sb.toString()
    }

    private fun renderTable(header: List<String>, rows: List<TableRow>): String {
        val sb = StringBuilder()
        val columns = header.size.coerceAtLeast(rows.maxOfOrNull { it.cells.size } ?: 0)
        val head = header.padTo(columns)
        sb.appendLine(head.joinToString(" | ", prefix = "| ", postfix = " |") { escape(it) })
        sb.appendLine(head.joinToString(" | ", prefix = "| ", postfix = " |") { "---" })
        rows.forEach { row ->
            val cells = row.cells.padTo(columns)
            sb.appendLine(cells.joinToString(" | ", prefix = "| ", postfix = " |") { escape(it) })
        }
        return sb.toString()
    }

    private fun List<String>.padTo(size: Int): List<String> =
        if (this.size >= size) this else this + List(size - this.size) { "" }
}

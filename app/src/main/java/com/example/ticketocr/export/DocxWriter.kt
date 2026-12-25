package com.example.ticketocr.export

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 最小化 DOCX（WordprocessingML 2007）写出器，不依赖 Apache POI。
 *
 * 以用户提供的 Word 模板为包基底：除 `word/document.xml` 外的样式、字体表、主题、
 * 编号、页面设置等部件全部原样复制，不改动模板的表格属性与文字格式；仅按识别出的
 * 行列数量调整表格并填入数据。多个表格之间插入两个空段落作为间隔。
 */
object DocxWriter {

    /** 一个待导出的表格：表头 + 数据行。 */
    data class DocTable(
        val header: List<String>,
        val rows: List<List<String>>,
        val headerSpans: List<Int> = emptyList(),
        val rowSpans: List<List<Int>> = emptyList(),
    )

    private const val TEMPLATE_DOCUMENT = "word/document.xml"
    private const val STYLES_XML = "word/styles.xml"
    /** 表头居中段落样式 id：挂样式后跨文档 / 跨位置粘贴时居中比纯内联 jc 保留率更高。 */
    private const val HEADER_PSTYLE = "TblHeaderCenter"
    // A4 页宽 11906，左右页边距各 1800，正文可用宽 8306 dxa；表格撑满正文区。
    private const val TABLE_TOTAL_WIDTH = 8306
    private const val BORDER_COLOR = "6b91e2"
    private const val HEADER_FILL = "dae6ff"

    fun write(template: InputStream, output: File, tables: List<DocTable>) {
        val documentXml = buildDocument(tables)
        FileOutputStream(output).use { out ->
            ZipOutputStream(out).use { zip ->
                // 先原样复制模板内除正文文档外的全部部件；样式表注入表头居中段落样式。
                ZipInputStream(template).use { zin ->
                    var entry: ZipEntry? = zin.nextEntry
                    while (entry != null) {
                        if (entry.name != TEMPLATE_DOCUMENT) {
                            zip.putNextEntry(ZipEntry(entry.name))
                            if (entry.name == STYLES_XML) {
                                val original = zin.readBytes().toString(Charsets.UTF_8)
                                zip.write(injectHeaderStyle(original).toByteArray(Charsets.UTF_8))
                            } else {
                                zin.copyTo(zip)
                            }
                            zip.closeEntry()
                        }
                        entry = zin.nextEntry
                    }
                }
                // 写入按模板样式重建的正文文档。
                zip.putNextEntry(ZipEntry(TEMPLATE_DOCUMENT))
                zip.write(documentXml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    /** 向样式表注入表头居中段落样式；已存在或样式表缺失时原样返回。 */
    private fun injectHeaderStyle(xml: String): String {
        if (xml.contains(HEADER_PSTYLE) || !xml.contains("</w:styles>")) return xml
        val style = """
            <w:style w:type="paragraph" w:styleId="$HEADER_PSTYLE"><w:name w:val="表格表头居中"/><w:basedOn w:val="style0"/><w:qFormat/><w:pPr><w:keepNext/><w:ind w:firstLine="0"/><w:jc w:val="center"/></w:pPr></w:style>
        """.trimIndent()
        return xml.replace("</w:styles>", style + "</w:styles>")
    }

    private fun buildDocument(tables: List<DocTable>): String {
        val body = StringBuilder()
        tables.forEachIndexed { index, table ->
            if (index > 0) {
                // 表格之间两个换行符间隔：插入两个空段落。
                body.appendLine(emptyParagraph())
                body.appendLine(emptyParagraph())
            }
            body.append(buildTable(table))
        }
        body.appendLine(sectPr())

        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
<w:body>
$body</w:body>
</w:document>"""
    }

    private fun buildTable(table: DocTable): String {
        val columns = table.header.size.coerceAtLeast(
            table.rows.maxOfOrNull { it.size } ?: 0,
        ).coerceAtLeast(1)
        val widths = columnWidths(table)

        val sb = StringBuilder()
        sb.appendLine("<w:tbl>")
        sb.appendLine(tblPr())
        sb.appendLine(grid(widths))

        // 表头行（套用模板表头单元格样式：浅蓝底、居中）。
        sb.appendLine("<w:tr>")
        sb.appendLine(headerRowPr())
        appendRowCells(sb, table.header.padTo(columns), table.headerSpans, widths, columns, header = true)
        sb.appendLine("</w:tr>")

        // 数据行（套用模板数据单元格样式：白底、左对齐）。
        table.rows.forEachIndexed { ri, row ->
            sb.appendLine("<w:tr>")
            sb.appendLine(dataRowPr())
            appendRowCells(sb, row.padTo(columns), table.rowSpans.getOrNull(ri).orEmpty(), widths, columns, header = false)
            sb.appendLine("</w:tr>")
        }
        sb.appendLine("</w:tbl>")
        return sb.toString()
    }

    private fun tblPr(): String = """
        <w:tblPr>
          <w:tblW w:w="$TABLE_TOTAL_WIDTH" w:type="dxa"/>
          <w:jc w:val="center"/>
          <w:tblLayout w:type="fixed"/>
          <w:tblCellMar>
            <w:top w:w="0" w:type="dxa"/>
            <w:left w:w="108" w:type="dxa"/>
            <w:bottom w:w="0" w:type="dxa"/>
            <w:right w:w="108" w:type="dxa"/>
          </w:tblCellMar>
        </w:tblPr>""".trimIndent()

    private fun grid(widths: List<Int>): String =
        "<w:tblGrid>" + widths.joinToString("") { "<w:gridCol w:w=\"$it\"/>" } + "</w:tblGrid>"

    private fun headerRowPr(): String =
        "<w:trPr><w:cantSplit w:val=\"false\"/><w:tblHeader/></w:trPr>"

    private fun dataRowPr(): String =
        "<w:trPr><w:cantSplit w:val=\"false\"/><w:tblHeader w:val=\"false\"/></w:trPr>"

    /** 按 colspan 写出一行单元格：被合并占用的列跳过，起始单元格写 gridSpan 与合并后的列宽。 */
    private fun appendRowCells(
        sb: StringBuilder,
        cells: List<String>,
        spans: List<Int>,
        widths: List<Int>,
        columns: Int,
        header: Boolean,
    ) {
        var col = 0
        while (col < columns) {
            val raw = spans.getOrNull(col)
            if (raw != null && raw <= 0) { col++; continue }
            val span = (raw ?: 1).coerceAtLeast(1).coerceAtMost(columns - col)
            val width = (col until col + span).sumOf { widths[it] }
            val text = cells.getOrElse(col) { "" }
            sb.appendLine(if (header) headerCell(width, text, span) else dataCell(width, text, span))
            col += span
        }
    }

    private fun headerCell(width: Int, text: String, span: Int = 1): String = cell(
        width = width,
        fill = HEADER_FILL,
        align = "center",
        text = text,
        color = "auto",
        pStyle = HEADER_PSTYLE,
        gridSpan = span,
    )

    private fun dataCell(width: Int, text: String, span: Int = 1): String = cell(
        width = width,
        fill = "auto",
        align = "left",
        text = text,
        color = "000000",
        gridSpan = span,
    )

    private fun cell(
        width: Int,
        fill: String,
        align: String,
        text: String,
        color: String,
        pStyle: String? = null,
        gridSpan: Int = 1,
    ): String = """
        <w:tc>
          <w:tcPr>
            <w:tcW w:w="$width" w:type="dxa"/>
            ${if (gridSpan > 1) "<w:gridSpan w:val=\"$gridSpan\"/>" else ""}
            <w:tcBorders>
              <w:top w:val="single" w:sz="4" w:space="0" w:color="$BORDER_COLOR"/>
              <w:left w:val="single" w:sz="4" w:space="0" w:color="$BORDER_COLOR"/>
              <w:bottom w:val="single" w:sz="4" w:space="0" w:color="$BORDER_COLOR"/>
              <w:right w:val="single" w:sz="4" w:space="0" w:color="$BORDER_COLOR"/>
            </w:tcBorders>
            <w:shd w:val="clear" w:color="ffffff" w:fill="$fill"/>
            <w:tcMar>
              <w:top w:w="0" w:type="dxa"/>
              <w:left w:w="108" w:type="dxa"/>
              <w:bottom w:w="0" w:type="dxa"/>
              <w:right w:w="108" w:type="dxa"/>
            </w:tcMar>
            <w:vAlign w:val="center"/>
          </w:tcPr>
          <w:p>
            <w:pPr>
              ${if (pStyle != null) "<w:pStyle w:val=\"$pStyle\"/>" else ""}
              <w:adjustRightInd/>
              <w:snapToGrid/>
              <w:spacing w:lineRule="exact" w:line="300"/>
              <w:ind w:firstLine="0"/>
              <w:jc w:val="$align"/>
              <w:rPr/>
            </w:pPr>
            <w:r>
              <w:rPr>
                <w:rFonts w:ascii="OPPO Sans" w:cs="OPPO Sans" w:eastAsia="OPPO Sans" w:hAnsi="微软雅黑" w:hint="default"/>
                <w:b w:val="false"/>
                <w:bCs w:val="false"/>
                <w:i w:val="false"/>
                <w:iCs w:val="false"/>
                <w:color w:val="$color"/>
                <w:kern w:val="2"/>
                <w:sz w:val="24"/>
                <w:szCs w:val="24"/>
                <w:highlight w:val="none"/>
                <w:vertAlign w:val="baseline"/>
                <w:em w:val="none"/>
                <w:lang w:eastAsia="zh-CN"/>
              </w:rPr>
              ${text.split("\n").joinToString("<w:br/>") { "<w:t xml:space=\"preserve\">${escapeXml(it)}</w:t>" }}
            </w:r>
          </w:p>
        </w:tc>""".trimIndent()

    private fun emptyParagraph(): String =
        "<w:p><w:pPr><w:spacing w:lineRule=\"auto\" w:line=\"240\"/></w:pPr></w:p>"

    private fun sectPr(): String = """
        <w:sectPr>
          <w:pgSz w:w="11906" w:h="16838" w:orient="portrait"/>
          <w:pgMar w:top="1440" w:right="1800" w:bottom="1440" w:left="1800" w:header="851" w:footer="992" w:gutter="0"/>
          <w:cols w:space="425"/>
          <w:docGrid w:type="lines" w:linePitch="312"/>
        </w:sectPr>""".trimIndent()

    /** 各列先给统一下限，剩余宽度按列内文本长度权重分配；长句在单元格内换行，权重封顶避免撑爆。 */
    private fun columnWidths(table: DocTable): List<Int> {
        val columns = table.header.size.coerceAtLeast(
            table.rows.maxOfOrNull { it.size } ?: 0,
        ).coerceAtLeast(1)
        val weights = DoubleArray(columns)
        for (col in 0 until columns) {
            var w = 2.0
            val cells = buildList {
                add(table.header.getOrElse(col) { "" })
                table.rows.forEach { add(it.getOrElse(col) { "" }) }
            }
            cells.forEach { text -> w = maxOf(w, cellWeight(text)) }
            weights[col] = w
        }
        val minW = 760
        val remain = TABLE_TOTAL_WIDTH - minW * columns
        val weightSum = weights.sum()
        val out = MutableList(columns) { col ->
            minW + if (remain > 0) (remain * weights[col] / weightSum).toInt() else 0
        }
        val diff = TABLE_TOTAL_WIDTH - out.sum()
        if (diff != 0) {
            val maxCol = weights.indices.maxByOrNull { weights[it] } ?: 0
            out[maxCol] += diff
        }
        return out
    }

    /** 单元格显示权重：全角字符计 1，ASCII 计 0.55；按最长一行，封顶 12、下限 2。 */
    private fun cellWeight(text: String): Double {
        if (text.isBlank()) return 2.0
        val line = text.split('\n').maxByOrNull { it.length } ?: text
        var width = 0.0
        line.forEach { ch -> width += if (ch.code > 0x2E7F) 1.0 else 0.55 }
        return width.coerceIn(2.0, 12.0)
    }

    private fun List<String>.padTo(size: Int): List<String> =
        if (this.size >= size) this else this + List(size - this.size) { "" }

    private fun escapeXml(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")
}

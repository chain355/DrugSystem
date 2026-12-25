package com.example.ticketocr.export

import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 出库导入模板 xlsx 写入器：以 assets 内的出库模板为底，保留表头样式、列宽、批注，
 * 仅替换工作表数据区，按「单据号 / 单据时间 / 追溯码」三列写入。
 */
object OutboundXlsxWriter {

    data class Row(
        val docNo: String,
        val docTime: String,
        val codes: String,
    )

    private const val SHEET_ENTRY = "xl/worksheets/sheet1.xml"

    fun write(template: InputStream, output: File, rows: List<Row>) {
        // 读取模板全部部件，跳过将被重写的工作表。
        val parts = LinkedHashMap<String, ByteArray>()
        template.use { input ->
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name != SHEET_ENTRY) {
                        parts[entry.name] = zip.readBytes()
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        parts[SHEET_ENTRY] = buildSheet(rows).toByteArray(Charsets.UTF_8)

        ZipOutputStream(output.outputStream()).use { zip ->
            parts.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private fun buildSheet(rows: List<Row>): String {
        val total = rows.size + 1
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.appendLine(
            """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" """ +
                """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""",
        )
        sb.appendLine("<dimension ref=\"A1:C$total\"/>")
        sb.appendLine(
            """<sheetFormatPr baseColWidth="10" defaultColWidth="8.83203125" defaultRowHeight="15"/>""",
        )
        sb.appendLine(
            """<cols><col min="1" max="1" width="17.5" customWidth="1"/>""" +
                """<col min="2" max="2" width="57.33203125" customWidth="1"/>""" +
                """<col min="3" max="3" width="82" customWidth="1"/></cols>""",
        )
        sb.appendLine("<sheetData>")
        // 表头沿用模板共享字符串 0/1/2 与样式 s="1"。
        sb.appendLine(
            """<row r="1" spans="1:3">""" +
                """<c r="A1" s="1" t="s"><v>0</v></c>""" +
                """<c r="B1" s="1" t="s"><v>1</v></c>""" +
                """<c r="C1" s="1" t="s"><v>2</v></c>""" +
                """</row>""",
        )
        rows.forEachIndexed { index, row ->
            val rowNum = index + 2
            sb.appendLine("<row r=\"$rowNum\" spans=\"1:3\">")
            sb.appendLine(
                """<c r="A$rowNum" s="2" t="inlineStr"><is><t xml:space="preserve">""" +
                    escapeXml(row.docNo) + "</t></is></c>",
            )
            sb.appendLine(
                """<c r="B$rowNum" s="2" t="inlineStr"><is><t xml:space="preserve">""" +
                    escapeXml(row.docTime) + "</t></is></c>",
            )
            sb.appendLine(
                """<c r="C$rowNum" s="2" t="inlineStr"><is><t xml:space="preserve">""" +
                    escapeXml(row.codes) + "</t></is></c>",
            )
            sb.appendLine("</row>")
        }
        sb.appendLine("</sheetData>")
        sb.appendLine(
            """<pageMargins left="0.7" right="0.7" top="0.75" bottom="0.75" header="0.3" footer="0.3"/>""",
        )
        sb.appendLine("</worksheet>")
        return sb.toString()
    }

    private fun escapeXml(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")
}

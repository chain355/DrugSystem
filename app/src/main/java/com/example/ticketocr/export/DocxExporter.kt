package com.example.ticketocr.export

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.ticketocr.data.TicketRecord
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 普通表格图导出：按内置 Word 模板生成 .docx，多图时每图一个表格，表间两个空段落间隔。
 * 文件生成在应用私有缓存目录，再通过系统分享菜单交给用户选择打开应用。
 */
class DocxExporter(private val context: Context) {

    sealed interface Result {
        data class Success(val file: File) : Result
        data class Failure(val message: String) : Result
    }

    fun export(record: TicketRecord): Result = exportRecords(listOf(record))

    /** 多选批量导出：多条记录的分表按顺序拼进同一个 Word 文档。 */
    fun exportRecords(records: List<TicketRecord>): Result {
        if (records.isEmpty()) return Result.Failure("暂无可导出的记录")
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        val file = File(dir, "表格信息_$stamp.docx")

        return runCatching {
            val tables = records.flatMap { buildTables(it) }
            context.assets.open(TEMPLATE_ASSET).use { template ->
                DocxWriter.write(template, file, tables)
            }
            Result.Success(file)
        }.getOrElse { Result.Failure(it.message ?: "导出失败") }
    }

    /** 构造系统分享 Intent（调用方用 chooser 拉起）。 */
    fun shareIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = MIME_DOCX
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun buildTables(record: TicketRecord): List<DocxWriter.DocTable> {
        val header = record.header
        // 兼容旧记录：items 为空时回退合并视图为单表。
        if (record.items.isEmpty()) {
            return listOf(DocxWriter.DocTable(header, record.rows.map { it.cells }))
        }
        return record.items.map { item ->
            val itemHeader = item.header.ifEmpty { header }
            DocxWriter.DocTable(
                header = itemHeader,
                rows = item.rows.map { it.cells },
                headerSpans = item.headerSpans,
                rowSpans = item.rows.map { it.colspans },
            )
        }
    }

    companion object {
        private const val TEMPLATE_ASSET = "table_template.docx"
        const val MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    }
}

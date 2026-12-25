package com.example.ticketocr.export

import android.content.Context
import com.example.ticketocr.data.TableRow
import com.example.ticketocr.data.TicketRecord
import com.example.ticketocr.ocr.TemplateModel
import com.example.ticketocr.util.PermissionUtil
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把票据明细按纯文本（txt）导出到公共目录 `000/Cache/入库单/`。
 *
 * 每个药品占一行；仅导出明细卡片实际展示的字段（见 [EXPORT_FIELDS]），按展示顺序以「★」隔开；
 * OCR 未识别到的字段统一填“无”。不再生成 Excel，也不走系统分享面板。
 */
class TicketTxtExporter(private val context: Context) {

    sealed interface Result {
        data class Success(val file: File) : Result
        data class Failure(val message: String) : Result
    }

    fun export(record: TicketRecord): Result = exportRecords(listOf(record))

    /** 多选批量导出：多条票据的明细依次追加到同一个 txt。 */
    fun exportRecords(records: List<TicketRecord>): Result {
        if (records.isEmpty()) return Result.Failure("暂无可导出的记录")
        if (!PermissionUtil.hasAllFilesAccess()) return Result.Failure("尚未授予文件访问权限")

        return runCatching {
            val targetDir = File(EnvironmentDir, TARGET_DIR).apply { mkdirs() }
            if (!targetDir.isDirectory) return Result.Failure("无法创建目录：${targetDir.absolutePath}")

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val file = File(targetDir, "入库单_$stamp.txt")

            val lines = mutableListOf<String>()

            fun append(header: List<String>, fields: Map<String, String>, row: TableRow) {
                lines.add(buildLine(rowToMap(header, row), fields))
            }

            records.forEach { record ->
                record.items.forEach { item ->
                    item.rows.forEach { append(item.header.ifEmpty { record.header }, item.fields, it) }
                }
                // 兼容旧记录：items 为空时回退合并视图。
                if (record.items.isEmpty()) record.rows.forEach { append(record.header, record.fields, it) }
            }

            file.writeText(lines.joinToString("\n"), Charsets.UTF_8)
            Result.Success(file)
        }.getOrElse { Result.Failure(it.message ?: "导出失败") }
    }

    private fun rowToMap(header: List<String>, row: TableRow): Map<String, String> =
        header.mapIndexed { index, name -> name to row.cells.getOrElse(index) { "" } }
            .associate { it }

    private fun buildLine(
        map: Map<String, String>,
        fields: Map<String, String>,
    ): String = EXPORT_FIELDS.joinToString(SEPARATOR) { column ->
        TemplateModel.valueFor(column, map, fields).ifBlank { NONE }
    }

    companion object {
        private const val NONE = "无"
        private const val SEPARATOR = "★"
        private const val TARGET_DIR = "000/Cache/入库单"

        /** 明细卡片展示字段（顺序与表单一致；规格 / 购入单位 / 批号等仅解析不展示）。 */
        private val EXPORT_FIELDS = listOf(
            "药品名称", "数量", "单价", "总价",
            "失效日期", "批准文号", "产地", "供应商",
        )

        private val EnvironmentDir: File
            get() = android.os.Environment.getExternalStorageDirectory()
    }
}

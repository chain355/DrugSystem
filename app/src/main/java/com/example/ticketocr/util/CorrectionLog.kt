package com.example.ticketocr.util

import android.content.Context
import com.example.ticketocr.data.TicketRecord
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 用户手动修正前后留痕：保存编辑时对比首次识别快照（[com.example.ticketocr.data.ItemResult.originalCells]）
 * 与最终落库值，把发生改动的单元格追加写入 `corrections.log`，随日志导出回传，用于归因规则 / 词典偏差。
 *
 * 与 [OcrDebugLog] 的管线诊断不同，本日志只记录「识别原值 → 人工修正值」的对照；每条直接追加落盘，
 * 不依赖进程退出前的 flush，避免进程被杀导致留痕丢失。
 */
object CorrectionLog {

    private const val FILE_NAME = "corrections.log"
    private val lock = Any()
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    /** 记录单格修正对照。 */
    fun record(
        context: Context,
        recordId: String,
        imageHash: String,
        rowIndex: Int,
        field: String,
        oldVal: String,
        newVal: String,
    ) {
        if (oldVal == newVal) return
        val line = buildString {
            append(stamp.format(Date()))
            append(" [correction] record=").append(recordId)
            append(" hash=").append(imageHash)
            append(" row=").append(rowIndex + 1)
            append(" field=").append(field)
            append(" old=\"").append(escape(oldVal)).append('"')
            append(" new=\"").append(escape(newVal)).append('"')
        }
        synchronized(lock) {
            runCatching {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                File(dir, FILE_NAME).appendText(line + "\n", Charsets.UTF_8)
            }
        }
    }

    /**
     * 对比识别快照记录 [original] 与编辑后记录 [edited]，逐格上报发生改动的单元格。
     * 旧记录无原始快照（originalCells 为空）时跳过，避免把上一轮已修正值误当原值。
     */
    fun reportEdits(context: Context, original: TicketRecord, edited: TicketRecord) {
        original.items.forEachIndexed { itemIndex, origItem ->
            val origCells = origItem.originalCells
            if (origCells.isEmpty()) return@forEachIndexed
            val newItem = edited.items.getOrElse(itemIndex) { return@forEachIndexed }
            val header = origItem.header.ifEmpty { edited.header }
            origCells.forEachIndexed { rowIndex, oldRow ->
                val newRow = newItem.rows.getOrElse(rowIndex) { return@forEachIndexed }.cells
                val colCount = maxOf(oldRow.size, newRow.size)
                repeat(colCount) { col ->
                    val oldVal = oldRow.getOrElse(col) { "" }
                    val newVal = newRow.getOrElse(col) { "" }
                    if (oldVal != newVal) {
                        val field = header.getOrElse(col) { "col$col" }
                        record(
                            context = context,
                            recordId = original.id,
                            imageHash = origItem.imageHash,
                            rowIndex = rowIndex,
                            field = field,
                            oldVal = oldVal,
                            newVal = newVal,
                        )
                    }
                }
            }
        }
    }

    /** 读取磁盘留痕日志；无则返回 null。 */
    fun read(context: Context): String? {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(dir, FILE_NAME)
        return if (file.exists() && file.length() > 0) file.readText() else null
    }

    /** 清空留痕日志。 */
    fun clear(context: Context) {
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            File(dir, FILE_NAME).delete()
        }
    }

    private fun escape(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}

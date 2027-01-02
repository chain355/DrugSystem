package com.example.ticketocr.scan

import android.content.Context
import com.example.ticketocr.data.ScanSession
import com.example.ticketocr.export.OutboundXlsxWriter
import com.example.ticketocr.util.PermissionUtil
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * 追溯码合集导出：纯文本（txt）与出库模板 Excel（xlsx）。
 *
 * 表格 xlsx 直接写入公共目录 `000/待处理/追溯码出库单/`，不再拉起系统分享面板选择应用打开。
 */
class ScanExporter(private val context: Context) {

    sealed interface Result {
        data class Success(val file: File) : Result
        data class Failure(val message: String) : Result
    }

    /** 导出为 txt；[separator] 为码之间的分隔符（默认换行）。 */
    fun exportTxt(session: ScanSession, separator: String = "\n"): Result {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        val file = File(dir, "追溯码_$stamp.txt")
        return runCatching {
            file.writeText(session.codes.joinToString(separator) { it.value }, Charsets.UTF_8)
            Result.Success(file)
        }.getOrElse { Result.Failure(it.message ?: "导出失败") }
    }

    /** 导出为 xlsx：一列序号、一列追溯码。 */
    fun exportXlsx(session: ScanSession): Result = exportSessions(listOf(session))

    /**
     * 多选批量导出：按出库导入模板生成，一行一个合集（单据），多码在追溯码列用中文逗号隔开；直接落公共目录。
     * [filePrefix] 用于销毁等场景，直接拼在「追溯码_」前作为文件名前缀，模板与内容不变。
     */
    fun exportSessions(sessions: List<ScanSession>, filePrefix: String = ""): Result {
        if (sessions.isEmpty()) return Result.Failure("暂无可导出的记录")
        if (!PermissionUtil.hasAllFilesAccess()) return Result.Failure("尚未授予文件访问权限")

        return runCatching {
            val targetDir = File(android.os.Environment.getExternalStorageDirectory(), TARGET_DIR)
                .apply { mkdirs() }
            if (!targetDir.isDirectory) return Result.Failure("无法创建目录：${targetDir.absolutePath}")

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val file = File(targetDir, "${filePrefix}追溯码_$stamp.xlsx")

            val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            val usedDocNos = mutableSetOf<String>()
            val rows = sessions.map { session ->
                val t = if (session.startedAt > 0) session.startedAt else System.currentTimeMillis()
                val codes = session.codes.map { it.value.trim() }.filter { it.isNotEmpty() }
                OutboundXlsxWriter.Row(
                    docNo = buildDocNo(t, usedDocNos),
                    docTime = timeFormat.format(Date(t)),
                    codes = codes.joinToString("，"),
                )
            }
            context.assets.open(TEMPLATE_ASSET).use { template ->
                OutboundXlsxWriter.write(template, file, rows)
            }
            // 导出成功的追溯码记入台账，后续每日自动导出 / 销售补导不再重复导出。
            markExported(
                context,
                sessions.flatMap { session -> session.codes.map { it.value.trim() } }
                    .filter { it.isNotEmpty() },
            )
            Result.Success(file)
        }.getOrElse { Result.Failure(it.message ?: "导出失败") }
    }

    /** 生成 17 位单据号：yyyyMMddHHmmss + 3 位毫秒；时间戳缺失时毫秒段随机，重复则顺延。 */
    private fun buildDocNo(timestamp: Long, used: MutableSet<String>): String {
        val base = if (timestamp > 0) timestamp else System.currentTimeMillis()
        val secondPart = SimpleDateFormat("yyyyMMddHHmmss", Locale.getDefault()).format(Date(base))
        var ms = if (timestamp > 0) (base % 1000).toInt() else Random.nextInt(0, 1000)
        var no = "$secondPart${ms.toString().padStart(3, '0')}"
        while (no in used) {
            ms = (ms + 1) % 1000
            no = "$secondPart${ms.toString().padStart(3, '0')}"
        }
        used.add(no)
        return no
    }

    companion object {
        private const val TEMPLATE_ASSET = "outbound_template.xlsx"
        private const val TARGET_DIR = "000/待处理/追溯码出库单"
        private const val PREF = "scan_daily_export"
        private const val KEY_EXPORTED_CODES = "exported_codes"

        /** 已导出过的追溯码集合（跨手动导出 / 每日自动导出 / 销售补导共享）。 */
        fun exportedCodes(context: Context): Set<String> =
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getStringSet(KEY_EXPORTED_CODES, emptySet())
                ?.toSet()
                .orEmpty()

        fun markExported(context: Context, codes: Collection<String>) {
            val cleaned = codes.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return
            val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val merged = pref.getStringSet(KEY_EXPORTED_CODES, emptySet())
                ?.toMutableSet() ?: mutableSetOf()
            if (merged.addAll(cleaned)) {
                pref.edit().putStringSet(KEY_EXPORTED_CODES, merged).apply()
            }
        }
    }
}

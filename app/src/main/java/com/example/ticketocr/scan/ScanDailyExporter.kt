package com.example.ticketocr.scan

import android.content.Context
import com.example.ticketocr.data.ScanCode
import com.example.ticketocr.data.ScanPurpose
import com.example.ticketocr.data.ScanRepository
import com.example.ticketocr.data.ScanSession
import com.example.ticketocr.inventory.InventoryRepository
import com.example.ticketocr.util.PermissionUtil
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 每日首次启动自动导出：
 *  - 导出“昨天”的普通追溯码合集（跳过入库 / 库存编辑绑定的识别结果）；
 *  - 同时补导销售记录里带出的追溯码（已撤销流水不导），已导出过的追溯码不重复导出；
 *  - 销售日期晚于失效日期的追溯码单独导出到带“销毁”前缀的同模板 Excel。
 *
 * 规范复用 [ScanExporter.exportSessions]：一行一个合集 / 销售单，多码用中文逗号连接，
 * 文件落在公共目录 `000/待处理/追溯码出库单/`，与手动导出的格式一致。
 *
 * 用 SharedPreferences 记录最近一次成功处理（导出成功或当天无数据）的日期，
 * 保证同一天只尝试一次；无文件访问权限时静默跳过，等授权后下次启动再补导。
 */
object ScanDailyExporter {

    private const val PREF = "scan_daily_export"
    private const val KEY_LAST_DATE = "last_date"
    private const val DESTROY_PREFIX = "销毁_"

    private class SoldBucket(val key: String, var startedAt: Long) {
        val codes = mutableListOf<String>()

        fun toSession(): ScanSession = ScanSession(
            id = "sale_$key",
            startedAt = startedAt,
            codes = codes.map { ScanCode(it, startedAt) },
            imagePaths = emptyList(),
            purpose = ScanPurpose.NORMAL,
        )
    }

    /** 执行一次检查；返回需要 toast 的文案，null 表示不提示。 */
    fun exportYesterday(context: Context, repository: ScanRepository): String? {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val today = dayKey(Calendar.getInstance().timeInMillis)
        if (pref.getString(KEY_LAST_DATE, "") == today) return null

        // claimed 同时承担“已导出过”与“本次已分配”的集合，避免同一码在一次导出里重复出现。
        val claimed = ScanExporter.exportedCodes(context).toMutableSet()
        val normalSold = LinkedHashMap<String, SoldBucket>()
        val destroySold = LinkedHashMap<String, SoldBucket>()

        // 先处理销售流水：同一码若既在昨日扫码合集里又被售出，以销售日期与失效日期决定是否进销毁表。
        InventoryRepository.logs(context)
            .filter { !it.isIn && !it.undone && it.codes.isNotEmpty() }
            .sortedBy { it.at }
            .forEach { log ->
                val fresh = mutableListOf<String>()
                log.codes.forEach { raw ->
                    val value = raw.trim()
                    if (value.isNotEmpty() && claimed.add(value)) fresh += value
                }
                if (fresh.isEmpty()) return@forEach
                val target = if (isSaleAfterExpiry(log.at, log.expiry)) destroySold else normalSold
                val saleKey = log.saleId.ifBlank {
                    "log_${log.at}_${log.name}_${log.batch}_${log.expiry}"
                }
                val bucket = target.getOrPut(saleKey) { SoldBucket(saleKey, log.at) }
                bucket.startedAt = minOf(bucket.startedAt, log.at)
                fresh.forEach { code -> if (code !in bucket.codes) bucket.codes.add(code) }
            }

        val normalScanRows = yesterdaySessions(repository)
            .mapNotNull { session ->
                val fresh = session.codes.filter { code ->
                    val value = code.value.trim()
                    value.isNotEmpty() && claimed.add(value)
                }
                if (fresh.isEmpty()) null else session.copy(codes = fresh)
            }

        val normalRows = (normalScanRows + normalSold.values.map { it.toSession() })
            .sortedBy { it.startedAt }
        val destroyRows = destroySold.values.map { it.toSession() }.sortedBy { it.startedAt }

        if (normalRows.isEmpty() && destroyRows.isEmpty()) {
            pref.edit().putString(KEY_LAST_DATE, today).apply()
            return null
        }
        // 没有全文件访问权限时不标记日期，用户授权后重新启动仍会补导。
        if (!PermissionUtil.hasAllFilesAccess()) return null

        val exporter = ScanExporter(context)
        val messages = mutableListOf<String>()
        val failures = mutableListOf<String>()

        if (normalRows.isNotEmpty()) {
            when (val result = exporter.exportSessions(normalRows)) {
                is ScanExporter.Result.Success ->
                    messages += "追溯码 ${normalRows.size} 单：${result.file.absolutePath}"
                is ScanExporter.Result.Failure ->
                    failures += "追溯码：${result.message}"
            }
        }
        if (destroyRows.isNotEmpty()) {
            when (val result = exporter.exportSessions(destroyRows, DESTROY_PREFIX)) {
                is ScanExporter.Result.Success ->
                    messages += "销毁追溯码 ${destroyRows.size} 单：${result.file.absolutePath}"
                is ScanExporter.Result.Failure ->
                    failures += "销毁追溯码：${result.message}"
            }
        }

        if (failures.isNotEmpty()) {
            return "追溯码自动导出失败：${failures.joinToString("；")}"
        }
        pref.edit().putString(KEY_LAST_DATE, today).apply()
        return "已自动导出" + messages.joinToString("；")
    }

    /** 本地时区“昨天 00:00:00”到“今天 00:00:00”之间的普通非空合集；按时间正序合并。 */
    private fun yesterdaySessions(repository: ScanRepository) = run {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val todayStart = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterdayStart = cal.timeInMillis
        repository.listSessions()
            .filter {
                it.startedAt in yesterdayStart until todayStart &&
                    it.codes.isNotEmpty() &&
                    it.purpose != ScanPurpose.BIND
            }
            .sortedBy { it.startedAt }
    }

    /** 销售日期（本地自然日）是否严格晚于失效日期；失效日期缺失或非 yyyy-MM-dd 时不按销毁处理。 */
    private fun isSaleAfterExpiry(saleAt: Long, expiry: String): Boolean {
        val exp = expiry.trim()
        if (exp.length != 10 || exp[4] != '-' || exp[7] != '-') return false
        return dayKey(saleAt) > exp
    }

    private fun dayKey(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(timestamp))
}

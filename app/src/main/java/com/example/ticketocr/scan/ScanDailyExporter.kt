package com.example.ticketocr.scan

import android.content.Context
import com.example.ticketocr.data.ScanRepository
import com.example.ticketocr.util.PermissionUtil
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 每日首次启动自动导出：把“昨天”的追溯码合集合并成一张出库单 Excel。
 *
 * 规范复用 [ScanExporter.exportSessions]：一行一个合集，多码用中文逗号连接，
 * 文件落在公共目录 `000/待处理/追溯码出库单/`，与手动导出的格式一致。
 *
 * 用 SharedPreferences 记录最近一次成功处理（导出成功或当天无数据）的日期，
 * 保证同一天只尝试一次；无文件访问权限时静默跳过，等授权后下次启动再补导。
 */
object ScanDailyExporter {

    private const val PREF = "scan_daily_export"
    private const val KEY_LAST_DATE = "last_date"

    /** 执行一次检查；返回需要 toast 的文案，null 表示不提示。 */
    fun exportYesterday(context: Context, repository: ScanRepository): String? {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val today = dayKey(Calendar.getInstance().timeInMillis)
        if (pref.getString(KEY_LAST_DATE, "") == today) return null

        val sessions = yesterdaySessions(repository)
        if (sessions.isEmpty()) {
            pref.edit().putString(KEY_LAST_DATE, today).apply()
            return null
        }
        // 没有全文件访问权限时不标记日期，用户授权后重新启动仍会补导。
        if (!PermissionUtil.hasAllFilesAccess()) return null

        return when (val result = ScanExporter(context).exportSessions(sessions)) {
            is ScanExporter.Result.Success -> {
                pref.edit().putString(KEY_LAST_DATE, today).apply()
                "已自动导出昨日追溯码 ${sessions.size} 单：${result.file.absolutePath}"
            }
            is ScanExporter.Result.Failure -> "昨日追溯码自动导出失败：${result.message}"
        }
    }

    /** 本地时区“昨天 00:00:00”到“今天 00:00:00”之间的非空合集；按时间正序合并。 */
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
            .filter { it.startedAt in yesterdayStart until todayStart && it.codes.isNotEmpty() }
            .sortedBy { it.startedAt }
    }

    private fun dayKey(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(timestamp))
}

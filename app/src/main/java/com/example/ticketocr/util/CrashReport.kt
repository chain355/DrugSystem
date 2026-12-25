package com.example.ticketocr.util

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃日志本地落盘与读取。
 *
 * 写入位置（无需电脑、无需 adb）：
 *  - 外部应用私有目录：Android/data/com.example.ticketocr/files/crash.log
 *  - 若外部存储不可用，回退到内部 filesDir/crash.log
 *
 * 同时保留 crash-history.log 追加历史，便于多次崩溃对比。
 */
object CrashReport {

    private const val LATEST = "crash.log"
    private const val HISTORY = "crash-history.log"

    /** 进程内最近一次崩溃报告，供启动后直接展示。 */
    @Volatile
    var latest: String? = null
        private set

    fun format(thread: Thread, throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        return "===== $stamp · 线程 ${thread.name} =====\n$sw"
    }

    fun record(context: Context, report: String) {
        latest = report
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            File(dir, LATEST).writeText(report)
            File(dir, HISTORY).appendText(report + "\n\n")
        }
    }

    /** 读取上次残留的崩溃报告；无则返回 null。 */
    fun read(context: Context): String? {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(dir, LATEST)
        return if (file.exists() && file.length() > 0) file.readText() else null
    }

    fun clear(context: Context) {
        latest = null
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            File(dir, LATEST).delete()
        }
    }

    /** 供文件管理器查看的绝对路径（便于在手机上定位）。 */
    fun pathHint(context: Context): String {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(dir, LATEST).absolutePath
    }
}

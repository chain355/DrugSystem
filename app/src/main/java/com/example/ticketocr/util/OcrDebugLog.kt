package com.example.ticketocr.util

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * OCR 管线诊断日志：进程内缓冲 + 追加落盘，便于在没有 adb 的手机端定位“零文本 / 识别为空”等问题。
 *
 * 落盘位置与崩溃日志一致（外部应用私有目录，不可用时回退内部 filesDir）：
 * Android/data/com.example.ticketocr/files/ocr-debug.log
 */
object OcrDebugLog {

    private const val FILE_NAME = "ocr-debug.log"
    private val lock = Any()
    private val buffer = StringBuilder()
    private val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    /** 追加一行诊断信息。 */
    fun d(tag: String, message: String) {
        val line = "${stamp.format(Date())} [$tag] $message"
        synchronized(lock) {
            buffer.appendLine(line)
        }
    }

    /** 持久化到磁盘。 */
    fun flush(context: Context) {
        synchronized(lock) {
            if (buffer.isEmpty()) return
            runCatching {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                File(dir, FILE_NAME).appendText(buffer.toString())
            }
            buffer.clear()
        }
    }

    /** 读取磁盘上的诊断日志；无则返回 null。 */
    fun read(context: Context): String? {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(dir, FILE_NAME)
        return if (file.exists() && file.length() > 0) file.readText() else null
    }

    /** 清空磁盘与内存日志。 */
    fun clear(context: Context) {
        synchronized(lock) { buffer.clear() }
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            File(dir, FILE_NAME).delete()
        }
    }

    fun pathHint(context: Context): String {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(dir, FILE_NAME).absolutePath
    }
}

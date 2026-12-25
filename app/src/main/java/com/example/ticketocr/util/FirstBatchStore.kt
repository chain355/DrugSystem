package com.example.ticketocr.util

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * 待收首营资料清单：新增企业未收到首营材料时，追加一行「药品名_公司名」。
 *
 * 默认写入外置存储的库存管理目录（`/sdcard/000/AppData/TaskData/库存管理/药品/`），
 * 与库存长期数据同一位置；无外置存储权限时退回应用私有目录，避免写入失败丢记录。
 */
object FirstBatchStore {

    private const val FILE_NAME = "待收首营资料的企业.txt"

    /** 优先使用的库存管理目录。 */
    private fun preferredDir(): File =
        File(Environment.getExternalStorageDirectory(), "000/AppData/TaskData/库存管理/药品")

    /** 实际写入的目录：外置不可写时退到 App 私有目录。 */
    private fun dir(context: Context): File {
        val ext = preferredDir()
        if (runCatching { ext.exists() || ext.mkdirs() }.getOrDefault(false)) {
            return ext
        }
        return File(context.filesDir, "库存管理/药品").apply { mkdirs() }
    }

    /** 追加一条「药品名_公司名」；已存在同一行时不重复写入。 */
    fun append(context: Context, drugName: String, company: String): File? {
        val name = drugName.trim().ifBlank { "未命名药品" }
        val line = "${name}_${company.trim()}"
        val file = File(dir(context), FILE_NAME)
        return runCatching {
            val exists = file.exists() &&
                file.readLines(Charsets.UTF_8).any { it.trim() == line }
            if (!exists) {
                val prefix = if (file.exists() && file.length() > 0) "\n" else ""
                file.appendText(prefix + line + "\n", Charsets.UTF_8)
            }
            file
        }.getOrNull()
    }
}

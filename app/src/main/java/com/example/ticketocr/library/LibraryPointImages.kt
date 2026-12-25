package com.example.ticketocr.library

import android.content.Context
import android.net.Uri
import java.io.File

/** 穴位定位图本地存储：把系统相册选中的多张图片复制到应用私有目录，避免 Uri 授权过期。 */
object LibraryPointImages {

    private const val DIR = "library/points"

    fun dir(context: Context): File =
        File(context.filesDir, DIR).apply { mkdirs() }

    /** 复制选中的图片，返回成功写入的绝对路径；单张失败跳过，不影响其余图片。 */
    fun import(context: Context, uris: List<Uri>): List<String> {
        if (uris.isEmpty()) return emptyList()
        val outDir = dir(context)
        return uris.mapIndexedNotNull { index, uri ->
            runCatching {
                val mime = context.contentResolver.getType(uri).orEmpty()
                val ext = when {
                    mime.contains("png", ignoreCase = true) -> "png"
                    mime.contains("webp", ignoreCase = true) -> "webp"
                    else -> "jpg"
                }
                val file = File(outDir, "point_${System.currentTimeMillis()}_$index.$ext")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                } ?: return@runCatching null
                file.takeIf { it.length() > 0 }?.absolutePath
            }.getOrNull()
        }
    }

    /** 删除不再使用的本地定位图；外部路径或不存在文件自动忽略。 */
    fun delete(paths: List<String>) {
        paths.forEach { path ->
            runCatching { File(path).takeIf { it.isFile }?.delete() }
        }
    }
}

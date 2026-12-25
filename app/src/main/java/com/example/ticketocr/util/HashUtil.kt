package com.example.ticketocr.util

import java.io.File
import java.security.MessageDigest

/** 图片文件摘要，用于历史去重与识别结果复用。 */
object HashUtil {

    /** 计算文件 MD5 十六进制摘要；读取失败返回基于路径与长度的兜底串。 */
    fun md5(file: File): String {
        return runCatching {
            val digest = MessageDigest.getInstance("MD5")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var read: Int
                while (input.read(buffer).also { read = it } > 0) {
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrElse { "fallback-${file.length()}-${file.name.hashCode()}" }
    }

    fun md5(path: String): String = md5(File(path))
}

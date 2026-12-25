package com.example.ticketocr.ocr

import java.nio.charset.Charset

/**
 * 离线中文拼音首字母工具（无第三方拼音依赖）。
 *
 * 依据 GB2312 拼音排序的首字母分区边界字做区间判定：先把汉字按 GB2312 / GBK 编码，
 * 再用 GB2312 一级汉字区按拼音排序的特性，对边界码做二分，得到该字的拼音首字母。
 * 非汉字字符（英文 / 数字 / 符号）不参与，由调用方自行决定保留或跳过。
 *
 * 注意：GB2312 二级汉字区按部首笔画排序，不在拼音序内，这部分字符会落到最后一个分区（Z），
 * 属于离线无字典的已知边界；字典内正式条目的拼音首字母由 assets 里的缩写表提供，不走本工具。
 */
object PinyinInitials {

    /** 各拼音首字母分区在 GB2312 编码中的起始码（按拼音序递增）。 */
    private val BOUNDARY_CODES = intArrayOf(
        0xB0A1, // A 啊
        0xB0C5, // B 芭
        0xB2C1, // C 擦
        0xB4EE, // D 搭
        0xB6EA, // E 蛾
        0xB7A2, // F 发
        0xB8C1, // G 噶
        0xB9FE, // H 哈
        0xBBF7, // J 击
        0xBFA6, // K 喀
        0xC0AC, // L 垃
        0xC2E8, // M 妈
        0xC4C3, // N 拿
        0xC5B6, // O 哦
        0xC5BE, // P 啪
        0xC6DA, // Q 期
        0xC8BB, // R 然
        0xC8F6, // S 撒
        0xCBFA, // T 塌
        0xCDDA, // W 挖
        0xCEF4, // X 昔
        0xD1B9, // Y 压
        0xD4D1, // Z 匝
    )

    /** 与 [BOUNDARY_CODES] 一一对应的首字母。 */
    private const val LETTERS = "ABCDEFGHJKLMNOPQRSTWXYZ"

    /** GB2312 优先，缺失时退回 GBK（对同一 GB2312 字符两者编码一致）。 */
    private val gbCharset: Charset? by lazy {
        runCatching { Charset.forName("GB2312") }.getOrElse {
            runCatching { Charset.forName("GBK") }.getOrNull()
        }
    }

    /** 取单个汉字的拼音首字母；非汉字或无法编码返回 null。 */
    fun firstLetter(ch: Char): Char? {
        if (ch.code < 0x4E00 || ch.code > 0x9FFF) return null
        val code = gbCode(ch) ?: return null
        var idx = BOUNDARY_CODES.lastIndex
        for (i in BOUNDARY_CODES.indices) {
            if (code >= BOUNDARY_CODES[i]) idx = i else break
        }
        return LETTERS[idx]
    }

    /** 把单个汉字编码成 GB2312 / GBK 双字节码；非双字节或编码失败返回 null。 */
    private fun gbCode(ch: Char): Int? {
        val cs = gbCharset ?: return null
        val bytes = runCatching { ch.toString().toByteArray(cs) }.getOrNull() ?: return null
        if (bytes.size != 2) return null
        return ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
    }

    /** 计算整段文本的拼音首字母缩写（汉字取首字母，英文数字保留；无法编码的汉字跳过）。 */
    fun abbrev(text: String): String {
        val sb = StringBuilder()
        text.forEach { ch ->
            when {
                ch.isLetterOrDigit() -> {
                    val letter = firstLetter(ch)
                    if (letter != null) {
                        sb.append(letter)
                    } else if (ch.code !in 0x4E00..0x9FFF) {
                        sb.append(ch.lowercaseChar())
                    }
                }
            }
        }
        return sb.toString()
    }
}

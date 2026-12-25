package com.example.ticketocr.ocr

import android.content.Context
import java.io.File

/**
 * 离线中文姓名判定（姓氏 + 取名用字双通道），用于把落款 / 人名残片从品名候选中降级排除。
 *
 * 数据来自开源姓名统计库 ChineseNames（1,806 个姓氏、2,614 个取名用字，GPL-3.0），
 * 精简为两张内置词表：`assets/surnames.txt`、`assets/given_chars.txt`。
 *
 * 注意：取名用字与中药名用字大面积重叠（花 / 叶 / 兰 / 玉 / 梅 / 青 / 云 等），
 * 因此本词典只给“疑似人名”信号，**不单独作为剔除依据**；调用方必须结合行内是否存在
 * 剂型 / 规格 / 单位 / 数量 / 单价等商品信号再决定是否排除，避免误伤中药名。
 */
object PersonDictionary {

    private const val SURNAME_FILE = "surnames.txt"
    private const val GIVEN_FILE = "given_chars.txt"

    @Volatile
    private var loaded = false

    /** 全部姓氏（含复姓）。 */
    private val surnames = mutableSetOf<String>()

    /** 复姓（长度 > 1 的姓氏，如欧阳、司马、上官）。 */
    private val compoundSurnames = mutableSetOf<String>()

    /** 取名常用字。 */
    private val givenChars = mutableSetOf<String>()

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        runCatching {
            context.assets.open(SURNAME_FILE).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { s ->
                    val name = s.trim()
                    if (name.isNotEmpty()) {
                        surnames.add(name)
                        if (name.length > 1) compoundSurnames.add(name)
                    }
                }
            }
            context.assets.open(GIVEN_FILE).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { c ->
                    val ch = c.trim()
                    if (ch.length == 1) givenChars.add(ch)
                }
            }
        }
        loaded = true
    }

    /**
     * 判断文本是否为疑似中文姓名（2–4 字）。
     * 复姓 + 名，或单姓 + 名；名部分每个字都需落在取名用字表内。
     */
    fun isPersonName(token: String): Boolean {
        val t = token.trim()
        if (t.length !in 2..4) return false

        // 复姓开头（如“欧阳修”“司马迁”）。
        if (t.length >= 3 && t.take(2) in compoundSurnames) {
            val given = t.drop(2)
            return given.isNotEmpty() && given.all { it.toString() in givenChars }
        }

        // 单姓开头。
        if (t.first().toString() in surnames) {
            val given = t.drop(1)
            return given.isNotEmpty() && given.all { it.toString() in givenChars }
        }
        return false
    }
}

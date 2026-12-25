package com.example.ticketocr.ocr

import kotlin.math.abs
import kotlin.math.max

/**
 * 字典匹配明细：区分「精确 / 子串命中」与「形近 / 音近模糊替换」。
 *
 * @param standard 替换后的库内标准名
 * @param raw 替换前的 OCR 原文（撤销时回填）
 * @param score 置信度 0..1
 * @param exact true 表示精确或互为子串命中，无需撤销提示；false 为形近 / 音近模糊替换，可由用户还原原文
 */
data class FuzzyMatch(
    val standard: String,
    val raw: String,
    val score: Double,
    val exact: Boolean,
)

/** 离线相似度打分：编辑距离 + 拼音首字母缩写双通道，供药名 / 企业字典复用。 */
object FuzzyScore {

    /** 莱文斯坦编辑距离。 */
    fun levenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        if (m == 0) return n
        if (n == 0) return m
        var prev = IntArray(n + 1) { it }
        val cur = IntArray(n + 1)
        for (i in 1..m) {
            cur[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            prev = cur.copyOf()
        }
        return prev[n]
    }

    /** 字符相似度：1 - 编辑距离 / 较长串长度。 */
    fun charSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val dist = levenshtein(a, b)
        return 1.0 - dist.toDouble() / max(a.length, b.length)
    }

    /** 拼音首字母缩写相似度：缩写等长时按字符重合度，否则按编辑距离折算。 */
    fun pinyinSimilarity(a: String, b: String): Double {
        val pa = PinyinInitials.abbrev(a)
        val pb = PinyinInitials.abbrev(b)
        if (pa.isEmpty() || pb.isEmpty()) return 0.0
        if (pa == pb) return 1.0
        val common = pa.toSet().intersect(pb.toSet()).size
        val bySet = common.toDouble() / max(pa.length, pb.length)
        val byDist = 1.0 - levenshtein(pa, pb).toDouble() / max(pa.length, pb.length)
        return maxOf(bySet, byDist)
    }

    /** 综合置信：字符相似度为主，拼音相似度作音近补充。 */
    fun combined(a: String, b: String): Double {
        val char = charSimilarity(a, b)
        val pinyin = pinyinSimilarity(a, b)
        return (char * 0.7 + pinyin * 0.3).coerceIn(0.0, 1.0)
    }

    /** 长度差是否在可模糊匹配范围内。 */
    fun lengthGapOk(a: String, b: String, maxGap: Int = 2): Boolean =
        abs(a.length - b.length) <= maxGap
}

package com.example.ticketocr.cloud

import com.example.ticketocr.ocr.OcrLine
import com.example.ticketocr.ocr.WordBox
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 云端文本块同行合并。
 *
 * 腾讯云通用印刷体按文本块（往往对应表格单列 / 短语）返回，同一物理行的药品名、规格、
 * 数量、单位、金额会被拆成多个独立块。本地解析器按“一行多词”判定商品行，孤立的药名块
 * 因缺少同行数量 / 单位 / 剂型等信号会被剔除。这里按 Polygon 纵向坐标聚类同行，组内按
 * 横向坐标排序后用空格拼回一行，对齐本地管线 mergeRows 产出的行结构。
 */
object CloudLineMerger {

    /** 纵向聚类容差下限（像素）。 */
    private const val MIN_TOLERANCE = 24f

    fun merge(lines: List<OcrLine>): List<OcrLine> {
        val boxed = lines.filter { !it.box.isNullOrEmpty() && it.box!!.size >= 2 }
        val standalone = lines.filter { it.box.isNullOrEmpty() }

        val blocks = boxed.map { line ->
            val xs = line.box!!.map { it[0] }
            val ys = line.box!!.map { it[1] }
            Block(line, ys.min(), ys.max(), xs.min(), xs.max())
        }.sortedBy { it.top }

        if (blocks.isEmpty()) return lines

        val medianHeight = blocks.map { it.bottom - it.top }.sorted()
            .let { it[it.size / 2].coerceAtLeast(1f) }
        val tolerance = max(MIN_TOLERANCE, medianHeight * 0.6f)

        val groups = mutableListOf<MutableList<Block>>()
        for (block in blocks) {
            val group = groups.firstOrNull { abs(it.first().top - block.top) <= tolerance }
            if (group != null) group.add(block) else groups.add(mutableListOf(block))
        }

        val merged = groups.map { group ->
            val ordered = group.sortedBy { it.left }
            val text = ordered.joinToString(" ") { it.line.text }
            val words = ordered.map {
                WordBox(it.line.text, it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt())
            }
            val box = listOf(
                floatArrayOf(ordered.minOf { it.left }, ordered.minOf { it.top }),
                floatArrayOf(ordered.maxOf { it.right }, ordered.minOf { it.top }),
                floatArrayOf(ordered.maxOf { it.right }, ordered.maxOf { it.bottom }),
                floatArrayOf(ordered.minOf { it.left }, ordered.maxOf { it.bottom }),
            )
            OcrLine(text, box, words)
        }
        return merged + standalone
    }

    private data class Block(
        val line: OcrLine,
        val top: Float,
        val bottom: Float,
        val left: Float,
        val right: Float,
    )
}

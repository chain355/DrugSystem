package com.example.ticketocr.ocr

import com.example.ticketocr.data.TableRow
import com.example.ticketocr.util.OcrDebugLog
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 普通表格原样提取：未识别到公司名称时，跳过药品 / 票据字段整理，
 * 直接把 OCR 文本框按几何位置还原为带合并单元格的表格，供预览与 Word 导出。
 *
 * 与旧版“一行 OCR 文本 = 一行表格”不同：
 *  - 用各列文字范围推断列分隔，文字横跨多列时记录 colspan；
 *  - 以首列词元作为逻辑行锚点，同一单元格内的多行 OCR 文本纵向合并并保留换行；
 *  - 表头与数据行的 colspan 一并记录，预览按跨度渲染。
 */
object TableExtractor {

    private const val COL_GAP = 130
    private const val MIN_COVERAGE = 0.16f

    private val WHITESPACE = Regex("""\s+""")

    data class TableResult(
        val header: List<String>,
        val rows: List<TableRow>,
        val headerSpans: List<Int> = emptyList(),
    )

    private data class Tok(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val lineKey: Int,
    ) {
        val cy: Float get() = (top + bottom) / 2f
        val width: Int get() = (right - left).coerceAtLeast(1)
    }

    fun extract(page: OcrPage): TableResult {
        val lines = page.lines.filter { it.text.isNotBlank() }
        if (lines.isEmpty()) return TableResult(emptyList(), emptyList())

        val hasAtoms = lines.any { it.words.isNotEmpty() }
        val sourceLines = if (hasAtoms) lines.filter { it.words.isNotEmpty() } else lines
        if (sourceLines.isEmpty()) return TableResult(emptyList(), emptyList())

        val tokens = sourceLines.flatMapIndexed { lineIdx, line ->
            val lineHeight = boxHeight(line.box).takeIf { it > 0 } ?: 28
            if (line.words.isNotEmpty()) {
                line.words.map { w ->
                    val left = w.left.coerceAtLeast(0)
                    val right = if (w.right > w.left) w.right else left + estimateWidth(w.text, lineHeight)
                    val bottom = if (w.bottom > w.top) w.bottom else w.top + lineHeight
                    Tok(w.text.trim(), left, w.top, right, bottom, lineIdx)
                }.filter { it.text.isNotBlank() && it.left >= 0 }
            } else {
                val left = boxLeft(line.box)
                val top = boxTop(line.box)
                if (left < 0) emptyList() else {
                    val right = boxRight(line.box).let { if (it > left) it else left + estimateWidth(line.text, lineHeight) }
                    val bottom = boxBottom(line.box).let { if (it > top) it else top + lineHeight }
                    listOf(Tok(line.text.trim(), left, top, right, bottom, lineIdx))
                }
            }
        }
        if (tokens.isEmpty()) {
            val rows = sourceLines.map { line ->
                TableRow(line.text.trim().split(WHITESPACE).filter { it.isNotBlank() })
            }
            return TableResult(rows.first().cells, rows.drop(1))
        }

        val anchors = findColumnAnchors(tokens)
        if (anchors.size <= 1) {
            val rows = sourceLines.map { line -> TableRow(listOf(line.text.trim())) }
            return TableResult(rows.first().cells, rows.drop(1), listOf(1))
        }
        val boundaries = findBoundaries(tokens, anchors)
        val rowsData = groupRows(tokens, anchors, boundaries)
        if (rowsData.isEmpty()) {
            val rows = sourceLines.map { line -> TableRow(listOf(line.text.trim())) }
            return TableResult(rows.first().cells, rows.drop(1), listOf(1))
        }

        val built = rowsData.map { rowTokens -> buildCells(rowTokens, boundaries, anchors) }
        val (header, headerSpans) = built.first()
        val dataRows = built.drop(1).map { (cells, spans) -> TableRow(cells, spans) }

        OcrDebugLog.d("table", "列数=${anchors.size} 表头=[${header.joinToString(" / ")}] spans=$headerSpans")
        dataRows.forEachIndexed { i, r ->
            OcrDebugLog.d("table", "  行$i=[${r.cells.joinToString(" / ")}] spans=${r.colspans}")
        }
        return TableResult(header, dataRows, headerSpans)
    }

    /** 取每行词元数最多的一批行做列锚点来源，避开居中合并单元格导致的左缘漂移。 */
    private fun findColumnAnchors(tokens: List<Tok>): List<Int> {
        val byLine = tokens.groupBy { it.lineKey }
        val maxCount = byLine.values.maxOfOrNull { it.size } ?: 0
        val clean = byLine.values.filter { it.size == maxCount && it.size >= 2 }.flatten()
        val source = if (clean.isNotEmpty()) clean else tokens
        val sorted = source.map { it.left }.sorted()
        if (sorted.isEmpty()) return emptyList()
        val width = (tokens.maxOf { it.right } - tokens.minOf { it.left }).coerceAtLeast(1)
        val gap = max(COL_GAP, (width * 0.07f).toInt())
        val clusters = mutableListOf<MutableList<Int>>()
        sorted.forEach { x ->
            val last = clusters.lastOrNull()
            if (last == null || x - last.last() > gap) clusters.add(mutableListOf(x)) else last.add(x)
        }
        val cleanLineCount = byLine.values.count { it.size == maxCount }.coerceAtLeast(1)
        val minFreq = max(1, (cleanLineCount * 0.5f).toInt())
        val kept = clusters.filter { it.size >= minFreq }.ifEmpty { clusters }
        return kept.map { it.sorted().let { c -> c[c.size / 2] } }.sorted()
    }

    /**
     * 相邻列取“左列文字最右缘”和“右列文字最左缘”之间的中点作为分界。
     *
     * 必须统计所有 token 的横向范围，不能只看短行规整行：长文本换行后虽然仍在
     * 第 1 列，但右缘接近第 2 列边界；若只用病性那种短行估边界，分界会被拉到
     * 页面中间，长行就被误判成跨列而在 buildCells 里被丢弃。
     */
    private fun findBoundaries(tokens: List<Tok>, anchors: List<Int>): List<Int> {
        if (anchors.size <= 1) return emptyList()
        val s = anchors.size
        val leftMin = IntArray(s) { Int.MAX_VALUE }
        val rightMax = IntArray(s) { Int.MIN_VALUE }
        tokens.forEach { t ->
            val c = nearest(anchors, t.left)
            leftMin[c] = min(leftMin[c], t.left)
            rightMax[c] = max(rightMax[c], t.right)
        }
        return (0 until s - 1).map { i ->
            val l = rightMax[i]
            val r = leftMin[i + 1]
            if (l > 0 && l < r) (l + r) / 2 else (anchors[i] + anchors[i + 1]) / 2
        }
    }

    private fun nearest(anchors: List<Int>, left: Int): Int {
        var best = 0
        var bestDist = Int.MAX_VALUE
        anchors.forEachIndexed { i, a ->
            val d = abs(a - left)
            if (d < bestDist) { bestDist = d; best = i }
        }
        return best
    }

    /** 判断词元横跨哪些列：按与各列区域的横向重叠比例得到 [start, end]。 */
    private fun spanOf(t: Tok, boundaries: List<Int>, anchors: List<Int>): Pair<Int, Int> {
        val cols = anchors.size
        val minOverlap = max(12, (t.width * MIN_COVERAGE).toInt())
        val hit = mutableListOf<Int>()
        for (c in 0 until cols) {
            val lo = max(t.left, if (c == 0) Int.MIN_VALUE else boundaries[c - 1])
            val hi = min(t.right, if (c == cols - 1) Int.MAX_VALUE else boundaries[c])
            if (hi - lo >= minOverlap) hit.add(c)
        }
        if (hit.isEmpty()) {
            val c = nearest(anchors, t.left)
            return c to c
        }
        return hit.first() to hit.last()
    }

    /**
     * 把物理 OCR 行归并为逻辑行。
     *
     * 不能简单假设“首列行标签一定出现在该行最顶部”：表格首列标签常是整格垂直居中，
     * 而第 1 列的长文本会从行顶一直排到行底（例：症状、舌、脉 行有 5 行文字，
     * 标签却在第 3 行高度）。旧逻辑会把标签上方的几行全部划进上一行。
     *
     * 这里先按相邻物理行的纵向空隙切出“行块”：同一单元格内换行间距很紧（约 20px），
     * 跨行时有单元格内边距（约 50px）。行块内部再用首列词元切分多行；
     * 对行块内居中标签上方的内容，归到该行块的第一条数据行而不是上一行。
     */
    private fun groupRows(tokens: List<Tok>, anchors: List<Int>, boundaries: List<Int>): List<List<Tok>> {
        val physical = tokens.groupBy { it.lineKey }.values
            .map { line -> line.sortedBy { it.left } }
            .sortedBy { line -> line.minOf { it.top } }
        if (physical.isEmpty()) return emptyList()

        // 相邻物理行之间的空白高度；取中位数估计“单元格内行距”。
        val gaps = physical.zipWithNext().map { (a, b) ->
            b.minOf { it.top } - a.maxOf { it.bottom }
        }.filter { it > 0 }.sorted()
        val medianGap = if (gaps.isEmpty()) 0 else gaps[gaps.size / 2]
        val splitGap = max(30, (medianGap * 1.55f).toInt())

        // 先按明显的大纵向空隙切出行块；均匀单行表格不会触发切分，仍走原首列锚点逻辑。
        val bands = mutableListOf<MutableList<List<Tok>>>()
        var bandStart = 0
        for (i in 0 until physical.size - 1) {
            val gap = physical[i + 1].minOf { it.top } - physical[i].maxOf { it.bottom }
            if (gap > splitGap) {
                bands.add(physical.subList(bandStart, i + 1).toMutableList())
                bandStart = i + 1
            }
        }
        bands.add(physical.subList(bandStart, physical.size).toMutableList())

        val header = mutableListOf<Tok>()
        val rows = mutableListOf<MutableList<Tok>>()
        var seenDataRow = false

        fun isRowLabel(line: List<Tok>): Boolean =
            line.any { spanOf(it, boundaries, anchors).first == 0 }

        bands.forEach { band ->
            val lines = band.sortedBy { line -> line.minOf { it.top } }
            val firstLabelIdx = lines.indexOfFirst { isRowLabel(it) }
            if (firstLabelIdx < 0) {
                // 行块内没有任何首列标签：表头阶段并入表头，否则视为上一行单元格的续写。
                val all = lines.flatten()
                if (seenDataRow) rows.last().addAll(all) else header.addAll(all)
                return@forEach
            }
            val before = lines.subList(0, firstLabelIdx).flatten()
            if (!seenDataRow) {
                // 第一个含标签的行块里，标签前的内容是表头；之后的空隙行块才是居中标签上方正文。
                header.addAll(before)
                rows.add(lines.subList(firstLabelIdx, firstLabelIdx + 1).flatten().toMutableList())
            } else {
                // 新行块：标签上方的行（长文本单元格的第 1、2 行）属于即将开始的这一行。
                rows.add((before + lines[firstLabelIdx]).toMutableList())
            }
            for (li in firstLabelIdx + 1 until lines.size) {
                val lineTokens = lines[li]
                if (isRowLabel(lineTokens)) {
                    rows.add(lineTokens.toMutableList())
                } else {
                    rows.last().addAll(lineTokens)
                }
            }
            seenDataRow = true
        }

        val out = mutableListOf<List<Tok>>()
        if (header.isNotEmpty()) out.add(header)
        rows.forEach { if (it.isNotEmpty()) out.add(it) }
        return out
    }

    private fun buildCells(
        rowTokens: List<Tok>,
        boundaries: List<Int>,
        anchors: List<Int>,
    ): Pair<List<String>, List<Int>> {
        val cols = anchors.size
        val spans = MutableList(cols) { 1 }
        val cellTokens = MutableList(cols) { mutableListOf<Tok>() }
        val owned = BooleanArray(cols)
        val sorted = rowTokens.sortedWith(compareBy({ it.top }, { it.left }))
        sorted.forEach { t ->
            val (s, e) = spanOf(t, boundaries, anchors)
            val start = s.coerceIn(0, cols - 1)
            val end = e.coerceIn(start, cols - 1)
            if (owned[start] && spans[start] == 1 && end > start) {
                // 已有普通单元格内容，再出现跨列框时忽略跨列避免覆盖原内容。
                return@forEach
            }
            cellTokens[start].add(t)
            owned[start] = true
            if (end > start) {
                spans[start] = end - start + 1
                for (c in start + 1..end) spans[c] = 0
            }
        }
        val cells = MutableList(cols) { c ->
            if (spans[c] == 0) "" else joinCellLines(cellTokens[c])
        }
        return cells to spans
    }

    /** 同一单元格内：同一物理行多个词元用空格，不同物理行用换行，保留长文本的多行结构。 */
    private fun joinCellLines(tokens: List<Tok>): String {
        if (tokens.isEmpty()) return ""
        val sorted = tokens.sortedWith(compareBy({ it.top }, { it.left }))
        val sb = StringBuilder()
        var lineKey = sorted.first().lineKey
        sorted.forEach { t ->
            if (sb.isNotEmpty()) sb.append(if (t.lineKey == lineKey) " " else "\n")
            sb.append(t.text)
            lineKey = t.lineKey
        }
        return sb.toString()
    }

    private fun estimateWidth(text: String, lineHeight: Int): Int {
        var units = 0f
        text.forEach { ch -> units += if (ch.code > 255) 1f else 0.55f }
        return (units * lineHeight).toInt().coerceAtLeast(lineHeight)
    }

    private fun boxLeft(box: List<FloatArray>?): Int {
        box ?: return -1
        return box.minOfOrNull { it.getOrNull(0) ?: 0f }?.toInt() ?: -1
    }

    private fun boxTop(box: List<FloatArray>?): Int {
        box ?: return -1
        return box.minOfOrNull { it.getOrNull(1) ?: 0f }?.toInt() ?: -1
    }

    private fun boxRight(box: List<FloatArray>?): Int {
        box ?: return -1
        return box.maxOfOrNull { it.getOrNull(0) ?: 0f }?.toInt() ?: -1
    }

    private fun boxBottom(box: List<FloatArray>?): Int {
        box ?: return -1
        return box.maxOfOrNull { it.getOrNull(1) ?: 0f }?.toInt() ?: -1
    }

    private fun boxHeight(box: List<FloatArray>?): Int {
        val t = boxTop(box)
        val b = boxBottom(box)
        return if (t >= 0 && b > t) b - t else -1
    }
}
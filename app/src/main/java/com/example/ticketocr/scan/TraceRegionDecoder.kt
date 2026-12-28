package com.example.ticketocr.scan

import com.example.ticketocr.ocr.OcrPage
import com.example.ticketocr.ocr.onnx.OcrImageUtil
import com.example.ticketocr.util.OcrDebugLog
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import java.io.File

/**
 * 追溯码局部补解：整图 ZXing 解不出时，用 OCR 找到的「药品追溯码」标签当锚点，
 * 把标签连同下方条码区一起裁出来放大再解一遍。
 *
 * 整图解码失败多数不是条码本身坏了，而是条码在整幅照片里太小 / 反光 / 倾斜，
 * 模块宽度不足 ZXing 的采样门槛。锚点裁切后放大 2 倍以上，模块宽度恢复，命中率明显提高。
 */
object TraceRegionDecoder {

    private val ANCHOR_REGEX = Regex("追溯码|标识码|序列号")
    private val DIGIT_RUN = Regex("""\d{5,}""")
    private const val MAX_REGIONS = 8
    private const val SCALE = 2.2f
    private const val MAX_SIDE = 2400

    /**
     * 用 [page] 里的标签坐标裁切补解，返回新增的 20 位码（已按去重）。
     *
     * @param knownCount 条码整图解码已得到的码数；标签数不超过已知码数时跳过。
     */
    fun decode(path: String, page: OcrPage?, knownCount: Int = 0): List<String> {
        val anchors = anchors(page)
        if (anchors.isEmpty()) return emptyList()
        // 一个标签对应一盒药；已知码数已经覆盖全部纯标签时无需重复补解。
        // 注意：page 必须保留同文重复的标签行（见 mergeTracePages），否则多盒照片会被
        // 误判成单盒而错误跳过；OCR 漏掉整盒标签的情形由分块解码与高分辨率 OCR 兜底。
        if (knownCount > 0 && knownCount >= anchors.size) {
            OcrDebugLog.d("barcode", "区域补解跳过：已知码 $knownCount ≥ 标签数 ${anchors.size}")
            return emptyList()
        }
        val base = OcrImageUtil.decodeTrace(File(path)) ?: run {
            OcrDebugLog.d("barcode", "区域补解跳过：高分辨率解码失败 $path")
            return emptyList()
        }
        val out = LinkedHashSet<String>()
        try {
            anchors.take(MAX_REGIONS).forEachIndexed { index, a ->
                if (out.size + knownCount >= anchors.size) return@forEachIndexed
                // 先试宽窗口；失败再按标签朝向试窄条窗口，避免窗口太大被降倍放大后
                // 条空宽度不足而被 ZXing 漏掉（侧放药盒的条码在标签左右两侧之一）。
                val candidates = windows(a, base.width, base.height)
                for ((attempt, win) in candidates.withIndex()) {
                    val crop = OcrImageUtil.crop(base, win[0], win[1], win[2], win[3]) ?: continue
                    try {
                        val up = OcrImageUtil.scaleBy(crop, SCALE, MAX_SIDE)
                        val hits = runCatching { BarcodeDecoder.decodeFast(up) }.getOrDefault(emptyList())
                        OcrDebugLog.d(
                            "barcode",
                            "区域补解 #$index.$attempt (${win[0]},${win[1]},${win[2]},${win[3]}) " +
                                "${crop.width}x${crop.height}→${up.width}x${up.height} hits=${hits.size} " +
                                hits.joinToString(","),
                        )
                        out += hits
                        if (up !== crop) up.recycle()
                        if (hits.isNotEmpty()) break
                    } finally {
                        crop.recycle()
                    }
                }
            }
        } finally {
            base.recycle()
        }
        return out.toList()
    }

    private fun anchors(page: OcrPage?): List<IntArray> {
        val labeled = mutableListOf<IntArray>()
        val other = mutableListOf<IntArray>()
        fun add(rect: IntArray, rawText: String) {
            val text = rawText.trim()
            if (!ANCHOR_REGEX.containsMatchIn(text)) return
            val cx = (rect[0] + rect[2]) / 2
            val cy = (rect[1] + rect[3]) / 2
            val dup = (labeled + other).any {
                abs((it[0] + it[2]) / 2 - cx) < 140 && abs((it[1] + it[3]) / 2 - cy) < 110
            }
            if (dup) return
            // 「药品追溯码」纯标签才代表一个药盒；「标识码 / 序列号」只是辅助锚点。
            if (text.contains("追溯码") && !DIGIT_RUN.containsMatchIn(text)) labeled += rect
            else other += rect
        }
        page?.lines?.forEach { line ->
            // 与 RapidOcrEngine.traceAnchors 一致：优先用逐词元检测框，避免 mergeRows
            // 把标签与相邻批号拼成一行后误判成带数字行而不计药盒。
            if (line.words.isNotEmpty()) {
                line.words.forEach { w ->
                    val r = intArrayOf(w.left, w.top, w.right, w.bottom)
                    if (r[2] > r[0] && r[3] > r[1]) add(r, w.text)
                }
            } else {
                val r = rect(line.box) ?: return@forEach
                add(r, line.text)
            }
        }
        // 有纯标签按纯标签锚定；一个都没有才退回辅助锚点。
        // 补识别页的局部坐标行可能含「标识码 / 序列号」，不能让它们污染 base 坐标锚点。
        return labeled.ifEmpty { other }
    }

    private fun rect(box: List<FloatArray>?): IntArray? {
        if (box.isNullOrEmpty()) return null
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        box.forEach { p ->
            if (p.size < 2) return@forEach
            l = min(l, p[0].toInt())
            t = min(t, p[1].toInt())
            r = max(r, p[0].toInt())
            b = max(b, p[1].toInt())
        }
        if (l >= r || t >= b) return null
        return intArrayOf(l, t, r, b)
    }

    /** 标签右侧 / 下方留余量，把数字行和条码一起框进来；再补充按朝向收窄的候选窗口。 */
    private fun windows(a: IntArray, width: Int, height: Int): List<IntArray> {
        val w = (a[2] - a[0]).coerceAtLeast(1)
        val h = (a[3] - a[1]).coerceAtLeast(1)
        val out = ArrayList<IntArray>(3)
        fun add(left: Int, top: Int, right: Int, bottom: Int) {
            val l = left.coerceIn(0, width - 1)
            val t = top.coerceIn(0, height - 1)
            val r = right.coerceIn(l + 1, width)
            val b = bottom.coerceIn(t + 1, height)
            if (r - l >= 120 && b - t >= 60) out += intArrayOf(l, t, r, b)
        }
        add(a[0] - w * 5, a[1] - h * 2, a[2] + w * 9, a[3] + h * 8)
        if (h > w * 1.25f) {
            // 侧放标签在 base 里是竖高条：条码与数字在标签左右某一边，试两条窄竖带。
            add(a[0] - w * 3, a[1] - h * 3, a[0] + w / 2, a[3] + h * 3)
            add(a[2] - w / 2, a[1] - h * 3, a[2] + w * 3, a[3] + h * 3)
        } else {
            // 横排标签：条码 + 数字行在标签下方，收紧上下高度提高有效放大倍率。
            add(a[0] - w * 2, a[3] + h, a[2] + w * 3, a[3] + h * 4)
        }
        return out
    }
}

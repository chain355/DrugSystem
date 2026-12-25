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
                val win = window(a, base.width, base.height) ?: return@forEachIndexed
                val crop = OcrImageUtil.crop(base, win[0], win[1], win[2], win[3]) ?: return@forEachIndexed
                try {
                    val up = OcrImageUtil.scaleBy(crop, SCALE, MAX_SIDE)
                    // 局部区域只做整图一次解码（含倒置）：码在裁切放大后占比很大，够用且快。
                    val hits = runCatching { BarcodeDecoder.decodeFast(up) }.getOrDefault(emptyList())
                    OcrDebugLog.d(
                        "barcode",
                        "区域补解 #$index (${win[0]},${win[1]},${win[2]},${win[3]}) " +
                            "${crop.width}x${crop.height}→${up.width}x${up.height} hits=${hits.size} " +
                            hits.joinToString(","),
                    )
                    out += hits
                    if (up !== crop) up.recycle()
                } finally {
                    crop.recycle()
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
        page?.lines?.forEach { line ->
            if (!ANCHOR_REGEX.containsMatchIn(line.text)) return@forEach
            val rect = rect(line.box) ?: return@forEach
            val cx = (rect[0] + rect[2]) / 2
            val cy = (rect[1] + rect[3]) / 2
            val dup = (labeled + other).any {
                abs((it[0] + it[2]) / 2 - cx) < 140 && abs((it[1] + it[3]) / 2 - cy) < 110
            }
            if (dup) return@forEach
            // 「药品追溯码」纯标签才代表一个药盒；「标识码 / 序列号」只是辅助锚点。
            if (line.text.contains("追溯码") && !DIGIT_RUN.containsMatchIn(line.text)) labeled += rect
            else other += rect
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

    /** 标签右侧 / 下方留余量，把数字行和条码一起框进来。 */
    private fun window(a: IntArray, width: Int, height: Int): IntArray? {
        val w = (a[2] - a[0]).coerceAtLeast(1)
        val h = (a[3] - a[1]).coerceAtLeast(1)
        val left = (a[0] - w * 5).coerceIn(0, width - 1)
        val top = (a[1] - h * 2).coerceIn(0, height - 1)
        val right = (a[2] + w * 9).coerceIn(left + 1, width)
        val bottom = (a[3] + h * 8).coerceIn(top + 1, height)
        if (right - left < 200 || bottom - top < 80) return null
        return intArrayOf(left, top, right, bottom)
    }
}

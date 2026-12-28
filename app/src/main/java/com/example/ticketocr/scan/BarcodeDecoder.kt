package com.example.ticketocr.scan

import android.graphics.Bitmap
import android.graphics.Color
import com.example.ticketocr.ocr.onnx.OcrImageUtil
import com.example.ticketocr.util.OcrDebugLog
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import java.io.File

/**
 * 基于 ZXing（GitHub 开源、纯 Java、零依赖、完全离线）的条码 / 二维码解码器。
 *
 * 聚焦药品追溯码常见格式：Code128 为主，兼顾 QR、Data Matrix、EAN/UPC、ITF、
 * Code39/93、Codabar。提交照片后在后台线程批量解码；reader 复用并在每次
 * 解码后 reset，避免跨帧状态残留。同一画面内出现多个码时全部识别、按去重后的顺序返回。
 *
 * 照片解码链路：EXIF 方向纠正 + 受控分辨率采样 → 反光高光邻域补全 → 按横竖图选朝向
 * 整图解码 → 四象限 / 九宫格分块解码；局部二值化 Hybrid 失败时回退全局直方图二值化。
 */
object BarcodeDecoder {

    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(
                    BarcodeFormat.CODE_128,
                    BarcodeFormat.QR_CODE,
                    BarcodeFormat.DATA_MATRIX,
                    BarcodeFormat.EAN_13,
                    BarcodeFormat.EAN_8,
                    BarcodeFormat.UPC_A,
                    BarcodeFormat.UPC_E,
                    BarcodeFormat.ITF,
                    BarcodeFormat.CODE_39,
                    BarcodeFormat.CODE_93,
                    BarcodeFormat.CODABAR,
                ),
                DecodeHintType.TRY_HARDER to true,
            ),
        )
    }

    /** 多码读取器：在整幅图与各分块上重复解码，尽量找回同一画面内的全部码。 */
    private val multiReader = GenericMultipleBarcodeReader(reader)

    /** 分块短边小于该值时等比放大，避免小条码模块宽度不足。 */
    private const val MIN_BLOCK_SHORT_SIDE = 320

    /** 药品追溯码为 20 位纯数字；其余格式（EAN/QR 文本等）一律丢弃。 */
    private val CODE_REGEX = Regex("""\d{20}""")

    /** 反光高光灰度阈值：高于该值视为镜面过曝，需邻域补全。 */
    private const val HIGHLIGHT_GRAY = 245

    /** 从照片文件解码：受控采样、反光补全后做两朝向与分块解码。 */
    fun decodeFile(path: String): List<String> {
        val src = OcrImageUtil.decodeBarcode(File(path)) ?: run {
            OcrDebugLog.d("barcode", "decodeBarcode 返回空: $path")
            return emptyList()
        }
        val repaired = repairHighlights(src)
        val contrast = stretchContrast(repaired ?: src)
        val target = contrast ?: repaired ?: src
        val hits = decodeBitmapMultiOrientation(target)
        contrast?.recycle()
        if (repaired != null) repaired.recycle()
        src.recycle()
        return hits
    }

    /** 解码位图；识别失败返回空列表。 */
    @Synchronized
    fun decode(bitmap: Bitmap): List<String> = decodeBitmapMultiOrientation(bitmap)

    /**
     * 局部补解专用：按 0°/180°/90°/270° 各做一次整图解码，不走降采样 / 分块 / 条带兜底。
     * 用于已按标签裁好、放大过的条码区域——码在区域里占比大，整图一次就能出；
     * 药盒侧放时条码也会横躺 90°/270°，必须把四个朝向都过一遍，出码后提前结束省时间。
     */
    @Synchronized
    fun decodeFast(bitmap: Bitmap): List<String> {
        val all = LinkedHashSet<String>()
        for (deg in intArrayOf(0, 180, 90, 270)) {
            val bmp = if (deg == 0) bitmap else OcrImageUtil.rotate(bitmap, deg)
            try {
                all += decodeBitmapOnce(bmp)
            } finally {
                if (bmp !== bitmap) bmp.recycle()
            }
            if (all.isNotEmpty()) break
        }
        return all.map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    /**
     * 整图 / 分块多朝向解码：先 0°。
     * 0° 已出码也仍要过一遍 180°——同一张照片里可能同时拍到正放和倒放的药盒，
     * 倒放那个的条码只有旋转 180° 才能解出来；此时 180° 只跑轻量分块（四象限 + 横带）省时间。
     * 只有 0° 完全无码时才用 180° 全量分块，并继续试 90°/270° 与条带放大兜底。
     */
    private fun decodeBitmapMultiOrientation(src: Bitmap): List<String> {
        val all = LinkedHashSet<String>()
        decodeOrientation(src, 0, all)
        if (all.isEmpty()) {
            decodeOrientation(src, 180, all)
        } else {
            decodeOrientation(src, 180, all, light = true)
        }
        if (all.size <= 1) {
            decodeOrientation(src, 90, all, light = true)
            decodeOrientation(src, 270, all, light = true)
        }
        // 仍无码：原分辨率横向条带放大兜底，专攻模糊 / 贴边 / 小条码（缩样解码丢失的模块宽度）。
        if (all.isEmpty()) {
            stripFallback(src, 0, all)
            if (all.isEmpty()) stripFallback(src, 180, all)
        }
        return all.map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    /**
     * 横向条带放大重解码：把整图按高度切成多条横带，每条放大到短边阈值以上再解。
     * 模糊照片中，整幅二值化会失败，但局部条带保留更清晰的条空，放大后模块宽度足够。
     */
    private fun stripFallback(src: Bitmap, degrees: Int, all: MutableSet<String>) {
        val bmp = if (degrees == 0) src else OcrImageUtil.rotate(src, degrees)
        val w = bmp.width
        val h = bmp.height
        val strips = 6
        val overlap = h / strips / 4
        for (i in 0 until strips) {
            val top = (i * h / strips - overlap).coerceAtLeast(0)
            val bottom = ((i + 1) * h / strips + overlap).coerceAtMost(h)
            if (bottom - top < 8) continue
            val strip = OcrImageUtil.crop(bmp, 0, top, w, bottom) ?: continue
            val scaled = upscaleIfSmall(strip)
            val target = scaled ?: strip
            val hits = decodeBitmapOnce(target)
            if (hits.isNotEmpty()) {
                OcrDebugLog.d("barcode", "strip#$i deg=$degrees ${w}x${bottom - top} hits=${hits.joinToString(",")}")
                all.addAll(hits)
            }
            if (scaled != null) scaled.recycle()
            strip.recycle()
        }
        if (bmp != src) bmp.recycle()
    }

    /** 单朝向旋转、整图与分块解码，命中结果并入汇总集合；非 0° 位图用完回收。 */
    private fun decodeOrientation(src: Bitmap, degrees: Int, all: MutableSet<String>, light: Boolean = false) {
        val bmp = if (degrees == 0) src else OcrImageUtil.rotate(src, degrees)
        val hits = decodeWholeAndBlocks(bmp, light)
        OcrDebugLog.d(
            "barcode",
            "deg=$degrees size=${bmp.width}x${bmp.height} hits=${hits.size} ${hits.joinToString(",")}",
        )
        all.addAll(hits)
        if (bmp != src) bmp.recycle()
    }

    /** 整图解码 + 多尺度降采样档 + 四象限 / 九宫格 / 大图细网格分块解码，找回被裁切或偏小的码。 */
    private fun decodeWholeAndBlocks(bmp: Bitmap, light: Boolean = false): List<String> {
        val found = mutableListOf<String>()
        val wholeHits = decodeBitmapOnce(bmp)
        found += wholeHits

        // 整图未出码时，按短边两档降采样重解：缩小后背景噪声被平滑，条空在不同 DPI 下可能重新可定位。
        if (wholeHits.isEmpty()) {
            listOf(1000, 650).forEach { targetShort ->
                val scaled = scaleToShortSide(bmp, targetShort) ?: return@forEach
                val hits = decodeBitmapOnce(scaled)
                if (hits.isNotEmpty()) {
                    OcrDebugLog.d(
                        "barcode",
                        "scale=${scaled.width}x${scaled.height} hits=${hits.joinToString(",")}",
                    )
                    found += hits
                }
                scaled.recycle()
            }
        }

        // 关键：整图已经出 1 个码也不能提前返回。同一画面里可能拍着多盒药，
        // GenericMultipleBarcodeReader 在整图上往往只能抓到其中一个，必须继续用分块
        // 把其余码找出来；整图已命中时只用轻量分块（四象限 + 横带）补解。
        val supplementOnly = !light && wholeHits.isNotEmpty()
        blockCrops(bmp, light || supplementOnly).forEachIndexed { index, (l, t, r, b) ->
            val block = OcrImageUtil.crop(bmp, l, t, r, b) ?: return@forEachIndexed
            val scaled = upscaleIfSmall(block)
            val target = scaled ?: block
            val hits = decodeBitmapOnce(target)
            if (hits.isNotEmpty()) {
                OcrDebugLog.d("barcode", "block#$index ${r - l}x${b - t} hits=${hits.joinToString(",")}")
                found += hits
            }
            if (scaled != null) scaled.recycle()
            block.recycle()
        }
        return found.distinct()
    }

    /** 短边已达标时返回 null；否则等比缩放至短边 [targetShort]，返回新位图。 */
    private fun scaleToShortSide(src: Bitmap, targetShort: Int): Bitmap? {
        val shortSide = minOf(src.width, src.height)
        if (shortSide <= targetShort) return null
        val scale = targetShort.toFloat() / shortSide
        val nw = (src.width * scale).toInt().coerceAtLeast(1)
        val nh = (src.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    /** 生成分块坐标：四象限 + 九宫格 +（大图）4x4 细网格 + 全宽横带 + 全高竖带 + 中心块，块间带重叠。 */
    private fun blockCrops(bmp: Bitmap, light: Boolean = false): List<IntArray> {
        val w = bmp.width
        val h = bmp.height
        val cells = mutableListOf<IntArray>()

        fun grid(cols: Int, rows: Int, overlapRatio: Double) {
            for (ry in 0 until rows) {
                for (cx in 0 until cols) {
                    val l = cx * w / cols
                    val t = ry * h / rows
                    val r = (cx + 1) * w / cols
                    val b = (ry + 1) * h / rows
                    val ox = ((r - l) * overlapRatio).toInt()
                    val oy = ((b - t) * overlapRatio).toInt()
                    cells += intArrayOf(
                        (l - ox).coerceAtLeast(0), (t - oy).coerceAtLeast(0),
                        (r + ox).coerceAtMost(w), (b + oy).coerceAtMost(h),
                    )
                }
            }
        }

        // 轻量分块（侧放朝向，或 0° 已出码后的 180° 补解）：只给四象限 + 横带，
        // 横带是实测最容易命中偏小条码的块，跳过九宫格 / 4x4 细网格省时间。
        if (light) {
            grid(2, 2, 0.12)
            val hOverlap = h / 20
            for (gy in 0 until 5) {
                cells += intArrayOf(
                    0, (gy * h / 5 - hOverlap).coerceAtLeast(0),
                    w, ((gy + 1) * h / 5 + hOverlap).coerceAtMost(h),
                )
            }
            return cells
        }

        // 四象限 + 九宫格；重叠边距防止条码压在格线上被切断。
        grid(2, 2, 0.12)
        grid(3, 3, 0.12)
        // 大图条码占比小，追加 4x4 细网格；小图沿用既有块密度，避免无谓解码耗时。
        if (minOf(w, h) > 1000) grid(4, 4, 0.12)

        // 全宽横条带（五等分），找回贴边 / 跨格的横排条码。
        val hOverlap = h / 20
        for (gy in 0 until 5) {
            cells += intArrayOf(
                0, (gy * h / 5 - hOverlap).coerceAtLeast(0),
                w, ((gy + 1) * h / 5 + hOverlap).coerceAtMost(h),
            )
        }
        // 全高竖条带（左 / 中 / 右），找回竖排条码。
        val wOverlap = w / 20
        for (gx in 0 until 3) {
            cells += intArrayOf(
                (gx * w / 3 - wOverlap).coerceAtLeast(0), 0,
                ((gx + 1) * w / 3 + wOverlap).coerceAtMost(w), h,
            )
        }
        // 中心区域块：条码常落在画面中部，单独裁出中心 1/2 区域放大定位。
        cells += intArrayOf(w / 4, h / 4, 3 * w / 4, 3 * h / 4)
        return cells
    }

    /** 分块短边过小时等比放大到 [MIN_BLOCK_SHORT_SIDE]，返回新位图（无需放大时为 null）。 */
    private fun upscaleIfSmall(block: Bitmap): Bitmap? {
        val shortSide = minOf(block.width, block.height)
        if (shortSide >= MIN_BLOCK_SHORT_SIDE) return null
        val scale = MIN_BLOCK_SHORT_SIDE.toFloat() / shortSide
        val nw = (block.width * scale).toInt().coerceAtLeast(1)
        val nh = (block.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(block, nw, nh, true)
    }

    /**
     * 反光高光补全：同列内被镜面冲白的连续像素段，取上下最近非高光像素的灰度填充，
     * 缓解高光把条/空冲断。无明显高光时返回 null 复用原位图。
     */
    private fun repairHighlights(src: Bitmap): Bitmap? {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = IntArray(w * h)
        var anyHighlight = false
        for (i in 0 until w * h) {
            val p = pixels[i]
            val g = (0.299f * ((p shr 16) and 0xFF) +
                0.587f * ((p shr 8) and 0xFF) +
                0.114f * (p and 0xFF)).toInt()
            gray[i] = g
            if (g > HIGHLIGHT_GRAY) anyHighlight = true
        }
        if (!anyHighlight) return null

        for (x in 0 until w) {
            var y = 0
            while (y < h) {
                if (gray[y * w + x] <= HIGHLIGHT_GRAY) { y++; continue }
                var e = y
                while (e < h && gray[e * w + x] > HIGHLIGHT_GRAY) e++
                val up = if (y - 1 >= 0) gray[(y - 1) * w + x] else -1
                val dn = if (e < h) gray[e * w + x] else -1
                val fill = when {
                    up >= 0 && dn >= 0 -> (up + dn) / 2
                    up >= 0 -> up
                    dn >= 0 -> dn
                    else -> -1
                }
                if (fill >= 0) {
                    for (k in y until e) {
                        gray[k * w + x] = fill
                        pixels[k * w + x] = Color.argb(255, fill, fill, fill)
                    }
                }
                y = e
            }
        }

        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        dst.setPixels(pixels, 0, w, 0, 0, w, h)
        return dst
    }

    /** 灰度线性拉伸到满量程，拉开模糊 / 低对比照片的条空差异；动态范围极窄时返回 null。 */
    private fun stretchContrast(src: Bitmap): Bitmap? {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h)
        var min = 255
        var max = 0
        for (i in pixels.indices) {
            val p = pixels[i]
            val g = (0.299f * ((p shr 16) and 0xFF) +
                0.587f * ((p shr 8) and 0xFF) +
                0.114f * (p and 0xFF)).toInt()
            gray[i] = g
            if (g < min) min = g
            if (g > max) max = g
        }
        if (max - min <= 8) return null
        val out = IntArray(w * h)
        for (i in gray.indices) {
            val y = ((gray[i] - min) * 255 / (max - min)).coerceIn(0, 255)
            out[i] = Color.argb(255, y, y, y)
        }
        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        dst.setPixels(out, 0, w, 0, 0, w, h)
        return dst
    }

    private fun decodeBitmapOnce(bitmap: Bitmap): List<String> {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        return decodeSource(source)
    }

    private fun decodeSource(source: LuminanceSource): List<String> {
        val results = mutableListOf<String>()
        // 先局部自适应二值化；空白时再回退全局直方图二值化。
        listOf(
            { HybridBinarizer(source) },
            { GlobalHistogramBinarizer(source) },
        ).forEach { factory ->
            if (results.isNotEmpty()) return@forEach
            runCatching {
                val bitmap = BinaryBitmap(factory())
                val multiple = runCatching { multiReader.decodeMultiple(bitmap) }
                    .getOrElse { arrayOf(reader.decodeWithState(bitmap)) }
                results += multiple.mapNotNull { it?.text }
            }
            reader.reset()
        }
        return results.map { it.trim() }
            .filter { it.isNotEmpty() && CODE_REGEX.matches(it) }
            .distinct()
    }
}

package com.example.ticketocr.ocr

import android.content.Context
import android.graphics.Bitmap
import com.example.ticketocr.ocr.onnx.Classifier
import com.example.ticketocr.ocr.onnx.DetBox
import com.example.ticketocr.ocr.onnx.Detector
import com.example.ticketocr.ocr.onnx.OcrImageUtil
import com.example.ticketocr.ocr.onnx.Recognizer
import com.example.ticketocr.util.OcrDebugLog
import ai.onnxruntime.OrtEnvironment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * RapidOCR（ONNX）Android 推理实现。
 *
 * 模型已随 APK 内置在 `assets/ocr/`，无需手动下载：
 *  - det：ch_PP-OCRv4_det_infer.onnx       文本检测
 *  - cls：ch_ppocr_mobile_v2.0_cls_infer.onnx 方向分类
 *  - rec：ch_PP-OCRv4_rec_infer.onnx       文本识别
 *  - dict：ppocr_keys_v1.txt               识别字典
 *
 * 推理链路：检测文本框 → 方向分类矫正 → 逐框 CTC 识别 → 同行合并排序。
 */
class RapidOcrEngine(private val context: Context) : OcrEngine {

    private val pipeline = RapidOnnxPipeline(context)

    @Volatile
    private var initialized = false

    override suspend fun ensureInitialized() = withContext(Dispatchers.IO) {
        if (initialized) return@withContext
        pipeline.load()
        initialized = true
    }

    override suspend fun recognize(
        image: File,
        onProgress: ((Int, String) -> Unit)?,
    ): OcrPage = withContext(Dispatchers.IO) {
        if (!initialized) {
            pipeline.load()
            initialized = true
        }
        pipeline.recognize(image, onProgress)
    }

    override suspend fun recognizeTrace(
        image: File,
        onProgress: ((Int, String) -> Unit)?,
        knownCodeCount: Int,
    ): OcrPage = withContext(Dispatchers.IO) {
        if (!initialized) {
            pipeline.load()
            initialized = true
        }
        pipeline.recognizeTrace(image, onProgress, knownCodeCount)
    }
}

/** ONNX 推理管线：检测 → 方向分类 → 识别。 */
internal class RapidOnnxPipeline(private val context: Context) {

    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    private lateinit var detector: Detector
    private lateinit var classifier: Classifier
    private lateinit var recognizer: Recognizer

    @Volatile
    private var loaded = false

    /** 校验内置模型并加载三个 ONNX 会话。 */
    fun load() {
        val names = assetNames()
        val missing = REQUIRED_ASSETS.filter { it !in names }
        if (missing.isNotEmpty()) {
            throw IllegalStateException(
                "OCR 模型未就位：${missing.joinToString()}（包内 assets/ocr 实际包含：" +
                    "${names.joinToString()}）。请重新安装内置模型的应用包。"
            )
        }
        detector = runCatching { Detector(env, context.assets, "$DIR/$DET_NAME") }
            .getOrElse { throw IllegalStateException("检测模型加载失败：${it.message}", it) }
        classifier = runCatching { Classifier(env, context.assets, "$DIR/$CLS_NAME") }
            .getOrElse { throw IllegalStateException("方向分类模型加载失败：${it.message}", it) }
        recognizer = runCatching { Recognizer(env, context.assets, "$DIR/$REC_NAME", "$DIR/$KEYS_NAME") }
            .getOrElse { throw IllegalStateException("识别模型加载失败：${it.message}", it) }
        loaded = true
    }

    fun recognize(
        image: File,
        onProgress: ((Int, String) -> Unit)? = null,
    ): OcrPage {
        check(loaded) { "OCR 管线尚未加载" }
        onProgress?.invoke(5, "解码图片")
        val bitmap = OcrImageUtil.decodeRotated(image)
            ?: run {
                OcrDebugLog.d("decode", "解码失败：${image.absolutePath}")
                throw IllegalArgumentException("无法解码图片：${image.absolutePath}")
            }
        OcrDebugLog.d("decode", "文件=${image.name} 尺寸=${bitmap.width}x${bitmap.height}")
        val enhanced = OcrImageUtil.enhanceForOcr(bitmap)

        var working = enhanced
        try {
            onProgress?.invoke(15, "检测文字区域")
            var boxes = detector.detect(working)
            OcrDebugLog.d("detect", "检出文本框=${boxes.size}")

            // 整图横躺兜底：EXIF 常只标 180°，若实际横躺 90/270°，检出框会全是竖高条。
            // 竖高框占比异常时，旋转 90/270° 各重检测一次，选横排框最多的方向。
            if (dominantTall(boxes)) {
                OcrDebugLog.d("detect", "竖高框占比异常，尝试 90/270° 整图重检测")
                var bestRot = working
                var bestBoxes = boxes
                var bestScore = horizontalScore(boxes)
                for (deg in intArrayOf(90, 270)) {
                    val rot = OcrImageUtil.rotate(working, deg)
                    val rotBoxes = detector.detect(rot)
                    val rotScore = horizontalScore(rotBoxes)
                    OcrDebugLog.d("detect", "旋转${deg}° 框=${rotBoxes.size} 横排分=$rotScore")
                    if (rotScore > bestScore) {
                        if (bestRot != working) bestRot.recycle()
                        bestRot = rot
                        bestBoxes = rotBoxes
                        bestScore = rotScore
                    } else {
                        rot.recycle()
                    }
                }
                working = bestRot
                boxes = bestBoxes
            }

            val items = mutableListOf<RowItem>()
            val total = boxes.size.coerceAtLeast(1)

            boxes.forEachIndexed { index, box ->
                val crop = OcrImageUtil.crop(
                    working, box.left, box.top, box.right, box.bottom
                ) ?: return@forEachIndexed
                var bestText = ""
                var bestConf = 0f
                var bestAngle = 0
                try {
                    // 基准方向：先按 180° 方向分类校正后识别。
                    var base = crop
                    var baseRotated = false
                    try {
                        baseRotated = classifier.needRotate180(base)
                        if (baseRotated) base = OcrImageUtil.rotate180(base)
                        val baseRes = recognizer.recognize(base)
                        bestText = baseRes.first
                        bestConf = baseRes.second
                        bestAngle = if (baseRotated) 180 else 0
                    } finally {
                        if (baseRotated) base.recycle()
                    }

                    // 竖高框兜底：整行文字可能横躺 90°/270°，原方向识别为空时再旋转各试一次，取置信更高者。
                    val tall = crop.height > crop.width * 1.3
                    if (bestText.isBlank() && tall) {
                        for (deg in intArrayOf(90, 270)) {
                            val rot = OcrImageUtil.rotate(crop, deg)
                            val res = recognizer.recognize(rot)
                            rot.recycle()
                            if (res.first.isNotBlank() && res.second > bestConf) {
                                bestText = res.first
                                bestConf = res.second
                                bestAngle = deg
                            }
                        }
                    }

                    val trimmed = bestText.trim()
                    OcrDebugLog.d(
                        "rec",
                        "#${index} box=(${box.left},${box.top},${box.right},${box.bottom}) " +
                            "angle=$bestAngle conf=${"%.2f".format(bestConf)} text=\"$trimmed\"",
                    )
                    if (trimmed.isNotEmpty()) {
                        items.add(RowItem(box.top, box.left, trimmed, box))
                    }
                } finally {
                    crop.recycle()
                }
                onProgress?.invoke(20 + (75 * (index + 1)) / total, "逐行识别 ${index + 1}/${total}")
            }

            val lines = mergeRows(items).map {
                OcrLine(it.text, boxToPoints(it.box), it.words)
            }
            OcrDebugLog.d("merge", "合并后行数=${lines.size}")
            onProgress?.invoke(100, "整理结果")
            return OcrPage(
                lines = lines,
                rawText = lines.joinToString("\n") { it.text },
            )
        } finally {
            working.recycle()
        }
    }

    /** 竖高框（高 > 宽×1.3）占比是否异常偏高，提示整图横躺。 */
    private fun dominantTall(boxes: List<DetBox>): Boolean {
        if (boxes.size < 5) return false
        val tall = boxes.count { (it.bottom - it.top) > (it.right - it.left) * 1.3 }
        return tall.toFloat() / boxes.size > 0.6f
    }

    /** 横排框（宽 ≥ 高）计数，用于挑选方向；横排文字才是正常票据朝向。 */
    private fun horizontalScore(boxes: List<DetBox>): Int =
        boxes.count { (it.right - it.left) >= (it.bottom - it.top) }

    /**
     * 追溯码专用识别：高分辨率解码 → 2000 长边检测 → 检测框回原图裁切识别。
     * 不走票据增强，避免药盒彩印 / 反光被强灰度拉伸后数字与底纹粘连。
     *
     * 一轮整图识别常常只读懂「药品追溯码」标签而读不出下方的小号数字行，
     * 因此再按标签位置做若干轮局部放大补识别，最后把各轮文本合并——
     * 20 位码经常被 OCR 拆成「标识码 + 序列号」两段，分散在不同轮次里，
     * 合并后才能拼出完整码。
     *
     * @param knownCodeCount 条码解码已得到的码数，用来判断是否还需要补识别。
     */
    fun recognizeTrace(
        image: File,
        onProgress: ((Int, String) -> Unit)? = null,
        knownCodeCount: Int = 0,
    ): OcrPage {
        check(loaded) { "OCR 管线尚未加载" }
        onProgress?.invoke(5, "高分辨率解码")
        val base = OcrImageUtil.decodeTrace(image)
            ?: run {
                OcrDebugLog.d("trace", "高分辨率解码失败：${image.absolutePath}")
                throw IllegalArgumentException("无法解码图片：${image.absolutePath}")
            }
        OcrDebugLog.d("trace", "文件=${image.name} 高分辨率尺寸=${base.width}x${base.height}")
        try {
            val pages = mutableListOf<OcrPage>()
            val first = recognizeTraceBitmap(base, onProgress)
            pages += first
            val anchors = traceAnchors(first)
            // 药盒数 ≈ 只写着「药品追溯码」的纯标签行数（带数字的标识码 / 序列号行不算）。
            val boxCount = anchors.count { it.labelOnly }.let { if (it > 0) it else anchors.size }
            // 需要凑到的码数：条码已解出的数量与照片里药盒数取大者。
            val target = maxOf(knownCodeCount, boxCount, 1)
            var found = maxOf(knownCodeCount, traceCodeCount(pages))
            OcrDebugLog.d("trace", "标签数=${anchors.size} 药盒标签=$boxCount 已知码=$knownCodeCount 本地候选=$found")

            // 已得码不足才逐个标签放大补识别；纯标签优先，每个药盒只补一次。
            // 首轮 OCR 一条完整码也没抽出来、但条码已解出码时，仍强制做一次标签放大：
            // 实测两盒同框时整图 / 180° 可能都只解到倒放那盒的码，OCR 又只读到正放盒标签，
            // 此时数量看似够了（known=1、boxCount=1），必须放大标签把正放盒的文字码读出来。
            var forceVerifyZoom = knownCodeCount == 1 && boxCount <= 1 &&
                traceCodeCount(pages) == 0 && anchors.isNotEmpty()
            var zoomed = 0
            for (anchor in anchors.sortedByDescending { it.labelOnly }) {
                if (found >= target && !forceVerifyZoom) break
                if (zoomed >= MAX_TRACE_ZOOM) break
                val win = traceZoomWindow(anchor.rect, base.width, base.height) ?: continue
                val crop = OcrImageUtil.crop(base, win[0], win[1], win[2], win[3]) ?: continue
                try {
                    val factor = (TRACE_ZOOM_WIDTH / crop.width.toFloat()).coerceIn(1.2f, 3.2f)
                    val up = OcrImageUtil.scaleBy(crop, factor, 2400)
                    OcrDebugLog.d(
                        "trace",
                        "标签区放大补识别 #$zoomed (${win[0]},${win[1]},${win[2]},${win[3]}) " +
                            "${crop.width}x${crop.height}→${up.width}x${up.height}",
                    )
                    pages += recognizeTraceBitmap(up, null, boxThresh = 0.35f)
                    if (up !== crop) up.recycle()
                } finally {
                    crop.recycle()
                }
                zoomed++
                forceVerifyZoom = false
                found = maxOf(knownCodeCount, traceCodeCount(pages))
            }

            // 仍然一个码都没凑出来时，把下半区整体放大再补一遍（旧的整片兜底）。
            if (found == 0) {
                val bandTop = (base.height * 0.30f).toInt().coerceIn(0, base.height - 1)
                val band = OcrImageUtil.crop(base, 0, bandTop, base.width, base.height)
                if (band != null) {
                    try {
                        val up = OcrImageUtil.scaleBy(band, 1.6f, 2600)
                        OcrDebugLog.d(
                            "trace",
                            "下半区放大补识别 ${band.width}x${band.height}→${up.width}x${up.height}",
                        )
                        // 补识别结果一律并入，不再整页替换：整图那轮读到的标签 / 半段数字
                        // 往往正是拼出完整 20 位码所缺的部分。
                        pages += recognizeTraceBitmap(up, null, boxThresh = 0.35f)
                        if (up !== band) up.recycle()
                    } finally {
                        band.recycle()
                    }
                }
            }

            return mergeTracePages(pages)
        } finally {
            base.recycle()
        }
    }

    /**
     * 合并多轮识别结果：首轮（base 坐标）的行全部原样保留，不能按文本全局去重——
     * 同一张照片里多个药盒都会印「药品追溯码」，全局去重会把第二个药盒的标签行吞掉，
     * 后续区域补解就会把双盒误判成单盒而跳过。补识别页（局部放大坐标）只并入首轮没有的
     * 数字片段，并跳过其中的标签行，避免把裁切坐标系里的「药品追溯码」当成新药盒锚点。
     */
    private fun mergeTracePages(pages: List<OcrPage>): OcrPage {
        if (pages.size <= 1) return pages.firstOrNull() ?: OcrPage(emptyList(), "")
        val base = pages.first()
        val lines = mutableListOf<OcrLine>()
        val seen = HashSet<String>()
        for (line in base.lines) {
            val key = line.text.filterNot { it.isWhitespace() }
            if (key.isNotEmpty()) {
                seen += key
                lines += line
            }
        }
        for (page in pages.drop(1)) {
            for (line in page.lines) {
                val text = line.text.trim()
                val key = text.filterNot { it.isWhitespace() }
                // 只跳过没有数字的纯「药品追溯码」标签；带 标识码/序列号 数字的补识别行
                // 正是 OCR 兜底拼出 20 位码的关键，必须保留。
                if (key.isEmpty()) continue
                if (text.contains("追溯码") && !DIGIT_RUN_REGEX.containsMatchIn(text)) continue
                if (seen.add(key)) lines += line
            }
        }
        return OcrPage(lines = lines, rawText = lines.joinToString("\n") { it.text })
    }

    /** 已凑出的追溯码数量（含两段拼接的情形）。 */
    private fun traceCodeCount(pages: List<OcrPage>): Int =
        CodeTextExtractor.extract(
            pages.flatMap { it.lines }.joinToString("\n") { it.text },
        ).size

    private data class TraceAnchor(val rect: IntArray, val labelOnly: Boolean)

    /** 页面里「药品追溯码 / 药品标识码 / 序列号」标签的矩形（base 坐标系）。 */
    private fun traceAnchors(page: OcrPage): List<TraceAnchor> {
        val out = mutableListOf<TraceAnchor>()
        fun add(rect: IntArray, rawText: String) {
            val text = rawText.trim()
            if (!TRACE_ANCHOR_REGEX.containsMatchIn(text)) return
            // 同一个标签在多轮里会重复出现，按中心点粗略去重；纯标签优先覆盖辅助锚点。
            val cx = (rect[0] + rect[2]) / 2
            val cy = (rect[1] + rect[3]) / 2
            // 纯标签：只写了「药品追溯码」、没带一长串数字。
            val labelOnly = text.contains("追溯码") && !DIGIT_RUN_REGEX.containsMatchIn(text)
            val index = out.indexOfFirst {
                val r = it.rect
                abs((r[0] + r[2]) / 2 - cx) < 120 && abs((r[1] + r[3]) / 2 - cy) < 90
            }
            if (index >= 0) {
                if (labelOnly && !out[index].labelOnly) out[index] = TraceAnchor(rect, true)
            } else {
                out += TraceAnchor(rect, labelOnly)
            }
        }
        page.lines.forEach { line ->
            // mergeRows 会把同一水平行里不同盒子 / 不同字段的文本拼成一行；
            // 顶部「药品追溯码」若和右侧批号拼在一起，用整行文本会把纯标签误判成带数字行。
            // 优先按词元（原始检测框）判定标签，保证多盒照片的药盒数不会少算。
            if (line.words.isNotEmpty()) {
                line.words.forEach { w ->
                    val r = intArrayOf(w.left, w.top, w.right, w.bottom)
                    if (r[2] > r[0] && r[3] > r[1]) add(r, w.text)
                }
            } else {
                val rect = lineRect(line) ?: return@forEach
                add(rect, line.text)
            }
        }
        return out
    }

    private fun lineRect(line: OcrLine): IntArray? {
        val points = line.box ?: return null
        if (points.isEmpty()) return null
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        points.forEach { p ->
            if (p.size < 2) return@forEach
            l = min(l, p[0].toInt())
            t = min(t, p[1].toInt())
            r = max(r, p[0].toInt())
            b = max(b, p[1].toInt())
        }
        if (l >= r || t >= b) return null
        return intArrayOf(l, t, r, b)
    }

    /**
     * 以标签为锚取一个包含「数字行 + 条码」的窗口：标签通常在码的上方或左侧，
     * 所以向右、向下多留余量。放大后小号数字才够检测阈值。
     */
    private fun traceZoomWindow(anchor: IntArray, width: Int, height: Int): IntArray? {
        val w = (anchor[2] - anchor[0]).coerceAtLeast(1)
        val h = (anchor[3] - anchor[1]).coerceAtLeast(1)
        // 横排标签下方紧跟着条码与小号数字行；窗口过宽会把整屏都框进来，放大倍率被摊薄。
        // 收紧左右留白（约 5 倍标签宽），纵向留出条码 + 数字行（约 6 倍标签高）。
        // 侧放药盒的标签在 base 坐标里是竖高条：数行与标签并排，需要向两侧和上下对称留白。
        val vertical = h > w * 1.25f
        val left: Int
        val top: Int
        val right: Int
        val bottom: Int
        if (vertical) {
            left = (anchor[0] - w * 4).coerceIn(0, width - 1)
            right = (anchor[2] + w * 4).coerceIn(left + 1, width)
            top = (anchor[1] - h * 3).coerceIn(0, height - 1)
            bottom = (anchor[3] + h * 3).coerceIn(top + 1, height)
        } else {
            left = (anchor[0] - w * 2).coerceIn(0, width - 1)
            top = (anchor[1] - (h * 1.5f).toInt()).coerceIn(0, height - 1)
            right = (anchor[2] + w * 3).coerceIn(left + 1, width)
            bottom = (anchor[3] + h * 5).coerceIn(top + 1, height)
        }
        if (right - left < 160 || bottom - top < 60) return null
        return intArrayOf(left, top, right, bottom)
    }

    /** 在 [src] 上做一次检测 + 逐框识别；检测图压到 2000 长边，裁切仍回 [src] 原分辨率。 */
    private fun recognizeTraceBitmap(
        src: Bitmap,
        onProgress: ((Int, String) -> Unit)?,
        allowRotatePage: Boolean = true,
        boxThresh: Float = 0.5f,
    ): OcrPage {
        onProgress?.invoke(15, "检测追溯码文字")
        val det = OcrImageUtil.scaleToMaxSide(src, TRACE_DETECT_SIDE) ?: src
        try {
            val boxes = detector.detect(det, boxThresh)
            OcrDebugLog.d("trace", "检测图=${det.width}x${det.height} 检出框=${boxes.size}")
            // 药盒侧放时检出框几乎全是竖高条，识别模型只能读横排文字，直接识别会大片为空。
            // 整页旋转 90° 后所有竖排文字都变成横排（正放/倒放交给方向分类器），识别完再把坐标映射回原图。
            if (allowRotatePage && dominantTall(boxes)) {
                OcrDebugLog.d("trace", "检出框以竖高条为主，整页旋转 90° 重识别")
                val rotated = OcrImageUtil.rotate(src, 90)
                try {
                    val page = recognizeTraceBitmap(rotated, null, allowRotatePage = false, boxThresh = boxThresh)
                    return rotateTracePageBack(page, src.width, src.height)
                } finally {
                    if (rotated !== src) rotated.recycle()
                }
            }
            val sx = src.width.toFloat() / det.width
            val sy = src.height.toFloat() / det.height
            val items = mutableListOf<RowItem>()
            val total = boxes.size.coerceAtLeast(1)

            boxes.forEachIndexed { index, box ->
                val left = (box.left * sx).toInt().coerceIn(0, src.width - 1)
                val top = (box.top * sy).toInt().coerceIn(0, src.height - 1)
                val right = (box.right * sx).toInt().coerceIn(left + 1, src.width)
                val bottom = (box.bottom * sy).toInt().coerceIn(top + 1, src.height)
                // 检测框贴合文字时容易切掉数字边缘（尤其细数字行），识别前向外扩一点留白。
                val padX = max(4, (right - left) / 20)
                val padY = max(4, (bottom - top) / 6)
                val crop = OcrImageUtil.crop(
                    src,
                    (left - padX).coerceAtLeast(0),
                    (top - padY).coerceAtLeast(0),
                    (right + padX).coerceAtMost(src.width),
                    (bottom + padY).coerceAtMost(src.height),
                ) ?: return@forEachIndexed
                try {
                    var text = ""
                    var conf = 0f
                    var angle = 0
                    var work = crop
                    var rotated = false
                    try {
                        rotated = classifier.needRotate180(work)
                        if (rotated) work = OcrImageUtil.rotate180(work)
                        val res = recognizer.recognizeWide(work, TRACE_REC_WIDTH)
                        text = res.first.trim()
                        conf = res.second
                        angle = if (rotated) 180 else 0
                        // 方向分类器对长数字行可能给出不足 0.9 的置信度而判成 0°，
                        // 此时识别结果为空或置信度偏低；把另一个朝向也识别一次，取更可信的一侧。
                        if (text.isEmpty() || conf < 0.6f) {
                            val alt = if (rotated) crop else OcrImageUtil.rotate180(crop)
                            try {
                                val altRes = recognizer.recognizeWide(alt, TRACE_REC_WIDTH)
                                val altText = altRes.first.trim()
                                if (altText.isNotEmpty() && (text.isEmpty() || altRes.second > conf)) {
                                    text = altText
                                    conf = altRes.second
                                    angle = if (rotated) 0 else 180
                                }
                            } finally {
                                if (alt !== crop) alt.recycle()
                            }
                        }
                    } finally {
                        if (rotated) work.recycle()
                    }
                    if (text.isNotBlank()) {
                        items.add(RowItem(top, left, text, DetBox(left, top, right, bottom, box.score)))
                    }
                    OcrDebugLog.d(
                        "trace",
                        "#$index box=($left,$top,$right,$bottom) angle=$angle conf=${"%.2f".format(conf)} text=\"$text\"",
                    )
                } finally {
                    crop.recycle()
                }
                onProgress?.invoke(20 + (75 * (index + 1)) / total, "识别 ${index + 1}/$total")
            }
            val lines = mergeRows(items).map { OcrLine(it.text, boxToPoints(it.box), it.words) }
            onProgress?.invoke(100, "整理追溯码")
            return OcrPage(lines = lines, rawText = lines.joinToString("\n") { it.text })
        } finally {
            if (det !== src) det.recycle()
        }
    }

    /**
     * 把整页顺时针旋转 90° 后的识别坐标映射回原图。
     * 旋转后点 (x', y') 对应原图 (x = y', y = srcHeight - 1 - x')；
     * 文本已按旋转后的方向识别，保持原样即可。
     */
    private fun rotateTracePageBack(page: OcrPage, srcWidth: Int, srcHeight: Int): OcrPage {
        fun mapX(x: Float, y: Float): Float = y
        fun mapY(x: Float, y: Float): Float = (srcHeight - 1) - x
        val lines = page.lines.map { line ->
            val box = line.box?.map { p ->
                if (p.size >= 2) floatArrayOf(mapX(p[0], p[1]), mapY(p[0], p[1])) else p
            }
            val words = line.words.map { w ->
                // 旋转前框 (left,top,right,bottom) → 原图框 (top, H-1-right, bottom, H-1-left)
                WordBox(
                    text = w.text,
                    left = w.top,
                    top = srcHeight - 1 - w.right,
                    right = w.bottom,
                    bottom = srcHeight - 1 - w.left,
                )
            }
            OcrLine(text = line.text, box = box, words = words)
        }
        return OcrPage(
            lines = lines,
            rawText = lines.joinToString("\n") { it.text },
            fields = page.fields,
            rows = page.rows,
        )
    }

    private fun contains20Digits(page: OcrPage): Boolean =
        Regex("""\d{20}""").containsMatchIn(page.rawText.filterNot { it.isWhitespace() })

    /** 按纵向位置聚类成行，行内按从左到右合并文本。 */
    private fun mergeRows(items: List<RowItem>): List<RowItem> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedBy { it.top }
        val medianHeight = sorted.map { it.box.bottom - it.box.top }.sorted()
            .let { it[it.size / 2].coerceIn(MIN_ROW_H, MAX_ROW_H) }
        val rowThreshold = max(MIN_ROW_MERGE.toFloat(), medianHeight * ROW_MERGE_FACTOR)

        val groups = mutableListOf<MutableList<RowItem>>()
        for (item in sorted) {
            val group = groups.firstOrNull { abs(it.first().top - item.top) <= rowThreshold }
            if (group != null) group.add(item) else groups.add(mutableListOf(item))
        }

        return groups.map { group ->
            val ordered = group.sortedBy { it.left }
            val text = ordered.joinToString(" ") { it.text }
            val words = ordered.map { WordBox(it.text, it.left, it.top, it.box.right, it.box.bottom) }
            RowItem(ordered.first().top, ordered.first().left, text, ordered.first().box, words)
        }
    }

    private fun boxToPoints(box: DetBox): List<FloatArray> = listOf(
        floatArrayOf(box.left.toFloat(), box.top.toFloat()),
        floatArrayOf(box.right.toFloat(), box.top.toFloat()),
        floatArrayOf(box.right.toFloat(), box.bottom.toFloat()),
        floatArrayOf(box.left.toFloat(), box.bottom.toFloat()),
    )

    /** 列出 assets/ocr 目录下的文件名（不依赖流 available()，避免压缩流误判）。 */
    private fun assetNames(): Set<String> {
        val names: Set<String>? = runCatching { context.assets.list("ocr")?.toSet() }.getOrNull()
        return names.orEmpty()
    }

    private data class RowItem(
        val top: Int,
        val left: Int,
        val text: String,
        val box: DetBox,
        val words: List<WordBox> = emptyList(),
    )

    companion object {
        private const val DIR = "ocr"
        private const val DET_NAME = "ch_PP-OCRv4_det_infer.onnx"
        private const val CLS_NAME = "ch_ppocr_mobile_v2.0_cls_infer.onnx"
        private const val REC_NAME = "ch_PP-OCRv4_rec_infer.onnx"
        private const val KEYS_NAME = "ppocr_keys_v1.txt"

        private const val TRACE_DETECT_SIDE = 2000
        /** 单个标签局部放大补识别的目标宽度与最大轮数（每轮约 0.5–1s）。 */
        private const val TRACE_ZOOM_WIDTH = 1800f
        private const val MAX_TRACE_ZOOM = 4
        private const val TRACE_REC_WIDTH = 1024
        private val TRACE_ANCHOR_REGEX = Regex("追溯码|标识码|序列号")
        private val DIGIT_RUN_REGEX = Regex("""\d{5,}""")
        private const val ROW_MERGE_FACTOR = 0.6f
        private const val MIN_ROW_MERGE = 12
        private const val MIN_ROW_H = 16
        private const val MAX_ROW_H = 120

        private val REQUIRED_ASSETS = listOf(DET_NAME, CLS_NAME, REC_NAME, KEYS_NAME)
    }
}

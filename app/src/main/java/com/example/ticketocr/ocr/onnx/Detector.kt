package com.example.ticketocr.ocr.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.res.AssetManager
import android.graphics.Bitmap
import com.example.ticketocr.util.OcrDebugLog
import java.util.ArrayDeque
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 检测框（原图坐标系，轴对齐矩形）。 */
internal data class DetBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val score: Float,
)

/**
 * PP-OCRv4 文本检测（DB）ONNX 封装。
 *
 * 后处理对齐 rapidocr_onnxruntime：阈值 0.3 二值、2x2 膨胀、连通域外接矩形、
 * 框内概率均值打分（box_thresh 0.5）、按 unclip_ratio 1.6 外扩。
 * 票据文字基本水平，这里用轴对齐外接矩形替代旋转最小外接矩形。
 */
internal class Detector(
    private val env: OrtEnvironment,
    assets: AssetManager,
    modelName: String,
) {
    private val session: OrtSession

    init {
        val bytes = assets.open(modelName, AssetManager.ACCESS_UNKNOWN).readBytes()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
        session = env.createSession(bytes, options)
    }

    fun detect(bitmap: Bitmap, boxThresh: Float = BOX_THRESH): List<DetBox> {
        val srcW = bitmap.width
        val srcH = bitmap.height

        val (rw, rh, ratioW, ratioH) = resize32(srcW, srcH)
        val resized = Bitmap.createScaledBitmap(bitmap, rw, rh, true)
        val inputBuffer = OcrImageUtil.toNchwBuffer(resized)
        if (resized != bitmap) resized.recycle()

        val inputName = session.inputNames.iterator().next()
        val shape = longArrayOf(1, 3, rh.toLong(), rw.toLong())

        val pred: FloatArray
        val outH: Int
        val outW: Int
        OnnxTensor.createTensor(env, inputBuffer, shape).use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { result ->
                val onnxValue = result.first().value
                val info = onnxValue.info as TensorInfo
                outH = info.shape[2].toInt()
                outW = info.shape[3].toInt()
                pred = flattenToFloat(onnxValue.value)
            }
        }

        var predSum = 0f
        var predMax = 0f
        var overThreshold = 0
        val mask = ByteArray(outH * outW)
        for (i in pred.indices) {
            val v = pred[i]
            predSum += v
            if (v > predMax) predMax = v
            if (v > THRESH) {
                mask[i] = 1
                overThreshold++
            }
        }
        OcrDebugLog.d(
            "detect",
            "模型输入=${rw}x${rh} 输出=${outH}x${outW} " +
                "predMean=${"%.4f".format(predSum / pred.size)} predMax=${"%.4f".format(predMax)} " +
                "超阈像素=$overThreshold/${pred.size}",
        )
        dilate2x2(mask, outW, outH)

        val boxes = mutableListOf<DetBox>()
        val visited = BooleanArray(outH * outW)
        for (y in 0 until outH) {
            for (x in 0 until outW) {
                val idx = y * outW + x
                if (mask[idx].toInt() == 0 || visited[idx]) continue
                val rect = floodFill(mask, visited, x, y, outW, outH) ?: continue
                val (l, t, r, b) = rect
                if (min(r - l, b - t) < MIN_SIZE) continue

                val score = boxScore(pred, l, t, r, b, outW, outH)
                if (score < boxThresh) continue

                val (el, et, er, eb) = unclip(l, t, r, b, UNCLIP_RATIO)

                // 映射回原图坐标
                val ol = (el / ratioW).toInt().coerceIn(0, srcW - 1)
                val or = (er / ratioW).toInt().coerceIn(0, srcW - 1)
                val ot = (et / ratioH).toInt().coerceIn(0, srcH - 1)
                val ob = (eb / ratioH).toInt().coerceIn(0, srcH - 1)
                if (or - ol <= MIN_SIZE || ob - ot <= MIN_SIZE) continue

                boxes.add(DetBox(ol, ot, or, ob, score))
            }
        }
        return boxes
    }

    private fun resize32(w: Int, h: Int): ScaleSize {
        val minSide = min(w, h)
        val ratio = if (minSide < LIMIT_SIDE) LIMIT_SIDE.toFloat() / minSide else 1f
        val rw = max(32, ((w * ratio / 32f).roundToInt() * 32))
        val rh = max(32, ((h * ratio / 32f).roundToInt() * 32))
        return ScaleSize(rw, rh, rw.toFloat() / w, rh.toFloat() / h)
    }

    private fun floodFill(
        mask: ByteArray,
        visited: BooleanArray,
        startX: Int,
        startY: Int,
        w: Int,
        h: Int,
    ): IntArray? {
        val queue = ArrayDeque<Int>()
        val start = startY * w + startX
        queue.add(start)
        visited[start] = true

        var minX = startX
        var maxX = startX
        var minY = startY
        var maxY = startY
        var count = 0

        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val cy = cur / w
            val cx = cur % w
            count++
            if (cx < minX) minX = cx
            if (cx > maxX) maxX = cx
            if (cy < minY) minY = cy
            if (cy > maxY) maxY = cy

            neighbors(cx, cy, w, h).forEach { n ->
                if (!visited[n] && mask[n].toInt() == 1) {
                    visited[n] = true
                    queue.add(n)
                }
            }
        }
        if (count == 0) return null
        return intArrayOf(minX, minY, maxX + 1, maxY + 1)
    }

    private fun neighbors(x: Int, y: Int, w: Int, h: Int): List<Int> {
        val out = ArrayList<Int>(4)
        if (x > 0) out.add(y * w + x - 1)
        if (x < w - 1) out.add(y * w + x + 1)
        if (y > 0) out.add((y - 1) * w + x)
        if (y < h - 1) out.add((y + 1) * w + x)
        return out
    }

    private fun dilate2x2(mask: ByteArray, w: Int, h: Int) {
        val src = mask.copyOf()
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (src[y * w + x].toInt() == 0) continue
                mask[y * w + x] = 1
                if (x + 1 < w) mask[y * w + x + 1] = 1
                if (y + 1 < h) mask[(y + 1) * w + x] = 1
                if (x + 1 < w && y + 1 < h) mask[(y + 1) * w + x + 1] = 1
            }
        }
    }

    private fun boxScore(
        pred: FloatArray,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
        w: Int,
        h: Int,
    ): Float {
        var sum = 0f
        var count = 0
        for (y in t until b) {
            for (x in l until r) {
                sum += pred[y * w + x]
                count++
            }
        }
        return if (count == 0) 0f else sum / count
    }

    private fun unclip(l: Int, t: Int, r: Int, b: Int, ratio: Float): IntArray {
        val w = (r - l).toFloat()
        val h = (b - t).toFloat()
        val area = w * h
        val perimeter = 2f * (w + h)
        val distance = if (perimeter > 0) area * ratio / perimeter else 0f
        val d = ceil(distance).toInt()
        return intArrayOf(l - d, t - d, r + d, b + d)
    }

    private fun flattenToFloat(value: Any?): FloatArray {
        val out = ArrayList<Float>()
        fun walk(node: Any?) {
            when (node) {
                is Float -> out.add(node)
                is Double -> out.add(node.toFloat())
                is Array<*> -> node.forEach { walk(it) }
                is FloatArray -> node.forEach { out.add(it) }
            }
        }
        walk(value)
        return out.toFloatArray()
    }

    private data class ScaleSize(
        val rw: Int,
        val rh: Int,
        val ratioW: Float,
        val ratioH: Float,
    )

    companion object {
        private const val LIMIT_SIDE = 736
        private const val THRESH = 0.3f
        private const val BOX_THRESH = 0.5f
        private const val UNCLIP_RATIO = 1.6f
        private const val MIN_SIZE = 3
    }
}

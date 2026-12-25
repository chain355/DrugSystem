package com.example.ticketocr.ocr.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.res.AssetManager
import android.graphics.Bitmap
import com.example.ticketocr.util.OcrDebugLog
import kotlin.math.ceil
import kotlin.math.min

/**
 * PP-OCRv4 文本识别 ONNX 封装，输入 3×48×320，CTC 解码。
 *
 * 字符表顺序与 PaddleOCR 对齐：index 0 为 CTC blank（解码忽略），
 * 其后为字典文件字符，末尾补空格。
 */
internal class Recognizer(
    private val env: OrtEnvironment,
    assets: AssetManager,
    modelName: String,
    keysName: String,
) {
    private val session: OrtSession
    private val labels: List<String>

    init {
        val bytes = assets.open(modelName, AssetManager.ACCESS_UNKNOWN).readBytes()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
        session = env.createSession(bytes, options)

        val fileChars = assets.open(keysName, AssetManager.ACCESS_UNKNOWN)
            .bufferedReader().use { it.readLines() }
        val labels = ArrayList<String>(fileChars.size + 2)
        labels.add(BLANK) // index 0
        labels.addAll(fileChars)
        labels.add(" ")   // 末尾空格
        this.labels = labels
    }

    /** @return 识别文本与平均置信度。票据常规入口保持 320 宽，避免拖慢整页框识别。 */
    fun recognize(bitmap: Bitmap): Pair<String, Float> = recognizeWithWidth(bitmap, REC_WIDTH)

    /**
     * 追溯码专用：药盒底部「药品标识码 + 序列号」是一条很长的单行数字，
     * 固定 320 宽会把整行横向压扁、吞掉中间数字；按原图长宽比动态加宽到 32 的倍数
     * （上限 [maxWidth]），不挤压字符也不做无谓的超长空白填充。
     */
    fun recognizeWide(bitmap: Bitmap, maxWidth: Int = TRACE_REC_WIDTH): Pair<String, Float> {
        val naturalW = ceil(bitmap.width * (REC_HEIGHT.toFloat() / bitmap.height.coerceAtLeast(1)))
            .toInt().coerceAtLeast(1)
        val capped = min(naturalW, maxWidth)
        val dynamicW = (((capped + 31) / 32) * 32).coerceAtLeast(32)
        return recognizeWithWidth(bitmap, dynamicW)
    }

    private fun recognizeWithWidth(bitmap: Bitmap, inputWidth: Int): Pair<String, Float> {
        val buffer = OcrImageUtil.toPaddedBuffer(bitmap, REC_HEIGHT, inputWidth)
        val inputName = session.inputNames.iterator().next()
        val shape = longArrayOf(1, 3, REC_HEIGHT.toLong(), inputWidth.toLong())

        val probs: FloatArray
        val classCount: Int
        OnnxTensor.createTensor(env, buffer, shape).use { input ->
            session.run(mapOf(inputName to input)).use { result ->
                val onnxValue = result.first().value
                classCount = (onnxValue.info as TensorInfo).shape.last().toInt()
                probs = flatten(onnxValue.value)
            }
        }
        if (classCount != labels.size) {
            OcrDebugLog.d("rec", "类别数不一致：模型=$classCount 字典=${labels.size}")
        }

        val seqLen = probs.size / classCount
        val sb = StringBuilder()
        var lastIndex = 0
        var confSum = 0f
        var confCount = 0

        for (t in 0 until seqLen) {
            val offset = t * classCount
            var best = offset
            for (c in 1 until classCount) {
                if (probs[offset + c] > probs[best]) best = offset + c
            }
            val idx = best - offset
            val prob = probs[best]
            if (idx != 0 && idx != lastIndex) {
                if (idx in labels.indices) {
                    sb.append(labels[idx])
                    confSum += prob
                    confCount++
                }
            }
            lastIndex = idx
        }
        val conf = if (confCount > 0) confSum / confCount else 0f
        return sb.toString() to conf
    }

    private fun flatten(value: Any?): FloatArray {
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

    companion object {
        private const val REC_WIDTH = 320
        private const val TRACE_REC_WIDTH = 1024
        private const val REC_HEIGHT = 48
        private const val BLANK = "blank"
    }
}

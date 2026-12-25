package com.example.ticketocr.ocr.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager
import android.graphics.Bitmap

/**
 * 文本方向分类（0° / 180°）ONNX 封装，输入 3×48×192。
 * 仅当 180° 类别概率大于 [CLS_THRESH] 时判定需要旋转。
 */
internal class Classifier(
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

    /** @return true 表示该文本行倒置，需要旋转 180°。 */
    fun needRotate180(bitmap: Bitmap): Boolean {
        val buffer = OcrImageUtil.toPaddedBuffer(bitmap, CLS_HEIGHT, CLS_WIDTH)
        val inputName = session.inputNames.iterator().next()
        val shape = longArrayOf(1, 3, CLS_HEIGHT.toLong(), CLS_WIDTH.toLong())

        val probs: FloatArray
        OnnxTensor.createTensor(env, buffer, shape).use { input ->
            session.run(mapOf(inputName to input)).use { result ->
                probs = flatten(result.first().value)
            }
        }
        if (probs.size < 2) return false
        val index = if (probs[1] > probs[0]) 1 else 0
        return index == 1 && probs[1] > CLS_THRESH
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
        private const val CLS_WIDTH = 192
        private const val CLS_HEIGHT = 48
        private const val CLS_THRESH = 0.9f
    }
}

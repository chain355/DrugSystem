package com.example.ticketocr.ocr

import com.example.ticketocr.data.TableRow
import java.io.File

/** 单个词元（短语 / 数字框）及其横向、纵向坐标，用于按表格列槽归位。 */
data class WordBox(
    val text: String,
    val left: Int,
    val top: Int,
    /** 词元右缘 / 下缘；-1 表示旧调用未提供，由表格几何推断时按文本长度估算。 */
    val right: Int = -1,
    val bottom: Int = -1,
)

/** 识别出的单行文本及四点坐标（按从上到下、从左到右排序） */
data class OcrLine(
    val text: String,
    val box: List<FloatArray>? = null,
    /** 行内逐词元坐标；本地逐框 / 云端逐块填充，整行兜底时为空。 */
    val words: List<WordBox> = emptyList(),
)

/** 单张图片的 OCR 结果 */
data class OcrPage(
    val lines: List<OcrLine>,
    val rawText: String,
    /** 引擎预解析并融合好的单据级字段；null 表示上层需自行解析。 */
    val fields: Map<String, String>? = null,
    /** 引擎预解析并融合好的明细行；null 表示上层需自行解析。 */
    val rows: List<TableRow>? = null,
)

/**
 * OCR 引擎抽象。
 *
 * 选型说明：
 * - 算法与模型来源：PaddleOCR（https://github.com/PaddlePaddle/PaddleOCR），
 *   中文票据 / 表格识别效果业界领先；
 * - Android 离线推理落地：RapidOCR（https://github.com/RapidAI/RapidOcrAndroidOnnxCompose），
 *   将 PP-OCR 检测 / 方向分类 / 识别模型转换为 ONNX，基于 onnxruntime-android 全 Kotlin 推理。
 *
 * 更换引擎时只需实现本接口，上层解析、Markdown、导出与历史链路无需改动。
 */
interface OcrEngine {

    /** 初始化模型（在协程中调用，避免阻塞主线程） */
    suspend fun ensureInitialized()

    /**
     * 识别单张票据照片。
     * @param onProgress 单张内进度回调：0..100 与阶段说明文案；null 表示不关心进度。
     */
    suspend fun recognize(
        image: File,
        onProgress: ((progress: Int, stage: String) -> Unit)? = null,
    ): OcrPage

    /**
     * 追溯码专用识别：高分辨率解码、关闭票据增强、按检测框回原图裁切后识别。
     * 默认回落到普通 [recognize]，仅本地 PP-OCR 引擎覆写。
     */
    suspend fun recognizeTrace(
        image: File,
        onProgress: ((progress: Int, stage: String) -> Unit)? = null,
        knownCodeCount: Int = 0,
    ): OcrPage = recognize(image, onProgress)
}

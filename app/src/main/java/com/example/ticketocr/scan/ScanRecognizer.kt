package com.example.ticketocr.scan

import com.example.ticketocr.TicketOcrApp
import com.example.ticketocr.data.ScanPurpose
import com.example.ticketocr.data.ScanSession
import com.example.ticketocr.ocr.CodeTextExtractor
import com.example.ticketocr.util.OcrDebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 追溯码识别协调器：本地优先、腾讯云兜底。
 *
 * 本地双路：ZXing 多朝向 / 分块离线解码 + 本地 PP-OCR 文本抽码；两路合并为空时，
 * 再依次走云端 QrcodeOCR 直接解条码、通用印刷体 OCR 文字抽码兜底。未配密钥、
 * 弱网 / 无网或云端报错时静默回落本地离线结果，不影响既有离线链路。
 */
object ScanRecognizer {

    /**
     * 对给定照片解码追溯码并落盘为合集会话。
     *
     * @param onProgress 进度回调（0–100 与阶段文案），回调切到主线程由调用方处理。
     */
    suspend fun recognize(
        app: TicketOcrApp,
        paths: List<String>,
        purpose: String = ScanPurpose.NORMAL,
        onProgress: (Int, String) -> Unit,
    ): ScanSession = withContext(Dispatchers.IO) {
        app.ocrEngine.ensureInitialized()
        val total = paths.size.coerceAtLeast(1)
        val codes = mutableListOf<Pair<String, Int>>()
        paths.forEachIndexed { index, path ->
            onProgress((index * 100) / total, "${index + 1}/$total")
            decodeWithFallback(app, path).forEach { codes += it to index }
        }
        onProgress(100, "$total/$total")
        app.scanRepository.saveBatch(paths, codes, purpose)
    }

    /**
     * 对追加照片解码追溯码，并把新照片与新码续接到既有合集末尾。
     * 原合集不存在时返回 null。
     */
    suspend fun recognizeAndAppend(
        app: TicketOcrApp,
        sessionId: String,
        paths: List<String>,
        onProgress: (Int, String) -> Unit,
    ): ScanSession? = withContext(Dispatchers.IO) {
        app.ocrEngine.ensureInitialized()
        val total = paths.size.coerceAtLeast(1)
        val codes = mutableListOf<Pair<String, Int>>()
        paths.forEachIndexed { index, path ->
            onProgress((index * 100) / total, "${index + 1}/$total")
            decodeWithFallback(app, path).forEach { codes += it to index }
        }
        onProgress(100, "$total/$total")
        app.scanRepository.appendBatch(sessionId, paths, codes)
    }

    /** 本地优先：ZXing 解码 + 本地 OCR 抽码合并；本地为空才调云端兜底，结果合并去重。 */
    private suspend fun decodeWithFallback(app: TicketOcrApp, path: String): List<String> {
        val file = File(path)
        // 条码解码失败不能阻断后面的本地 OCR 兜底（R8 / 异常图片 / 解码器异常都走这里）。
        val barcode = runCatching { BarcodeDecoder.decodeFile(path) }
            .onFailure {
                OcrDebugLog.d("trace", "本地条码解码失败 [${it::class.java.name}]：${it.message}")
            }
            .getOrDefault(emptyList())
        var page: com.example.ticketocr.ocr.OcrPage? = null
        val ocr = runCatching {
            // 追溯码走高分辨率专用通道：关闭票据增强，检测框回原图裁切后再识别。
            // 已解出的条码数一并带进去，够了就不再白跑局部放大。
            page = app.localOcr.recognizeTrace(file, null, barcode.size)
            CodeTextExtractor.extract(page)
        }.onFailure {
            OcrDebugLog.d("trace", "本地 OCR 失败 [${it::class.java.name}]：${it.message}")
        }.getOrDefault(emptyList())
        // 条码 + 文字两路都还不足时，按「药品追溯码」标签位置裁切放大补解条码。
        // 条码 + 文字仍少于药盒标签数时，才按标签裁切放大快速补解（内部自己判断要不要跑）。
        val region = if (page != null) {
            runCatching { TraceRegionDecoder.decode(path, page, barcode.size) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val local = (barcode + ocr + region).distinct()

        // 本地两路均未抽到 20 位追溯码时再上云，避免出码图片无谓消耗云端额度。
        val cloud = if (local.isEmpty()) cloudFallback(app, file) else emptyList()
        val merged = (local + cloud).distinct()
        OcrDebugLog.d(
            "trace",
            "条码=${barcode.size} ${barcode.joinToString(",")} " +
                "本地OCR=${ocr.size} ${ocr.joinToString(",")} " +
                "区域补解=${region.size} ${region.joinToString(",")} " +
                "云端=${cloud.size} ${cloud.joinToString(",")} 合并=${merged.size}",
        )
        return merged
    }

    /** 云端兜底：先 QrcodeOCR 直接解条码 / 二维码取码值，再通用印刷体 OCR 抽 20 位数字。 */
    private suspend fun cloudFallback(app: TicketOcrApp, file: File): List<String> {
        if (!app.cloudCredential.has) {
            OcrDebugLog.d("cloud", "追溯码兜底跳过：云端密钥未配置")
            return emptyList()
        }
        val byBarcode = runCatching {
            app.cloudClient.recognizeBarcodes(file)
        }.onFailure {
            OcrDebugLog.d("cloud", "追溯码 QrcodeOCR 兜底失败 [${it::class.java.name}]：${it.message}")
        }.getOrDefault(emptyList())

        val byText = runCatching {
            CodeTextExtractor.extract(app.cloudClient.recognizeText(file))
        }.onFailure {
            OcrDebugLog.d("cloud", "追溯码通用OCR兜底失败 [${it::class.java.name}]：${it.message}")
        }.getOrDefault(emptyList())

        return (byBarcode + byText).distinct()
    }
}

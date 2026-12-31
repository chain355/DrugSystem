package com.example.ticketocr.model

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * APP 运行所需的离线模型清单。
 *
 * 模型不再打包进 APK：设置页「模型下载」按需从 GitHub Release 资产下载到
 * `filesDir/models/ocr` 私有目录；该目录不在备份范围内，也不会被当成用户数据。
 * 票据识别与追溯码扫码的 OCR 文本兜底共用同一组 PP-OCRv4 模型；
 * 追溯码条码主链路使用纯 Java 的 ZXing，无额外模型文件。
 */
data class AppModel(
    val id: String,
    val title: String,
    val description: String,
    val fileName: String,
    val directUrl: String,
    val expectedBytes: Long,
) {
    val sizeText: String get() = formatModelSize(expectedBytes)
}

object ModelStore {

    private const val MODEL_RELEASE = "https://github.com/chain355/DrugSystem/releases/download/models-v1"

    val DET = AppModel(
        id = "ocr_det",
        title = "文本检测模型",
        description = "PP-OCRv4 det，定位票据与药盒照片中的文字区域",
        fileName = "ch_PP-OCRv4_det_infer.onnx",
        directUrl = "$MODEL_RELEASE/ch_PP-OCRv4_det_infer.onnx",
        expectedBytes = 4_745_517L,
    )
    val CLS = AppModel(
        id = "ocr_cls",
        title = "方向分类模型",
        description = "PP-OCRv4 cls，判断文字行是否需要 180° 翻转",
        fileName = "ch_ppocr_mobile_v2.0_cls_infer.onnx",
        directUrl = "$MODEL_RELEASE/ch_ppocr_mobile_v2.0_cls_infer.onnx",
        expectedBytes = 585_532L,
    )
    val REC = AppModel(
        id = "ocr_rec",
        title = "文本识别模型",
        description = "PP-OCRv4 rec，识别票据、表格与追溯码文字",
        fileName = "ch_PP-OCRv4_rec_infer.onnx",
        directUrl = "$MODEL_RELEASE/ch_PP-OCRv4_rec_infer.onnx",
        expectedBytes = 10_857_958L,
    )
    val KEYS = AppModel(
        id = "ocr_keys",
        title = "识别字典",
        description = "PP-OCRv4 中文字符表，与文本识别模型配套",
        fileName = "ppocr_keys_v1.txt",
        directUrl = "$MODEL_RELEASE/ppocr_keys_v1.txt",
        expectedBytes = 26_250L,
    )

    /** 设置页按此顺序展示；下载与就绪校验都以这份清单为准。 */
    val ALL: List<AppModel> = listOf(DET, CLS, REC, KEYS)

    fun dir(context: Context): File = File(File(context.filesDir, "models"), "ocr")

    fun file(context: Context, model: AppModel): File = File(dir(context), model.fileName)

    fun isReady(context: Context, model: AppModel): Boolean {
        val f = file(context, model)
        return f.isFile && f.length() == model.expectedBytes
    }

    fun readyIds(context: Context): Set<String> =
        ALL.filter { isReady(context, it) }.map { it.id }.toSet()

    fun missing(context: Context): List<AppModel> =
        ALL.filter { !isReady(context, it) }

    fun isAllReady(context: Context): Boolean = missing(context).isEmpty()

}

/** 本地模型缺失时抛出，供识别链路在极端情况下给出明确报错。 */
class ModelMissingException(val missing: List<AppModel>) :
    IllegalStateException("缺少离线模型：${missing.joinToString("、") { it.title }}，请先在设置页下载")

/** 模型下载：写临时文件 → 校验字节数 → 原子改名为正式模型文件。 */
object ModelDownloader {

    /**
     * 下载单个模型。
     * @param onProgress 百分比（0..100）与已下载/总字节数。
     */
    suspend fun download(
        context: Context,
        model: AppModel,
        onProgress: (progress: Int, downloaded: Long, total: Long) -> Unit = { _, _, _ -> },
    ) = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val target = ModelStore.file(context, model)
        if (target.isFile && target.length() == model.expectedBytes) {
            onProgress(100, model.expectedBytes, model.expectedBytes)
            return@withContext
        }
        val dir = ModelStore.dir(context)
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("无法创建模型目录")
        val part = File(dir, "${model.fileName}.part")
        runCatching { part.delete() }
        val conn = (URL(model.directUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "TicketOcr/Android")
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("下载失败（HTTP $code）")
            val total = if (conn.contentLengthLong > 0) conn.contentLengthLong else model.expectedBytes
            var downloaded = 0L
            var lastPercent = -1
            conn.inputStream.use { input ->
                part.outputStream().buffered().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val pct = ((downloaded * 100) / total.coerceAtLeast(1L)).toInt().coerceIn(0, 100)
                        if (pct != lastPercent) {
                            lastPercent = pct
                            onProgress(pct, downloaded, total)
                        }
                    }
                    out.flush()
                }
            }
            if (part.length() != model.expectedBytes) {
                throw IllegalStateException("模型文件大小不匹配（应为 ${model.expectedBytes}，实际 ${part.length()}）")
            }
            if (target.exists() && !target.delete()) throw IllegalStateException("无法覆盖旧模型文件")
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            onProgress(100, model.expectedBytes, model.expectedBytes)
        } catch (t: Throwable) {
            runCatching { part.delete() }
            throw t
        } finally {
            conn.disconnect()
        }
    }

    /** 按顺序补齐全部缺失模型，进度按总字节数合并；已就绪的模型直接跳过。 */
    suspend fun downloadMissing(
        context: Context,
        onProgress: (progress: Int, current: AppModel?) -> Unit = { _, _ -> },
    ) = withContext(Dispatchers.IO) {
        val pending = ModelStore.missing(context)
        if (pending.isEmpty()) {
            onProgress(100, null)
            return@withContext
        }
        val totalBytes = pending.sumOf { it.expectedBytes }.coerceAtLeast(1L)
        var doneBytes = 0L
        for (model in pending) {
            onProgress(((doneBytes * 100) / totalBytes).toInt().coerceIn(0, 99), model)
            download(context, model) { _, downloaded, _ ->
                val pct = (((doneBytes + downloaded) * 100) / totalBytes).toInt().coerceIn(0, 99)
                onProgress(pct, model)
            }
            doneBytes += model.expectedBytes
            onProgress(((doneBytes * 100) / totalBytes).toInt().coerceIn(0, 100), model)
        }
        val stillMissing = ModelStore.missing(context)
        if (stillMissing.isNotEmpty()) {
            throw IllegalStateException("模型校验失败：${stillMissing.joinToString("、") { it.title }}")
        }
    }
}


private fun formatModelSize(bytes: Long): String {
    val kb = bytes / 1024.0
    return if (kb < 1024.0) {
        if (kb < 1.0) "$bytes B" else "%.1f KB".format(Locale.CHINA, kb)
    } else {
        "%.1f MB".format(Locale.CHINA, kb / 1024.0)
    }
}

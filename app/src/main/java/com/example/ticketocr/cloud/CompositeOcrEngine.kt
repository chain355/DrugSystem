package com.example.ticketocr.cloud

import com.example.ticketocr.data.TableRow
import com.example.ticketocr.ocr.DrugDictionary
import com.example.ticketocr.ocr.OcrEngine
import com.example.ticketocr.ocr.OcrLine
import com.example.ticketocr.ocr.OcrPage
import com.example.ticketocr.ocr.ReceiptParser
import com.example.ticketocr.util.OcrDebugLog
import java.io.File

/**
 * 云端 + 本地双引擎组合。
 *
 * 策略：
 * 1. 已配置密钥时云端（腾讯云通用印刷体）与本地（PP-OCRv4 离线）各跑一遍，分别按本地规则
 *    解析，再按明细行融合：同一药品两侧空字段互补，任一侧识别到的药品都保留，降低单路
 *    误识 / 漏识带来的整体漏药；
 * 2. 云端无文本、网络异常、超时或服务端报错时，采用本地离线结果；
 * 3. 未配置密钥、弱网 / 无网时直接走本地离线识别。
 *
 * 字段判定、字典匹配、规格整理仍由本地规则层完成。
 */
class CompositeOcrEngine(
    private val local: OcrEngine,
    private val cloud: TencentCloudClient,
    private val store: CloudCredentialStore,
) : OcrEngine {

    override suspend fun ensureInitialized() = local.ensureInitialized()

    /** 仅走本地离线引擎。 */
    suspend fun recognizeLocal(image: File): OcrPage = local.recognize(image)

    /** 票据场景单跑云端；未配密钥、失败或空文本时返回 null。表格图不调用。 */
    suspend fun recognizeCloud(image: File): OcrPage? {
        if (!store.has) return null
        return runCatching {
            val page = cloud.recognizeText(image)
            OcrDebugLog.d("cloud", "云端 OCR 行数=${page.lines.size}")
            page.takeIf { it.lines.isNotEmpty() }
        }.onFailure {
            OcrDebugLog.d("cloud", "云端 OCR 失败 [${it::class.java.name}]：${it.message}")
        }.getOrNull()
    }

    /** 追溯码只走本地高分辨率通道，不触发云端票据融合。 */
    override suspend fun recognizeTrace(
        image: File,
        onProgress: ((progress: Int, stage: String) -> Unit)?,
        knownCodeCount: Int,
    ): OcrPage = local.recognizeTrace(image, onProgress, knownCodeCount)

    override suspend fun recognize(
        image: File,
        onProgress: ((progress: Int, stage: String) -> Unit)?,
    ): OcrPage {
        val localPage = local.recognize(image, onProgress)
        val cloudPage = recognizeCloud(image) ?: return localPage
        return fuse(cloudPage, localPage)
    }

    /** 票据场景：云端与本地按明细行 / 字段互补融合，任一侧识别到的药品都保留。 */
    fun fuse(cloud: OcrPage, localPage: OcrPage): OcrPage {
        val receiptCloud = ReceiptParser.parsePage(cloud)
        val receiptLocal = ReceiptParser.parsePage(localPage)
        val cloudHits = standardDrugHits(receiptCloud.rows)
        val localHits = standardDrugHits(receiptLocal.rows)
        // 票面总金额只用于校验单行金额是否离谱（串列 / 粘连误识），两路任一侧识别到即可。
        val total = ReceiptParser.totalAmount(cloud.lines + localPage.lines)
        val mergedRows = RowMerger.mergeRows(receiptCloud.rows, receiptLocal.rows, total)
        val mergedFields = RowMerger.mergeFields(receiptCloud.fields, receiptLocal.fields)
        OcrDebugLog.d("cloud", "云端命中=$cloudHits 本地命中=$localHits 总额=$total 融合后行=${mergedRows.size}")

        return OcrPage(
            lines = mergeLines(cloud.lines, localPage.lines),
            rawText = listOf(cloud.rawText, localPage.rawText)
                .filter { it.isNotBlank() }.joinToString("\n"),
            fields = mergedFields,
            rows = mergedRows,
        )
    }

    /** 统计解析结果中品名能命中内置药品字典的明细行数，作为两路质量的可比信号。 */
    private fun standardDrugHits(rows: List<TableRow>): Int =
        rows.count { row ->
            val name = row.cells.firstOrNull().orEmpty().trim()
            name.isNotBlank() && DrugDictionary.match(name) != null
        }

    /** 两侧文本行按去重键合并，完全相同的文本只保留一条（云端优先）。 */
    private fun mergeLines(first: List<OcrLine>, second: List<OcrLine>): List<OcrLine> {
        val seen = HashSet<String>()
        val out = mutableListOf<OcrLine>()
        (first + second).forEach { line ->
            val key = line.text.trim()
            if (key.isNotEmpty() && seen.add(key)) out.add(line)
        }
        return out
    }
}

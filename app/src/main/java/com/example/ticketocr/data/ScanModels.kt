package com.example.ticketocr.data

/**
 * 一条已暂存的追溯码。
 *
 * @param value 条码 / 二维码解码内容
 * @param at 扫码暂存时间戳（毫秒）
 * @param imageIndex 归属照片在合集照片条中的下标；-1 表示无明确归属（兜底识别或旧记录）
 */
data class ScanCode(val value: String, val at: Long, val imageIndex: Int = -1)

/** 追溯码合集用途：普通扫码 / 票据入库或库存编辑绑定（后者不参与每日自动导出）。 */
object ScanPurpose {
    const val NORMAL = "normal"
    const val BIND = "bind"
}

/**
 * 一次提交识别的追溯码合集。
 *
 * @param id 合集标识
 * @param startedAt 本次提交时刻（合集归类时间，如 2026-11-23 17:28）
 * @param codes 合集内追溯码，按扫码先后排序
 * @param imagePaths 本次提交的原始照片路径（结果页上图下结果的照片条）
 * @param purpose 合集用途：普通 / 绑定；旧记录缺省视为普通
 */
data class ScanSession(
    val id: String,
    val startedAt: Long,
    val codes: List<ScanCode>,
    val imagePaths: List<String> = emptyList(),
    val purpose: String = ScanPurpose.NORMAL,
)

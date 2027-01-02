package com.example.ticketocr.data

/** 表格明细行：cells 与表头一一对应 */
data class TableRow(
    val cells: List<String>,
    /** 每列跨度：>0 为起始列跨度，0 表示被左侧合并单元格占用；空表示全为 1。 */
    val colspans: List<Int> = emptyList(),
)

/**
 * 一条「字典形近 / 音近替换」的撤销提示（仅本次识别内存态持有，不落盘）。
 *
 * @param rowIndex 明细行下标；单据级字段（供应商）为 -1
 * @param fieldKey 字段键：name 药品名称 / origin 生产厂商（产地）/ supplier 供应商
 * @param raw 替换前的 OCR 原文，撤销时回填
 * @param standard 字典匹配到的标准名
 */
data class FuzzyHint(
    val rowIndex: Int,
    val fieldKey: String,
    val raw: String,
    val standard: String,
)

/**
 * 单张票据照片的识别结果（多图会话时每张图一条）。
 *
 * @param imagePath 照片在私有共享目录的绝对路径
 * @param imageHash 照片字节摘要（MD5），用于历史去重与结果复用
 * @param fields 该图单据级键值字段（供应商、单据编号、开票日期等）
 * @param rows 该图明细行
 * @param fuzzyHints 字典替换撤销提示；瞬态内存数据，不参与序列化落盘
 */
data class ItemResult(
    val imagePath: String,
    val imageHash: String,
    val fields: Map<String, String>,
    val rows: List<TableRow>,
    /** 该图自身的表格表头；票据模式为空，表格模式每图一表各自保留。 */
    val header: List<String> = emptyList(),
    val fuzzyHints: List<FuzzyHint> = emptyList(),
    /** 首次识别落库时的逐行原始单元格快照（未被用户编辑覆盖），用于修正前后对比留痕；旧记录为空。 */
    val originalCells: List<List<String>> = emptyList(),
    /** 表格模式：云端一路备份表格（本地路存于 rows/header）；无云端结果时为空。 */
    val cloudRows: List<TableRow> = emptyList(),
    val cloudHeader: List<String> = emptyList(),
    /** 表格模式表头各列跨度，与 header 对齐；空表示全为 1。 */
    val headerSpans: List<Int> = emptyList(),
    /** 表格模式：该路被用户在结果页删除（不再展示、不参与导出）；至少保留一路。 */
    val localDropped: Boolean = false,
    val cloudDropped: Boolean = false,
    /** 各药品列绑定的追溯码，与 rows/药品列下标对齐；空列表表示无码，旧记录缺省为空。 */
    val traceCodes: List<List<String>> = emptyList(),
)

/**
 * 一次拍摄会话的完整识别结果。
 *
 * @param items 分图识别结果；历史记录缺该字段时由 [fields]/[rows] 兼容重建
 * @param imageHashes 与 [imagePaths] 对齐的图片摘要
 * @param fields 合并视图：单据级键值字段（取各图并集，供应商合并）
 * @param header 明细表格表头
 * @param rows 合并视图：所有图的明细行
 * @param markdown 用于落盘 / 历史详情渲染的 Markdown 文本
 */
data class TicketRecord(
    val id: String,
    val createdAt: Long,
    val imagePaths: List<String>,
    val rawText: String,
    val fields: Map<String, String>,
    val header: List<String>,
    val rows: List<TableRow>,
    val markdown: String,
    val imageHashes: List<String> = emptyList(),
    val items: List<ItemResult> = emptyList(),
    /** true 表示未识别到公司名称，按普通表格原样提取（Word 导出）；false 为票据药品整理。 */
    val isTableOnly: Boolean = false,
)

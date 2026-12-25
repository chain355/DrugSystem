package com.example.ticketocr.ocr

/**
 * 与 333.xls 入库单模板一致的 21 列定义及取值映射。
 *
 * 展示时按本模型做行列倒置（字段为行、药品为列）；导出 Excel 时复位为字段为列、药品为行。
 */
object TemplateModel {

    /** 模板 21 列表头（顺序与 333.xls 一致）。 */
    val COLUMNS: List<String> = listOf(
        "入库单号", "药品名称", "规格", "购入单位", "数量", "单价", "总价",
        "零售价", "购进日期", "失效日期", "采购人", "药品验收日期", "药品验收人",
        "供应商", "批号", "批准文号", "产地", "发票号", "入库方式", "备注",
        "药品追溯码(UDI)",
    )

    /**
     * 取某个模板列在一条明细 + 单据字段下的值。
     * @param column 模板列名
     * @param row 明细键值（标准明细列）
     * @param fields 单据级键值
     */
    fun valueFor(column: String, row: Map<String, String>, fields: Map<String, String>): String {
        return when (column) {
            "入库单号" -> fields["单据编号"].orEmpty()
            "药品名称" -> row["品名"].orEmpty()
            "规格" -> row["规格"].orEmpty()
            "购入单位" -> row["单位"].orEmpty()
            "数量" -> row["数量"].orEmpty()
            "单价" -> row["购进价"].orEmpty()
            "总价" -> row["购进金额"].orEmpty()
            "零售价" -> ""
            // 不识别购入日期：该列留空，导出 Excel 时由导出器统一填当天日期；生产日期见明细内部字段。
            "购进日期" -> ""
            "失效日期" -> row["有效期至"].orEmpty()
            "采购人" -> fields["销售员"].orEmpty()
            "药品验收日期" -> ""
            "药品验收人" -> ""
            "供应商" -> fields["供应商"].orEmpty()
            "批号" -> row["批号"].orEmpty()
            "批准文号" -> row["批准文号"].orEmpty()
            "产地" -> row["产地"].orEmpty()
            "发票号" -> ""
            "入库方式" -> ""
            "备注" -> ""
            "药品追溯码(UDI)" -> ""
            else -> ""
        }
    }

    /** 明细标准列（解析层表头）。 */
    val ROW_COLUMNS: List<String> = listOf(
        "品名", "规格", "产地", "单位", "数量", "购进价", "购进金额",
        "批号", "生产日期", "有效期至", "批准文号",
    )
}

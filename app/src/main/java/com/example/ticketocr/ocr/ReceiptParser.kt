package com.example.ticketocr.ocr

import com.example.ticketocr.data.FuzzyHint
import com.example.ticketocr.data.TableRow
import com.example.ticketocr.util.OcrDebugLog
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** 解析后的结构化票据 */
data class ParsedReceipt(
    val rawText: String,
    val fields: Map<String, String>,
    val header: List<String>,
    val rows: List<TableRow>,
    /** 单据级供应商的字典替换提示；无则 null。 */
    val supplierHint: FuzzyHint? = null,
    /** 各明细行的字典替换提示，与 rows 顺序对齐。 */
    val rowHints: List<FuzzyHint> = emptyList(),
)

/**
 * 中药饮片 / 药品销售清单、出库单（随货同行单）启发式解析。
 *
 * 输出只保留两类信息：
 *  1. 药品明细表（品名 / 规格 / 产地 / 单位 / 数量 / 单价 / 金额 / 批号 / 生产日期 / 有效期至 / 批准文号）；
 *  2. 开票公司信息，统一标注为「供应商」，供导出 Excel 时填入对应列。
 *
 * 日期统一为 yyyy-MM-dd；饮片单位统一折算为 kg（见 [Normalize]）。
 */
object ReceiptParser {

    /** 明细标准列（与导出模板对齐）。 */
    val HEADER: List<String> = listOf(
        "品名", "规格", "产地", "单位", "数量", "购进价", "购进金额",
        "批号", "生产日期", "有效期至", "批准文号",
    )

    private val COMPANY_REGEX = Regex("""[一-龥A-Za-z0-9]{2,}?(?:药业|制药|医药|中药饮片|饮片|生物科技|制药厂|饮片厂|药厂|股份有限公司|有限责任公司|有限公司|集团|厂|公司)""")
    private val DATE_REGEX = Regex("""\d{4}\s*[-/年.]\s*\d{1,2}\s*[-/月.]\s*\d{1,2}""")
    /** 被 OCR 拆断的日期残片：年-月（日被单独识别到邻近框），如 "2026-09-"。 */
    private val DATE_HEAD_REGEX = Regex("""\d{4}\s*[-/年.]\s*\d{1,2}\s*[-/月.]?""")
    /** 紧凑格式日期子串：yyyyMMdd，8 位连续数字（如 20260818）。 */
    private val COMPACT_DATE_REGEX = Regex("""\d{8}""")
    private val NUMBER_REGEX = Regex("""^-?\d+(?:\.\d+)?$""")
    private val BATCH_REGEX = Regex("""^[A-Za-z]?\d{6,}$|^[A-Za-z]{1,3}\d{5,}[A-Za-z0-9]*$""")
    private val CODE_REGEX = Regex("""^[A-Za-z0-9]{7,}$""")

    /** 保质期表述：5年 / 12个月 / 36月，是时间不是药品名。 */
    private val SHELF_LIFE_REGEX = Regex("""^\d+(?:\.\d+)?\s*(年|个月|月)$""")
    private val SHELF_YEAR_REGEX = Regex("""(\d+(?:\.\d+)?)\s*年""")
    private val SHELF_MONTH_REGEX = Regex("""(\d+(?:\.\d+)?)\s*(?:个月|月)""")

    private val UNIT_TOKENS = setOf("kg", "g", "斤", "袋", "包", "瓶", "盒", "支", "丸", "公斤", "千克", "克")

    /** OCR 易混单位字符（如 kg 被读成 ke / kq / k9），归一回 kg。 */
    private val UNIT_OCR_ALIASES = mapOf("ke" to "kg", "kq" to "kg", "k9" to "kg", "kge" to "kg", "kg." to "kg")

    /** OCR 易混药名（如「蝉蜕」被读成「单蜕」），匹配前校正。 */
    private val OCR_DRUG_FIXES = mapOf("单蜕" to "蝉蜕")

    /** 表头 / 键值标签 / 标题 / 页脚等非品名关键词。 */
    private val NON_NAME = setOf(
        // 明细表头
        "品名", "药品名称", "商品名称", "通用名", "商品编码", "编码", "规格", "产地", "药材产地",
        "等级", "剂型", "装量", "单位", "数量", "单价", "金额", "批号", "产品批号", "生产日期",
        "有效期至", "保质期至", "保质期", "批准文号", "库号", "货位", "产品属性", "包装", "件数",
        // 包装 / 装袋形态词：是规格信号，不是药名
        "袋装", "盒装", "瓶装", "罐装", "粒装", "丸装", "板装", "铝塑袋", "铝箔袋",
        "件", "备注", "零售价", "购进价", "购进金额", "购进日期", "失效日期", "入库单号", "发票号",
        "入库方式", "采购人", "药品验收", "拼箱号",
        // 单据键值标签
        "清单", "出库单", "同行单", "销售", "购货单位", "收货单位", "收货地址", "地址", "电话", "购货",
        "销售员", "业务员", "开票员", "开票人", "库管员", "复核员", "收货人", "发货人",
        "制单员", "制单人", "经办人", "保管员", "验收员", "领用人", "退货人",
        "合计", "大写", "敬告", "品种",
        // 人员 / 单据标签两字残片（完整标签被 OCR 拆剩的残段），不是药名
        "收货", "发货", "开票", "复核", "经办", "保管", "验收", "领用", "退货", "制单",
        "业务", "销售", "联系", "电话", "地址", "仓库", "客户", "单据", "编号", "流水",
        "备注", "大写", "小写", "合计", "总计", "收货人", "发货人", "业务员", "销售员",
        "仓库", "客户编码", "联系电话", "上市许可", "生产企业", "供应商", "开票日期", "销售日期",
        "发货日期", "日期", "编号", "单号", "流水号", "单据编号", "客户备注", "客户", "托运",
        "协议欠", "代合同", "合同", "质量", "状况", "本页合计", "总品种", "总金额", "数量比",
        "系统用户", "专用章", "页", "第", "总", "号", "称", "位", "数", "款", "单",
        "诊所", "中医", "综合", "电商", "持有", "许可", "企业", "随货", "型",
        // 物流 / 发票 / 平台标签与批准文号标签：页眉二维码旁注、备注渠道、文号残片，不是品名
        "快递", "物流", "线路", "发票", "首营", "药师帮", "旗舰店", "自营", "平台",
        "二维码", "已付款", "国药准字", "准字",
    )

    /** 整行属于公司抬头 / 单据标题 / 页脚落款，不作为明细行。 */
    private val TITLE_COMPANY = listOf(
        "有限公司", "药业", "制药", "医药", "中药饮片", "出库单", "同行单", "销售清单",
        "代合同", "敬告", "专用章", "随货同行",
    )

    /** 剂型 / 装量 / 等级等可作为商品数据信号的词。 */
    private val FORM_TOKENS = setOf(
        "片", "厚片", "薄片", "选", "碎", "段", "个", "丝", "块", "颗粒", "丸", "胶囊",
        "注射液", "软膏", "乳膏", "糖浆", "散", "膏", "液", "贴", "栓", "咀嚼片", "口服液",
    )

    /** 储存条件 / 质量状态等非品名日常用语（如“常温”“合格”，含 OCR 形近误识残片）。 */
    private val STATUS_TOKENS = setOf(
        "常温", "阴凉", "冷藏", "冷冻", "干燥", "密封", "防潮", "避光", "通风",
        "合格", "合格品", "台格", "台格品", "优质", "正品", "已检", "检验合格",
        "正常", "完好", "无虫蛀", "合花",
    )

    /** 公司 / 机构称谓后缀残片，独立成词时不是品名。 */
    private val SUFFIX_TOKENS = setOf(
        "公司", "有限公司", "有限责任公司", "有限公", "限公司", "股份", "股份有",
        "股份有限", "药业", "制药", "医药", "饮片", "中药饮片",
        "集团", "药厂", "制药厂", "饮片厂", "厂", "司",
    )

    /** 以机构称谓后缀结尾的纯称谓残片（如“…有限公司”“…药业”）。 */
    private val SUFFIX_END_REGEX = Regex(
        """(?:中药饮片|饮片厂|制药厂|有限公司|有限责任公司|股份有限公司|药业|制药|医药|饮片|集团|药厂|公司|厂)$"""
    )

    /** 中文大写金额数字 / 单位字。 */
    private val UPPER_AMOUNT_REGEX = Regex("""^[壹贰叁肆伍陆柒捌玖拾佰仟万亿元角分整零]+$""")
    private val AMOUNT_UNIT_CHARS = setOf('元', '角', '分')

    /** 明细表头关键词：用于区分单据抬头区与明细区。 */
    private val TABLE_HEADER = setOf(
        "品名", "药品名称", "商品名称", "通用名", "规格", "产地", "单位", "数量", "单价",
        "金额", "批号", "生产日期", "有效期", "剂型", "等级", "装量", "编号", "产品名称",
    )

    /** 解析单张图片的 OCR 结果。 */
    fun parsePage(page: OcrPage): ParsedReceipt = parseLines(page.lines)

    /** 合并多张图片解析（兼容旧链路）。 */
    fun parse(pages: List<OcrPage>): ParsedReceipt {
        val merged = pages.map { parsePage(it) }
        val fields = mutableMapOf<String, String>()
        merged.forEach { r -> fields.putAll(r.fields) }
        val rows = merged.flatMap { it.rows }
        val rawText = merged.joinToString("\n") { it.rawText }
        return ParsedReceipt(rawText = rawText, fields = fields, header = HEADER, rows = rows)
    }

    private fun parseLines(lines: List<OcrLine>): ParsedReceipt {
        val rawText = lines.joinToString("\n") { it.text.trim() }
        val fields = mutableMapOf<String, String>()

        // 1. 供货商：一张票据只填一个最符合的。单据抬头区（明细表头以上）的开票公司优先；
        //    明细区内与药品同行的企业是生产厂商，不作为供货商，仅在抬头无候选时兜底。
        val headerTop = lines.mapNotNull { l ->
            val t = topOf(l)
            if (TABLE_HEADER.any { l.text.contains(it) } && t >= 0) t else null
        }.minOrNull() ?: -1

        val headSuppliers = linkedSetOf<String>()
        val bodySuppliers = linkedSetOf<String>()
        var supplierHint: FuzzyHint? = null
        fun addSupplier(raw: String, top: Int) {
            val dictDetail = CompanyDictionary.matchDetail(raw)
            val dict = dictDetail?.standard
            val frags = COMPANY_REGEX.findAll(raw).map { it.value.trim() }
                .filter { CompanyDictionary.hasRealName(it) }
                .map { CompanyDictionary.match(it) ?: it }
            val hits = buildList { dict?.let { add(it) }; addAll(frags) }.distinct().toMutableList()
            // 抬头被 OCR 拆成「江西乐药医」+「药」+… 等碎片时，完整企业名 / 字号后缀都匹配不上；
            // 再用前缀做一次库内检索，把这类抬头残片还原成完整企业名（仅作抬头供应商候选）。
            if (hits.isEmpty()) {
                val q = raw.replace(Regex("""[\s:：()（）]"""), "")
                    .replace(Regex("""(?:随货)?同行单.*$"""), "")
                    .takeIf { it.length >= 3 }
                q?.let { CompanyDictionary.search(it.take(12), 1).firstOrNull()?.let(hits::add) }
            }
            if (hits.isEmpty()) return
            if (dictDetail != null && !dictDetail.exact && supplierHint == null) {
                supplierHint = FuzzyHint(-1, "supplier", dictDetail.raw, dictDetail.standard)
            }
            val target = if (headerTop < 0 || top < headerTop) headSuppliers else bodySuppliers
            hits.forEach { target.add(it) }
        }
        lines.forEach { addSupplier(it.text, topOf(it)) }
        // 公司名被框拆成相邻两行（如“…有” + “限公司”），按上下邻近拼接再补一次。
        for (i in lines.indices) {
            for (j in i + 1 until lines.size) {
                if (topOf(lines[j]) - topOf(lines[i]) > 24) break
                addSupplier(lines[i].text + lines[j].text, topOf(lines[i]))
            }
        }
        val chosenSupplier = headSuppliers.firstOrNull() ?: bodySuppliers.firstOrNull()
        if (chosenSupplier != null) {
            fields["供应商"] = chosenSupplier
            // 仅当最终选用的标准名与记录的模糊替换一致时保留提示，避免提示指向另一家企业。
            supplierHint = supplierHint?.takeIf { it.standard == chosenSupplier }
        } else {
            supplierHint = null
        }

        // 2. 单据级键值字段
        extractField(lines, fields, "单据编号", listOf("单据编号", "单号", "流水号", "编号"))
        extractField(lines, fields, "开票日期", listOf("开票日期", "销售日期", "发货日期"))
        extractField(lines, fields, "购货单位", listOf("购货单位", "收货单位"))
        extractField(lines, fields, "销售员", listOf("销售员", "业务员"))
        extractField(lines, fields, "联系电话", listOf("联系电话", "电话"))
        extractField(lines, fields, "仓库", listOf("仓库", "库房"))
        extractField(lines, fields, "总金额", listOf("总金额", "合计金额", "本页合计", "合计"))

        // 3. 明细行识别
        val (rows, rowHints) = parseRows(lines)

        return ParsedReceipt(
            rawText = rawText,
            fields = fields,
            header = HEADER,
            rows = rows,
            supplierHint = supplierHint,
            rowHints = rowHints,
        )
    }

    private fun extractField(
        lines: List<OcrLine>,
        fields: MutableMap<String, String>,
        display: String,
        labels: List<String>,
    ) {
        if (fields.containsKey(display)) return
        lines.forEach { line ->
            val text = line.text
            val label = labels.firstOrNull { text.contains(it) } ?: return@forEach
            val value = text.substringAfter(label).trimStart(':', '：', ' ', '　')
            if (value.isNotBlank()) {
                fields[display] = value
                return@forEach
            }
        }
    }

    /** 带坐标的词元：用于日期残片补日、批号尾数字拼接、编号尾数字排除。 */
    private data class Tok(val text: String, val top: Int, val left: Int)

    /** 表头交易列的横向锚点（框左缘 x）；-1 表示该列未定位到。 */
    private data class ColAnchor(
        val qty: Int = -1,
        val price: Int = -1,
        val amount: Int = -1,
    )

    /** 进入数量 / 单价 / 金额槽的交易数字：下标、原文、数值、框左缘。 */
    private data class TradeNum(
        val idx: Int,
        val raw: String,
        val value: Double,
        val left: Int,
    )

    /** 从最靠前的表头行解析数量 / 单价 / 金额列的横向位置，供数字按列槽归位。 */
    private fun detectColumns(lines: List<OcrLine>): ColAnchor {
        // 只取真正的明细表头行：至少命中 3 个表头关键词，避免「收货单位」「流水编号」「总金额」等抬头元信息
        // 抢先占掉前 3 行，导致金额/数量列锚点落在错误的横坐标上。
        val header = lines.map { l -> l to TABLE_HEADER.count { l.text.contains(it) } }
            .filter { it.second >= 3 }
            .sortedBy { topOf(it.first) }.take(3).map { it.first }
            .ifEmpty { lines.filter { l -> TABLE_HEADER.any { l.text.contains(it) } }.sortedBy { topOf(it) }.take(3) }
        var qty = -1; var price = -1; var amount = -1
        header.forEach { l ->
            l.words.forEach { w ->
                val t = w.text
                if (t.contains(':') || t.contains('：')) return@forEach
                when {
                    qty < 0 && (t.contains("数量") || t.contains("件数") || t.contains("散数")) -> qty = w.left
                    amount < 0 && (t.contains("金额") || t.contains("供应金额")) -> amount = w.left
                    // 「实价」是药品清单最常见的单价表头，旧词表漏了它，导致整票退化为勾稽猜测。
                    price < 0 && (t.contains("单价") || t.contains("实价") || t.contains("售价") ||
                        t.contains("进价") || t.contains("购进价") || t.contains("供货价") ||
                        t.contains("供应价") || t.contains("零售价") || t.contains("价格")) -> price = w.left
                }
            }
        }
        return ColAnchor(qty, price, amount)
    }

    /**
     * 分词并保留逐词元坐标。
     * 合并行由多个识别框拼接而成，整行分词后词数常与框数不一致；旧实现此时回退成「整行同一个 x」，
     * 数量 / 单价 / 金额全部落在同一横坐标，列槽彻底失效。改为逐框分词，每个词元继承所在框的坐标。
     */
    private fun tokenizeWithWords(line: OcrLine): List<Tok> {
        val ws = line.words
        if (ws.isEmpty()) {
            val top = boxTop(line.box); val left = boxLeft(line.box)
            return tokenize(line.text).map { Tok(it, top, left) }
        }
        return ws.flatMap { w ->
            tokenize(w.text).ifEmpty { listOf(w.text) }
                .map { Tok(it, w.top, w.left) }
        }.filter { it.text.isNotBlank() }
    }

    private fun parseRows(lines: List<OcrLine>): Pair<List<TableRow>, List<FuzzyHint>> {
        // 按 top 把物理行聚类，便于把被拆到多个框的同一行词合并。
        // 三元组：明细行、纵向锚点、该行的字典替换提示。
        val rows = mutableListOf<Triple<TableRow, Int, MutableList<FuzzyHint>>>()
        // 与 rows 对齐的行内附加信息：是否饮片、原始规格装量。
        val rowMeta = mutableListOf<MutableMap<String, String>>()
        val consumed = BooleanArray(lines.size)
        val colAnchor = detectColumns(lines)
        val WINDOW = 40
        // 大行内分上下两小行（如金方尚药：上小行为规格/批号/生产日期，下小行为药名/单位/有效期至）时，
        // 上小行与药名行间距约 55–65px，放宽向上并入窗口；同时用相邻药品行锚点做“就近归属”判定，
        // 避免把上一/下一行的子行误吞进来。
        val WINDOW_UP = 72
        val itemAnchors = lines.mapNotNull { l ->
            if (looksLikeItemRow(tokenize(l.text))) topOf(l) else null
        }.sorted()

        lines.forEachIndexed { idx, line ->
            if (consumed[idx]) return@forEachIndexed
            val tokens = tokenize(line.text)
            if (!looksLikeItemRow(tokens)) return@forEachIndexed

            val anchorTop = topOf(line)
            val groupIdx = mutableListOf(idx)
            consumed[idx] = true

            // 向上并入相邻残片行：生产日期 / 批号 / 规格常被排在药名行上方（同一大行的上小行）。
            val prevAnchor = itemAnchors.lastOrNull { it < anchorTop }
            for (j in idx - 1 downTo 0) {
                if (consumed[j]) continue
                val nt = tokenize(lines[j].text)
                if (nt.isEmpty()) continue
                if (looksLikeItemRow(nt)) break
                val lt = topOf(lines[j])
                if (anchorTop - lt !in 1..WINDOW_UP) break
                // 该残片若离上一药品行更近，则属于上一行，不并入本行。
                if (prevAnchor != null && lt > prevAnchor && (lt - prevAnchor) < (anchorTop - lt)) break
                groupIdx.add(j)
                consumed[j] = true
            }
            val nextAnchor = itemAnchors.firstOrNull { it > anchorTop }
            // 向下并入相邻续行：药名与规格 / 数量常被折成上下两行（「阿莫西林克拉维酸」+「钾分散片 … 10 8.500 85.00」）。
            // 判据：下一行没有库内完整药名（不是新商品），且本行交易数字不足三列（否则只补规格，不能重复吞数字）。
            val rowNumberCount = tokens.count { cleanNumber(it) != null }
            for (j in idx + 1 until lines.size) {
                if (consumed[j]) continue
                val nt = tokenize(lines[j].text)
                if (nt.isEmpty()) continue
                if (isSummaryLine(lines[j].text)) break
                if (nt.any { DrugDictionary.matchDetail(it)?.exact == true }) break
                if (looksLikeItemRow(nt) && rowNumberCount >= 3) break
                val lt = topOf(lines[j])
                val gap = lt - anchorTop
                if (gap !in 0..CONTINUATION_WINDOW) break
                // 候选续行若离下一药品行更近，说明它是下一行的上小行（生产日期/规格等），不能并入本行。
                if (nextAnchor != null && lt < nextAnchor && (nextAnchor - lt) < gap) break
                groupIdx.add(j)
                consumed[j] = true
            }

            val toks = groupIdx.sortedBy { topOf(lines[it]) }.flatMap { k ->
                tokenizeWithWords(lines[k])
            }
            val rowHints = mutableListOf<FuzzyHint>()
            val cells = classify(toks, rowHints, rows.size, colAnchor)
            rowMeta.add(mutableMapOf(
                "_herb" to cells["_herb"].orEmpty(),
                "_spec" to cells["_spec"].orEmpty(),
                "_unit" to cells["_unit"].orEmpty(),
            ))
            rows.add(Triple(TableRow(HEADER.map { cells[it].orEmpty() }), anchorTop, rowHints))
        }

        // 交易数字残行回填：列宽大、行高不齐时，数量 / 单价 / 金额会被排到与药名不同的高度，
        // 行聚类把它们当独立行丢弃，导致明细卡数量与单价全空。按纵向最近归回药品行后重跑勾稽。
        rowMeta.indices.forEach { _ -> }
        val orphanNums = mutableMapOf<Int, MutableList<TradeNum>>()
        lines.forEachIndexed { i, line ->
            if (consumed[i]) return@forEachIndexed
            if (isSummaryLine(line.text)) return@forEachIndexed
            val toks = tokenizeWithWords(line)
            if (toks.isEmpty() || toks.size != tokenize(line.text).size) return@forEachIndexed
            val nums = toks.mapNotNull { t ->
                val n = cleanNumber(t.text) ?: return@mapNotNull null
                TradeNum(i, n, n.toDoubleOrNull() ?: 0.0, t.left)
            }
            // 整行必须全是数字才当作交易残片，避免把带文字的页脚当成数字。
            if (nums.size != toks.size) return@forEachIndexed
            val top = topOf(line)
            val nearest = rows.indices.minByOrNull { kotlin.math.abs(rows[it].second - top) }
                ?: return@forEachIndexed
            if (kotlin.math.abs(rows[nearest].second - top) > 120) return@forEachIndexed
            orphanNums.getOrPut(nearest) { mutableListOf() }.addAll(nums)
            consumed[i] = true
        }
        orphanNums.forEach { (rowIdx, nums) ->
            val row = rows[rowIdx]
            val cells = HEADER.mapIndexed { k, h -> h to row.first.cells.getOrElse(k) { "" } }
                .toMap().toMutableMap()
            if (cells["数量"].orEmpty().isNotBlank() &&
                cells["购进价"].orEmpty().isNotBlank() &&
                cells["购进金额"].orEmpty().isNotBlank()
            ) return@forEach
            val herb = rowMeta.getOrElse(rowIdx) { mutableMapOf() }["_herb"] == "true"
            assignTradeCells(cells, nums, herb, colAnchor)
            rows[rowIdx] = Triple(TableRow(HEADER.map { cells[it].orEmpty() }), row.second, row.third)
        }

        // 表格被拆成多段、药名行不带任何商品信号时，行聚类会整体漏行（整张单据识别不出药品）。
        // 兜底：以药名字典精确命中为锚点，按纵向带宽重新聚合成明细行。
        val namedCount = rows.count { it.first.cells.getOrElse(0) { "" }.isNotBlank() }
        // 只在整表一条明细都没解析出来时启用带宽兜底；单药单行票是常态，rows.size<3 不再是触发条件
        // （否则会拿汇总行的数字凭空造出一条假明细）。
        val needBand = namedCount == 0
        if (needBand) {
            bandRows(lines, consumed, colAnchor, rows.size, rowMeta).forEach { rows.add(it) }
        }

        // 多行票据的「单行漏识别」兜底：bandRows 只在整表几乎为空时启用，
        // 但相邻行聚类仍可能把某一行（如木香）吞掉。扫描全部 OCR 行中尚未出现在结果里的
        // 字典药名锚点，在锚点上下窄带内重新聚合，只补缺口、不重复已有药名。
        val existingNames = rows.mapNotNull { row ->
            val raw = row.first.cells.getOrElse(0) { "" }.trim()
            when {
                raw.isBlank() -> null
                else -> DrugDictionary.match(raw) ?: raw
            }
        }.toSet()
        data class MissingAnchor(val line: OcrLine, val name: String)
        val missingAnchors = mutableListOf<MissingAnchor>()
        lines.forEach { line ->
            if (isSummaryLine(line.text)) return@forEach
            val name = line.words.asSequence()
                .map { it.text.trim() }
                .filter { it.length in 2..20 }
                .mapNotNull { DrugDictionary.matchDetail(it)?.takeIf { m -> m.exact || m.score >= 0.85 }?.standard }
                .firstOrNull()
                ?: tokenize(line.text).asSequence()
                    .filter { it.length in 2..20 }
                    .mapNotNull { DrugDictionary.matchDetail(it)?.takeIf { m -> m.exact }?.standard }
                    .firstOrNull()
                ?: return@forEach
            if (name in existingNames) return@forEach
            if (missingAnchors.none { it.name == name }) {
                missingAnchors += MissingAnchor(line, name)
            }
        }
        missingAnchors.forEach { anchor ->
            val top = topOf(anchor.line)
            // 以锚点为中心取窄带；不跨越上下邻行，避免把邻行数量 / 单价吸进来。
            val band = lines.filter {
                val t = topOf(it)
                t in (top - 35)..(top + 35) && !isSummaryLine(it.text)
            }
            val toks = band.sortedBy { topOf(it) }.flatMap { tokenizeWithWords(it) }
            if (toks.isEmpty()) return@forEach
            val hints = mutableListOf<FuzzyHint>()
            val cells = classify(toks, hints, rows.size, colAnchor).toMutableMap()
            if (cells["品名"].orEmpty().isBlank()) cells["品名"] = anchor.name
            val hasTrade = cells["数量"].orEmpty().isNotBlank() ||
                cells["购进价"].orEmpty().isNotBlank() ||
                cells["购进金额"].orEmpty().isNotBlank()
            if (!hasTrade) return@forEach
            OcrDebugLog.d("parse", "缺行兜底: ${cells["品名"]} 数量=${cells["数量"]} 单价=${cells["购进价"]}")
            rowMeta.add(
                mutableMapOf(
                    "_herb" to (DrugDictionary.match(anchor.name)?.let { DrugDictionary.isHerb(it) } == true).toString(),
                    "_unit" to cells["单位"].orEmpty(),
                    "_spec" to cells["规格"].orEmpty(),
                ),
            )
            rows.add(Triple(TableRow(HEADER.map { cells[it].orEmpty() }), top, hints))
        }

        // 未被药品行并入的日期框，按纵向就近回填到最近药品行；年份小的归生产，大的归有效。
        lines.forEachIndexed { idx, line ->
            if (consumed[idx]) return@forEachIndexed
            // 相机水印（机型 / 焦距光圈 / ISO / 拍摄时刻下午上午）上的日期是拍摄当天，不属于单据有效期。
            if (isWatermarkLine(line.text)) return@forEachIndexed
            val embedded = DATE_REGEX.find(line.text)
                ?: COMPACT_DATE_REGEX.find(line.text)
                ?: return@forEachIndexed
            if (!Normalize.isValidDate(embedded.value)) return@forEachIndexed
            val date = Normalize.date(embedded.value)
            if (date.length < 10) return@forEachIndexed
            val anchorTop = topOf(line)
            val nearestIdx = rows.indices.minByOrNull { kotlin.math.abs(rows[it].second - anchorTop) }
                ?: return@forEachIndexed
            val nearest = rows[nearestIdx]
            val cells = nearest.first.cells.toMutableList()
            val prod = cells.getOrElse(8) { "" }
            val expiry = cells.getOrElse(9) { "" }
            val year = date.take(4).toIntOrNull() ?: return@forEachIndexed
            // 有效期年份须落在当前年 ~ 当前年+5 窗口内；超窗（OCR 误识，如 2032）不写入有效期列。
            val expiryOk = Normalize.isValidExpiryDate(date)
            when {
                prod.isBlank() -> cells[8] = date
                expiry.isBlank() -> if (expiryOk) cells[9] = date
                else -> {
                    val py = prod.take(4).toIntOrNull() ?: 0
                    if (year > py && expiryOk) cells[9] = date
                }
            }
            rows[nearestIdx] = Triple(TableRow(cells), nearest.second, nearest.third)
        }

        // 规格换行补全：成药规格常被排在药名下一行（如「12s*2板/片剂」），
        // 行聚类因该行带数字而拒绝并入，这里在本行与下一行之间的窄带里找回。
        val usedSpecs = rows.mapNotNull { r ->
            r.first.cells.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        }.toMutableSet()
        rows.indices.forEach { i ->
            val cells = rows[i].first.cells
            if (cells.getOrElse(1) { "" }.isNotBlank()) return@forEach
            val top = rows[i].second
            val nextTop = rows.getOrNull(i + 1)?.second ?: Int.MAX_VALUE
            val limit = minOf(top + 130, nextTop - 1)
            if (limit <= top) return@forEach
            val spec = lines.asSequence()
                .filter { l -> topOf(l) in top..limit }
                // 带库内药名的行是下一条明细，不能把它的规格抢过来。
                .filter { l -> DrugDictionary.matchDetail(l.text)?.exact != true }
                .mapNotNull { l ->
                    val m = PACK_SPEC_REGEX.find(l.text)?.value?.trim() ?: return@mapNotNull null
                    Normalize.cleanSpec(m).takeIf { it.isNotBlank() && it.length >= 2 && !isBarePillCountSpec(it) }
                }
                .firstOrNull { it !in usedSpecs }
                ?: return@forEach
            val rowCells = rows[i].first.cells.toMutableList()
            rowCells[1] = Normalize.specToKg(spec, false)
            rows[i] = Triple(TableRow(rowCells), rows[i].second, rows[i].third)
            usedSpecs += spec
            OcrDebugLog.d("parse", "规格换行补全: ${rowCells[0]} -> $spec")
        }

        // 兜底块可能在主循环之后追加明细行，补齐与 rows 等长的附加信息，避免下标越界。
        while (rowMeta.size < rows.size) rowMeta.add(mutableMapOf())
        unifyHerbPricing(rows, rowMeta)

        val paired = rows.map { Triple(it.first, it.second, it.third) }
            .filter { it.first.cells.any { c -> c.isNotBlank() } }
        return paired.map { it.first } to paired.flatMap { it.third }
    }

    /**
     * 药名锚点兜底聚类：以字典型精确命中的药名行为锚，把纵向邻近（±150）的残行合成一条明细。
     * 仅在没有解析出明细、或明细过少时启用，避免干扰正常行聚类结果。
     */
    /** 带宽兜底时不作为药名候选的表头 / 公司名关键词。 */
    private val BAND_NOISE = listOf(
        "出库", "入库", "专用", "公司", "药业", "有限", "发票", "销售", "单号",
        "合计", "金额", "数量", "单价", "日期", "购货", "发货", "收货", "备注",
    )

    private fun bandRows(
        lines: List<OcrLine>,
        consumed: BooleanArray,
        colAnchor: ColAnchor,
        startIndex: Int,
        rowMeta: MutableList<MutableMap<String, String>>,
    ): List<Triple<TableRow, Int, MutableList<FuzzyHint>>> {
        data class Anchor(val idx: Int, val top: Int, val name: String)
        val anchors = mutableListOf<Anchor>()
        lines.forEachIndexed { i, line ->
            if (consumed[i]) return@forEachIndexed
            if (isSummaryLine(line.text)) return@forEachIndexed
            val name = line.words.asSequence()
                .map { it.text.trim() }
                .filter { it.length in 2..20 && BAND_NOISE.none { kw -> it.contains(kw) } }
                // 整张单据漏行时，允许形近 / 音近模糊命中做锚点（药名常被误识成「瘤地蓝消炎」这类）。
                .mapNotNull { DrugDictionary.matchDetail(it)?.takeIf { m -> m.exact || m.score >= 0.60 }?.standard }
                .firstOrNull() ?: return@forEachIndexed
            anchors += Anchor(i, topOf(line), name)
        }
        if (anchors.isEmpty()) return emptyList()

        val out = mutableListOf<Triple<TableRow, Int, MutableList<FuzzyHint>>>()
        val used = mutableSetOf<Int>()
        val sorted = anchors.sortedBy { it.top }
        sorted.forEachIndexed { order, anchor ->
            if (anchor.idx in used) return@forEachIndexed
            val band = mutableListOf(anchor.idx)
            used += anchor.idx
            // 相邻锚点的中线作为归属边界：密集表格用中线，疏行再用 ±150 兜底，
            // 避免一行药把上下邻行的数量 / 单价都吸走。
            val prevTop = sorted.getOrNull(order - 1)?.top
            val nextTop = sorted.getOrNull(order + 1)?.top
            val lower = prevTop?.let { (it + anchor.top) / 2 } ?: (anchor.top - 150)
            val upper = nextTop?.let { (it + anchor.top) / 2 } ?: (anchor.top + 150)
            lines.forEachIndexed { i, line ->
                if (i == anchor.idx || consumed[i] || i in used || anchors.any { it.idx == i }) {
                    return@forEachIndexed
                }
                // 汇总 / 小计行只属于整单，不参与任何明细行的聚合。
                if (isSummaryLine(line.text)) return@forEachIndexed
                val top = topOf(line)
                if (top < lower || top > upper) return@forEachIndexed
                band += i
                used += i
            }
            val toks = band.sortedBy { topOf(lines[it]) }.flatMap { tokenizeWithWords(lines[it]) }
            if (toks.isEmpty()) return@forEachIndexed
            val hints = mutableListOf<FuzzyHint>()
            val cells = classify(toks, hints, startIndex + order, colAnchor).toMutableMap()
            if (cells["品名"].orEmpty().isBlank()) cells["品名"] = anchor.name
            // 没有任何交易数字 / 期号 / 规格的带宽行是汇总或落款噪声，不生成明细。
            val hasData = listOf("数量", "购进价", "购进金额", "批号", "生产日期", "有效期至", "规格")
                .any { cells[it].orEmpty().isNotBlank() }
            if (!hasData) return@forEachIndexed
            OcrDebugLog.d("parse", "带宽兜底行: ${cells["品名"]} 数量=${cells["数量"]} 单价=${cells["购进价"]}")
            val herbFlag = DrugDictionary.match(anchor.name)?.let { DrugDictionary.isHerb(it) } == true
            rowMeta.add(
                mutableMapOf("_herb" to herbFlag.toString(), "_unit" to "", "_spec" to ""),
            )
            out += Triple(TableRow(HEADER.map { cells[it].orEmpty() }), anchor.top, hints)
        }
        return out
    }

    /**
     * 单据级饮片单价口径统一：同一张饮片单据口径一致，目标全部折成元/kg。
     *  - 装量各行可不同，只取本行规格，不跨行套用；
     *  - 选规格 / 数量 / 单价 / 金额最全的饮片行推断单据单价口径（元/kg 或元/袋），其余行套用；
     *  - 成药行按原包装口径做勾稽校正，不折 kg。
     */
    private fun unifyHerbPricing(
        rows: MutableList<Triple<TableRow, Int, MutableList<FuzzyHint>>>,
        meta: List<MutableMap<String, String>>,
    ) {
        val bagUnits = listOf("袋", "包", "盒")
        val weightUnits = listOf("kg", "千克", "公斤", "g", "克", "斤")

        class Raw(
            val herb: Boolean, val unit: String, val qty: String,
            val price: String, val amount: String, val spec: String,
        )
        val raws = rows.mapIndexed { i, t ->
            val c = t.first.cells
            val m = meta.getOrElse(i) { mutableMapOf() }
            Raw(
                herb = m["_herb"] == "true",
                unit = m["_unit"].orEmpty().ifBlank { c.getOrElse(3) { "" } },
                qty = c.getOrElse(4) { "" },
                price = c.getOrElse(5) { "" },
                amount = c.getOrElse(6) { "" },
                spec = m["_spec"].orEmpty(),
            )
        }
        val herbs = raws.filter { it.herb }
        if (herbs.isEmpty()) {
            // 无饮片：成药行仍做一次勾稽校正。
            rows.forEachIndexed { i, triple ->
                val c = triple.first.cells.toMutableList()
                val norm = Normalize.unit(
                    raws[i].unit, raws[i].qty, raws[i].price, raws[i].amount, raws[i].spec,
                    herb = false,
                )
                c[3] = norm.unit; c[4] = norm.qty; c[5] = norm.price; c[6] = norm.amount
                rows[i] = Triple(TableRow(c), triple.second, triple.third)
            }
            return
        }

        // 单据单价口径：完整度（装量 / 数量 / 单价 / 金额齐全数）最高的饮片行优先。
        // 装量各行可能不同（1kg/袋、0.5kg/袋），不跨行套用，缺失行只按本行规格处理。
        fun completeness(r: Raw) = listOf(
            Normalize.perPackageGrams(r.spec) != null,
            r.qty.isNotBlank(), r.price.isNotBlank(), r.amount.isNotBlank(),
        ).count { it }
        val best = herbs.maxByOrNull { completeness(it) }

        // 袋单位锚点用勾稽判断原单价口径：单价×袋数≈金额为元/袋；单价×袋数×装量kg≈金额为元/kg。
        fun inferBagKind(r: Raw): Normalize.PriceKind {
            val grams = Normalize.perPackageGrams(r.spec)
            val q = r.qty.toDoubleOrNull(); val p = r.price.toDoubleOrNull(); val a = r.amount.toDoubleOrNull()
            if (grams == null || q == null || p == null || a == null || q <= 0 || p <= 0 || a <= 0) {
                return Normalize.PriceKind.BAG
            }
            val bagErr = abs(p * q - a)
            val kgErr = abs(p * q * grams / 1000.0 - a)
            return if (kgErr < bagErr) Normalize.PriceKind.KG else Normalize.PriceKind.BAG
        }

        val priceKind = when {
            best == null -> Normalize.PriceKind.KG
            best.unit in weightUnits -> Normalize.PriceKind.KG
            best.unit in bagUnits -> inferBagKind(best)
            else -> Normalize.PriceKind.KG
        }

        rows.forEachIndexed { i, triple ->
            val c = triple.first.cells.toMutableList()
            val norm = if (raws[i].herb) {
                Normalize.unit(
                    raws[i].unit, raws[i].qty, raws[i].price, raws[i].amount, raws[i].spec,
                    herb = true, priceKind = priceKind,
                )
            } else {
                Normalize.unit(
                    raws[i].unit, raws[i].qty, raws[i].price, raws[i].amount, raws[i].spec,
                    herb = false,
                )
            }
            c[3] = norm.unit; c[4] = norm.qty; c[5] = norm.price; c[6] = norm.amount
            rows[i] = Triple(TableRow(c), triple.second, triple.third)
        }
    }

    /** 数字间的半角逗号是小数分隔符（185,00 / 0,25），不能当分隔符切掉。 */
    private val DIGIT_COMMA_REGEX = Regex("""(\d),(\d)""")

    private fun tokenize(text: String): List<String> =
        text.replace(DIGIT_COMMA_REGEX, "$1\u0001$2")
            .split(Regex("""[\s,，、:：()（）]+"""))
            .map { it.trim().replace('\u0001', ',') }
            .filter { it.isNotBlank() }

    /** 数字 + 单位的装量规格，如 0.5kg、1kg/袋、500克/袋、1000g/袋、150粒。 */
    private val SPEC_UNIT_REGEX = Regex(
        """\d\s*(kg|公斤|千克|g|克|斤|袋|包|瓶|盒|支|丸|粒|片|板|接|ml|毫升)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 成药包装规格：12s×2板 / 12s / 6g*9袋 / 10ml×10支 / 0.25g×24片。
     * 这类「包装数 + 板/袋/支」写法没有中文药名主干，旧规则只认「数字+计量单位」，导致规格整列丢失。
     */
    private val PACK_SPEC_REGEX = Regex(
        """\d+\s*(?:s|S|片|粒|丸|袋|支|瓶|ml|毫升|g|mg|kg)\s*[×xX*·/]?\s*\d*\s*(?:板|袋|片|支|丸|瓶|盒|粒|层)?""",
        RegexOption.IGNORE_CASE,
    )

    /** 纯中文剂型尾：用于识别被 OCR 截去一字、但形态仍明确的药品明细名。 */
    private val DOSAGE_NAME_END = Regex(
        """(?:胶囊|颗粒|糖浆剂|糖浆|口服液|注射液|滴眼液|滴鼻液|喷雾剂|凝胶|洗剂|片剂|丸剂|软膏|乳膏|栓剂|贴膏|片|丸|散|栓|贴)${'$'}""",
    )

    /** 药品批准文号（国药准字 Z/H/S/…+8 位数字），常与产地黏在同一个框里。 */
    private val APPROVAL_REGEX = Regex("""国药准字[AHZSJFTB]\d{8}""")

    /** 产地与批号黏连（如「四川凉261201」）：末尾 6~8 位数字是批号。 */
    private val TRAILING_BATCH_REGEX = Regex("""^[^A-Za-z0-9]{2,8}(\d{6,8})${'$'}""")

    /** 汇总 / 落款行：小计、合计、总计、大写、收款、数量合计等，其数字不得回流进明细行。 */
    /** 明细续行（同一条药被折成两行）的纵向容差。 */
    private const val CONTINUATION_WINDOW = 78

    private val SUMMARY_LINE_REGEX = Regex(
        """(小计|合计|总计|大写|收款|数量合计|金额合计|本页|本单|页数量|品种数|找零|应收|实收)""",
    )

    private fun isSummaryLine(text: String): Boolean = SUMMARY_LINE_REGEX.containsMatchIn(text)

    /** 规格串被拆框时，紧随未闭合左括号的数字框是否属于同一规格（同列、紧邻下一行）。 */
    private fun isSpecContinuation(tok: Tok, open: Tok): Boolean {
        if (tok.top !in (open.top - 14)..(open.top + 80)) return false
        return tok.left >= open.left - 24
    }

    /** 纯「数字 + 粒/片/袋…」的计数残片（如商品编号 SP0020784 断出的 “84 粒”），不能当归一包装规格。 */
    private fun isBarePillCountSpec(spec: String): Boolean =
        Regex("""^\d+\s*(粒|片|丸|颗|袋|支|瓶)$""").matches(spec.trim())

    /** 汇总行关键词：用于从票面摘取“本页金额小计 / 金额合计 / 总金额”等总额。 */
    private val TOTAL_LINE_REGEX = Regex("""(金额小计|金额合计|金额总计|总金额|合计金额|总计|本页合计)""")
    private val TOTAL_NUMBER_REGEX = Regex("""(?<![\d.])\d{1,5}(?:\.\d{1,2})?(?![\d])""")

    /**
     * 从 OCR 行中提取票面总金额（本页金额小计 / 总金额合计 / 金额合计 等汇总行里的最大数值）。
     * 用于云 / 本明细行融合时校验单行金额是否离谱（超过总额必为串列误识）。
     */
    fun totalAmount(lines: List<OcrLine>): Double? {
        var best: Double? = null
        lines.forEach { l ->
            val t = l.text
            if (!TOTAL_LINE_REGEX.containsMatchIn(t)) return@forEach
            TOTAL_NUMBER_REGEX.findAll(t).forEach { m ->
                val v = m.value.toDoubleOrNull() ?: return@forEach
                if (v >= 0.01 && v <= 99999 && (best == null || v > best!!)) best = v
            }
        }
        return best
    }

    /** 剂型 / 包装单位字：与数字同现时视为规格，不作为品名。 */
    private val PACKING_UNIT_CHARS = setOf('片', '粒', '丸', '袋', '包', '瓶', '盒', '支', '板', '接', '膏', '贴')

    /** 规格片段：数字 + 计量单位，用于从混有药名主干的规格串里剥离中文、只留装量。 */
    private val SPEC_FRAGMENT_REGEX = Regex(
        """\d+(?:\.\d+)?\s*(?:kg|公斤|千克|g|克|斤|袋|包|瓶|盒|支|丸|粒|片|板|ml|毫升)""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 行内是否为明细商品行：必须有候选品名，并按字典命中分级要求数据信号。
     *  - 库内药名：任一硬 / 软信号即可；
     *  - 库外候选名：必须带硬商品信号，排除人名、机构名、标签残片。
     * 纯表头、键值标签、公司标题 / 落款行因缺药名或信号被剔除。
     */
    private fun looksLikeItemRow(tokens: List<String>): Boolean {
        // 公司抬头 / 单据标题 / 页脚落款不作为明细行；但饮片票的明细行本身常含「饮片有限公司」
        // （生产企业），若行内已有库内完整药名，就不能再按标题行丢弃。
        val titleLike = TITLE_COMPANY.any { title -> tokens.any { it.contains(title) } }
        val hasExactDrug = tokens.any { isCandidateName(it) && DrugDictionary.matchDetail(it)?.exact == true }
        if (titleLike && !hasExactDrug) return false
        val names = tokens.filter { isCandidateName(it) }
        if (names.isEmpty()) return false
        val inDictionary = names.any { DrugDictionary.match(it) != null }
        val hard = tokens.any { isHardSignal(it) }
        val soft = tokens.any { isSoftSignal(it) }
        // 候选名全部疑似人名、且行内无任何商品信号（剂型 / 规格 / 单位 / 产地 / 批号 / 单价），
        // 视为落款人名残片，不当作药品行；有商品信号时保留，避免误伤首字恰为姓氏的中药名。
        val personOnly = names.all { PersonDictionary.isPersonName(it) } && !hard
        if (personOnly) return false
        // 药名被 OCR 截字（如 头孢克肟胶囊 -> 头孢克胶囊）时字典可能模糊命中不到，
        // 但「纯中文 + 剂型后缀」本身已足够判断它是明细锚点，避免被下一行药名误吞数字。
        val dosageFormName = names.any { token ->
            token.length >= 4 && token.all { it.code in 0x4E00..0x9FFF } &&
                DOSAGE_NAME_END.containsMatchIn(token)
        }
        return if (inDictionary) hard || soft else hard || dosageFormName
    }

    /** 独立包装形态词（袋装 / 盒装…）：是规格信号，不是药名。 */
    private val PACKAGING_FORM_REGEX = Regex("^(?:袋|盒|瓶|罐|粒|丸|板|包)装$")

    /** 从「药名+规格」复合串（如 麦冬500g、复方12粒2板）剥离数字 / 单位 / 括号，提取连续中文主干。 */
    private fun specCore(token: String): String? {
        val t = token.replace(Regex("[（(][^（()）]*[)）]"), "")
        val core = Regex("[一-龥]+").findAll(t).map { it.value }.maxByOrNull { it.length }
        return core?.takeIf { it.length >= 2 }
    }

    /**
     * 去掉药名尾部粘连的 ASCII 残片：如「维C银翘片VC银翘」（同一格扫到两行）→ 维C银翘片，
     * 「葡萄糖注射液10ml」→ 葡萄糖注射液。只在剂型词之后仍有字母 / 数字粘连时裁剪。
     */
    private val DRUG_TAIL_REGEX = Regex(
        """^(.+?(?:片|胶囊|颗粒|丸|散|膏|液|栓|贴|注射液|口服液|滴剂|软膏|乳膏|糖浆))[A-Za-z0-9]+.*${'$'}""",
    )

    private fun stripTrailingFragment(raw: String): String {
        val t = raw.trim().trimEnd('）', ')', '。', ' ')
        val m = DRUG_TAIL_REGEX.find(t) ?: return t
        return m.groupValues[1].trim()
    }

    /**
     * 相邻候选名碎片拼接：药名常被 OCR 拆成两个框（「阿莫西林克拉维酸」+「钾分散片」、
     * 「维C银翘」+「片」）。按出现顺序尝试 2~3 段拼接，只在整串精确命中库内标准名时采用，
     * 避免把两个不同药品拼成一个不存在的名字。
     */
    private fun mergedAdjacentName(tokens: List<Tok>): String? {
        val cands = tokens.filter { isCandidateName(it.text) }
        if (cands.size < 2) return null
        var best: String? = null
        for (i in cands.indices) {
            var joined = ""
            for (j in i until minOf(i + 3, cands.size)) {
                joined += cands[j].text
                if (joined.length < 4) continue
                val m = DrugDictionary.matchDetail(joined) ?: continue
                if (m.exact && joined.length > (best?.length ?: 0)) best = m.standard
            }
        }
        return best
    }

    private fun isCandidateName(token: String): Boolean {
        // 长药名（如「枸橼酸莫沙必利片」）常被 2..7 的老限制挡掉，导致整行无法成为明细。
        if (token.length !in 2..12) return false
        // 带斜杠的多规格 / 复合串不作为品名候选。
        if (token.contains("/") || token.contains("／")) return false
        if (NON_NAME.any { token.contains(it) }) return false
        if (TITLE_COMPANY.any { token.contains(it) }) return false
        if (token in FORM_TOKENS) return false
        if (token in OCR_DRUG_FIXES) return true
        if (token in STATUS_TOKENS) return false
        if (token in SUFFIX_TOKENS) return false
        if (SUFFIX_END_REGEX.matches(token)) return false
        if (PACKAGING_FORM_REGEX.matches(token)) return false
        // 规格装量串（数字 + 剂型 / 包装单位）：若能剥离出 ≥2 字中文药名主干则放行，否则排除。
        if (SPEC_UNIT_REGEX.containsMatchIn(token) && specCore(token) == null) return false
        if (token.any { it.isDigit() } && token.any { it in PACKING_UNIT_CHARS }) return false
        if (AMOUNT_UNIT_CHARS.any { token.contains(it) }) return false
        if (UPPER_AMOUNT_REGEX.matches(token)) return false
        if (isOrigin(token)) return false
        if (SHELF_LIFE_REGEX.matches(token)) return false
        if (NUMBER_REGEX.matches(token) || DATE_REGEX.matches(token) || isBatchCode(token)) return false
        return token.any { it.code in 0x4E00..0x9FFF }
    }

    /** 硬商品信号：单位 / 产地 / 剂型 / 数字+单位规格 / 批号 / 带小数的金额单价。 */
    private fun isHardSignal(token: String): Boolean {
        if (token.lowercase() in UNIT_TOKENS || UNIT_OCR_ALIASES[token.lowercase()] != null) return true
        if (isOrigin(token)) return true
        if (token in FORM_TOKENS) return true
        if (SPEC_UNIT_REGEX.containsMatchIn(token)) return true
        if (isBatchCode(token)) return true
        val num = cleanNumber(token)
        return num != null && token.contains('.')
    }

    /** 软信号：纯整数数量、日期。 */
    private fun isSoftSignal(token: String): Boolean =
        cleanNumber(token) != null || DATE_REGEX.matches(token)

    /** 批号：含字母，或 6-8 位纯数字；≥9 位纯数字视为单据编号 / 电话，不算批号。 */
    private fun isBatchCode(token: String): Boolean {
        if (!BATCH_REGEX.matches(token)) return false
        return !token.matches(Regex("""^\d{9,}$"""))
    }

    private fun classify(
        tokens: List<Tok>,
        hints: MutableList<FuzzyHint>,
        rowIndex: Int,
        anchor: ColAnchor = ColAnchor(),
    ): Map<String, String> {
        val cells = mutableMapOf<String, String>()
        val numberPairs = mutableListOf<TradeNum>()
        val dateHits = mutableListOf<Pair<String, Int>>()
        val compactDates = mutableListOf<Pair<Int, String>>()
        val batches = mutableListOf<Pair<Int, String>>()
        val codes = mutableListOf<Pair<Int, Tok>>()
        val occupied = mutableSetOf<Int>()
        var unit: String? = null
        var unitIdx = -1
        var spec: String? = null
        var origin: String? = null
        var maker: String? = null
        var approval: String? = null
        var herb = false
        // 规格串被拆框（如 "90g(3g*" + "30)"）：左括号未闭合时，紧随其后的纯数字属于规格装量，不是交易数字。
        var specOpen: Tok? = null
        var specTail = ""

        tokens.forEachIndexed { i, tok ->
            val t = tok.text
            val embedded = DATE_REGEX.find(t)
            val compact = COMPACT_DATE_REGEX.find(t)
            when {
                specOpen != null && cleanNumber(t) != null && isSpecContinuation(tok, specOpen!!) -> {
                    specTail += cleanNumber(t)
                    occupied.add(i)
                }
                DATE_REGEX.matches(t) -> if (Normalize.isValidDate(t)) dateHits.add(t to tok.top)
                embedded != null -> if (Normalize.isValidDate(embedded.value)) dateHits.add(embedded.value to tok.top)
                DATE_HEAD_REGEX.matches(t) -> {
                    val dayIdx = tokens.indexOfDayNear(i, tok)
                    if (dayIdx >= 0) {
                        val parts = Normalize.dateFromParts(t, tokens[dayIdx].text)
                        if (Normalize.isValidDate(parts)) {
                            occupied.add(dayIdx)
                            dateHits.add(parts to tok.top)
                        }
                    } else {
                        dateHits.add(Normalize.date(t) to tok.top)
                    }
                }
                // 紧凑 yyyyMMdd：先挂起，行内扫描完再决定是日期还是批号（批号常直接取生产日期 yyyyMMdd）。
                compact != null && Normalize.isValidDate(compact.value) -> {
                    compactDates.add(i to t)
                    occupied.add(i)
                }
                APPROVAL_REGEX.containsMatchIn(t) -> approval = APPROVAL_REGEX.find(t)?.value
                CODE_REGEX.matches(t) -> codes.add(i to tok)
                BATCH_REGEX.matches(t) -> batches.add(i to t)
                t.lowercase() in UNIT_TOKENS -> { unit = t; unitIdx = i }
                UNIT_OCR_ALIASES[t.lowercase()] != null -> { unit = UNIT_OCR_ALIASES[t.lowercase()]!!; unitIdx = i }
                cleanNumber(t) != null -> {
                    val num = cleanNumber(t)!!
                    // 批号 / 批准文号 / 长编号不参与数量 / 单价 / 金额勾稽；仅短数值进入交易数字槽。
                    val isBatchOrCode = batches.any { it.first == i } || codes.any { it.second.text == t }
                    // 编号尾残片：与编号同排、横向紧贴编号的短整数（如编号 SP02959 旁的 “27”）。
                    val codeTail = codes.any { (_, c) ->
                        abs(c.top - tok.top) <= 20 && abs(c.left - tok.left) <= 70 && t.length <= 2
                    }
                    // 带小数点的是单价 / 金额（票据常保留 3~4 位小数，如 49.0000），不受纯整数长度限制；
                    // 纯整数仍按短长度准入：≥5 位视为商品编号 / 批号 / 追溯码残片，不进交易槽，
                    // 避免编号（如 17286）被误当成数量或金额。
                    val isDecimal = t.contains('.')
                    val lengthOk = isDecimal && num.length <= 12 || !isDecimal && num.length < 5
                    // 前导零短数字（05 / 007）多为商品编号 / 批号被拆出的尾段，不作数量 / 单价 / 金额。
                    val leadingZero = !isDecimal && t.length > 1 && t.startsWith("0")
                    if (!occupied.contains(i) && !isBatchOrCode && !codeTail && !leadingZero && lengthOk) {
                        numberPairs.add(TradeNum(i, num, 0.0, tok.left))
                    }
                }
                t.contains("饮片") || t.contains("中药") -> herb = true
                // 规格先到先得：0.5kg(段) 拆成 "0.5kg" + "段" 时，不能被后面的炮制形态词覆盖掉装量。
                t in listOf("片", "厚片", "选", "碎", "段", "个", "丝", "块") -> spec = spec ?: t
                // 成药包装规格（12s×2板 / 12s / 6g*9袋）：无中文药名主干，须先于通用装量规则捕获。
                PACK_SPEC_REGEX.containsMatchIn(t) -> {
                    spec = spec ?: t
                    if (t.contains('(') && !t.contains(')')) specOpen = tok
                }
                SPEC_UNIT_REGEX.containsMatchIn(t) -> {
                    spec = spec ?: t
                    if (t.contains('(') && !t.contains(')')) specOpen = tok
                }
                // 产地与单位黏在同一个框（广西玉林kg）：拆成产地 + 单位，避免单位列丢失。
                ORIGIN_UNIT_TAIL.matchEntire(t)?.let { m -> isOrigin(m.groupValues[1]) } == true -> {
                    val m = ORIGIN_UNIT_TAIL.matchEntire(t)!!
                    origin = origin ?: m.groupValues[1]
                    if (unit == null) {
                        unit = m.groupValues[2]
                        unitIdx = i
                    }
                }
                isOrigin(t) -> origin = origin ?: t
                // 明细行内命中的药企企业名：成药填入生产厂商（产地位），饮片仍保留产地地名。
                maker == null && CompanyDictionary.matchDetail(t) != null ->
                    maker = CompanyDictionary.matchDetail(t)!!.standard
                // 兜底规格只收纯中文 / 纯短词；含字母的是编号 / 批号 / 批准文号，不进规格。
                spec == null && t.length <= 6 && !t.any { it.isLetter() } &&
                    t !in STATUS_TOKENS && t !in SUFFIX_TOKENS -> spec = t
            }
        }

        // 品名：优先与内置药品库命中的候选词，其次首个非人名候选名；命中库内标准名则归一。
        // 字典命中同样须通过候选名过滤，避免「收货 / 大写 / 袋装」等标签 / 包装残片被模糊误命中成药名。
        val dictHit = tokens.firstOrNull {
            isCandidateName(it.text) && DrugDictionary.match(it.text) != null
        }
        val nameToken = dictHit
            ?: tokens.firstOrNull {
                isCandidateName(it.text) && !PersonDictionary.isPersonName(it.text)
            }
        val normalizedNameText = nameToken?.text?.let { OCR_DRUG_FIXES[it] ?: it }
        // 药名被 OCR 拆成两段框（「阿莫西林克拉维酸」+「钾分散片」）：拼接后精确命中库内长名时优先采用。
        val mergedStd = mergedAdjacentName(tokens)
        if (mergedStd != null) {
            cells["品名"] = mergedStd
            if (DrugDictionary.isHerb(mergedStd)) herb = true
            OcrDebugLog.d("parse", "品名跨行拼接: $mergedStd")
        } else if (nameToken != null) {
            val nameText = normalizedNameText ?: nameToken.text
            val nameMatch = DrugDictionary.matchDetail(nameText)
            val core = specCore(nameText)
            val fallbackName = if (nameText.any { it.isLetter() }) {
                stripTrailingFragment(nameText)
            } else {
                core ?: nameText
            }
            cells["品名"] = nameMatch?.standard ?: fallbackName
            // 库内命中的饮片药名，即便行内无“饮片 / 中药”字样，也按饮片口径判定数量形态。
            if (nameMatch != null && DrugDictionary.isHerb(nameMatch.standard)) herb = true
            OcrDebugLog.d(
                "parse",
                "品名: ${nameToken.text} -> ${cells["品名"]}" +
                    if (nameMatch == null) "（未命中字典）" else "",
            )
        }

        // 数字角色优先按表头列槽（横向位置）归位，勾稽关系兜底校验 / 补缺。
        if (numberPairs.isNotEmpty()) {
            val nums = numberPairs.map {
                TradeNum(it.idx, it.raw, cleanNumber(it.raw)?.toDouble() ?: 0.0, it.left)
            }
            assignTradeCells(cells, nums, herb, anchor)
        }

        // 紧凑 8 位串与批号同形（如批号 20260601）：行内已有两个及以上完整日期时判为批号，
        // 否则（无完整日期 / 仅一个完整日期）才作为日期参与归属。
        if (dateHits.size >= 2) {
            compactDates.forEach { (i, raw) -> batches.add(i to raw) }
        } else {
            compactDates.forEach { (i, raw) -> dateHits.add(raw to tokens[i].top) }
        }
        // 两个日期：年份小的归生产日期，年份大的归有效期至；同年再按纵向先后。
        val dateList = dateHits.map { (raw, top) -> Normalize.date(raw) to top }
        val byYear = dateList.sortedWith(compareBy({ yearOf(it.first) }, { it.second }))
        val production = byYear.firstOrNull()?.first.orEmpty()
        var expiry = byYear.getOrNull(1)?.first.orEmpty()
        // OCR 直读的有效期若超出当前年~+5 窗口（误识），清空交人工 / 保质期推算。
        if (expiry.isNotBlank() && !Normalize.isValidExpiryDate(expiry)) expiry = ""

        // 保质期折算月数：N 年 ×12；N 个月直接取（跳过完整 / 残片日期 token）。
        var shelfMonths: Int? = null
        tokens.forEach { t ->
            if (DATE_REGEX.matches(t.text) || DATE_HEAD_REGEX.matches(t.text) ||
                (COMPACT_DATE_REGEX.matches(t.text) && Normalize.isValidDate(t.text))
            ) return@forEach
            SHELF_MONTH_REGEX.find(t.text)?.let { shelfMonths = it.groupValues[1].toIntOrNull() }
            SHELF_YEAR_REGEX.find(t.text)?.let {
                shelfMonths = (it.groupValues[1].toDoubleOrNull()?.times(12))?.toInt()
            }
        }

        // 有效期：有具体日期用日期；否则按生产日期 + 保质期推算；饮片全无有效期信息默认三年。
        if (expiry.isBlank()) {
            when {
                shelfMonths != null && production.isNotBlank() ->
                    expiry = Normalize.addMonths(production, shelfMonths)
                herb && production.isNotBlank() ->
                    expiry = Normalize.addMonths(production, 36)
            }
        }
        cells["生产日期"] = production
        cells["有效期至"] = expiry

        val batchValues = batches.map { (bi, b) ->
            val tailIdx = tokens.indexOfBatchTail(bi, tokens[bi], occupied)
            if (tailIdx >= 0) {
                occupied.add(tailIdx)
                b + tokens[tailIdx].text
            } else b
        }
        if (batchValues.isNotEmpty()) cells["批号"] = batchValues.first()
        codes.firstOrNull { isBatchCode(it.second.text) }?.let { if (cells["批号"] == null) cells["批号"] = it.second.text }
        // 产地框里黏着批号（四川凉261201 / 亳州240901）时，取尾部 6~8 位数字。
        if (cells["批号"].isNullOrBlank()) {
            tokens.firstOrNull { TRAILING_BATCH_REGEX.matches(it.text) }
                ?.let { tok2 ->
                    TRAILING_BATCH_REGEX.find(tok2.text)?.groupValues?.get(1)?.let { b -> cells["批号"] = b }
                }
        }
        approval?.let { cells["批准文号"] = it }
        spec?.let { baseSpec ->
            val raw = baseSpec + specTail
            var cleaned = Normalize.cleanSpec(raw)
            // 包装规格（12s×2板/片剂）保留主片段，别被后面的「数字+计量单位」剥离规则削成「2板」。
            val pack = PACK_SPEC_REGEX.find(cleaned)?.value?.trim()
            if (pack != null && pack.length * 2 >= cleaned.length) {
                cleaned = pack
            } else if (SPEC_UNIT_REGEX.containsMatchIn(cleaned)) {
                // 规格串混入药名主干（如 麦冬500g）：仅保留数字 + 单位的规格片段。
                val frag = SPEC_FRAGMENT_REGEX.findAll(cleaned).joinToString(" ") { it.value }
                if (frag.isNotBlank()) cleaned = frag
            }
            if (cleaned.isNotBlank()) {
                cells["规格"] = Normalize.specToKg(cleaned, herb || tokens.any { it.text.contains("饮片") })
            }
        }
        val herbRow = herb || tokens.any { it.text.contains("饮片") }
        // 成药：行内企业名填入生产厂商（产地位），地名兜底；饮片：保留产地地名。
        val resolvedOrigin = when {
            !herbRow && maker != null -> maker
            origin != null -> origin
            else -> maker
        }
        resolvedOrigin?.let { o ->
            cells["产地"] = o
            CompanyDictionary.matchDetail(o)?.let { m ->
                if (!m.exact) hints.add(FuzzyHint(rowIndex, "origin", m.raw, m.standard))
            }
        }

        // 单位 / 数量 / 单价 / 金额推迟到 parseRows 单据级统一归一（同票口径一致、装量套用）。
        cells["_unit"] = unit.orEmpty()

        // 单据级口径统一所需的行内附加信息（不进标准列）。
        cells["_herb"] = herbRow.toString()
        cells["_spec"] = spec.orEmpty()

        OcrDebugLog.d(
            "row",
            "品名=${cells["品名"]} herb=$herbRow 单位=${unit.orEmpty()} 数量=${cells["数量"]} " +
                "单价=${cells["购进价"]} 金额=${cells["购进金额"]} 规格=${spec.orEmpty()}",
        )

        return cells
    }

    /**
     * 按购销勾稽（金额 = 单价 × 数量）把数字归入数量 / 单价 / 金额槽。
     *  - 单个数字：视为金额；
     *  - 两个数字且接近：单价、金额（数量漏检，交由后续勾稽反推）；否则数量、金额；
     *  - 三个及以上：金额取勾稽能对上的最大项，剩余按乘积验证分数量 / 单价。
     * 数量量级约束：数量一般不过百；成药数量为整数，中药饮片数量为 0.5 的整数倍；
     * 不满足量级 / 形态的数字不作为数量候选，避免编号尾 / 批号尾 / 单价误判。
     */
    private fun isPlausibleQty(value: Double, herb: Boolean): Boolean {
        if (value <= 0 || value > 100.0) return false
        return if (herb) {
            abs(value * 2 - (value * 2).roundToInt()) <= 0.01
        } else {
            abs(value - value.roundToInt()) <= 0.01
        }
    }

    /** 一次勾稽自洽的三列取值。 */
    private data class TradeTriple(val qty: TradeNum, val price: TradeNum, val amount: TradeNum)

    private fun TradeNum.hasDecimals(): Boolean = raw.contains('.')

    private fun putTrade(cells: MutableMap<String, String>, triple: TradeTriple) {
        cells["数量"] = triple.qty.raw
        cells["购进价"] = triple.price.raw
        cells["购进金额"] = triple.amount.raw
    }

    private fun assignTradeCells(
        cells: MutableMap<String, String>,
        nums: List<TradeNum>,
        herb: Boolean,
        anchor: ColAnchor,
    ) {
        if (nums.isEmpty()) return
        // ① 勾稽自洽的三元组优先：金额 = 单价 × 数量 是三列的冗余校验，
        //    串列时列槽会错、勾稽不会；能同时对上的一组数字比任何列锚点都可信。
        bestTriple(nums, herb)?.let {
            putTrade(cells, it)
            return
        }
        // ② 列槽归位；金额列对不上 数量×单价 时，按冗余关系回算金额（金额是可由另两列推出的那一列）。
        if (anchor.qty >= 0 && anchor.price >= 0 && anchor.amount >= 0) {
            val byCol = columnBuckets(nums, anchor)
            val qtyEntry = byCol["数量"].orEmpty()
                .firstOrNull { isPlausibleQty(it.value, herb) }
                ?: byCol["数量"].orEmpty().minByOrNull { it.value }
            val usedIdx = setOfNotNull(qtyEntry?.idx)
            val priceEntry = byCol["购进价"].orEmpty().firstOrNull { it.idx !in usedIdx }
                ?: byCol["购进价"].orEmpty().firstOrNull()
            val amountEntry = byCol["购进金额"].orEmpty()
                .firstOrNull { it.idx != qtyEntry?.idx && it.idx != priceEntry?.idx }
                ?: byCol["购进金额"].orEmpty().maxByOrNull { it.value }

            qtyEntry?.let { cells["数量"] = it.raw }
            priceEntry?.let { cells["购进价"] = it.raw }
            amountEntry?.let { cells["购进金额"] = it.raw }

            val q = qtyEntry?.value ?: 0.0
            val p = priceEntry?.value ?: 0.0
            val a = amountEntry?.value ?: 0.0
            if (q > 0 && p > 0 && (a <= 0 || abs(p * q - a) > max(0.02, a * 0.02))) {
                // 金额列被邻列串入 / 识别错：用 单价×数量 回算，保证三列自洽。
                cells["购进金额"] = Normalize.formatNum(q * p)
            } else if (q <= 0 || p <= 0) {
                reconcileTradeCells(cells, nums, herb)
            }
            return
        }
        // ③ 无列锚点：按横向顺序 + 小数形态判定后回算金额。
        if (assignByOrder(cells, nums, herb)) return
        reconcileTradeCells(cells, nums, herb)
    }

    /**
     * 在整行数字中搜索勾稽自洽的 (数量, 单价, 金额)。
     * 评分偏好：误差小、单价带小数（票据单价常为 4.000 / 8.500）、横向顺序 数量→单价→金额。
     */
    private fun bestTriple(nums: List<TradeNum>, herb: Boolean): TradeTriple? {
        if (nums.size < 3) return null
        val maxValue = nums.maxOf { it.value }
        var best: TradeTriple? = null
        var bestScore = -1.0
        for (i in nums.indices) {
            for (j in nums.indices) {
                for (k in nums.indices) {
                    if (i == j || j == k || i == k) continue
                    val q = nums[i]; val p = nums[j]; val a = nums[k]
                    if (q.value <= 0 || p.value <= 0 || a.value <= 0) continue
                    if (!isPlausibleQty(q.value, herb)) continue
                    val err = abs(p.value * q.value - a.value)
                    if (err > max(0.02, a.value * 0.02)) continue
                    var score = 1.0 - err / max(0.01, a.value) * 4.0
                    if (p.hasDecimals()) score += 0.12
                    if (q.hasDecimals()) score -= 0.10
                    if (q.left <= p.left && p.left <= a.left) score += 0.10
                    if (a.value >= maxValue * 0.98) score += 0.06
                    if (score > bestScore) {
                        bestScore = score
                        best = TradeTriple(q, p, a)
                    }
                }
            }
        }
        return best
    }

    /**
     * 无勾稽解时按横向顺序归位：最靠左的可当数量项作数量，其余取带小数者作单价，
     * 金额取剩余最右项；若 单价×数量 与金额不符，按冗余关系回算金额。
     */
    private fun assignByOrder(
        cells: MutableMap<String, String>,
        nums: List<TradeNum>,
        herb: Boolean,
    ): Boolean {
        if (nums.size < 2) return false
        val sorted = nums.sortedBy { it.left }
        val qtyEntry = sorted.firstOrNull { isPlausibleQty(it.value, herb) } ?: return false
        val rest = sorted.filter { it.idx != qtyEntry.idx }
        val priceEntry = rest.filter { it.hasDecimals() }.minByOrNull { it.value }
            ?: rest.minByOrNull { it.value } ?: return false
        val amountEntry = rest.filter { it.idx != priceEntry.idx }.maxByOrNull { it.value } ?: return false
        cells["数量"] = qtyEntry.raw
        cells["购进价"] = priceEntry.raw
        val a = amountEntry.value
        val product = qtyEntry.value * priceEntry.value
        cells["购进金额"] = if (a <= 0 || abs(product - a) > max(0.02, a * 0.02)) {
            Normalize.formatNum(product)
        } else {
            amountEntry.raw
        }
        return true
    }

    /** 数字框按横向位置分到最近的表头列（数量 / 单价 / 金额）。 */
    private fun columnBuckets(
        nums: List<TradeNum>,
        anchor: ColAnchor,
    ): Map<String, List<TradeNum>> {
        val cols = listOf(
            "数量" to anchor.qty,
            "购进价" to anchor.price,
            "购进金额" to anchor.amount,
        )
        val out = mutableMapOf<String, MutableList<TradeNum>>()
        nums.forEach { n ->
            val nearest = cols.minByOrNull { abs(it.second - n.left) }!!
            out.getOrPut(nearest.first) { mutableListOf() }.add(n)
        }
        return out
    }

    /** 勾稽兜底：金额 = 单价 × 数量，结合量级 / 形态启发式判定数字角色。 */
    private fun reconcileTradeCells(
        cells: MutableMap<String, String>,
        nums: List<TradeNum>,
        herb: Boolean,
    ) {
        if (nums.isEmpty()) return
        if (nums.size == 1) {
            cells["购进金额"] = nums[0].raw
            return
        }
        if (nums.size == 2) {
            val a = nums[0]; val b = nums[1]
            val close = a.value > 0 && b.value > 0 &&
                abs(a.value - b.value) / max(a.value, b.value) <= 0.02
            if (close) {
                cells["购进价"] = a.raw
                cells["购进金额"] = b.raw
            } else {
                if (isPlausibleQty(a.value, herb)) cells["数量"] = a.raw
                cells["购进金额"] = b.raw
            }
            return
        }
        bestTriple(nums, herb)?.let {
            putTrade(cells, it)
            return
        }
        if (assignByOrder(cells, nums, herb)) return
        val amountEntry = nums.maxByOrNull { it.value } ?: return
        val rest = nums.filter { it.idx != amountEntry.idx }
        val qtyEntry = rest.filter { isPlausibleQty(it.value, herb) }.minByOrNull { it.value }
        qtyEntry?.let { cells["数量"] = it.raw }
        cells["购进金额"] = amountEntry.raw
        cells["购进价"] = rest.firstOrNull { it.idx != qtyEntry?.idx }?.raw.orEmpty()
    }

    /** 在纵向邻近框内找日期的“日”数字（两位、1–31）。 */
    private fun List<Tok>.indexOfDayNear(headIdx: Int, head: Tok): Int {
        forEachIndexed { j, c ->
            if (j == headIdx) return@forEachIndexed
            val num = cleanNumber(c.text) ?: return@forEachIndexed
            val trimmed = c.text.trim().trimStart('-', '－', '—').trimEnd('日', '号')
            val day = trimmed.toIntOrNull() ?: return@forEachIndexed
            if (trimmed.length !in 1..2 || day !in 1..31) return@forEachIndexed
            if (head.top >= 0 && c.top !in (head.top - 2)..(head.top + 40)) return@forEachIndexed
            return j
        }
        return -1
    }

    /** 在批号邻近框找被拆开的批号尾数字（1–2 位）。 */
    private fun List<Tok>.indexOfBatchTail(bi: Int, batch: Tok, occupied: Set<Int>): Int {
        forEachIndexed { j, c ->
            if (j == bi || occupied.contains(j)) return@forEachIndexed
            if (cleanNumber(c.text) == null) return@forEachIndexed
            if (c.text.length !in 1..2) return@forEachIndexed
            if (abs(c.top - batch.top) > 18) return@forEachIndexed
            return j
        }
        return -1
    }

    /** 清洗尾部多余小数点，返回可解析数值；非数值返回 null。 */
    private fun cleanNumber(token: String): String? {
        var c = token.trim().trimEnd('.')
        // 小数逗号（185,00）归一为小数点，避免整列金额被当作两个整数。
        if (COMMA_DECIMAL_REGEX.matches(c)) c = c.replace(',', '.')
        return if (NUMBER_REGEX.matches(c)) c else null
    }

    private val COMMA_DECIMAL_REGEX = Regex("""^-?\d{1,6},\d{1,3}$""")

    /** 取 yyyy-MM-dd 日期的年份，解析不出返回 0。 */
    private fun yearOf(date: String): Int = date.take(4).toIntOrNull() ?: 0

    /** 常见地级市 / 地区名：命中即视为产地地名，不作为药品名候选。 */
    private val CITY_TOKENS = setOf(
        "张家口", "石家庄", "保定", "唐山", "邯郸", "邢台", "沧州", "廊坊", "衡水", "秦皇岛", "承德",
        "通化", "白山", "和田", "普洱", "宜宾", "恩施", "宜昌", "襄阳", "南阳", "洛阳", "商丘",
        "宿州", "六安", "亳州", "赣州", "泉州", "温州", "金华", "泰州", "扬州", "徐州", "盐城",
        "潍坊", "临沂", "衡阳", "株洲", "岳阳", "潮州", "汕头", "玉林", "桂林", "柳州", "达州",
        "绵阳", "泸州", "遵义", "大理", "保山", "文山", "咸阳", "宝鸡", "汉中", "天水", "银川",
        "西宁", "包头", "赤峰", "大连", "鞍山", "哈尔滨", "齐齐哈尔", "牡丹江", "佳木斯", "确山", "项城",
    )

    /** 相机拍照水印行：机型、焦距光圈、ISO、拍摄时刻（下午 / 上午）等摄影元数据，日期不回填单据字段。 */
    private fun isWatermarkLine(text: String): Boolean {
        val t = text.lowercase()
        return t.contains("oneplus") || t.contains("iso") ||
            Regex("f/\\s?\\d").containsMatchIn(t) ||
            Regex("\\d+\\s*mm").containsMatchIn(t) ||
            t.contains("下午") || t.contains("上午") || t.contains("快门") || t.contains("焦距")
    }

    /** 产地 + 计量单位黏连（如「广西玉林kg」）。 */
    private val ORIGIN_UNIT_TAIL = Regex("""^(.+?)\s*(kg|g|斤|袋|包|瓶|盒|支|丸|公斤|千克|克)$""", RegexOption.IGNORE_CASE)

    private fun isOrigin(token: String): Boolean {
        if (token.length < 2) return false
        val provinces = listOf("湖南", "甘肃", "江西", "广东", "河南", "山西", "四川", "安徽", "河北", "云南", "贵州", "广西", "山东", "陕西", "浙江", "江苏", "湖北", "福建", "辽宁", "吉林", "黑龙江")
        return provinces.any { token.startsWith(it) } || token.endsWith("市") || token.endsWith("省") ||
            CITY_TOKENS.any { token.contains(it) }
    }

    private fun topOf(line: OcrLine): Int {
        val box = line.box
        if (!box.isNullOrEmpty()) {
            val v = box.firstOrNull()?.getOrNull(1)?.toInt() ?: -1
            if (v >= 0) return v
        }
        // 无整行四点框时退回行内词元的最小 top，避免云端单块行全部落到 -1 让纵向聚类失效。
        return line.words.minOfOrNull { it.top } ?: -1
    }

    private fun boxTop(box: List<FloatArray>?): Int {
        if (box.isNullOrEmpty()) return -1
        return box.minOfOrNull { it.getOrNull(1) ?: 0f }?.toInt() ?: -1
    }

    private fun boxLeft(box: List<FloatArray>?): Int {
        if (box.isNullOrEmpty()) return -1
        return box.minOfOrNull { it.getOrNull(0) ?: 0f }?.toInt() ?: -1
    }
}

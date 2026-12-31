package com.example.ticketocr.ocr

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.regex.Matcher
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 票据数据规范化：日期格式统一、中药饮片计量单位统一为千克（kg）并按原始票据口径换算数量与单价。
 *
 * 换算口径说明：
 *  - 饮片：原始单位可能是 g / 斤 / 袋 / kg；数量与单价统一折算到 kg。
 *  - 金额是最可靠的口径，kg 单价优先用「金额 ÷ kg 数量」回算，避免按袋 / 按斤计价造成的单价偏差。
 *  - 成药（瓶 / 盒 / 支 / 包等）保留原包装单位，不做折算。
 */
object Normalize {

    private val DATE_MATCH = Regex("""(\d{4})\s*[-/年.]\s*(\d{1,2})\s*[-/月.]\s*(\d{1,2})""")

    /** 紧凑格式日期：yyyyMMdd，8 位连续数字。 */
    private val COMPACT_DATE = Regex("""(\d{4})(\d{2})(\d{2})""")


    /** 按公历校验年月日（含大小月 / 闰年），避免 2 月 31 日、9 月 31 日等伪日期。 */
    private fun isRealDate(year: Int, month: Int, day: Int): Boolean {
        if (year !in 1900..2100 || month !in 1..12 || day !in 1..31) return false
        val cal = Calendar.getInstance()
        cal.clear()
        cal.set(year, month - 1, 1)
        return day <= cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    /** 解析 8 位紧凑日期；月日不合法返回 null。 */
    private fun parseCompact(text: String): Triple<Int, Int, Int>? {
        val m = COMPACT_DATE.find(text) ?: return null
        // 仅当整段（或紧邻边界）为 8 位数字时才按紧凑日期，避免从批号长串里误截。
        if (m.range.first != 0 || m.range.last != text.length - 1) return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val month = m.groupValues[2].toIntOrNull() ?: return null
        val day = m.groupValues[3].toIntOrNull() ?: return null
        if (!isRealDate(y, month, day)) return null
        return Triple(y, month, day)
    }

    /** 把各种日期写法规范为 yyyy-MM-dd；识别不出则返回原串。 */
    fun date(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        val m = DATE_MATCH.find(text)
        if (m != null) {
            val year = m.groupValues[1].toIntOrNull() ?: return text
            val month = m.groupValues[2].toIntOrNull() ?: return text
            val day = m.groupValues[3].toIntOrNull() ?: return text
            if (!isRealDate(year, month, day)) return text
            return String.format(Locale.getDefault(), "%04d-%02d-%02d", year, month, day)
        }
        parseCompact(text)?.let { (year, month, day) ->
            if (year in 1900..2100) {
                return String.format(Locale.getDefault(), "%04d-%02d-%02d", year, month, day)
            }
        }
        return text
    }

    /** 校验日期是否规范：年 1900–2100、月 1–12、日 1–31；不规范（如日=91）返回 false。 */
    fun isValidDate(raw: String?): Boolean {
        val text = raw?.trim().orEmpty()
        val m = DATE_MATCH.find(text)
        if (m != null) {
            val year = m.groupValues[1].toIntOrNull() ?: return false
            val month = m.groupValues[2].toIntOrNull() ?: return false
            val day = m.groupValues[3].toIntOrNull() ?: return false
            return isRealDate(year, month, day)
        }
        val compact = parseCompact(text) ?: return false
        return compact.first in 1900..2100
    }

    /**
     * 失效日期年份窗口：必须落在当前年 ~ 当前年 +5 年内（如 2026 年允许到 2031）。
     * 超出窗口（OCR 误识成 2032 等）视为无效，清空交人工填写。
     */
    fun isValidExpiryDate(raw: String?): Boolean {
        val text = raw?.trim().orEmpty()
        val m = DATE_MATCH.find(text)
        val (year, month, day) = if (m != null) {
            Triple(
                m.groupValues[1].toIntOrNull() ?: return false,
                m.groupValues[2].toIntOrNull() ?: return false,
                m.groupValues[3].toIntOrNull() ?: return false,
            )
        } else {
            parseCompact(text) ?: return false
        }
        if (!isRealDate(year, month, day)) return false
        val nowYear = Calendar.getInstance().get(Calendar.YEAR)
        return year in nowYear..(nowYear + 5)
    }

    /** 由年份 + 两个残片（如被框拆开的 "2026-09-" 与 "22"）补全日期；无法补全时回退 [date]。 */
    fun dateFromParts(head: String?, tail: String?): String {
        val headText = head?.trim().orEmpty()
        val tailText = tail?.trim().orEmpty()
        val m = Regex("""(\d{4})\s*[-/年.]\s*(\d{1,2})\s*[-/月.]?\s*(\d{1,2})?""").find(headText)
        if (m != null) {
            val year = m.groupValues[1]
            val month = m.groupValues[2]
            val day = m.groupValues[3].ifBlank { tailText.takeLast(2) }
            if (day.length == 2) return "$year-${month.padStart(2, '0')}-$day"
        }
        return date(headText.ifBlank { tailText })
    }

    /** 单位换算结果。 */
    data class UnitResult(
        val unit: String,
        val qty: String,
        val price: String,
        val amount: String,
    )

    /** 判定是否中药饮片（属性 / 规格 / 品名区出现饮片关键词）。 */
    fun isHerb(vararg texts: String?): Boolean {
        val joined = texts.joinToString(" ").lowercase(Locale.getDefault())
        return joined.contains("饮片") || joined.contains("中药")
    }

    /** 单价口径推断结果：AUTO 按单位列推断；KG 原单价即元/kg；BAG 原单价为元/袋。 */
    enum class PriceKind { AUTO, KG, BAG }

    /**
     * 归一数量 / 单位 / 单价 / 金额。
     *
     * @param unitRaw 票据原始单位 token
     * @param qtyRaw 数量
     * @param priceRaw 单价
     * @param amountRaw 金额
     * @param specRaw 规格 / 装量（用于解析每袋克重）
     * @param herb 是否饮片；成药保留原单位
     * @param priceKind 单据单价口径；金额勾稽优先，仅影响金额缺失时的兜底单价换算
     */
    fun unit(
        unitRaw: String?,
        qtyRaw: String?,
        priceRaw: String?,
        amountRaw: String?,
        specRaw: String?,
        herb: Boolean,
        priceKind: PriceKind = PriceKind.AUTO,
    ): UnitResult {
        val unit = unitRaw?.trim().orEmpty()
        val qty = qtyRaw?.trim().orEmpty().toDoubleOrNull()
        val price = priceRaw?.trim().orEmpty().toDoubleOrNull()
        val amount = amountRaw?.trim().orEmpty().toDoubleOrNull()
        val spec = specRaw?.trim().orEmpty()

        if (!herb) {
            // 成药：保留原包装单位；数量 / 单价 / 金额按勾稽关系交叉校正。
            val (q, p, a) = reconcile(qty, price, amount, herb = false)
            return UnitResult(unit.ifBlank { "无" }, formatNum(q), formatNum(p), formatNum(a))
        }

        val perPackageGrams = parsePackageGrams(spec)
        val qtyD = qty ?: 0.0
        val priceD = price ?: 0.0
        val amountD = amount ?: 0.0

        // 能否按原始单位 / 规格装量折成 kg：单位已是 kg/g/斤，或袋包盒解析出每包装量。
        val convertToKg = when {
            unit.equals("kg", true) || unit in listOf("公斤", "千克") -> true
            unit in listOf("g", "克") -> true
            unit == "斤" -> true
            unit in listOf("袋", "包", "盒") && perPackageGrams != null -> true
            unit.isEmpty() && spec.contains("kg", true) -> true
            else -> false
        }

        // 装量 / 单位不足以折 kg：保留原包装口径，用勾稽关系反推兜底数量 / 单价，不留空。
        if (!convertToKg) {
            val (q, p, a) = reconcile(qtyD, priceD, amountD, herb = true)
            return UnitResult(unit.ifBlank { "无" }, formatNum(q), formatNum(p), formatNum(a))
        }

        // 已经是 kg 口径，直接保留。
        val kgQty = when {
            unit.equals("kg", true) || unit in listOf("公斤", "千克") -> qtyD
            unit in listOf("g", "克") -> qtyD / 1000.0
            unit == "斤" -> qtyD * 0.5
            unit in listOf("袋", "包", "盒") -> qtyD * perPackageGrams!! / 1000.0
            // 单位缺失但规格含 kg（如「统0.5kg」+ 数量 0.5 + 金额 90）：数量本身已是 kg，不再乘装量。
            else -> qtyD
        }

        // kg 单价：优先金额回算（元/kg，不受原单价元/袋或元/kg 口径影响）；
        // 金额缺失时按单位列 + 单据口径推断原单价：g ×1000、斤 ×2；袋/包/盒按每袋装量折元/kg，
        // 单据口径为元/kg 时不除装量；单位与规格都看不出装量线索时，原单价按元/kg 兜底保留。
        val kgPrice = when {
            amountD > 0 && kgQty > 0 -> amountD / kgQty
            unit in listOf("g", "克") && priceD > 0 -> priceD * 1000.0
            unit == "斤" && priceD > 0 -> priceD * 2.0
            unit in listOf("袋", "包", "盒") && priceD > 0 && perPackageGrams != null ->
                if (priceKind == PriceKind.KG) priceD else priceD * 1000.0 / perPackageGrams
            else -> priceD
        }

        // 数量缺失时按 金额÷单价 反推；反推 kg 量须为 0.5 整数倍，否则留空避免非倍数误入。
        val kgQtyFinal = when {
            kgQty > 0 -> kgQty
            amountD > 0 && kgPrice > 0 && plausibleQty(amountD / kgPrice, true) -> amountD / kgPrice
            else -> kgQty
        }

        return UnitResult(
            unit = "kg",
            qty = formatNum(kgQtyFinal),
            price = formatNum(kgPrice),
            amount = formatNum(amountD),
        )
    }

    /** 解析规格 / 装量中的每包装量克重，如 0.5kg/袋 → 500；500g → 500；1斤 → 500。 */
    fun perPackageGrams(specRaw: String?): Double? = parsePackageGrams(specRaw)

    private fun parsePackageGrams(spec: String?): Double? {
        val m = Regex("""(\d+(?:\.\d+)?)\s*(kg|公斤|g|克|斤)""", RegexOption.IGNORE_CASE).find(cleanSpec(spec))
            ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        return when (m.groupValues[2].lowercase(Locale.getDefault())) {
            "kg", "公斤" -> value * 1000.0
            "斤" -> value * 500.0
            else -> value
        }
    }

    /** 判定反推数量的形态是否合规：饮片为 0.5 整数倍，成药为整数；超百 / 非正不采信。 */
    private fun plausibleQty(q: Double, herb: Boolean): Boolean {
        if (q <= 0 || q > 100.0) return false
        return if (herb) abs(q * 2 - (q * 2).roundToInt()) <= 0.01
        else abs(q - q.roundToInt()) <= 0.01
    }

    /**
     * 数量 / 单价 / 金额勾稽校正：金额 = 单价 × 数量。
     *  - 金额、数量在而单价缺失或与勾稽偏差过大（OCR 残缺 / 误识）→ 用 金额÷数量 反推单价；
     *  - 金额、单价在而数量缺失 → 用 金额÷单价 反推数量；反推数量形态不合规时留空，避免非倍数误入。
     */
    fun reconcile(qty: Double?, price: Double?, amount: Double?, herb: Boolean): Triple<Double, Double, Double> {
        var q = qty ?: 0.0
        var p = price ?: 0.0
        val a = amount ?: 0.0
        if (a > 0 && q > 0) {
            val implied = a / q
            val tolerance = maxOf(0.02, a * 0.02)
            if (p <= 0 || kotlin.math.abs(p * q - a) > tolerance) p = implied
        }
        if (a > 0 && p > 0 && q <= 0) {
            val implied = a / p
            if (plausibleQty(implied, herb)) q = implied
        }
        return Triple(q, p, a)
    }

    fun formatNum(value: Double): String = when {
        value.isNaN() || value == 0.0 -> ""
        value == value.toLong().toDouble() -> value.toLong().toString()
        else -> String.format(Locale.getDefault(), "%.2f", value).trimEnd('0').trimEnd('.')
    }

    /** 清洗规格：去掉括号及之后的残片、尾部多余的分隔符与空白。 */
    fun cleanSpec(raw: String?): String {
        val s = raw?.trim().orEmpty()
            // OCR 常把规格小数里的 5 读成 S、kg 读成 kR（0.Skg / 0.5kR），先拉回再清洗。
            .replace(Regex("""\.\s*[Ss](?=\s*(?:kg|k[rRgG]|g|克|斤))"""), ".5")
            .replace(Regex("""(?<![0-9A-Za-z])[Oo](?=[.,]\d)"""), "0")
            .replace(Regex("""(\d)\s*[kK]\s*[rR](?![A-Za-z])"""), "$1kg")
            .replace(Regex("[（(].*$"), "")
            .replace(Regex("""(?i)(kg|g)\s*\d{1,2}${'$'}"""), "${'$'}1")
            .trimEnd(' ', '/', '、', '，', ',')
        return s
    }

    private val SPEC_GRAM_REGEX =
        Regex("""(\d+(?:\.\d+)?)\s*(kg|公斤|千克|g|克|斤)""", RegexOption.IGNORE_CASE)

    /**
     * 饮片规格装量统一折算为 kg 文本：150克/盒 → 0.15kg/盒；500克/袋 → 0.5kg/袋；已是 kg 保留。
     * 成药不换算，保留原包装规格。
     */
    fun specToKg(raw: String?, herb: Boolean): String {
        val s = cleanSpec(raw)
        if (!herb || s.isBlank()) return s
        val m = SPEC_GRAM_REGEX.find(s) ?: return s
        val value = m.groupValues[1].toDoubleOrNull() ?: return s
        val unit = m.groupValues[2].lowercase(Locale.getDefault())
        val kg = when (unit) {
            "kg", "公斤", "千克" -> value
            "斤" -> value * 0.5
            else -> value / 1000.0
        }
        return s.replace(m.value, "${formatNum(kg)}kg")
    }

    /** 解析数值；空 / “无” / 非数字返回 null。 */
    fun parseNum(raw: String?): Double? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t == "无") return null
        t.toDoubleOrNull()?.let { return it }
        // 兼容残留单位 / 分隔符（如 “2袋”“15.00 元/kg”）：提取首个数值片段。
        val m = Regex("-?\\d+(?:\\.\\d+)?").find(t)
        return m?.value?.toDoubleOrNull()
    }

    /** 两个日期之间相差的整月数；任一日期无法解析返回 null。 */
    fun monthBetween(fromRaw: String?, toRaw: String?): Int? {
        val f = date(fromRaw)
        val t = date(toRaw)
        val fp = f.split("-")
        val tp = t.split("-")
        if (fp.size != 3 || tp.size != 3) return null
        val fy = fp[0].toIntOrNull() ?: return null
        val fm = fp[1].toIntOrNull() ?: return null
        val ty = tp[0].toIntOrNull() ?: return null
        val tm = tp[1].toIntOrNull() ?: return null
        val months = (ty - fy) * 12 + (tm - fm)
        return if (months >= 0) months else null
    }

    /** 解析数值；失败返回 null。 */
    fun number(raw: String?): Double? = raw?.trim()?.toDoubleOrNull()

    /**
     * 以生产日期为基准累加保质期月数，返回 yyyy-MM-dd；日期无法解析时返回原串。
     * 月末日期按月进位后自动取该月最后一天（Calendar 语义）。
     */
    fun addMonths(dateRaw: String?, months: Int): String {
        val text = dateRaw?.trim().orEmpty()
        val m = DATE_MATCH.find(text) ?: return text
        val year = m.groupValues[1].toIntOrNull() ?: return text
        val month = m.groupValues[2].toIntOrNull() ?: return text
        val day = m.groupValues[3].toIntOrNull() ?: return text
        if (month !in 1..12 || day !in 1..31) return text
        val cal = Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day)
            add(Calendar.MONTH, months)
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(cal.time)
    }

    /** 把日期序列号（Excel）或文本统一为 yyyy-MM-dd；本应用落库即文本，序列号兜底解析。 */
    fun excelDate(raw: String?): String {
        val text = raw?.trim().orEmpty()
        val asDouble = text.toDoubleOrNull()
        if (asDouble != null && asDouble > 20000) {
            val days = asDouble.toLong()
            val cal = Calendar.getInstance().apply {
                set(1899, Calendar.DECEMBER, 30)
                add(Calendar.DAY_OF_YEAR, days.toInt())
            }
            return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(cal.time)
        }
        return date(text)
    }

    private fun Matcher.safeGroup(i: Int): String = group(i) ?: ""
}

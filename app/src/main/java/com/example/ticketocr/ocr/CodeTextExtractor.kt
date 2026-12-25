package com.example.ticketocr.ocr

/**
 * 追溯码 OCR 兜底抽码：条码解码失败（或出码不可靠）时，从 OCR 识别出的版面文字里还原追溯码。
 *
 * 药品追溯码为 20 位纯数字；药盒上通常分两段印刷（药品标识码 + 序列号），OCR 会得到
 * 两个数字串，按出现顺序拼接后恰为 20 位。支持四种命中方式：
 *  1. 单段本身就是 20 位；
 *  2. 同一行内相隔 1–2 段的两段拼接恰好 20 位（中间夹了「序列号：」之类的标签词）；
 *  3. 相邻两行各取一段拼接恰好 20 位（两段被 OCR 拆到不同行 / 词元）；
 *  4. 一行被空格切成 3–5 位的小段（药盒上分段排印），整行数字拼起来恰好 20 位。
 * 长度不等于 20 的一律丢弃，避免把日期、电话、数量金额等无关数字误当成追溯码。
 */
object CodeTextExtractor {

    private const val CODE_LENGTH = 20
    private val DIGIT_GROUP = Regex("""\d+""")

    /** 从 OCR 页面结果中抽取 20 位追溯码候选，按出现顺序去重。 */
    fun extract(page: OcrPage?): List<String> = extract(page?.lines.orEmpty().map { it.text })

    /** 从整段 OCR 文本中抽取 20 位追溯码候选（按换行拆行）。 */
    fun extract(text: String?): List<String> =
        extract(if (text.isNullOrBlank()) emptyList() else text.split('\n'))

    private fun extract(lines: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        val perLine = lines.map { line -> DIGIT_GROUP.findAll(line).map { it.value }.toList() }
        val flat = perLine.flatten()

        // 1) 单段 20 位。
        flat.filter { it.length == CODE_LENGTH }.forEach { out += it }

        perLine.forEach { groups ->
            // 4) 整行数字段拼起来正好 20 位（分段排印 / 空格切开）。
            if (groups.size > 1) {
                val joined = groups.joinToString("")
                if (joined.length == CODE_LENGTH) out += joined
            }
            // 2) 同一行内相隔 1–2 段的两段拼接。
            for (i in groups.indices) {
                for (gap in 1..2) {
                    val j = i + gap
                    if (j >= groups.size) break
                    val pair = groups[i] + groups[j]
                    if (pair.length == CODE_LENGTH) out += pair
                }
            }
        }

        // 3) 相邻两行各取一段（只取每行前两段，避免把数量 / 金额拼进来）。
        for (i in 0 until perLine.size - 1) {
            for (x in perLine[i].take(2)) {
                for (y in perLine[i + 1].take(2)) {
                    val pair = x + y
                    if (pair.length == CODE_LENGTH) out += pair
                }
            }
        }

        return out.toList()
    }
}

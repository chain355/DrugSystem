package com.example.ticketocr.ocr

import android.content.Context
import com.example.ticketocr.util.OcrDebugLog
import java.io.File
import kotlin.math.abs

/**
 * 内置药品名字典：对 OCR 抽出的品名做标准化匹配。
 *
 * 数据来自 `assets/drugs.txt`（由原始清单清洗：去除 emoji、星号标记、类别括号与拼音首字母缩写），
 * 每行格式：`药品名<TAB>类别（饮片/成药）`，`#` 开头为注释；用户在结果页新增的药名追加写入
 * 私有目录 `user_drugs.txt`，下次启动自动合并。
 *
 * 匹配遵循「高置信才改」原则：精确 / 互为子串 / 高相似度才返回库内标准名，
 * 未命中返回 null，调用方保留 OCR 原文，避免把残片强行改成药名。
 */
object DrugDictionary {

    private const val ASSET_FILE = "drugs.txt"
    private const val USER_FILE = "user_drugs.txt"

    /** 综合置信达到该阈值才视为模糊命中。 */
    private const val SIMILARITY_THRESHOLD = 0.70

    /** 常见 OCR 形近 / 音近误识字：误识字 → 正字（药名与厂家高频混淆对）。 */
    private val CONFUSION_CHAR = mapOf(
        // 原有
        "苓" to "芩", "月" to "丹", "穹" to "芎", "茶" to "苓",
        // 草本 / 品名形近
        "菏" to "蒲", "瘤" to "蒲", "藩" to "蒲", "颖" to "颗", "题" to "颗",
        "烈" to "孢", "节" to "苄", "货" to "黄", "胶" to "囊",
        "廣" to "康", "百" to "冒", "刷" to "颗", "拉" to "粒",
        "陈" to "阵", "皮" to "疲", "仁" to "人", "草" to "早",
        "花" to "华", "叶" to "业", "根" to "跟", "术" to "木",
        "胆" to "旦", "麻" to "床", "络" to "洛", "通" to "同",
        "白" to "自", "甘" to "苷", "钙" to "丐", "锌" to "辛",
        "霉" to "每", "素" to "索", "醚" to "迷", "唑" to "坐",
        "酮" to "同", "酯" to "旨", "胺" to "安", "丸" to "九",
        "粒" to "位", "片" to "千", "板" to "版", "袋" to "接",
        "药" to "约", "产" to "严", "有" to "右", "份" to "分",
        "限" to "跟", "股" to "肢", "公" to "分",
    )

    /** 药品名尾部剂型 / 包装词，模糊比对前剥离，避免剂型字拉低核心名相似度。长词在前。 */
    private val DOSAGE_SUFFIX = listOf(
        "注射液", "口服液", "滴眼液", "滴鼻液", "喷雾剂", "气雾剂", "发用洗剂",
        "消毒液", "溶液",
        "软膏", "乳膏", "凝胶", "颗粒剂", "胶囊剂", "片剂", "颗粒", "胶囊",
        "合剂", "冲剂", "糖浆", "洗剂", "栓剂", "贴膏", "丸剂",
        "丸", "片", "粒", "膏", "散", "栓", "贴", "袋",
    )

    /** 剂型 / 包装单字尾，用于同核心名不同剂型候选间的一致性优先。 */
    private val DOSAGE_TAIL_CHARS = setOf(
        '片', '粒', '丸', '囊', '膏', '散', '栓', '贴', '袋', '浆', '液',
    )

    @Volatile
    private var loaded = false

    private var userFile: File? = null

    private val names = mutableListOf<String>()
    private val herbNames = mutableSetOf<String>()

    /** 与 [names] 并行的归一化名缓存；search / 匹配复用，避免每次全表逐字 normalize。 */
    private val normNames = mutableListOf<String>()

    /** 归一化名 → 是否饮片，O(1) 查表；避免 isHerb 每次全表遍历 + 逐字归一化造成列表滑动卡顿。 */
    private val herbLookup = mutableMapOf<String, Boolean>()

    /** 归一名称 -> 拼音首字母缩写（内置清单提供；新增条目由离线拼音工具补算）。 */
    private val abbrevMap = mutableMapOf<String, String>()

    /** 归一名称 -> 是否常用药（原始清单带“*”前缀者为常用药），供库存管理分类使用。 */
    private val commonLookup = mutableMapOf<String, Boolean>()

    /** 正式名归一值 -> 别名原文集合；别称随字典条目持久化。 */
    private val aliasByName = mutableMapOf<String, MutableSet<String>>()

    /** 别名归一值 -> 正式名；搜索 / OCR 匹配直接命中正式名。 */
    private val officialByAlias = mutableMapOf<String, String>()

    /** 用户显式设置过别称的正式名（含清空），用于阻止示例别称在重启后回填。 */
    private val aliasOverridden = mutableSetOf<String>()

    /** 正式名归一值 -> 用户配置的备货预警值；未配置的条目不在表内，按 herb/common 规则兜底。 */
    private val thresholdLookup = mutableMapOf<String, Double>()

    /** 内置示例别称；正式名存在于字典时才注册。 */
    private val DEFAULT_ALIASES = listOf(
        // 只把字典里实际存在的名称作为正式名，别名搜到后回正式名。
        "氨加黄敏胶囊" to "氨咖黄敏胶囊",
        "亚麻子" to "胡麻仁",
    )

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        userFile = File(context.filesDir, USER_FILE)
        runCatching {
            context.assets.open(ASSET_FILE).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { addEntry(it.trim()) }
            }
            userFile?.takeIf { it.exists() }?.bufferedReader(Charsets.UTF_8)?.useLines { lines ->
                lines.forEach { addEntry(it.trim()) }
            }
            DictionaryStore.load(context)
            applyOverrides()
            // 示例别称仅在正式名存在且用户未自定义别称时补入，避免覆盖用户设置。
            DEFAULT_ALIASES.forEach { (official, alias) ->
                val key = normalize(official)
                if (key !in aliasOverridden &&
                    names.any { normalize(it) == key } && aliasByName[key].isNullOrEmpty()
                ) {
                    registerAliases(official, alias)
                }
            }
        }
        loaded = true
    }

    /** 条目快照：字典管理页展示用。 */
    data class Entry(
        val name: String,
        val herb: Boolean,
        val common: Boolean,
        val alias: String = "",
        /** 用户配置的备货预警值；null 表示未配置，按 herb/common 规则兜底。 */
        val threshold: Double? = null,
    )

    /** 界面上按药名过滤：全名包含、别名包含或拼音首字母缩写包含。 */
    fun matches(name: String, query: String): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return true
        val n = normalize(name)
        if (n.contains(q)) return true
        if (aliasesOf(name).any { normalize(it).contains(q) }) return true
        if (q.any { it.isLetter() } && q.all { it.isLetterOrDigit() }) {
            if (abbrevOf(name).contains(q, ignoreCase = true)) return true
            if (PinyinInitials.abbrev(name).contains(q, ignoreCase = true)) return true
        }
        return false
    }

    fun aliasesOf(name: String): List<String> =
        aliasByName[normalize(name)]?.toList().orEmpty()

    fun entries(): List<Entry> =
        names.map {
            val key = normalize(it)
            Entry(
                it,
                herbLookup[key] == true,
                commonLookup[key] == true,
                aliasByName[key]?.joinToString("，").orEmpty(),
                thresholdLookup[key],
            )
        }.sortedBy { it.name }

    /** 把字典自定义层（删除 / 改名 / 常用属性）覆盖到内存表上。 */
    private fun applyOverrides() {
        DictionaryStore.deletedDrugNames().forEach { removed ->
            val idx = names.indexOfFirst { normalize(it) == normalize(removed) }
            if (idx >= 0) {
                val gone = names.removeAt(idx)
                normNames.removeAt(idx)
                herbNames.remove(gone)
                clearAliases(gone)
            }
        }
        DictionaryStore.drugOverrides().forEach { d ->
            val idx = names.indexOfFirst { normalize(it) == normalize(d.name) }
            if (idx >= 0) {
                val gone = names.removeAt(idx)
                normNames.removeAt(idx)
                clearAliases(gone)
            }
            names.add(d.name)
            normNames.add(normalize(d.name))
            herbLookup[normalize(d.name)] = d.herb
            commonLookup[normalize(d.name)] = d.common
            if (d.threshold != null) thresholdLookup[normalize(d.name)] = d.threshold
            if (d.herb) herbNames.add(d.name)
            abbrevMap[normalize(d.name)] = PinyinInitials.abbrev(d.name)
            if (d.hasAlias) aliasOverridden.add(normalize(d.name))
            registerAliases(d.name, d.alias)
        }
    }

    /** 编辑字典条目：改名并同步常用属性；[row]/[col] 仅饮片有效，0 表示未设置；[threshold] 为 null 表示按默认规则。 */
    @Synchronized
    fun update(
        oldName: String,
        newName: String,
        herb: Boolean,
        common: Boolean,
        row: Int = 0,
        col: Int = 0,
        alias: String = "",
        threshold: Double? = null,
    ): Boolean {
        val newTrim = newName.trim()
        if (newTrim.isEmpty()) return false
        val idx = names.indexOfFirst { normalize(it) == normalize(oldName) }
        if (idx < 0) return false
        names.removeAt(idx)
        normNames.removeAt(idx)
        clearAliases(oldName)
        thresholdLookup.remove(normalize(oldName))
        val duplicate = names.indexOfFirst { normalize(it) == normalize(newTrim) }
        if (duplicate >= 0) {
            val gone = names.removeAt(duplicate)
            normNames.removeAt(duplicate)
            clearAliases(gone)
            thresholdLookup.remove(normalize(gone))
        }
        names.add(newTrim)
        normNames.add(normalize(newTrim))
        herbLookup[normalize(newTrim)] = herb
        commonLookup[normalize(newTrim)] = common
        if (threshold != null) thresholdLookup[normalize(newTrim)] = threshold
        if (herb) herbNames.add(newTrim) else herbNames.remove(newTrim)
        abbrevMap[normalize(newTrim)] = PinyinInitials.abbrev(newTrim)
        aliasOverridden.add(normalize(newTrim))
        registerAliases(newTrim, alias)
        DictionaryStore.saveDrug(oldName, newTrim, herb, common, row, col, alias, threshold)
        return true
    }

    @Synchronized
    fun delete(name: String): Boolean {
        val idx = names.indexOfFirst { normalize(it) == normalize(name) }
        if (idx < 0) return false
        val gone = names.removeAt(idx)
        normNames.removeAt(idx)
        clearAliases(gone)
        DictionaryStore.deleteDrug(name)
        return true
    }

    /** 饮片药柜位置文案（如「3行2列」）；非饮片或无位置返回 null。 */
    fun locationOf(name: String): String? =
        if (!isHerb(name)) null else DictionaryStore.locationOf(name)

    /** 是否为中药饮片（按库内类别；库外名称返回 false）。 */
    fun isHerb(name: String): Boolean {
        val q = normalize(name)
        return herbLookup[q] == true
    }

    /** 是否常用药（原始清单带“*”前缀）；库外名称返回 false。 */
    /** 药品名对应的拼音首字母缩写（内置清单优先，缺失时现算）。 */
    fun abbrevOf(name: String): String =
        abbrevMap[normalize(name)] ?: com.example.ticketocr.ocr.PinyinInitials.abbrev(name)

    fun isCommon(name: String): Boolean {
        val q = normalize(name)
        return commonLookup[q] == true
    }

    /** 用户配置的备货预警值；未配置返回 null。 */
    fun configuredThreshold(name: String): Double? = thresholdLookup[normalize(name)]

    /** 备货预警值兜底规则：常用中药 1 / 普通中药 0.5 / 常用西药 10 / 普通西药 5（单位按 herb 分别为 kg / 盒）。 */
    fun defaultThreshold(herb: Boolean, common: Boolean): Double = when {
        herb && common -> 1.0
        herb -> 0.5
        common -> 10.0
        else -> 5.0
    }

    /** 实际预警值：配置值优先，未配置回退到 herb/common 规则；库外名称按 herb=false/common=false 兜底。 */
    fun thresholdOf(name: String): Double =
        configuredThreshold(name) ?: defaultThreshold(isHerb(name), isCommon(name))

    /**
     * 把 OCR 品名匹配为库内标准药品名。
     * @return 命中的标准名；未命中返回 null。
     */
    fun match(raw: String): String? = matchDetail(raw)?.standard

    /**
     * 带明细的匹配：区分精确 / 子串命中与形近 / 音近模糊替换，供结果页展示撤销提示。
     * 未命中返回 null。
     */
    fun matchDetail(raw: String): FuzzyMatch? {
        val q = stripLeadingCode(normalize(raw))
        if (q.length < 2) return null
        val rawTrim = raw.trim()

        // 1. 精确匹配（归一化后相等）；别名直接回正式名。
        names.firstOrNull { normalize(it) == q }?.let {
            return FuzzyMatch(it, rawTrim, 1.0, exact = true)
        }
        officialByAlias[q]?.let {
            return FuzzyMatch(it, rawTrim, 1.0, exact = true)
        }

        // 2. 互为子串，且长度差不超过 2；多条时取长度最接近者。
        val contain = names.filter { n ->
            val nn = normalize(n)
            (nn.contains(q) || q.contains(nn)) && abs(nn.length - q.length) <= 2
        }
        if (contain.isNotEmpty()) {
            val std = contain.minByOrNull { abs(normalize(it).length - q.length) }!!
            return FuzzyMatch(std, rawTrim, 0.9, exact = true)
        }

        // 3. 形近 / 音近纠正：剥离剂型后缀后按核心名比对；混淆对命中放宽距离与阈值。
        val qc = stripDosage(q)
        val maxDist = when (qc.length) {
            2, 3 -> 1
            else -> 2
        }
        val candidates = mutableListOf<Candidate>()
        val nearAll = mutableListOf<Candidate>()
        names.forEach { n ->
            val nn = normalize(n)
            val nc = stripDosage(nn)
            if (!FuzzyScore.lengthGapOk(qc, nc)) return@forEach
            val confused = confusionHit(qc, nc)
            val d = FuzzyScore.levenshtein(qc, nc)
            val ratio = FuzzyScore.combined(nc, qc)
            val headMatch = qc.firstOrNull() == nc.firstOrNull()
            val lengthGap = abs(nn.length - q.length)
            val suffixMatch = dosageTailMatch(q, nn)
            nearAll.add(Candidate(n, d, confused, headMatch, ratio, lengthGap, suffixMatch))
            val distLimit = if (confused) maxDist + 1 else maxDist
            if (d > distLimit) return@forEach
            val threshold = if (confused) SIMILARITY_THRESHOLD - 0.15 else SIMILARITY_THRESHOLD
            if (qc.length >= 4 && ratio < threshold) return@forEach
            // 剥离剂型后核心名相同的多个剂型候选，优先剂型尾字一致、原始名长度更接近原文者。
            candidates.add(Candidate(n, d, confused, headMatch, ratio, lengthGap, suffixMatch))
        }
        candidates.sortWith(
            compareBy(
                { it.d },
                { !it.confused },
                { !it.headMatch },
                { !it.suffixMatch },
                { it.lengthGap },
                { -it.ratio },
            )
        )
        val best = candidates.firstOrNull()
        if (best == null) {
            // 诊断：模糊段无候选时记录词典规模与距离最近的前几个候选打分，便于定位真实门槛卡点。
            if (qc.length >= 3) {
                val top = nearAll.sortedWith(
                    compareBy({ it.d }, { -it.ratio })
                ).take(3).joinToString("; ") { c ->
                    "${c.name} d=${c.d} ratio=${"%.2f".format(c.ratio)} conf=${c.confused} gap=${c.lengthGap}"
                }
                OcrDebugLog.d("dict", "未命中 raw=\"$rawTrim\" names=${names.size} top=[$top]")
            }
            return null
        }
        return FuzzyMatch(best.name, rawTrim, best.ratio.coerceIn(0.0, 1.0), exact = false)
    }

    private data class Candidate(
        val name: String,
        val d: Int,
        val confused: Boolean,
        val headMatch: Boolean,
        val ratio: Double,
        val lengthGap: Int,
        val suffixMatch: Boolean,
    )

    /** 剂型尾字一致：两侧核心名末字同为常见剂型 / 包装字（片 / 粒 / 丸 / 囊…）。 */
    private fun dosageTailMatch(a: String, b: String): Boolean {
        val ta = a.lastOrNull() ?: return false
        val tb = b.lastOrNull() ?: return false
        return ta == tb && ta in DOSAGE_TAIL_CHARS
    }

    /**
     * 剥离开头混入的货号 / 行号数字段。
     * 仅当开头为纯数字（可含内部小数点）、其后紧跟中文 / 字母（而非 '%' 或数字）时剥除；
     * 保留 75%、0.9% 这类浓度数字开头的药名。
     */
    private fun stripLeadingCode(input: String): String {
        if (input.isEmpty()) return input
        val m = Regex("^[0-9]+(?:[.,][0-9]+)?").find(input) ?: return input
        val next = input.getOrElse(m.range.last + 1) { return input }
        if (next == '%' || next.isDigit() || next == '.') return input
        var end = m.range.last + 1
        while (end < input.length && input[end] in " .-/\\") end++
        return input.substring(end).ifBlank { input }
    }

    /** 剥离尾部剂型 / 包装词，保留至少 2 字核心名；剥空则返回原文。 */
    private fun stripDosage(name: String): String {
        var cur = name
        while (cur.length > 2) {
            val hit = DOSAGE_SUFFIX.firstOrNull { cur.endsWith(it) } ?: break
            cur = cur.removeSuffix(hit)
        }
        return cur.ifBlank { name }
    }

    /**
     * 按输入片段检索候选药品名：互为子串即命中，优先前缀 / 长度更接近者，最多返回 [limit] 条。
     */
    fun search(query: String, limit: Int = 6): List<String> {
        val q = normalize(query)
        if (q.length < 1) return emptyList()
        // 纯字母 / 数字输入按拼音首字母缩写命中；否则按名称子串命中。
        val abbrevQuery = q.any { it.isLetter() } && q.all { it.isLetterOrDigit() }
        return names.indices.asSequence()
            .map { normNames[it] to names[it] }
            .filter { (nn, _) ->
                nn.contains(q) || q.contains(nn) ||
                    aliasByName[nn].orEmpty().any { alias -> normalize(alias).contains(q) || q.contains(normalize(alias)) } ||
                    (abbrevQuery && abbrevMap[nn]?.startsWith(q) == true)
            }
            .sortedWith(compareByDescending<Pair<String, String>> { it.first.startsWith(q) }
                .thenBy { abs(it.first.length - q.length) })
            .take(limit)
            .map { it.second }
            .toList()
    }

    /**
     * 新增一个药名到用户字典：内存去重后追加写入私有目录文件。
     * @return true 表示写入成功；false 表示为空 / 已存在。
     */
    @Synchronized
    fun add(name: String, herb: Boolean = false, common: Boolean = false): Boolean {
        val entry = name.trim()
        if (entry.isEmpty() || names.any { normalize(it) == normalize(entry) }) return false
        names.add(entry)
        normNames.add(normalize(entry))
        herbLookup[normalize(entry)] = herb
        commonLookup[normalize(entry)] = common
        if (herb) herbNames.add(entry)
        val abbr = PinyinInitials.abbrev(entry)
        abbrevMap[normalize(entry)] = abbr
        runCatching {
            userFile?.appendText(
                entry + "\t" + (if (herb) "饮片" else "成药") + "\t" + abbr + "\t" +
                    (if (common) "1" else "0") + "\n",
                Charsets.UTF_8,
            )
        }
        return true
    }

    private fun addEntry(line: String) {
        if (line.isEmpty() || line.startsWith("#")) return
        val parts = line.split('\t')
        val name = parts.firstOrNull()?.trim().orEmpty()
        if (name.isEmpty()) return
        // 内置字典与用户字典可能同时存在同名条目（例如用户先手动加过某药，
        // 后续版本又把该药补进内置清单）。按归一化名去重，避免字典管理页出现重复项、
        // 删除 / 编辑只命中其中一条。重复时保留先加载的内置条目及其别名。
        val key = normalize(name)
        if (normNames.any { it == key }) return
        names.add(name)
        normNames.add(key)
        val isHerb = parts.getOrElse(1) { "" }.trim() == "饮片"
        if (isHerb) herbNames.add(name)
        herbLookup[normalize(name)] = isHerb
        commonLookup[normalize(name)] = parts.getOrElse(3) { "" }.trim() == "1"
        parts.getOrElse(2) { "" }.trim().lowercase().takeIf { it.isNotEmpty() }
            ?.let { abbrevMap[normalize(name)] = it }
        registerAliases(name, parts.getOrElse(4) { "" }.trim())
    }

    /** 注册别名：先清空正式名旧别名，再按中英文分隔符拆成多项。 */
    private fun registerAliases(official: String, raw: String) {
        val key = normalize(official)
        clearAliases(official)
        raw.split('，', ',', '；', ';', '、', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { alias ->
                val a = normalize(alias)
                if (a.isNotEmpty() && a != key) {
                    aliasByName.getOrPut(key) { linkedSetOf() }.add(alias)
                    officialByAlias[a] = official
                }
            }
    }

    private fun clearAliases(official: String) {
        val key = normalize(official)
        aliasByName.remove(key)?.forEach { officialByAlias.remove(normalize(it)) }
    }

    /** 文本归一：去空白、全角转半角、字母小写，便于比对。 */
    private fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        input.forEach { ch ->
            when {
                ch.isWhitespace() || ch.code in 0x00..0x1F || ch.code in 0x7F..0x9F -> Unit
                ch.code in 0x200B..0x200D || ch.code == 0x2060 || ch.code == 0xFEFF -> Unit
                ch.code in 0xFF01..0xFF5E -> sb.append((ch.code - 0xFEE0).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString().lowercase()
    }

    /** 同位差异位置是否命中形近误识字映射（误识字 → 正字）；不等长按较短长度比对。 */
    private fun confusionHit(q: String, d: String): Boolean {
        val n = minOf(q.length, d.length)
        return (0 until n).any { i ->
            q[i] != d[i] && CONFUSION_CHAR[q[i].toString()] == d[i].toString()
        }
    }
}

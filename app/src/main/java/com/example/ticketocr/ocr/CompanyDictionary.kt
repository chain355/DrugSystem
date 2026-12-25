package com.example.ticketocr.ocr

import android.content.Context
import java.io.File

/**
 * 内置药企名称库：用于把 OCR 识别出的开票 / 生产厂商片段归一为标准企业名。
 *
 * 数据来自 `assets/companies.txt`；用户在结果页手动新增的企业名追加写入
 * 私有目录 `user_companies.txt`，下次启动自动合并。后缀 / 行业词表按库内真实名称归纳：
 *  - 组织形式后缀：有限公司 / 股份有限公司 / 有限责任公司 / 集团 / 分公司 / 厂 / 研究院；
 *  - 行业领域词：药业 / 制药 / 医药 / 饮片 / 中药 / 生物科技 / 医疗器械 / 保健品等。
 *
 * 匹配两级：
 *  1. 完整名包含：OCR 文本中出现库内完整企业名；
 *  2. 字号命中：文本含企业字号（去后缀 / 地名后的核心名），且具备公司 / 厂 / 集团等实体后缀，
 *     用于标题被裁切时尽量还原；纯行业属性行（如“中药饮片”）不参与兜底。
 */
object CompanyDictionary {

    private const val ASSET_FILE = "companies.txt"
    private const val USER_FILE = "user_companies.txt"

    @Volatile
    private var loaded = false

    private var userFile: File? = null

    private val companies = mutableListOf<String>()

    /** 与 [companies] 并行的归一化名缓存；search / 匹配复用，避免每次全表逐字 normalize。 */
    private val normCompanies = mutableListOf<String>()

    /** 归一名称 -> 拼音首字母缩写。 */
    private val abbrevMap = mutableMapOf<String, String>()

    /** 字号（去组织后缀 / 行业词 / 地名后的核心名）-> 标准企业名。 */
    private val brandToCompany = mutableMapOf<String, String>()

    /** 容忍缺字 / 错字的别名（字号前缀、字号+行业词）-> 标准企业名；命中须唯一。 */
    private val aliasToCompany = mutableMapOf<String, String>()

    /** 组织形式后缀（位于名称最尾部）。 */
    private val ORG_SUFFIX = listOf(
        "股份有限公司", "有限责任公司", "集团有限公司", "有限公司", "分公司", "集团", "研究院", "厂", "公司",
    )

    /** 新增企业名时供用户点选的常用后缀（次级列表）；选中后拼接到字号之后。 */
    val SUFFIX_PRESETS = listOf(
        "有限公司", "有限责任公司", "股份有限公司", "集团有限公司",
        "药业有限公司", "制药有限公司", "医药有限公司", "中药饮片厂", "制药厂", "研究院",
    )

    /** 行业领域词（位于字号与组织后缀之间；长词排在前优先剥离）。 */
    private val INDUSTRY_WORDS = listOf(
        "中药饮片", "生物科技", "生物技术", "生物制药", "医药科技", "药业科技", "饮片科技",
        "中药科技", "制药科技", "医疗器械", "医学研究院", "保健品", "药业集团", "医药集团",
        "药业", "制药", "医药", "饮片", "中药", "科技", "生物", "器械", "用品", "保健",
        "药厂", "制药厂", "饮片厂", "实业", "物流", "连锁", "药店", "药房", "药材",
        "医疗", "商贸", "技术", "健康",
    )

    /** 剥离后若仅剩这类通用词，不能作为企业字号。 */
    private val GENERIC_BRANDS = setOf(
        "中药", "饮片", "中药饮片", "药业", "制药", "医药", "科技", "生物", "器械",
        "厂", "集团", "保健", "医疗", "商贸", "技术", "公司", "药店", "研究院",
    )

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        userFile = File(context.filesDir, USER_FILE)
        runCatching {
            context.assets.open(ASSET_FILE).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { addEntryRow(it.trim()) }
            }
            userFile?.takeIf { it.exists() }?.bufferedReader(Charsets.UTF_8)?.useLines { lines ->
                lines.forEach { addEntryRow(it.trim()) }
            }
            DictionaryStore.load(context)
            applyOverrides()
        }
        loaded = true
    }

    /** 企业名快照：字典管理页展示用。 */
    fun entries(): List<String> = companies.sorted()

    /** 企业名拼音首字母缩写：内置清单优先，缺失时现算。 */
    fun abbrevOf(name: String): String =
        abbrevMap[normalize(name)] ?: PinyinInitials.abbrev(name)

    /** 是否已收录（按归一化全名精确判断，不做包含 / 字号模糊匹配）。 */
    fun contains(name: String): Boolean {
        val q = normalize(name)
        return q.isNotEmpty() && normCompanies.any { it == q }
    }

    /** 界面上按企业名过滤：全名包含或拼音首字母缩写包含。 */
    fun matches(name: String, query: String): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return true
        val n = normalize(name)
        if (n.contains(q)) return true
        if (q.any { it.isLetter() } && q.all { it.isLetterOrDigit() }) {
            if (PinyinInitials.abbrev(name).contains(q, ignoreCase = true)) return true
            abbrevMap[n]?.let { if (it.contains(q, ignoreCase = true)) return true }
        }
        return false
    }

    private fun applyOverrides() {
        DictionaryStore.deletedCompanyNames().forEach { removed ->
            val idx = companies.indexOfFirst { normalize(it) == normalize(removed) }
            if (idx >= 0) {
                companies.removeAt(idx)
                normCompanies.removeAt(idx)
            }
        }
        DictionaryStore.companyOverrides().forEach { name ->
            val idx = companies.indexOfFirst { normalize(it) == normalize(name) }
            if (idx >= 0) {
                companies.removeAt(idx)
                normCompanies.removeAt(idx)
            }
            companies.add(name)
            normCompanies.add(normalize(name))
            brandOf(name)?.let { brandToCompany.putIfAbsent(it, name) }
            indexAliases(name)
            abbrevMap[normalize(name)] = PinyinInitials.abbrev(name)
        }
    }

    @Synchronized
    fun update(oldName: String, newName: String): Boolean {
        val newTrim = newName.trim()
        if (newTrim.isEmpty()) return false
        val idx = companies.indexOfFirst { normalize(it) == normalize(oldName) }
        if (idx < 0) return false
        companies.removeAt(idx)
        normCompanies.removeAt(idx)
        val duplicate = companies.indexOfFirst { normalize(it) == normalize(newTrim) }
        if (duplicate >= 0) {
            companies.removeAt(duplicate)
            normCompanies.removeAt(duplicate)
        }
        companies.add(newTrim)
        normCompanies.add(normalize(newTrim))
        brandOf(newTrim)?.let { brandToCompany.putIfAbsent(it, newTrim) }
        indexAliases(newTrim)
        abbrevMap[normalize(newTrim)] = PinyinInitials.abbrev(newTrim)
        DictionaryStore.saveCompany(oldName, newTrim)
        return true
    }

    @Synchronized
    fun delete(name: String): Boolean {
        val idx = companies.indexOfFirst { normalize(it) == normalize(name) }
        if (idx < 0) return false
        companies.removeAt(idx)
        normCompanies.removeAt(idx)
        DictionaryStore.deleteCompany(name)
        return true
    }

    /** 在单段文本中匹配库内企业名；未命中返回 null。 */
    fun match(text: String): String? = matchDetail(text)?.standard

    /**
     * 带明细的企业名匹配：完整名包含记为精确命中；字号补全后缀记为模糊替换，供结果页撤销。
     * 依次尝试：① 完整名包含 → ② 组织后缀 + 字号 → ③ 缺字别名 → ④ 二元组相似度兜底。
     */
    fun matchDetail(text: String): FuzzyMatch? {
        val t = normalize(text)
        if (t.length < 2) return null
        val rawTrim = text.trim()

        // 1. 完整名包含。
        companies.firstOrNull { t.contains(normalize(it)) }?.let {
            return FuzzyMatch(it, rawTrim, 1.0, exact = true)
        }

        // 2. 字号命中（需具备公司 / 厂 / 集团 / 研究院等实体后缀，避免把属性行当企业）。
        val hasEntitySuffix = t.contains("有限公司") || t.contains("有限公") ||
            t.contains("集团") || t.contains("研究院") || t.endsWith("厂")
        if (hasEntitySuffix) {
            brandToCompany.entries
                .filter { it.key.length >= 2 && t.contains(it.key) }
                .maxByOrNull { it.key.length }
                ?.let { return FuzzyMatch(it.value, rawTrim, 0.7, exact = false) }
        }

        // 3. 缺字 / 错字别名：字号前缀、字号 + 行业词（如「百灵制药有限公司」「贵州百灵由口望」）。
        if (t.length >= 5 || hasEntitySuffix) {
            aliasToCompany.entries
                .filter { it.key.length >= 3 && t.contains(it.key) }
                .maxByOrNull { it.key.length }
                ?.let { return FuzzyMatch(it.value, rawTrim, 0.75, exact = false) }
        }

        // 4. 二元组相似度兜底：字序被打乱 / 多字缺字的残片。
        if (t.length >= 6) {
            var best: String? = null
            var bestScore = 0.0
            var secondScore = 0.0
            companies.forEach { c ->
                val score = bigramDice(t, normalize(c))
                if (score > bestScore) {
                    secondScore = bestScore
                    bestScore = score
                    best = c
                } else if (score > secondScore) {
                    secondScore = score
                }
            }
            if (best != null && bestScore >= 0.55 && bestScore - secondScore >= 0.12) {
                return FuzzyMatch(best, rawTrim, bestScore, exact = false)
            }
        }
        return null
    }

    /** 二元组 Dice 系数：容忍缺字 / 多字 / 局部错字，对整体字序敏感。 */
    private fun bigramDice(a: String, b: String): Double {
        if (a.length < 2 || b.length < 2) return 0.0
        val sa = a.windowed(2).toMutableSet()
        var shared = 0
        b.windowed(2).forEach { if (sa.remove(it)) shared++ }
        return 2.0 * shared / ((a.length - 1) + (b.length - 1))
    }

    /** 判断一段企业残片剥离后缀 / 行业词后是否仍有实质字号（避免“制药有限公司”这类纯后缀入库）。 */
    fun hasRealName(text: String): Boolean {
        val core = stripCore(normalize(text))
        return core.length >= 2 && core !in GENERIC_BRANDS
    }

    /** 从多行文本中提取去重后的供应商企业名，分号拼接。 */
    fun extract(lines: List<String>): String {
        val matched = linkedSetOf<String>()
        lines.forEach { line -> match(line)?.let { matched.add(it) } }
        return matched.joinToString("；")
    }

    /**
     * 按输入片段检索候选企业名：互为子串即命中，优先前缀 / 长度更接近者，最多返回 [limit] 条。
     */
    fun search(query: String, limit: Int = 6): List<String> {
        val q = normalize(query)
        if (q.length < 1) return emptyList()
        val abbrevQuery = q.any { it.isLetter() } && q.all { it.isLetterOrDigit() }
        return companies.indices.asSequence()
            .map { normCompanies[it] to companies[it] }
            .filter { (nn, _) ->
                nn.contains(q) || q.contains(nn) ||
                    (abbrevQuery && abbrevMap[nn]?.startsWith(q) == true)
            }
            .sortedWith(compareByDescending<Pair<String, String>> { it.first.startsWith(q) }
                .thenBy { kotlin.math.abs(it.first.length - q.length) })
            .take(limit)
            .map { it.second }
            .toList()
    }

    /**
     * 新增一个企业名到用户字典：内存去重后追加写入私有目录文件。
     * @return true 表示写入成功；false 表示为空 / 已存在。
     */
    @Synchronized
    fun add(name: String): Boolean {
        val entry = name.trim()
        if (entry.isEmpty() || companies.any { normalize(it) == normalize(entry) }) return false
        companies.add(entry)
        normCompanies.add(normalize(entry))
        brandOf(entry)?.let { brandToCompany.putIfAbsent(it, entry) }
        indexAliases(entry)
        val abbr = PinyinInitials.abbrev(entry)
        abbrevMap[normalize(entry)] = abbr
        runCatching {
            userFile?.appendText(entry + "\t" + abbr + "\n", Charsets.UTF_8)
        }
        return true
    }

    /** 提取字号：去掉组织后缀、行业领域词与省市区地名前缀后的核心片段。 */
    private fun brandOf(name: String): String? {
        val core = stripCore(normalize(name))
        if (core in GENERIC_BRANDS) return null
        return core.takeIf { it.length in 2..8 }
    }

    private fun addEntry(name: String, abbrev: String = "") {
        if (name.isEmpty() || name.startsWith("#")) return
        companies.add(name)
        normCompanies.add(normalize(name))
        brandOf(name)?.let { brandToCompany.putIfAbsent(it, name) }
        indexAliases(name)
        abbrev.trim().lowercase().takeIf { it.isNotEmpty() }
            ?.let { abbrevMap[normalize(name)] = it }
    }

    /**
     * 建立「容忍残片」的别名索引，用于匹配缺字 / 错字 / 跨行被裁切的企业名：
     *  - 字号核心（≥3 字）及其前 4 字（如 贵州百灵 / 贵州百灵企业）；
     *  - 字号 + 首个行业词（如 百灵制药），兜住「百灵制药有限公司」这类省名丢失的残片。
     * 同一别名指向两家企业时删掉该别名，避免误替换。
     */
    private fun indexAliases(name: String) {
        val n = normalize(name)
        val core = stripCore(n).trim('（', '）')
        val keys = linkedSetOf<String>()
        if (core.length >= 3) keys += core
        if (core.length > 4) keys += core.take(4)
        val brandTail = core.takeLast(2)
        if (brandTail.length == 2 && core.length >= 4) {
            val at = n.indexOf(brandTail)
            if (at >= 0) {
                val rest = n.substring(at + brandTail.length)
                INDUSTRY_WORDS.firstOrNull { rest.startsWith(it) && it.length >= 2 }
                    ?.let { keys += brandTail + it }
            }
        }
        keys.forEach { key ->
            if (key.length < 3 || key == n) return@forEach
            val exist = aliasToCompany[key]
            when {
                exist == null -> aliasToCompany[key] = name
                normalize(exist) != n -> aliasToCompany.remove(key)
            }
        }
    }

    private fun addEntryRow(line: String) {
        if (line.isEmpty() || line.startsWith("#")) return
        val parts = line.split('\t')
        addEntry(parts.firstOrNull().orEmpty(), parts.getOrElse(1) { "" })
    }

    /** 剥离组织形式后缀、行业领域词与地名前缀，返回剩余核心名。 */
    private fun stripCore(input: String): String {
        var core = input
        // 尾部循环剥离组织后缀与行业词，直到不再变化。
        var changed = true
        while (changed) {
            changed = false
            ORG_SUFFIX.firstOrNull { core.endsWith(it) }?.let {
                core = core.removeSuffix(it); changed = true
            }
            INDUSTRY_WORDS.firstOrNull { core.endsWith(it) }?.let {
                core = core.removeSuffix(it); changed = true
            }
        }
        // 去掉开头省 / 市 / 区县地名。
        core = core.replace(Regex("""^[\u4e00-\u9fff（）()]{2,8}(省|市|自治区|壮族自治区|回族自治区|维吾尔自治区)"""), "")
        core = core.replace(Regex("""^[\u4e00-\u9fff（）()]{2,8}(市|州|地区)"""), "")
        return core.trim('（', '）', '(', ')')
    }

    private fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        input.forEach { ch ->
            when {
                ch.isWhitespace() -> Unit
                ch == '(' || ch == ')' -> sb.append(if (ch == '(') '（' else '）')
                ch.code in 0xFF01..0xFF5E -> sb.append((ch.code - 0xFEE0).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}

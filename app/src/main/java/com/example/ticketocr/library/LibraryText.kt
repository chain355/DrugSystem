package com.example.ticketocr.library

/**
 * 资料库文本清洗与结构化工具。
 *
 * - 剔除解析时误入附属列表的证候 / 随证加减 / 配伍残片；
 * - 从方剂正文末尾提取混排的七言方歌，独立成段并在原段去重；
 * - 清洗附方文本末尾串入的主方方歌；从【附方】段落解析无横杠前缀的附方条目。
 */
object LibraryText {

    /** 方剂附方名常见后缀（不含「子」，避免紫苏子 / 车前子等药材名误判）。 */
    private val FORMULA_SUFFIX =
        listOf("汤", "散", "丸", "丹", "饮", "煎", "膏", "方", "露", "酒", "片", "颗粒", "胶囊")

    /** 方歌句读分隔符：逗号 / 顿号 / 分号。 */
    private val SONG_DELIM = Regex("[，,、；;]")

    /** 七言单句：正好 7 个汉字（含 CJK 扩展 A 生僻字）。 */
    private val SONG_SEG = Regex("^[㐀-䶿一-龥]{7}$")

    /** 括注（如「黑丑（牵牛）」里的牵牛）不参与字数计算。 */
    private val SONG_ANNOTATION = Regex("[（(][^）)]*[）)]")

    /** 正文里误入的章节序号行，如「二、 回阳救逆剂 - 2」。 */
    private val SECTION_NOISE = Regex("^[一二三四五六七八九十]+、.*-\\s*\\d+$")

    /** 随证加减句（如「头痛剧者加川芎」）：七字但不是方歌。 */
    private val DOSE_ADJUST = "者加"

    /** 行首 / 句中《出处》标注，判定方歌前先剥离。 */
    private val SONG_PREFIX = Regex("《[^》]*》")

    /** 典籍出处标注，如《伤寒论》。 */
    private val SOURCE_RE = Regex("《[^》]+》")

    /** 附方名行：名称 +（出处）。 */
    private val NAME_WITH_SOURCE = Regex("^(.+?)（(.+?)）")

    /** 清洗附药 / 附方：剔除证候、随证加减、配伍描述等非个体条目。 */
    fun cleanSubs(kind: String, subs: List<LibrarySub>): List<LibrarySub> = subs.mapNotNull { sub ->
        val title = sub.title.trim()
        if (title.isEmpty()) return@mapNotNull null
        if (title.contains("：") || title.contains(":")) return@mapNotNull null
        when (kind) {
            LibraryEntry.KIND_FORMULA -> {
                if (title.length > 14) return@mapNotNull null
                if (!FORMULA_SUFFIX.any { title.endsWith(it) }) return@mapNotNull null
                LibrarySub(title, stripSong(sub.text), sub.source)
            }
            else -> {
                if (title.length > 6) return@mapNotNull null
                if (title.contains("，") || title.contains("。") || title.contains("、")) return@mapNotNull null
                LibrarySub(title, stripSong(sub.text), sub.source)
            }
        }
    }

    /**
     * 从各章节末尾提取连续的七言方歌。返回独立的方歌文本（可空）与去重后的章节列表。
     * 已有独立「方歌」标签章节不再重复提取。
     */
    fun extractSong(sections: List<LibrarySection>): Pair<String?, List<LibrarySection>> {
        val songBuffer = mutableListOf<String>()
        val cleaned = sections.map { section ->
            if (section.label == "方歌") return@map section
            val (song, rest) = splitSongTail(section.text)
            if (song.isNotEmpty()) songBuffer += song
            section.copy(text = rest)
        }.filter { it.text.isNotBlank() || it.label.isNotBlank() }
        return songBuffer.joinToString("\n").ifBlank { null } to cleaned
    }

    /** 剔除文本末尾连续的七言诗行（用于清洗附方文本里串入的主方方歌）。 */
    fun stripSong(text: String): String {
        val (_, rest) = splitSongTail(text)
        return rest
    }

    /** 拆分尾部诗行：返回 (诗行列表, 剩余文本)。 */
    private fun splitSongTail(text: String): Pair<List<String>, String> {
        val lines = text.split("\n")
        var tail = lines.size
        val song = mutableListOf<String>()
        while (tail > 0) {
            val line = lines[tail - 1].trim()
            if (line.isEmpty()) { tail--; continue }
            if (isSongLine(line)) { song.add(0, line); tail-- } else break
        }
        val rest = lines.take(tail).joinToString("\n").trim()
        return song to rest
    }

    /**
     * 判定一行是否为方歌：只认七言（每句正好 7 个汉字）。
     *  - 括注、书名号内的出处不算错字：如「黑丑（牵牛）」「《金匮》大黄牡丹汤」；
     *  - 五言方歌、功效 / 禁忌 / 随证加减句一律不算（避免「补五脏虚损。」被当成方歌）。
     */
    private fun isSongLine(line: String): Boolean {
        val raw = line.trim()
        if (raw.isEmpty() || raw.startsWith("|")) return false
        if (raw.any { it.isDigit() || it in 'a'..'z' || it in 'A'..'Z' }) return false
        if (SECTION_NOISE.matches(raw)) return false
        if (raw.contains(DOSE_ADJUST)) return false
        var core = SONG_ANNOTATION.replace(raw, "")
        core = core.replace("《", "").replace("》", "")
        core = core.trim().trim('。', '，', ',', '、', '；', ';')
        if (core.isEmpty()) return false
        val segs = SONG_DELIM.split(core).filter { it.isNotEmpty() }
        return segs.isNotEmpty() && segs.all { SONG_SEG.matches(it) }
    }

    /** 从非配伍段抽取首个典籍出处（《...》）；组成 / 方解段多为药论引用，不计入。 */
    fun extractSource(sections: List<LibrarySection>): String {
        sections.filterNot { it.label == "组成" }.forEach { sec ->
            SOURCE_RE.find(sec.text)?.let { return it.value }
        }
        return ""
    }

    /**
     * 从【附方】段落解析附方条目（首行「方名（出处）」或「方名」）。
     * 逐行扫描：以方名行作为新块起点，避免首行与正文被空行拆散；与脚本已拆出的 subs 按标题去重合并。
     */
    fun parseInlineSubs(text: String): List<LibrarySub> {
        if (text.isBlank()) return emptyList()
        val result = mutableListOf<LibrarySub>()
        var name: String? = null
        var source = ""
        val body = mutableListOf<String>()

        fun flush() {
            val n = name ?: return
            if (n.length in 2..14) {
                result.add(LibrarySub(n, stripSong(body.joinToString("\n").trim()), source))
            }
        }

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val nameMatch = NAME_WITH_SOURCE.matchEntire(line)
            val nextName = nameMatch?.groupValues?.get(1)?.trim()
                ?: if (looksLikeFormulaName(line)) line else null
            if (nextName != null && nextName.length in 2..14) {
                flush()
                name = nextName
                source = nameMatch?.groupValues?.get(2)?.let { "《$it》" } ?: ""
                body.clear()
            } else if (name != null) {
                body += line
            }
        }
        flush()
        return result
    }

    private fun looksLikeFormulaName(line: String): Boolean =
        line.length in 2..10 && FORMULA_SUFFIX.any { line.endsWith(it) } &&
            !line.contains("，") && !line.contains("。")

    /** 章节文本是否与摘要同义重复（清洗空白 / 标点后一致）。 */
    fun duplicatesSummary(label: String, text: String, summary: String): Boolean {
        if (summary.isBlank() || text.isBlank()) return false
        if (!SUMMARY_LABELS.contains(label)) return false
        return normalize(text) == normalize(summary)
    }

    /** 剥除内联红标记符号（〖R〗/〖/R〗），用于纯文本场景（列表副标题、复制全文）。 */
    fun stripMarkup(text: String): String =
        text.replace("〖R〗", "").replace("〖/R〗", "")

    /** 需要整段标红的字段标签（使用注意 / 禁忌类）。 */
    val RED_LABELS = setOf("使用注意", "注意事项", "使用禁忌", "禁忌", "注意")

    private val SUMMARY_LABELS = setOf("功用", "功效", "定位")

    /** 正文去重键：忽略空白与常见标点，供展示 / 复制全文去重使用。 */
    fun dedupeKey(s: String): String = normalize(s)

    private fun normalize(s: String): String =
        s.trim().lowercase().replace(Regex("[\\s，。、：:；;“”\"'（）()]"), "")
}

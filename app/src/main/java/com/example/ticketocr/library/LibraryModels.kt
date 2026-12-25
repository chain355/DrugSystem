package com.example.ticketocr.library

/** 资料库条目内的一个字段段落（药性 / 功效 / 定位 / 主治 …）。 */
data class LibrarySection(
    val label: String,
    val text: String,
)

/** 附药 / 附方：作为可单独搜索的附属个体挂在父条目下。 */
data class LibrarySub(
    val title: String,
    val text: String,
    /** 附方典籍出处（《...》），可空。 */
    val source: String = "",
)

/**
 * 内置 / 手录资料库条目。
 *
 * @param kind herb=中药，formula=方剂，point=穴位
 * @param category 分类层级，如 ["解表药", "发散风寒药"]；穴位为经络名
 * @param summary 卡片摘要：中药取功效、方剂取功用、穴位取定位
 * @param frequency 被搜索 / 查看次数；穴位带初始词频
 * @param image 穴位内置定位图在 assets/library/points 下的文件名，可空
 * @param images 用户为穴位选择的本地定位图绝对路径；非空时优先于 [image]
 * @param custom 是否为用户在 App 内手录的条目
 */
data class LibraryEntry(
    val kind: String,
    val title: String,
    val category: List<String>,
    val summary: String,
    val sections: List<LibrarySection>,
    val subs: List<LibrarySub>,
    val code: String = "",
    val pinyin: String = "",
    val feature: String = "",
    val frequency: Int = 0,
    val image: String? = null,
    val images: List<String> = emptyList(),
    val custom: Boolean = false,
    /** 附方 / 附药所属主方标题；主条目为空串。 */
    val parentTitle: String = "",
    /** 药品别名（标题尾括号内标注）。 */
    val alias: String = "",
) {
    companion object {
        const val KIND_HERB = "herb"
        const val KIND_FORMULA = "formula"
        const val KIND_POINT = "point"
    }

    /** 副标题：分类层级用 · 连接；穴位附功能特性标注；附药 / 附方标注所属主条目；带别名 / 典籍出处时附上。 */
    val categoryLabel: String
        get() = buildList {
            addAll(category)
            if (feature.isNotBlank()) add(feature)
            if (alias.isNotBlank()) add("别名 $alias")
            if (parentTitle.isNotBlank()) {
                val relation = if (kind == KIND_HERB) "附药" else "附方"
                add("$relation · $parentTitle")
            } else {
                LibraryText.extractSource(sections).takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }.joinToString(" · ")

    /** 列表副标题优先展示的内容：方剂取方歌、中药取功效、穴位取定位；为空时回退细分层级。 */
    fun prioritySnippet(): String {
        val label = when (kind) {
            KIND_FORMULA -> "方歌"
            KIND_HERB -> "功效"
            KIND_POINT -> "定位"
            else -> ""
        }
        sections.firstOrNull { it.label == label }?.text?.let {
            if (it.isNotBlank()) return com.example.ticketocr.library.LibraryText.stripMarkup(it).trim()
        }
        return categoryLabel
    }
}

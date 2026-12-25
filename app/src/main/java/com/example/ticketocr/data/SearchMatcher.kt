package com.example.ticketocr.data

import com.example.ticketocr.ocr.DrugDictionary

/**
 * 历史记录全局搜索匹配引擎。
 *
 * 跨票据 / 表格 / 追溯码三类历史，按部分匹配、不区分大小写聚合；
 * 一条记录内多个字段命中合并为一个 [Hit]，首个命中字段作为展示标签与定位锚点。
 */
object SearchMatcher {

    enum class Type(val label: String) {
        TICKET("票据"),
        TABLE("表格"),
        SCAN("追溯码"),
    }

    /**
     * @param recordId 票据记录 id 或追溯码合集 id
     * @param anchor 跳转详情后用于定位高亮的命中文本（药名 / 行文本 / 码值）
     * @param snippet 列表展示的命中摘要片段
     */
    data class Hit(
        val recordId: String,
        val type: Type,
        val time: Long,
        val imagePath: String?,
        val matchLabel: String,
        val snippet: String,
        val anchor: String,
    )

    private data class Candidate(val label: String, val text: String)

    fun match(
        records: List<TicketRecord>,
        sessions: List<ScanSession>,
        rawQuery: String,
    ): List<Hit> {
        val q = rawQuery.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val direct = matchQuery(records, sessions, q)
        if (direct.isNotEmpty()) return direct
        // 历史正文存的是正式名时，输入完整别称也能回查；仅在原文无命中时兜底。
        val canonical = runCatching { DrugDictionary.match(rawQuery) }.getOrNull()
        if (canonical.isNullOrBlank() || canonical.equals(rawQuery, ignoreCase = true)) return direct
        return matchQuery(records, sessions, canonical.lowercase())
    }

    private fun matchQuery(
        records: List<TicketRecord>,
        sessions: List<ScanSession>,
        q: String,
    ): List<Hit> {
        val out = mutableListOf<Hit>()

        records.forEach { record ->
            val cands = collectTicket(record, q)
            if (cands.isNotEmpty()) {
                val first = cands.first()
                out += Hit(
                    recordId = record.id,
                    type = if (record.isTableOnly) Type.TABLE else Type.TICKET,
                    time = record.createdAt,
                    imagePath = record.imagePaths.firstOrNull(),
                    matchLabel = first.label,
                    snippet = first.text,
                    anchor = first.text,
                )
            }
        }

        sessions.forEach { session ->
            val cands = collectScan(session, q)
            if (cands.isNotEmpty()) {
                val first = cands.first()
                out += Hit(
                    recordId = session.id,
                    type = Type.SCAN,
                    time = session.startedAt,
                    imagePath = session.imagePaths.firstOrNull(),
                    matchLabel = first.label,
                    snippet = first.text,
                    anchor = first.text,
                )
            }
        }

        return out.sortedByDescending { it.time }
    }

    private fun collectTicket(record: TicketRecord, q: String): List<Candidate> {
        val cands = mutableListOf<Candidate>()

        // 单据级字段（供应商等）。
        record.fields.forEach { (key, value) ->
            val text = value.trim()
            if (text.isNotEmpty() && text.lowercase().contains(q)) {
                cands += Candidate(label = key.ifBlank { "字段" }, text = text)
            }
        }

        // 明细行：优先分图表头，兜底合并表头。
        record.items.forEach { item ->
            val header = item.header.ifEmpty { record.header }
            item.rows.forEach { row ->
                row.cells.forEachIndexed { colIndex, cell ->
                    val text = cell.trim()
                    if (text.isEmpty()) return@forEachIndexed
                    if (!text.lowercase().contains(q)) return@forEachIndexed
                    val label = header.getOrElse(colIndex) { "" }.ifBlank { "明细行" }
                    cands += Candidate(label = headerLabel(label), text = text)
                }
            }
        }

        // 兼容旧记录：无分图时扫合并视图 rows。
        if (record.items.isEmpty()) {
            record.rows.forEach { row ->
                row.cells.forEachIndexed { colIndex, cell ->
                    val text = cell.trim()
                    if (text.isEmpty()) return@forEachIndexed
                    if (!text.lowercase().contains(q)) return@forEachIndexed
                    val label = record.header.getOrElse(colIndex) { "" }.ifBlank { "明细行" }
                    cands += Candidate(label = headerLabel(label), text = text)
                }
            }
        }

        // Markdown / 原文兜底。
        val fallback = record.markdown.ifBlank { record.rawText }
        if (fallback.isNotEmpty() && fallback.lowercase().contains(q)) {
            cands += Candidate(label = "原文", text = snippetAround(fallback, q))
        }

        return cands.distinctBy { it.text }
    }

    private fun collectScan(session: ScanSession, q: String): List<Candidate> {
        val cands = mutableListOf<Candidate>()
        session.codes.forEach { code ->
            val text = code.value.trim()
            if (text.isNotEmpty() && text.lowercase().contains(q)) {
                cands += Candidate(label = "追溯码", text = text)
            }
        }
        return cands.distinctBy { it.text }
    }

    /** 表头列名映射为更贴近业务的展示标签。 */
    private fun headerLabel(header: String): String = when (header) {
        "品名" -> "药品名"
        "批号" -> "批号"
        "产地" -> "产地"
        "规格" -> "规格"
        "数量" -> "数量"
        "购进价" -> "单价"
        "购进金额" -> "总价"
        "有效期至" -> "失效日期"
        "批准文号" -> "批准文号"
        else -> header.ifBlank { "明细行" }
    }

    /** 从长文本中截取包含关键字的上下文片段，避免摘要过长。 */
    private fun snippetAround(text: String, q: String): String {
        val flat = text.replace("\n", " ").trim()
        val idx = flat.lowercase().indexOf(q)
        if (idx < 0) return flat.take(40)
        val start = (idx - 12).coerceAtLeast(0)
        val end = (idx + q.length + 24).coerceAtMost(flat.length)
        return flat.substring(start, end).let { if (start > 0) "…$it" else it }
    }
}

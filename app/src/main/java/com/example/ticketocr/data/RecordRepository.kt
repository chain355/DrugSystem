package com.example.ticketocr.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 保存入参：单张待识别照片及其解析结果。 */
data class SaveItem(
    val file: File,
    val hash: String,
    val fields: Map<String, String>,
    val rows: List<TableRow>,
    val header: List<String> = emptyList(),
    val headerSpans: List<Int> = emptyList(),
    /** 字典替换撤销提示；瞬态内存数据，不写入 record.json。 */
    val fuzzyHints: List<FuzzyHint> = emptyList(),
    /** 表格云端一路备份；表格模式填写。 */
    val cloudRows: List<TableRow> = emptyList(),
    val cloudHeader: List<String> = emptyList(),
    val localDropped: Boolean = false,
    val cloudDropped: Boolean = false,
)

/**
 * 票据记录本地仓储。
 *
 * 私有目录结构：
 * filesDir/tickets/
 *   ├── _shared/<hash>.jpg        跨记录共享的原始照片（同图只存一份）
 *   └── <id>/record.json          识别出的结构化信息 + Markdown
 */
class RecordRepository(private val context: Context) {

    private val root: File = File(context.filesDir, "tickets").apply { mkdirs() }
    private val sharedDir: File = File(root, "_shared").apply { mkdirs() }

    /** 保存一次识别结果：照片按哈希存入共享目录（重复图不复制），结果落盘 record.json。 */
    fun save(
        items: List<SaveItem>,
        rawText: String,
        fields: Map<String, String>,
        header: List<String>,
        rows: List<TableRow>,
        markdown: String,
        isTableOnly: Boolean = false,
    ): TicketRecord {
        val id = UUID.randomUUID().toString().take(8) + System.currentTimeMillis().toString()
        val dir = File(root, id).apply { mkdirs() }

        val itemResults = items.map { item ->
            val sharedFile = File(sharedDir, "${item.hash}.jpg")
            if (!sharedFile.exists()) {
                runCatching { item.file.copyTo(sharedFile, overwrite = true) }
            }
            if (sharedFile.exists()) deleteIfCacheTemp(item.file)
            ItemResult(
                imagePath = sharedFile.absolutePath,
                imageHash = item.hash,
                fields = item.fields,
                rows = item.rows,
                header = item.header,
                headerSpans = item.headerSpans,
                fuzzyHints = item.fuzzyHints,
                originalCells = item.rows.map { it.cells },
                cloudRows = item.cloudRows,
                cloudHeader = item.cloudHeader,
                localDropped = item.localDropped,
                cloudDropped = item.cloudDropped,
            )
        }

        val record = TicketRecord(
            id = id,
            createdAt = System.currentTimeMillis(),
            imagePaths = itemResults.map { it.imagePath },
            rawText = rawText,
            fields = fields,
            header = header,
            rows = rows,
            markdown = markdown,
            imageHashes = itemResults.map { it.imageHash },
            items = itemResults,
            isTableOnly = isTableOnly,
        )
        writeRecord(dir, record)
        return record
    }

    /** 按图片哈希查找历史记录；命中即表示该图已识别过，可直接复用结果。 */
    fun findByHash(hash: String): TicketRecord? {
        if (hash.isBlank()) return null
        return listAll().firstOrNull { record ->
            record.imageHashes.contains(hash) ||
                record.items.any { it.imageHash == hash }
        }
    }

    /** 取历史记录中与指定哈希对应的分图结果。 */
    fun findItemByHash(hash: String): ItemResult? =
        findByHash(hash)?.items?.firstOrNull { it.imageHash == hash }

    fun listAll(): List<TicketRecord> =
        root.listFiles()?.filter { it.isDirectory && it.name != "_shared" }
            ?.mapNotNull { readRecord(it) }
            ?.sortedByDescending { it.createdAt }
            .orEmpty()

    fun get(id: String): TicketRecord? = readRecord(File(root, id))

    /** 覆盖写回已有记录（保存用户在结果页编辑后的明细）。 */
    fun update(record: TicketRecord) {
        val dir = File(root, record.id).apply { mkdirs() }
        writeRecord(dir, record)
    }

    fun delete(id: String) {
        // 仅删除记录目录；_shared 下的共享照片不在此清理，避免其它记录引用悬挂。
        File(root, id).deleteRecursively()
    }

    /** 清理保留期（默认 7 天）之前的拍摄数据；无 record.json 的孤立目录一并清除。 */
    fun cleanupExpired(retentionDays: Int = 7) {
        val cutoff = System.currentTimeMillis() - retentionDays * DAY_MILLIS
        root.listFiles()?.forEach { dir ->
            if (dir.name == "_shared" || RetentionPolicy.keepProtected(dir)) return@forEach
            val record = readRecord(dir)
            if (record == null || record.createdAt < cutoff) {
                dir.deleteRecursively()
            }
        }
    }

    /** 设置页手动清理全部票据记录与共享原图；保护目录不动，清理后重建共享目录。 */
    fun clearAll() {
        root.listFiles()?.forEach { f ->
            if (RetentionPolicy.keepProtected(f)) return@forEach
            runCatching { f.deleteRecursively() }
        }
        sharedDir.mkdirs()
    }

    /** 仅当源图位于缓存目录时删除（持久目录文件不动），回收抓拍/导入临时件。 */
    private fun deleteIfCacheTemp(file: File) {
        runCatching {
            val cacheRoot = context.cacheDir.canonicalPath
            if (file.canonicalPath.startsWith(cacheRoot)) file.delete()
        }
    }

    private fun writeRecord(dir: File, record: TicketRecord) {
        val json = JSONObject().apply {
            put("id", record.id)
            put("createdAt", record.createdAt)
            put("rawText", record.rawText)
            put("markdown", record.markdown)
            put("imagePaths", JSONArray(record.imagePaths))
            put("imageHashes", JSONArray(record.imageHashes))
            put("header", JSONArray(record.header))

            val fieldsJson = JSONObject()
            record.fields.forEach { (k, v) -> fieldsJson.put(k, v) }
            put("fields", fieldsJson)

            val rowsJson = JSONArray()
            record.rows.forEach { row -> rowsJson.put(JSONArray(row.cells)) }
            put("rows", rowsJson)

            val itemsJson = JSONArray()
            record.items.forEach { item ->
                val itemJson = JSONObject()
                itemJson.put("imagePath", item.imagePath)
                itemJson.put("imageHash", item.imageHash)
                val itemFields = JSONObject()
                item.fields.forEach { (k, v) -> itemFields.put(k, v) }
                itemJson.put("fields", itemFields)
                val itemRows = JSONArray()
                item.rows.forEach { row -> itemRows.put(JSONArray(row.cells)) }
                itemJson.put("rows", itemRows)
                writeSpans(itemJson, "rowSpans", item.rows.map { it.colspans })
                itemJson.put("header", JSONArray(item.header))
                itemJson.put("headerSpans", JSONArray(item.headerSpans))
                val origCells = JSONArray()
                item.originalCells.forEach { origCells.put(JSONArray(it)) }
                itemJson.put("originalCells", origCells)
                val cloudRows = JSONArray()
                item.cloudRows.forEach { row -> cloudRows.put(JSONArray(row.cells)) }
                itemJson.put("cloudRows", cloudRows)
                itemJson.put("cloudHeader", JSONArray(item.cloudHeader))
                itemJson.put("localDropped", item.localDropped)
                itemJson.put("cloudDropped", item.cloudDropped)
                val traceCodesJson = JSONArray()
                item.traceCodes.forEach { codes -> traceCodesJson.put(JSONArray(codes)) }
                itemJson.put("traceCodes", traceCodesJson)
                itemsJson.put(itemJson)
            }
            put("items", itemsJson)
            put("isTableOnly", record.isTableOnly)
        }
        File(dir, RECORD_FILE).writeText(json.toString(2), Charsets.UTF_8)
    }

    private fun readRecord(dir: File): TicketRecord? {
        val file = File(dir, RECORD_FILE)
        if (!file.exists()) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val fields = mutableMapOf<String, String>()
            json.optJSONObject("fields")?.let { obj ->
                obj.keys().forEach { key -> fields[key] = obj.optString(key) }
            }
            val header = json.optJSONArray("header")?.toStringList().orEmpty()
            val rows = json.optJSONArray("rows")?.let { arr ->
                (0 until arr.length()).map { i ->
                    TableRow(arr.getJSONArray(i).toStringList())
                }
            }.orEmpty()
            val imagePaths = json.optJSONArray("imagePaths")?.toStringList().orEmpty()
            val imageHashes = json.optJSONArray("imageHashes")?.toStringList().orEmpty()

            val items = json.optJSONArray("items")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val itemJson = arr.getJSONObject(i)
                    val itemFields = mutableMapOf<String, String>()
                    itemJson.optJSONObject("fields")?.let { f ->
                        f.keys().forEach { key -> itemFields[key] = f.optString(key) }
                    }
                    val itemRowSpans = readSpans(itemJson, "rowSpans")
                    val itemRows = itemJson.optJSONArray("rows")?.let { r ->
                        (0 until r.length()).map { ri ->
                            TableRow(r.getJSONArray(ri).toStringList(), itemRowSpans.getOrNull(ri).orEmpty())
                        }
                    }.orEmpty()
                    val originalCells = itemJson.optJSONArray("originalCells")?.let { r ->
                        (0 until r.length()).map { ri ->
                            r.getJSONArray(ri).toStringList()
                        }
                    }.orEmpty()
                    val cloudRows = itemJson.optJSONArray("cloudRows")?.let { r ->
                        (0 until r.length()).map { ri ->
                            TableRow(r.getJSONArray(ri).toStringList())
                        }
                    }.orEmpty()
                    val traceCodes = itemJson.optJSONArray("traceCodes")?.let { arr ->
                        (0 until arr.length()).map { ti ->
                            arr.optJSONArray(ti)?.toStringList().orEmpty()
                        }
                    }.orEmpty()
                    ItemResult(
                        imagePath = itemJson.optString("imagePath"),
                        imageHash = itemJson.optString("imageHash"),
                        fields = itemFields,
                        rows = itemRows,
                        header = itemJson.optJSONArray("header")?.toStringList().orEmpty(),
                        headerSpans = itemJson.optJSONArray("headerSpans")?.toIntList().orEmpty(),
                        originalCells = originalCells,
                        cloudRows = cloudRows,
                        cloudHeader = itemJson.optJSONArray("cloudHeader")?.toStringList().orEmpty(),
                        localDropped = itemJson.optBoolean("localDropped", false),
                        cloudDropped = itemJson.optBoolean("cloudDropped", false),
                        traceCodes = traceCodes,
                    )
                }
            }.orEmpty()

            // 兼容旧记录：无 items 时由合并视图重建单图结果。
            val resolvedItems = if (items.isNotEmpty()) items else {
                listOf(
                    ItemResult(
                        imagePath = imagePaths.firstOrNull().orEmpty(),
                        imageHash = imageHashes.firstOrNull().orEmpty(),
                        fields = fields,
                        rows = rows,
                        header = header,
                        originalCells = rows.map { it.cells },
                    ),
                )
            }

            TicketRecord(
                id = json.optString("id", dir.name),
                createdAt = json.optLong("createdAt", dir.lastModified()),
                imagePaths = imagePaths,
                rawText = json.optString("rawText", ""),
                fields = fields,
                header = header,
                rows = rows,
                markdown = json.optString("markdown", ""),
                imageHashes = imageHashes,
                items = resolvedItems,
                isTableOnly = json.optBoolean("isTableOnly", false),
            )
        }.getOrNull()
    }

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).map { optString(it) }

    companion object {
        private const val RECORD_FILE = "record.json"
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}

private fun writeSpans(target: JSONObject, key: String, spans: List<List<Int>>) {
    val arr = JSONArray()
    spans.forEach { row -> arr.put(JSONArray(row)) }
    target.put(key, arr)
}

private fun readSpans(obj: JSONObject, key: String): List<List<Int>> =
    obj.optJSONArray(key)?.let { arr ->
        (0 until arr.length()).map { i ->
            arr.optJSONArray(i)?.toIntList().orEmpty()
        }
    }.orEmpty()

private fun org.json.JSONArray.toIntList(): List<Int> =
    (0 until length()).map { i -> optInt(i, 1) }

package com.example.ticketocr.ocr

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 字典与饮片位置的自定义层：资产字典只读，用户的改名 / 删除 / 常用属性 / 药柜行列
 * 统一写入私有目录 `dictionary_custom.json`，启动时覆盖到内存字典上。
 *
 * 位置数据来自 `assets/herb_locations.txt`：每行一排药柜，`/` 分隔各列药柜，列内用
 * 中文逗号分隔药品；空格子保留列号，保证行列与实体药柜一致。
 */
object DictionaryStore {

    private const val FILE_NAME = "dictionary_custom.json"
    private const val LOCATION_ASSET = "herb_locations.txt"

    /** 用户对某个药品的覆盖记录（同时承载改名、常用属性与药柜行列）。 */
    data class DrugOverride(
        val name: String,
        val herb: Boolean,
        val common: Boolean,
        val row: Int,
        val col: Int,
        val alias: String = "",
        /** JSON 中是否已有 alias 键；旧版覆盖记录没有该键，不能当成“用户清空别称”。 */
        val hasAlias: Boolean = false,
        /** 用户配置的备货预警值；null 表示未配置，按 herb/common 规则兜底。 */
        val threshold: Double? = null,
    )

    private var file: File? = null
    private var loaded = false

    private val deletedDrugs = mutableListOf<String>()
    private val drugs = mutableListOf<DrugOverride>()
    private val deletedCompanies = mutableListOf<String>()
    private val companies = mutableListOf<String>()

    /** 资产文件解析出的默认位置：药名归一化后 -> 「X行Y列」。 */
    private val assetLocations = mutableMapOf<String, String>()

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        file = File(context.filesDir, FILE_NAME)
        parseLocations(context)
        runCatching {
            val f = file ?: return
            if (!f.exists()) return
            val root = JSONObject(f.readText(Charsets.UTF_8))
            root.optJSONArray("deletedDrugs")?.let { arr ->
                for (i in 0 until arr.length()) deletedDrugs += arr.optString(i)
            }
            root.optJSONArray("drugs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    drugs += DrugOverride(
                        name = o.optString("name"),
                        herb = o.optBoolean("herb"),
                        common = o.optBoolean("common"),
                        row = o.optInt("row"),
                        col = o.optInt("col"),
                        alias = o.optString("alias"),
                        hasAlias = o.has("alias"),
                        threshold = o.optDouble("threshold", Double.NaN)
                            .takeIf { !it.isNaN() },
                    )
                }
            }
            root.optJSONArray("deletedCompanies")?.let { arr ->
                for (i in 0 until arr.length()) deletedCompanies += arr.optString(i)
            }
            root.optJSONArray("companies")?.let { arr ->
                for (i in 0 until arr.length()) companies += arr.optString(i)
            }
        }
        loaded = true
    }

    /** 解析资产位置表：行号从 1 开始，列号按 `/` 切分顺序从 1 开始。 */
    private fun parseLocations(context: Context) {
        runCatching {
            context.assets.open(LOCATION_ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEachIndexed { rowIndex, line ->
                    val text = line.trim()
                    if (text.isEmpty()) return@forEachIndexed
                    text.split('/').forEachIndexed { colIndex, cell ->
                        cell.split('，', ',', '、', ';', '；').forEach { raw ->
                            val name = raw.trim()
                            if (name.isNotEmpty()) {
                                assetLocations[normalize(name)] = "${rowIndex + 1}行${colIndex + 1}列"
                            }
                        }
                    }
                }
            }
        }
    }

    fun deletedDrugNames(): List<String> = deletedDrugs.toList()
    fun drugOverrides(): List<DrugOverride> = drugs.toList()
    fun deletedCompanyNames(): List<String> = deletedCompanies.toList()
    fun companyOverrides(): List<String> = companies.toList()

    /** 药品位置文案：用户覆盖优先，其次资产表；无位置返回 null。 */
    fun locationOf(name: String): String? {
        val q = normalize(name)
        drugs.firstOrNull { normalize(it.name) == q && it.row > 0 && it.col > 0 }
            ?.let { return "${it.row}行${it.col}列" }
        return assetLocations[q]
    }

    @Synchronized
    fun saveDrug(
        originalName: String,
        newName: String,
        herb: Boolean,
        common: Boolean,
        row: Int,
        col: Int,
        alias: String = "",
        threshold: Double? = null,
    ) {
        val name = newName.trim()
        if (name.isEmpty()) return
        if (originalName.trim() != name) {
            deletedDrugs += originalName.trim()
            drugs.removeAll { normalize(it.name) == normalize(originalName) }
        }
        drugs.removeAll { normalize(it.name) == normalize(name) }
        drugs += DrugOverride(name, herb, common, row, col, alias, hasAlias = true, threshold = threshold)
        persist()
    }

    @Synchronized
    fun deleteDrug(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        deletedDrugs += trimmed
        drugs.removeAll { normalize(it.name) == normalize(trimmed) }
        persist()
    }

    @Synchronized
    fun saveCompany(originalName: String, newName: String) {
        val name = newName.trim()
        if (name.isEmpty()) return
        if (originalName.trim() != name) {
            deletedCompanies += originalName.trim()
            companies.removeAll { normalize(it) == normalize(originalName) }
        }
        companies.removeAll { normalize(it) == normalize(name) }
        companies += name
        persist()
    }

    @Synchronized
    fun deleteCompany(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        deletedCompanies += trimmed
        companies.removeAll { normalize(it) == normalize(trimmed) }
        persist()
    }

    private fun persist() {
        val root = JSONObject()
        root.put("deletedDrugs", JSONArray(deletedDrugs.distinct()))
        root.put("drugs", JSONArray().apply {
            drugs.forEach { d ->
                put(JSONObject().apply {
                    put("name", d.name)
                    put("herb", d.herb)
                    put("common", d.common)
                    put("row", d.row)
                    put("col", d.col)
                    put("alias", d.alias)
                    d.threshold?.let { put("threshold", it) }
                })
            }
        })
        root.put("deletedCompanies", JSONArray(deletedCompanies.distinct()))
        root.put("companies", JSONArray(companies.distinct()))
        runCatching {
            file?.parentFile?.mkdirs()
            file?.writeText(root.toString(), Charsets.UTF_8)
        }
    }

    private fun normalize(input: String): String =
        input.filterNot { it.isWhitespace() }.lowercase()
}

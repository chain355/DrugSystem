package com.example.ticketocr.ui.result

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 票据结果页的未保存编辑草稿。
 *
 * 系统小窗 / 切后台时 Activity 可能被销毁重建甚至进程回收，Compose 的 remember 状态会丢失；
 * 这里把编辑矩阵按记录 id 落到应用私有目录，重建后恢复，保存 / 导入成功 / 放弃 / 删除记录时清理。
 */
object ResultDraftStore {
    private const val DIR = "result_drafts"

    @Synchronized
    fun save(context: Context, recordId: String, matrix: List<List<List<String>>>) {
        runCatching {
            val dir = File(context.filesDir, DIR).apply { mkdirs() }
            val drugsArray = JSONArray()
            matrix.forEach { drugs ->
                val drugCols = JSONArray()
                drugs.forEach { col -> drugCols.put(JSONArray(col)) }
                drugsArray.put(drugCols)
            }
            val json = JSONObject()
                .put("version", 1)
                .put("matrix", drugsArray)
            val target = File(dir, safeName(recordId) + ".json")
            val tmp = File(dir, safeName(recordId) + ".json.tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(json.toString())
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun load(context: Context, recordId: String): List<List<MutableList<String>>>? {
        return runCatching {
            val file = File(File(context.filesDir, DIR), safeName(recordId) + ".json")
            if (!file.isFile) return@runCatching null
            val root = JSONObject(file.readText())
            val matrix = root.optJSONArray("matrix") ?: return@runCatching null
            val out = mutableListOf<List<MutableList<String>>>()
            for (i in 0 until matrix.length()) {
                val drugsJson = matrix.optJSONArray(i) ?: return@runCatching null
                val drugs = mutableListOf<MutableList<String>>()
                for (j in 0 until drugsJson.length()) {
                    val colJson = drugsJson.optJSONArray(j) ?: return@runCatching null
                    val col = mutableListOf<String>()
                    for (k in 0 until colJson.length()) col.add(colJson.optString(k, ""))
                    drugs.add(col)
                }
                out.add(drugs)
            }
            out.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    @Synchronized
    fun clear(context: Context, recordId: String) {
        runCatching {
            val dir = File(context.filesDir, DIR)
            File(dir, safeName(recordId) + ".json").delete()
            File(dir, safeName(recordId) + ".json.tmp").delete()
        }
    }

    private fun safeName(recordId: String): String =
        recordId.replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "draft" }
}

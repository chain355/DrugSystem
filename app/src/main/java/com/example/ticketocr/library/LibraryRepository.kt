package com.example.ticketocr.library

import android.content.Context
import com.example.ticketocr.util.OcrDebugLog
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 资料库搜索分组结果。 */
data class LibraryResult(
    val herbs: List<LibraryEntry> = emptyList(),
    val formulas: List<LibraryEntry> = emptyList(),
    val points: List<LibraryEntry> = emptyList(),
) {
    val isEmpty: Boolean get() = herbs.isEmpty() && formulas.isEmpty() && points.isEmpty()
    val total: Int get() = herbs.size + formulas.size + points.size
}

/**
 * 内置中药 / 方剂 / 穴位资料库仓库。
 *
 * 内置数据来自 assets/library 目录下的 json 文件（离线打包，不联网）；用户在 App 内手录的
 * 条目落到私有 SP 并与内置库合并。搜索只匹配标题项（含附药 / 附方子标题、穴位经络与功能
 * 特性标注），说明文不参与命中，避免配伍里提到某药就被误检索出来。
 */
object LibraryRepository {

    private const val PREF = "library_pref"
    private const val KEY_CUSTOM = "custom_entries"
    /** 本地编辑覆盖：按 kind|title 存编辑后的原始正文。 */
    private const val KEY_OVERRIDE = "entry_overrides"
    /** 纯增量查看次数（不含内置词频基线）；v2 键，废弃旧版含基线的损坏记录。 */
    private const val KEY_FREQ = "view_freq_v3"
    /** 用户为穴位设置的本地定位图：kind|title -> 绝对路径数组。 */
    private const val KEY_POINT_IMAGES = "point_images"

    @Volatile
    private var cache: List<LibraryEntry>? = null

    @Volatile
    private var customCache: List<LibraryEntry>? = null

    /** 读取并缓存全部条目（内置主条目 + 展开的附方附药 + 手录）；重复调用直接返回缓存。 */
    suspend fun all(context: Context): List<LibraryEntry> = withContext(Dispatchers.IO) {
        cache?.let { cached ->
            return@withContext cached + loadCustom(context)
        }
        val herbs = parseAsset(context, "library/herbs.json", LibraryEntry.KIND_HERB)
        val formulas = parseAsset(context, "library/formulas.json", LibraryEntry.KIND_FORMULA)
        val points = parseAsset(context, "library/points.json", LibraryEntry.KIND_POINT)
        val freq = freqMap(context)
        val overrides = overrideMap(context)
        val pointImages = pointImageMap(context)
        // 内置词频为基线，持久化只叠加纯增量，避免基线被反复计入；本地编辑覆盖重建正文段落。
        val withFreq = (herbs + formulas + points).map { e ->
            val extra = freq[e.title] ?: 0
            val overridden = overrides[overrideKey(e.kind, e.title)]?.let { parseOverrideText(it) }
            val withOver = if (overridden != null) e.copy(sections = overridden) else e
            val withImages = pointImages[overrideKey(e.kind, e.title)]
                ?.takeIf { it.isNotEmpty() }
                ?.let { withOver.copy(images = it) } ?: withOver
            if (extra > 0) withImages.copy(frequency = withImages.frequency + extra) else withImages
        }
        val expanded = withFreq.flatMap { parent ->
            val relationLabel = if (parent.kind == LibraryEntry.KIND_HERB) "附药" else "附方"
            val children = parent.subs.map { sub ->
                // 子条目同样支持本地编辑覆盖；无覆盖时沿用附方 / 附药原文段落。
                val childSections = overrides[overrideKey(parent.kind, sub.title)]?.let { parseOverrideText(it) }
                    ?: listOf(LibrarySection(relationLabel, sub.text))
                parent.copy(
                    title = sub.title,
                    parentTitle = parent.title,
                    summary = "",
                    sections = childSections,
                    subs = emptyList(),
                    frequency = 0,
                    image = null,
                )
            }
            listOf(parent) + children
        }
        cache = expanded
        val custom = loadCustom(context).map { e ->
            pointImages[overrideKey(e.kind, e.title)]
                ?.takeIf { it.isNotEmpty() }
                ?.let { e.copy(images = it) } ?: e
        }
        expanded + custom
    }

    /** 标题检索：仅匹配标题 / 子条目标题；穴位额外匹配经络名与功能特性标注。次数在打开详情时累计。 */
    suspend fun search(context: Context, query: String): LibraryResult {
        val q = normalize(query)
        if (q.isEmpty()) return LibraryResult()
        val all = all(context)
        val herbs = all.filter { it.kind == LibraryEntry.KIND_HERB && matches(it, q) }
            .sortedWith(titleComparator(q))
        val formulas = all.filter { it.kind == LibraryEntry.KIND_FORMULA && matches(it, q) }
            .sortedWith(titleComparator(q))
        val points = all.filter { it.kind == LibraryEntry.KIND_POINT && matchesPoint(it, q) }
            .sortedWith(pointComparator(q))
        return LibraryResult(herbs, formulas, points)
    }

    /** 打开详情时记录一次查看：只累加纯增量；附药 / 附方记到所属主条目，持久化并同步内存缓存。 */
    suspend fun recordView(context: Context, entry: LibraryEntry) = withContext(Dispatchers.IO) {
        val key = entry.parentTitle.ifBlank { entry.title }
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val map = freqMap(context).toMutableMap()
        map[key] = (map[key] ?: 0) + 1
        pref.edit().putString(KEY_FREQ, JSONArray(map.map { (k, v) ->
            JSONObject().put("t", k).put("c", v)
        }).toString()).apply()
        cache = cache?.map {
            val hitKey = it.parentTitle.ifBlank { it.title }
            if (hitKey == key) it.copy(frequency = it.frequency + 1) else it
        }
    }

    /** 按主条目标题 + 附方子标题定位展开后的子条目（供主卡内嵌附卡点击直达）。 */
    suspend fun findSub(context: Context, parentTitle: String, subTitle: String, kind: String): LibraryEntry? =
        withContext(Dispatchers.IO) {
            all(context).firstOrNull {
                it.parentTitle == parentTitle && it.title == subTitle && it.kind == kind
            }
        }

    /** 保存一条用户手录条目。 */
    suspend fun addCustom(context: Context, entry: LibraryEntry) = withContext(Dispatchers.IO) {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = JSONArray(pref.getString(KEY_CUSTOM, "[]"))
        val obj = JSONObject().apply {
            put("kind", entry.kind)
            put("title", entry.title)
            put("category", JSONArray(entry.category))
            put("summary", entry.summary)
            put("feature", entry.feature)
            put("sections", JSONArray(entry.sections.map {
                JSONObject().put("label", it.label).put("text", it.text)
            }))
        }
        arr.put(obj)
        pref.edit().putString(KEY_CUSTOM, arr.toString()).apply()
        customCache = null
        cache = null
    }

    /** 导出资料系统本地数据（手录 / 编辑覆盖 / 查看次数），用于备份与导入。 */
    fun exportPrefs(context: Context): JSONObject {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val root = JSONObject()
        pref.all.forEach { (k, v) ->
            if (v is String) root.put(k, v)
        }
        return root
    }

    /** 导入资料系统本地数据；返回恢复的键数量。 */
    fun importPrefs(context: Context, root: JSONObject): Int {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val editor = pref.edit()
        var count = 0
        root.keys().forEach { key ->
            val value = root.optString(key, "")
            if (value.isNotEmpty()) {
                editor.putString(key, value)
                count++
            }
        }
        editor.apply()
        cache = null
        customCache = null
        return count
    }

    // ---------------- 内部 ----------------

    private fun matches(entry: LibraryEntry, q: String): Boolean {
        if (normalize(entry.title).contains(q)) return true
        // 资料条目的别称（如 仙灵脾 / 淫羊藿）也参与全局搜索，命中后展示正式名卡片。
        if (entry.alias.isNotBlank() && normalize(entry.alias).contains(q)) return true
        return entry.subs.any { normalize(it.title).contains(q) }
    }

    /** 穴位：标题 / 经络 / 功能特性 / 子标题均可命中；经络与功能词双向包含，支持「胃经的合穴」组合查询。 */
    private fun matchesPoint(entry: LibraryEntry, q: String): Boolean {
        if (matches(entry, q)) return true
        if (entry.category.any { c ->
                val n = normalize(c)
                n.contains(q) || q.contains(n)
            }) return true
        val feats = normalize(entry.feature).split(Regex("[；;、，, ]")).filter { it.isNotEmpty() }
        return feats.any { f -> f.contains(q) || q.contains(f) }
    }

    private fun titleComparator(q: String): Comparator<LibraryEntry> = compareBy(
        { !normalize(it.title).startsWith(q) },
        { !normalize(it.title).contains(q) },
        { it.title },
    )

    /** 穴位列表：特殊穴（带功能特性标注）优先，其次标题精确 / 包含度排序。 */
    private fun pointComparator(q: String): Comparator<LibraryEntry> = compareBy(
        { it.feature.isBlank() },
        { !normalize(it.title).startsWith(q) },
        { !normalize(it.title).contains(q) },
        { -it.frequency },
    )

    private fun parseAsset(context: Context, path: String, kind: String): List<LibraryEntry> {
        return runCatching {
            val text = context.assets.open(path).bufferedReader(Charsets.UTF_8).readText()
            val arr = JSONArray(text)
            (0 until arr.length()).map { i -> parseEntry(arr.getJSONObject(i), kind) }
        }.onFailure {
            OcrDebugLog.d("library", "解析 $path 失败：${it.message}")
        }.getOrDefault(emptyList())
    }

    private fun parseEntry(obj: JSONObject, kind: String): LibraryEntry {
        val category = obj.optJSONArray("category")?.let { a ->
            (0 until a.length()).map { a.getString(it) }
        }.orEmpty()
        val rawSections = obj.optJSONArray("sections")?.let { a ->
            (0 until a.length()).map {
                val s = a.getJSONObject(it)
                LibrarySection(s.optString("label"), s.optString("text"))
            }
        }.orEmpty()
        val rawSubs = obj.optJSONArray("subs")?.let { a ->
            (0 until a.length()).map {
                val s = a.getJSONObject(it)
                LibrarySub(s.optString("title"), s.optString("text"))
            }
        }.orEmpty()
        // 方剂：先在原始段落上提取混排的七言方歌（含混在【附方】段尾部的主方方歌），
        // 再抽离【附方】段，避免方歌随附方段一起丢失。
        val (song, songCleaned) = if (kind == LibraryEntry.KIND_FORMULA) {
            val (sg, cleaned) = LibraryText.extractSong(rawSections)
            (sg?.let { listOf(LibrarySection("方歌", it)) } ?: emptyList<LibrarySection>()) to cleaned
        } else emptyList<LibrarySection>() to rawSections
        // 抽离【附方】段：解析无横杠前缀的附方条目，主卡正文不再重复展示附方字段。
        val inlineSubs = mutableListOf<LibrarySub>()
        val keptSections = songCleaned.filter { section ->
            if (section.label == "附方") {
                inlineSubs += LibraryText.parseInlineSubs(section.text)
                false
            } else true
        }
        val mergedSubs = (rawSubs + inlineSubs).distinctBy { it.title }
        val subs = LibraryText.cleanSubs(kind, mergedSubs)
        return LibraryEntry(
            kind = kind,
            title = obj.optString("title"),
            category = category,
            summary = obj.optString("summary"),
            sections = song + keptSections,
            subs = subs,
            code = obj.optString("code"),
            pinyin = obj.optString("pinyin"),
            feature = obj.optString("feature"),
            frequency = obj.optInt("frequency"),
            image = obj.optString("image").takeIf { it.isNotBlank() },
            alias = obj.optString("alias"),
        )
    }

    private fun overrideKey(kind: String, title: String) = "$kind|$title"

    private fun overrideMap(context: Context): Map<String, String> {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(pref.getString(KEY_OVERRIDE, "[]")) }.getOrElse { JSONArray() }
        val map = HashMap<String, String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            map[overrideKey(o.optString("kind"), o.optString("title"))] = o.optString("text")
        }
        return map
    }

    /** 保存某条目的本地编辑覆盖（原始正文）；清空内存缓存使下次检索生效。 */
    suspend fun saveOverride(context: Context, entry: LibraryEntry, text: String) = withContext(Dispatchers.IO) {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val map = overrideMap(context).toMutableMap()
        map[overrideKey(entry.kind, entry.title)] = text
        val arr = JSONArray(map.map { (k, v) ->
            val (kind, title) = k.split("|", limit = 2)
            JSONObject().put("kind", kind).put("title", title).put("text", v)
        })
        pref.edit().putString(KEY_OVERRIDE, arr.toString()).apply()
        cache = null
    }

    /** 保存穴位的本地定位图路径；传空数组则清除覆盖，回退到内置定位图。 */
    suspend fun savePointImages(context: Context, entry: LibraryEntry, paths: List<String>) =
        withContext(Dispatchers.IO) {
            val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val map = pointImageMap(context).toMutableMap()
            val key = overrideKey(entry.kind, entry.title)
            if (paths.isEmpty()) map.remove(key) else map[key] = paths
            val arr = JSONArray(map.map { (k, v) ->
                val (kind, title) = k.split("|", limit = 2)
                JSONObject().put("kind", kind).put("title", title)
                    .put("paths", JSONArray(v))
            })
            pref.edit().putString(KEY_POINT_IMAGES, arr.toString()).apply()
            cache = null
            customCache = null
        }

    private fun pointImageMap(context: Context): Map<String, List<String>> {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(pref.getString(KEY_POINT_IMAGES, "[]")) }.getOrElse { JSONArray() }
        val map = HashMap<String, List<String>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val paths = o.optJSONArray("paths")?.let { a ->
                (0 until a.length()).mapNotNull { idx -> a.optString(idx).takeIf { it.isNotBlank() } }
            }.orEmpty()
            if (paths.isNotEmpty()) map[overrideKey(o.optString("kind"), o.optString("title"))] = paths
        }
        return map
    }

    /** 把编辑正文按【标签】切回段落；无标签行归入上一段。 */
    private fun parseOverrideText(text: String): List<LibrarySection> {
        val sections = mutableListOf<LibrarySection>()
        var label = ""
        val buf = mutableListOf<String>()
        fun flush() {
            if (buf.isNotEmpty()) sections.add(LibrarySection(label, buf.joinToString("\n").trim()))
            buf.clear()
        }
        val labelRe = Regex("【([^】]+)】")
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val m = labelRe.find(line)
            if (m != null) {
                flush()
                label = m.groupValues[1]
                buf += line.substring(m.range.last + 1).trim()
            } else {
                buf += line
            }
        }
        flush()
        return sections
    }

    private fun loadCustom(context: Context): List<LibraryEntry> {        customCache?.let { return it }
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(pref.getString(KEY_CUSTOM, "[]")) }.getOrElse { JSONArray() }
        val list = (0 until arr.length()).map { i ->
            parseEntry(arr.getJSONObject(i), arr.getJSONObject(i).optString("kind"))
                .copy(custom = true)
        }
        customCache = list
        return list
    }

    private fun freqMap(context: Context): Map<String, Int> {
        val pref = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        // 迁移：清除旧版（v1/v2）把基线计入、导致计数翻倍的损坏残留，回到内置词频基线。
        pref.edit().remove("view_freq").remove("view_freq_v2").apply()
        val arr = runCatching { JSONArray(pref.getString(KEY_FREQ, "[]")) }.getOrElse { JSONArray() }
        val map = HashMap<String, Int>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            map[o.optString("t")] = o.optInt("c")
        }
        return map
    }

    private fun normalize(s: String): String =
        s.trim().lowercase().replace(Regex("\\s+"), "")
}

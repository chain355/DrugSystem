package com.example.ticketocr.prep

import android.content.Context
import com.example.ticketocr.inventory.InventoryRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 备货清单数据层。
 *
 * 文件：filesDir/备货清单.json；价格目录：filesDir/药品价格.json。
 *
 * 备货状态 list：
 *  - pending  未备货
 *  - planned  已备货、未执行
 *  - done     已备货、已执行
 *  - removed  已从备货清单移出
 *
 * 另外维护「无需备货」标签：字典里不在初始备货清单的药品、以及用户主动“移除”的药品。
 * 该标签只在库存导入后库存大于 0、或在备货页搜索并选择备货时移除。
 */
object PrepRepository {

    const val PENDING = "pending"
    const val PLANNED = "planned"
    const val DONE = "done"
    const val REMOVED = "removed"

    private const val FILE = "备货清单.json"
    private const val PRICE_FILE = "药品价格.json"

    data class Item(
        val name: String,
        val herb: Boolean,
        val qty: Double?,
        val list: String,
        val stock: Double = 0.0,
        val unit: String = if (herb) "kg" else "盒",
        /** 悬浮球里长按拖动后的自定义排序，null 表示按默认规则（常用优先）排。 */
        val order: Int? = null,
    )

    data class State(val items: List<Item>, val noNeed: Set<String>)

    data class Price(val market: Double?, val li: Double?)

    data class Drug(
        val name: String,
        val herb: Boolean,
        val unit: String,
        val stock: Double,
    )

    fun file(context: Context): File = File(context.filesDir, FILE)

    fun priceFile(context: Context): File = File(context.filesDir, PRICE_FILE)

    fun normalize(name: String): String =
        name.trim()
            .replace("（", "(").replace("）", ")")
            .replace("亚麻子(胡麻仁)", "亚麻子")
            .replace(Regex("\\s+"), "")

    private fun isHerbName(name: String): Boolean =
        runCatching { com.example.ticketocr.ocr.DrugDictionary.isHerb(name) }.getOrDefault(false)

    /** 常用药优先：字典里带“常用”标记的药名返回 true，库外名称返回 false。 */
    fun isCommon(name: String): Boolean =
        runCatching { com.example.ticketocr.ocr.DrugDictionary.isCommon(name) }.getOrDefault(false)

    private fun thresholdOf(name: String, herb: Boolean, group: List<InventoryRepository.Item>?): Double {
        // 字典里配置的预警值优先；未配置时沿用 herb/common 规则。
        runCatching { com.example.ticketocr.ocr.DrugDictionary.configuredThreshold(name) }
            .getOrNull()?.let { return it }
        if (group != null && group.isNotEmpty()) return group.maxOf { it.threshold }
        val common = isCommon(name)
        return when {
            herb && common -> 1.0
            herb -> 0.5
            common -> 10.0
            else -> 5.0
        }
    }

    @Synchronized
    fun loadState(context: Context): State {
        val f = file(context)
        if (!f.exists()) {
            val seeded = seedFromInventory(context)
            val state = State(seeded, emptySet())
            saveState(context, state)
            return state
        }
        return runCatching {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("items") ?: JSONArray()
            val items = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").trim()
                if (name.isBlank()) return@mapNotNull null
                val herb = o.optBoolean("herb", isHerbName(name))
                Item(
                    name = name,
                    herb = herb,
                    qty = if (o.isNull("qty")) null else o.optDouble("qty").takeIf { !it.isNaN() },
                    list = o.optString("list", PENDING).ifBlank { PENDING },
                    stock = o.optDouble("stock", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                    unit = o.optString("unit").ifBlank { if (herb) "kg" else "盒" },
                    order = o.optInt("order", -1).takeIf { it >= 0 },
                )
            }
            val noNeed = if (root.has("noNeed")) {
                val a = root.optJSONArray("noNeed") ?: JSONArray()
                (0 until a.length()).mapNotNull { a.optString(it).trim().takeIf { n -> n.isNotBlank() } }
                    .map(::normalize)
                    .toSet()
            } else {
                inferNoNeed(items)
            }
            State(items, noNeed)
        }.getOrDefault(State(emptyList(), emptySet()))
    }

    @Synchronized
    fun load(context: Context): List<Item> = loadState(context).items

    /**
     * 旧数据没有 noNeed 字段时的迁移：字典里不在清单中的药 + 状态为 removed 的药都视为无需备货。
     */
    private fun inferNoNeed(items: List<Item>): Set<String> {
        val keys = items.map { normalize(it.name) }.toSet()
        val dict = runCatching {
            com.example.ticketocr.ocr.DrugDictionary.entries().map { normalize(it.name) }
        }.getOrDefault(emptyList())
        return (dict.filter { it !in keys } + items.filter { it.list == REMOVED }.map { normalize(it.name) }).toSet()
    }

    private fun seedFromInventory(context: Context): List<Item> =
        InventoryRepository.load(context)
            .filter { it.stock > 0 && it.lowStock }
            .groupBy { normalize(it.name) }
            .values
            .map { list ->
                val first = list.first()
                Item(
                    name = first.name,
                    herb = first.herb,
                    qty = null,
                    list = PENDING,
                    stock = list.sumOf { it.stock },
                    unit = first.displayUnit,
                )
            }
            .sortedBy { it.stock }

    @Synchronized
    fun saveState(context: Context, state: State) {
        val arr = JSONArray()
        state.items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("name", item.name)
                    put("herb", item.herb)
                    if (item.qty == null) put("qty", JSONObject.NULL) else put("qty", item.qty)
                    put("list", item.list)
                    put("stock", item.stock)
                    put("unit", item.unit)
                    item.order?.let { put("order", it) }
                },
            )
        }
        val noNeed = JSONArray()
        state.noNeed.sorted().forEach { noNeed.put(it) }
        val removed = JSONArray()
        state.items.filter { it.list == REMOVED }.map { it.name }.distinct().sorted().forEach { removed.put(it) }
        val root = JSONObject().apply {
            put("version", 2)
            put(
                "updatedAt",
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.CHINA).format(Date()),
            )
            put("qtyMissing", state.items.any { it.qty == null })
            put("items", arr)
            put("noNeed", noNeed)
            put("removed", removed)
        }
        file(context).writeText(root.toString(2), Charsets.UTF_8)
    }

    /**
     * 备份只导出两个标签集合：无需备货、已执行备货。
     * 待备货 / 已备货数量 / 库存等都由 APP 在导入后按库存重新推演。
     */
    @Synchronized
    fun exportTags(context: Context): String {
        val state = loadState(context)
        val done = JSONArray()
        state.items.filter { it.list == DONE }.map { it.name }.distinct().sorted().forEach { done.put(it) }
        val noNeed = JSONArray()
        state.noNeed.sorted().forEach { noNeed.put(it) }
        return JSONObject().apply {
            put("version", 3)
            put(
                "updatedAt",
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.CHINA).format(Date()),
            )
            put("noNeed", noNeed)
            put("done", done)
        }.toString(2)
    }

    /** 导入最小标签包：只恢复 noNeed / done，其他状态由 scan 重新推演。 */
    @Synchronized
    fun importTags(context: Context, text: String): Int {
        val root = JSONObject(text)
        val noNeedArr = root.optJSONArray("noNeed") ?: JSONArray()
        val doneArr = root.optJSONArray("done") ?: JSONArray()
        val noNeed = (0 until noNeedArr.length())
            .mapNotNull { noNeedArr.optString(it).trim().takeIf { n -> n.isNotBlank() } }
            .map(::normalize)
            .toMutableSet()
        val doneNames = (0 until doneArr.length())
            .mapNotNull { doneArr.optString(it).trim().takeIf { n -> n.isNotBlank() } }
            .distinct()
        doneNames.forEach { noNeed -= normalize(it) }

        val inventory = InventoryRepository.load(context)
            .groupBy { normalize(it.name) }
        val items = doneNames.map { name ->
            val first = inventory[normalize(name)]?.firstOrNull()
            val herb = first?.herb ?: isHerbName(name)
            Item(
                name = name,
                herb = herb,
                qty = null,
                list = DONE,
                stock = 0.0,
                unit = first?.displayUnit ?: if (herb) "kg" else "盒",
            )
        }
        saveState(context, State(items, noNeed))
        return noNeed.size + doneNames.size
    }

    /** 判断是不是“只有标签”的新版备货备份。 */
    fun isTagBackup(text: String): Boolean = runCatching {
        val root = JSONObject(text)
        !root.has("items") && (root.has("noNeed") || root.has("done"))
    }.getOrDefault(false)

    /** 保存悬浮球拖动后的自定义顺序：orderedNames 为某一分组内从上到下的药名。 */
    @Synchronized
    fun saveOrder(context: Context, orderedNames: List<String>) {
        if (orderedNames.isEmpty()) return
        val state = loadState(context)
        val index = orderedNames.mapIndexed { i, n -> normalize(n) to i }.toMap()
        val next = state.items.map { item ->
            val o = index[normalize(item.name)]
            if (o != null) item.copy(order = o) else item
        }
        saveState(context, State(next, state.noNeed))
    }

    /** 兼容旧调用：写 items 时保留已存的无需备货标签。 */
    @Synchronized
    fun save(context: Context, items: List<Item>) {
        val current = runCatching { loadState(context).noNeed }.getOrDefault(emptySet())
        saveState(context, State(items, current))
    }

    /**
     * 更新一条备货状态。list 传 REMOVED 时同步打上无需备货标签；
     * 切回 pending/planned/done 时去掉标签。
     */
    @Synchronized
    fun update(context: Context, name: String, list: String? = null, qty: Double? = null, clearQty: Boolean = false): List<Item> {
        val state = loadState(context)
        val key = normalize(name)
        var found = false
        val next = state.items.map { item ->
            if (normalize(item.name) != key) item else {
                found = true
                item.copy(
                    list = list ?: item.list,
                    qty = when {
                        clearQty -> null
                        qty != null -> qty
                        else -> item.qty
                    },
                )
            }
        }.toMutableList()
        if (!found && list != null) {
            val herb = isHerbName(name)
            next += Item(name, herb, qty, list, 0.0, if (herb) "kg" else "盒")
        }
        val noNeed = state.noNeed.toMutableSet()
        val target = next.firstOrNull { normalize(it.name) == key }
        if (target?.list == REMOVED) noNeed += key else noNeed -= key
        saveState(context, State(next, noNeed))
        return next
    }

    /** 搜索选择备货：去标签并写入已备货/未执行。 */
    @Synchronized
    fun addPlanned(context: Context, drug: Drug, qty: Double): List<Item> {
        val state = loadState(context)
        val key = normalize(drug.name)
        val next = state.items.filter { normalize(it.name) != key }.toMutableList()
        next += Item(drug.name, drug.herb, qty, PLANNED, drug.stock, drug.unit)
        val noNeed = state.noNeed.toMutableSet().also { it -= key }
        saveState(context, State(next, noNeed))
        return next
    }

    /**
     * 库存导入后的同步：
     * - 库存大于 0 的药品去掉“无需备货”标签；
     * - 本次导入涉及且导入后仍低于预警值的药，去掉“已执行备货”标签，让它回到未备货；
     * - 库存充足的其他条目移出备货清单。
     */
    @Synchronized
    fun syncWithStock(context: Context, names: Collection<String>): Int {
        if (!file(context).exists()) return 0
        val wanted = names.map { normalize(it) }.toSet()
        if (wanted.isEmpty()) return 0
        val rows = InventoryRepository.load(context).filter { normalize(it.name) in wanted }
        val byName = rows.groupBy { normalize(it.name) }
        val state = loadState(context)
        var changed = 0
        var noNeedChanged = false
        val noNeed = state.noNeed.toMutableSet()
        val next = state.items.map { item ->
            val key = normalize(item.name)
            if (key !in wanted) return@map item
            val group = byName[key]
            val total = group?.sumOf { it.stock } ?: 0.0
            val threshold = thresholdOf(item.name, item.herb, group)
            if (total > 0 && noNeed.remove(key)) noNeedChanged = true
            when {
                // 本次导入涉及该药：去掉“已执行备货”，低库存时由 scan 放进未备货。
                item.list == DONE && total < threshold -> {
                    changed += 1
                    // 导入后仍然低库存才回退；已执行单的备货数量属于上一轮，一并清空。
                    item.copy(list = PENDING, qty = null)
                }
                item.list == DONE -> {
                    // 导入后库存已恢复到预警值以上：去掉 done，但不加回 pending/planned。
                    changed += 1
                    item.copy(list = REMOVED, qty = null)
                }
                total >= threshold -> {
                    changed += 1
                    item.copy(list = REMOVED)
                }
                item.list == REMOVED -> {
                    changed += 1
                    item.copy(list = PENDING)
                }
                else -> item
            }
        }
        // 字典药可能还没进 items：库存增长也要去标签。
        wanted.forEach { key ->
            val total = byName[key]?.sumOf { it.stock } ?: 0.0
            if (total > 0 && noNeed.remove(key)) noNeedChanged = true
        }
        if (changed > 0 || noNeedChanged) saveState(context, State(next, noNeed))
        return changed
    }

    /** 销售出库后：解除无需备货；库存总量低于预警值时回到未备货清单。 */
    @Synchronized
    fun onStockDecreased(context: Context, name: String) {
        val key = normalize(name)
        val rows = InventoryRepository.load(context).filter { normalize(it.name) == key }
        if (rows.isEmpty()) return
        val total = rows.sumOf { it.stock }
        val threshold = thresholdOf(rows.first().name, rows.first().herb, rows)
        val state = loadState(context)
        val noNeed = state.noNeed.toMutableSet()
        // 发生过真实销售，就说明这个药并非“无需备货”，无论库存是否已低于预警线。
        val noNeedChanged = noNeed.remove(key)
        var changed = false
        val next = state.items.map { item ->
            if (normalize(item.name) != key) return@map item
            // 销售把库存打到预警线以下时，只有“已移除”项回到未备货；
            // 已经排好的 planned 不能被销售打断，done 继续视为已完成。
            if (total < threshold && item.list == REMOVED) {
                changed = true
                item.copy(list = PENDING)
            } else item
        }
        if (changed || noNeedChanged) saveState(context, State(next, noNeed))
    }

    /**
     * 撤回销售后库存增加：立即按新的库存总量同步备货状态。
     * - 库存回到阈值以上：pending/done 都从清单中移除，不补已备货/未备货标签。
     * - 库存仍低于阈值：已移除项回到未备货；已执行保持“已完成”。
     */
    @Synchronized
    fun onStockIncreased(context: Context, name: String) {
        val key = normalize(name)
        val rows = InventoryRepository.load(context).filter { normalize(it.name) == key }
        if (rows.isEmpty()) return
        val total = rows.sumOf { it.stock }
        val threshold = thresholdOf(rows.first().name, rows.first().herb, rows)
        val state = loadState(context)
        var changed = false
        val next = state.items.map { item ->
            if (normalize(item.name) != key) return@map item
            when {
                total >= threshold && (item.list == PENDING || item.list == DONE) -> {
                    // 撤回后库存恢复到预警值以上：done/pending 都移出，不补 other 标签。
                    changed = true
                    item.copy(list = REMOVED, qty = null)
                }
                total < threshold && item.list == REMOVED && key !in state.noNeed -> {
                    changed = true
                    item.copy(list = PENDING)
                }
                else -> item
            }
        }
        if (changed) saveState(context, State(next, state.noNeed))
    }

    /** 页面每轮扫描：未打“无需备货”标签、且库存低于预警值的药进入未备货列表。 */
    fun scan(context: Context): List<Item> {
        val state = loadState(context)
        val inventory = InventoryRepository.load(context)
        val byName = inventory.groupBy { normalize(it.name) }
        val known = LinkedHashMap<String, Item>()
        state.items.filter { it.list != REMOVED }.forEach { item ->
            known[normalize(item.name)] = item
        }
        runCatching {
            com.example.ticketocr.ocr.DrugDictionary.entries().forEach { e ->
                val key = normalize(e.name)
                known.putIfAbsent(key, Item(e.name, e.herb, null, PENDING, 0.0, if (e.herb) "kg" else "盒"))
            }
        }
        inventory.forEach { row ->
            val key = normalize(row.name)
            known.putIfAbsent(key, Item(row.name, row.herb, null, PENDING, 0.0, row.displayUnit))
        }
        return known.values.mapNotNull { item ->
            val key = normalize(item.name)
            if (key in state.noNeed) return@mapNotNull null
            val group = byName[key]
            val total = group?.sumOf { it.stock } ?: 0.0
            val threshold = thresholdOf(item.name, item.herb, group)
            val current = state.items.firstOrNull { normalize(it.name) == key }
            val list = current?.list ?: PENDING
            when {
                // 已执行 / 已备货是独立标签，不能因为库存低就丢回未备货。
                list == PLANNED || list == DONE -> item.copy(stock = total, qty = current?.qty)
                total < threshold -> item.copy(stock = total, qty = current?.qty, list = PENDING)
                else -> null
            }
        }.sortedWith(
            compareByDescending<Item> { isCommon(it.name) }
                .thenBy { it.stock }
                .thenBy { it.name },
        )
    }

    /** 刷新库存总量：页面每次 onResume 调用。 */
    fun withCurrentStock(context: Context, items: List<Item>): List<Item> {
        val stock = InventoryRepository.load(context)
            .groupBy { normalize(it.name) }
            .mapValues { (_, rows) -> rows.sumOf { it.stock } }
        return items.map { it.copy(stock = stock[normalize(it.name)] ?: 0.0) }
    }

    /** 搜索结果：药品字典 + 库存药，返回全部匹配药品。 */
    fun searchable(context: Context, query: String): List<Drug> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val stockMap = InventoryRepository.load(context)
            .groupBy { normalize(it.name) }
            .mapValues { (_, rows) -> rows.sumOf { it.stock } }
        val inventory = InventoryRepository.load(context)
            .groupBy { normalize(it.name) }
            .values
            .map { rows ->
                val first = rows.first()
                Drug(first.name, first.herb, first.displayUnit, stockMap[normalize(first.name)] ?: 0.0)
            }
        val dict = runCatching {
            com.example.ticketocr.ocr.DrugDictionary.entries().map { e ->
                Drug(e.name, e.herb, if (e.herb) "kg" else "盒", stockMap[normalize(e.name)] ?: 0.0)
            }
        }.getOrDefault(emptyList())
        val all = (dict + inventory).distinctBy { normalize(it.name) }
        return all.filter {
            com.example.ticketocr.ui.inventory.matchesDrug(it.name, q)
        }.sortedWith(compareByDescending<Drug> { isCommon(it.name) }.thenBy { it.stock }.thenBy { it.name })
    }

    /**
     * 价格表：key = 规范化药名|单位。
     * 市场均价来自“初始报价表 + 库存系统里的最新进货价”，每个报价/批次都参与平均；
     * 李燚峰均价来自江西康成、江西齐欣、江西康庆堂、江西信德四家公司报价。
     */
    fun prices(context: Context): Map<String, Price> {
        val f = priceFile(context)
        val defaultLi = listOf("江西康成", "江西齐欣", "江西康庆堂", "江西信德")
        // 价格文件缺失时仍要用库存里的进货价，不能直接返回空表。
        if (!f.exists()) return aggregateQuotes(inventoryQuotes(context), defaultLi)
        return runCatching {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            val quoteArr = root.optJSONArray("quotes")
            if (quoteArr == null || quoteArr.length() == 0) {
                // 兼容只有汇总字段的旧价格表；库存里的最新价优先覆盖同名/同单位汇总。
                val summary = pricesFromSummary(root)
                val fromStock = aggregateQuotes(inventoryQuotes(context), defaultLi)
                return@runCatching if (fromStock.isEmpty()) summary else summary + fromStock
            }

            val liCompanies = runCatching {
                val a = root.optJSONObject("liYifeng")?.optJSONArray("companies") ?: JSONArray()
                (0 until a.length()).mapNotNull { a.optString(it).trim().takeIf { s -> s.isNotBlank() } }
                    .ifEmpty { defaultLi }
            }.getOrDefault(defaultLi)

            // 每个报价/每个库存批次都参与平均，不再按供货商身份去重。
            val quotes = ArrayList<Quote>(quoteArr.length() + 64)
            for (i in 0 until quoteArr.length()) {
                val o = quoteArr.optJSONObject(i) ?: continue
                val price = o.optDouble("price", Double.NaN)
                if (price.isNaN() || price <= 0) continue
                val q = Quote(
                    name = o.optString("name").trim(),
                    unit = o.optString("unit").trim(),
                    supplier = o.optString("supplier").trim(),
                    manufacturer = o.optString("manufacturer").trim(),
                    price = price,
                )
                if (q.name.isNotBlank() && q.unit.isNotBlank()) quotes += q
            }
            quotes += inventoryQuotes(context)
            aggregateQuotes(quotes, liCompanies)
        }.getOrDefault(emptyMap())
    }

    private fun inventoryQuotes(context: Context): List<Quote> =
        InventoryRepository.load(context).mapNotNull { row ->
            if (row.costPrice <= 0) return@mapNotNull null
            val name = row.name.trim()
            if (name.isBlank()) return@mapNotNull null
            Quote(
                name = name,
                unit = row.displayUnit,
                supplier = row.supplier.trim(),
                manufacturer = row.manufacturer.trim(),
                price = row.costPrice,
            )
        }

    private fun aggregateQuotes(quotes: Collection<Quote>, liCompanies: List<String>): Map<String, Price> =
        quotes
            .groupBy { normalize(it.name) to it.unit }
            .mapValues { (_, group) ->
                val market = group.map { it.price }.average().round2()
                val li = group.filter { q ->
                    liCompanies.any { it in q.supplier || it in q.manufacturer }
                }.map { it.price }.takeIf { it.isNotEmpty() }?.average()?.round2()
                Price(market = market, li = li)
            }
            .mapKeys { (key, _) -> key.first + "|" + key.second }

    private data class Quote(
        val name: String,
        val unit: String,
        val supplier: String,
        val manufacturer: String,
        val price: Double,
    )

    private fun Double.round2(): Double = kotlin.math.round(this * 100.0) / 100.0

    /** 兼容只有汇总字段的旧价格表。 */
    private fun pricesFromSummary(root: JSONObject): Map<String, Price> {
        val arr = root.optJSONArray("drugs") ?: JSONArray()
        return buildMap {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("key").ifBlank { o.optString("name") }
                val unit = o.optString("unit")
                if (name.isBlank() || unit.isBlank()) continue
                put(
                    normalize(name) + "|" + unit,
                    Price(
                        market = if (o.isNull("marketAvg")) null else o.optDouble("marketAvg").takeIf { !it.isNaN() },
                        li = if (o.isNull("liAvg")) null else o.optDouble("liAvg").takeIf { !it.isNaN() },
                    ),
                )
            }
        }
    }

    fun priceOf(prices: Map<String, Price>, item: Item): Price? =
        priceOf(prices, item.name, item.unit)

    fun priceOf(prices: Map<String, Price>, name: String, unit: String): Price? =
        // 单位必须精确匹配；没有精确单位的报价在导入时已经被跳过，不能拿别的单位顶替。
        prices[normalize(name) + "|" + unit]
}

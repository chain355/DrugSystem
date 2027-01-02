package com.example.ticketocr.inventory

import android.content.Context
import com.example.ticketocr.ocr.DrugDictionary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 本地库存库：把票据明细导入为库存记录，供比价、查价、销库存、失效预警等功能复用。
 *
 * 规则（与业务口径一致）：
 *  - 西药按「名称 + 规格 + 供货商 + 生产厂家」定位，中药饮片按「名称 + 规格 + 供货商」定位；
 *  - 同一定位键再次进货时，进货价直接覆盖为最新市场价，库存累加；
 *  - 中药饮片按进货价推算建议零售价：一两（50g）= 进货价 ÷ 5，10g = 进货价 ÷ 25，保留一位小数；
 *  - 低库存阈值：常用西药 < 10、普通西药 < 5、常用中药 < 1、普通中药 < 0.5。
 */
object InventoryRepository {

    private const val FILE_NAME = "库存明细.json"

    /** 一条库存记录。 */
    data class Item(
        val name: String,
        val spec: String = "",
        val unit: String = "",
        val herb: Boolean = false,
        val common: Boolean = false,
        val supplier: String = "",
        val manufacturer: String = "",
        val batch: String = "",
        val expiry: String = "",
        val stock: Double = 0.0,
        val costPrice: Double = 0.0,
        val retail50: Double = 0.0,
        val retail10: Double = 0.0,
        val updatedAt: Long = 0L,
        /** 该库存绑定的追溯码（西药盒码，按顺序扣减；饮片为空）。 */
        val codes: List<String> = emptyList(),
    ) {
        val hasCodes: Boolean get() = codes.isNotEmpty()

        /** 库存分类名：常用 / 普通 × 西药 / 中药。 */
        val category: String
            get() = (if (common) "常用" else "普通") + (if (herb) "中药" else "西药")

        /** 页面展示单位：中药饮片固定 kg，西药固定盒（历史数据里的袋 / 瓶统一按此显示）。 */
        val displayUnit: String get() = if (herb) "kg" else "盒"

        /** 低库存阈值。 */
        val threshold: Double
            get() = when {
                herb && common -> 1.0
                herb -> 0.5
                common -> 10.0
                else -> 5.0
            }

        val lowStock: Boolean get() = stock < threshold
    }

    /** 待导入的一行明细（由结果页矩阵转换而来）。 */
    data class ImportRow(
        val name: String,
        val spec: String,
        val unit: String,
        val qty: Double,
        val price: Double,
        val supplier: String,
        val manufacturer: String,
        val batch: String,
        val expiry: String,
        val codes: List<String> = emptyList(),
    )

    /** 导入结果计数：新增 / 更新条数（用于结果页反馈）。 */
    data class Stats(val added: Int, val updated: Int) {
        val total: Int get() = added + updated
    }

    /**
     * 历史遗留的公开目录位置。数据现已统一存私有目录，仅在启动时做一次性迁移并清理。
     */
    private const val LEGACY_MIRROR_PATH = "/sdcard/000/AppData/TaskData/库存管理/库存明细.json"
    private const val LEGACY_LOG_MIRROR = "/sdcard/000/AppData/TaskData/库存管理/进货销售流水.json"
    private const val LEGACY_PRIVATE_INVENTORY = "inventory.json"
    private const val LEGACY_PRIVATE_LOGS = "inventory_logs.json"

    /** 进货 / 销售流水：每次入库、出库都留日期记录，供盘查。 */
    data class LogEntry(
        val at: Long,
        /** IN = 进货入库，OUT = 销售出库。 */
        val type: String,
        val name: String,
        val spec: String = "",
        val unit: String = "",
        val qty: Double = 0.0,
        val price: Double = 0.0,
        val supplier: String = "",
        val manufacturer: String = "",
        val batch: String = "",
        val expiry: String = "",
        val note: String = "",
        /** 同一次销售（可能跨多个厂家）共享的批次号，用于整单撤销。 */
        val saleId: String = "",
        /** 已被撤销的流水不再参与库存回滚。 */
        val undone: Boolean = false,
        /** 本次销售出库扣除的追溯码（无码药品为空）。 */
        val codes: List<String> = emptyList(),
    ) {
        val isIn: Boolean get() = type == "IN"
    }

    private const val LOG_FILE = "进货销售流水.json"

    /**
     * 私有文件定位：首次访问时把旧的私有文件名 / 公开目录镜像迁移进来，随后清理公开副本。
     * 迁移只做一次，之后数据只写私有目录。
     */
    private fun privateDataFile(
        context: Context,
        targetName: String,
        legacyPrivateName: String,
        legacyPublicPath: String,
    ): File {
        val target = File(context.filesDir, targetName)
        val public = File(legacyPublicPath)
        val legacyPrivate = File(context.filesDir, legacyPrivateName)
        if (target.exists()) {
            // 私有副本已存在：若它还是空表而公开目录有历史数据，则用公开数据补回，再清理副本。
            if (public.exists()) {
                runCatching {
                    val privateCount = JSONArray(target.readText(Charsets.UTF_8)).length()
                    val publicText = public.readText(Charsets.UTF_8)
                    val publicCount = JSONArray(publicText).length()
                    if (privateCount == 0 && publicCount > 0) target.writeText(publicText, Charsets.UTF_8)
                    public.delete()
                }
            }
            runCatching { if (legacyPrivate.exists()) legacyPrivate.delete() }
            return target
        }
        target.parentFile?.mkdirs()
        if (legacyPrivate.exists()) {
            runCatching { legacyPrivate.copyTo(target, overwrite = true); legacyPrivate.delete() }
        }
        if (!target.exists() && public.exists()) {
            runCatching { public.copyTo(target, overwrite = true); public.delete() }
        } else if (public.exists()) {
            runCatching { public.delete() }
        }
        return target
    }

    private fun logFile(context: Context): File =
        privateDataFile(context, LOG_FILE, LEGACY_PRIVATE_LOGS, LEGACY_LOG_MIRROR)

    /** App 启动时主动触发一次私有化迁移与公开目录清理。 */
    fun migrate(context: Context) {
        runCatching { file(context) }
        runCatching { logFile(context) }
    }

    @Synchronized
    fun logs(context: Context): List<LogEntry> {
        val f = logFile(context)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                LogEntry(
                    at = o.optLong("at", 0L),
                    type = o.optString("type"),
                    name = o.optString("name"),
                    spec = o.optString("spec"),
                    unit = o.optString("unit"),
                    qty = o.optDouble("qty", 0.0),
                    price = o.optDouble("price", 0.0),
                    supplier = o.optString("supplier"),
                    manufacturer = o.optString("manufacturer"),
                    batch = o.optString("batch"),
                    expiry = o.optString("expiry"),
                    note = o.optString("note"),
                    saleId = o.optString("saleId"),
                    undone = o.optBoolean("undone", false),
                    codes = o.optJSONArray("codes")?.let { arr ->
                        (0 until arr.length()).map { idx -> arr.optString(idx).trim() }
                            .filter { it.isNotEmpty() }.distinct()
                    }.orEmpty(),
                )
            }
        }.getOrDefault(emptyList()).sortedByDescending { it.at }
    }

    private fun appendLogs(context: Context, entries: List<LogEntry>) {
        if (entries.isEmpty()) return
        writeLogFile(context, logs(context) + entries)
    }

    /** 统一写流水 JSON：所有入口共享同一份字段清单，避免新增字段在撤销/改名路径丢失。 */
    private fun writeLogFile(context: Context, entries: List<LogEntry>) {
        val arr = JSONArray()
        entries.sortedBy { it.at }.forEach { e ->
            arr.put(
                JSONObject()
                    .put("at", e.at)
                    .put("type", e.type)
                    .put("name", e.name)
                    .put("spec", e.spec)
                    .put("unit", e.unit)
                    .put("qty", e.qty)
                    .put("price", e.price)
                    .put("supplier", e.supplier)
                    .put("manufacturer", e.manufacturer)
                    .put("batch", e.batch)
                    .put("expiry", e.expiry)
                    .put("note", e.note)
                    .put("saleId", e.saleId)
                    .put("undone", e.undone)
                    .put("codes", JSONArray(e.codes)),
            )
        }
        runCatching { logFile(context).writeText(arr.toString(), Charsets.UTF_8) }
    }

    private fun file(context: Context): File =
        privateDataFile(context, FILE_NAME, LEGACY_PRIVATE_INVENTORY, LEGACY_MIRROR_PATH)

    @Synchronized
    fun load(context: Context): List<Item> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Item(
                    name = o.optString("name"),
                    spec = o.optString("spec"),
                    unit = o.optString("unit"),
                    herb = o.optBoolean("herb"),
                    common = o.optBoolean("common"),
                    supplier = o.optString("supplier"),
                    manufacturer = o.optString("manufacturer"),
                    batch = o.optString("batch"),
                    expiry = o.optString("expiry"),
                    stock = o.optDouble("stock", 0.0),
                    costPrice = o.optDouble("costPrice", 0.0),
                    retail50 = o.optDouble("retail50", 0.0),
                    retail10 = o.optDouble("retail10", 0.0),
                    updatedAt = o.optLong("updatedAt", 0L),
                    codes = o.optJSONArray("codes")?.let { arr ->
                        (0 until arr.length()).map { idx -> arr.optString(idx).trim() }
                            .filter { it.isNotEmpty() }.distinct()
                    }.orEmpty(),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, items: List<Item>) {
        val arr = JSONArray()
        items.forEach { i ->
            arr.put(
                JSONObject()
                    .put("name", i.name)
                    .put("spec", i.spec)
                    .put("unit", i.unit)
                    .put("herb", i.herb)
                    .put("common", i.common)
                    .put("supplier", i.supplier)
                    .put("manufacturer", i.manufacturer)
                    .put("batch", i.batch)
                    .put("expiry", i.expiry)
                    .put("stock", i.stock)
                    .put("costPrice", i.costPrice)
                    .put("retail50", i.retail50)
                    .put("retail10", i.retail10)
                    .put("updatedAt", i.updatedAt)
                    .put("codes", JSONArray(i.codes)),
            )
        }
        runCatching { file(context).writeText(arr.toString(), Charsets.UTF_8) }
    }

    /**
     * 定位键：西药含厂家，饮片只含供货商；批号和效期也参与定位，
     * 保证同一来源的不同批次不会被合并成一条。
     */
    private fun keyOf(
        name: String,
        spec: String,
        supplier: String,
        manufacturer: String,
        herb: Boolean,
        batch: String,
        expiry: String,
    ): String =
        if (herb) "$name|$spec|$supplier|$batch|$expiry"
        else "$name|$spec|$supplier|$manufacturer|$batch|$expiry"

    /** 导入一批明细：已有记录累加库存、覆盖进货价；返回实际写入条数。 */
    @Synchronized
    fun import(context: Context, rows: List<ImportRow>): Stats {
        if (rows.isEmpty()) return Stats(0, 0)
        val list = load(context).toMutableList()
        val index = list.associateBy { keyOf(it.name, it.spec, it.supplier, it.manufacturer, it.herb, it.batch, it.expiry) }
            .toMutableMap()
        var added = 0
        var updated = 0
        val now = System.currentTimeMillis()
        val logEntries = mutableListOf<LogEntry>()
        rows.forEach { row ->
            val name = row.name.trim()
            if (name.isBlank() || name == "无") return@forEach
            val herb = DrugDictionary.isHerb(name)
            val common = DrugDictionary.isCommon(name)
            val key = keyOf(
                name,
                row.spec.trim(),
                row.supplier.trim(),
                row.manufacturer.trim(),
                herb,
                row.batch.trim(),
                row.expiry.trim(),
            )
            val price = if (row.price > 0) row.price else 0.0
            val old = index[key]
            val item = if (old == null) {
                Item(
                    name = name,
                    spec = row.spec.trim(),
                    unit = if (herb) "kg" else "盒",
                    herb = herb,
                    common = common,
                    supplier = row.supplier.trim(),
                    manufacturer = row.manufacturer.trim(),
                    batch = row.batch.trim(),
                    expiry = row.expiry.trim(),
                    stock = row.qty,
                    costPrice = price,
                    retail50 = retail(price, 5.0),
                    retail10 = retail(price, 25.0),
                    updatedAt = now,
                    codes = if (herb) emptyList() else row.codes.distinct(),
                )
            } else {
                // 同一定位键：库存累加，进货价按新票据覆盖为最新市场价。
                old.copy(
                    stock = old.stock + row.qty,
                    costPrice = if (price > 0) price else old.costPrice,
                    retail50 = if (price > 0) retail(price, 5.0) else old.retail50,
                    retail10 = if (price > 0) retail(price, 25.0) else old.retail10,
                    batch = row.batch.trim().ifBlank { old.batch },
                    expiry = row.expiry.trim().ifBlank { old.expiry },
                    unit = if (herb) "kg" else "盒",
                    updatedAt = now,
                    codes = if (herb) emptyList() else (old.codes + row.codes).distinct(),
                )
            }
            index[key] = item
            if (old == null) added += 1 else updated += 1
            // 每条进货明细都留一条 IN 流水（含日期），盘查时能还原进货批次与价格。
            logEntries += LogEntry(
                at = now,
                type = "IN",
                name = name,
                spec = row.spec.trim(),
                unit = if (herb) "kg" else "盒",
                qty = row.qty,
                price = price,
                supplier = row.supplier.trim(),
                manufacturer = row.manufacturer.trim(),
                batch = row.batch.trim(),
                expiry = row.expiry.trim(),
                codes = if (herb) emptyList() else row.codes.distinct(),
            )
        }
        save(context, index.values.sortedWith(compareBy({ it.category }, { it.name })))
        appendLogs(context, logEntries)
        return Stats(added, updated)
    }

    /**
     * 编辑一条库存记录：按原定位键找到原行后整体替换字段。
     * 改名/规格/来源/批号/效期后如果与另一条记录撞键，返回 false，避免静默合并丢数据。
     */
    @Synchronized
    fun updateItem(context: Context, original: Item, edited: Item): Boolean {
        val list = load(context).toMutableList()
        val oldKey = keyOf(
            original.name,
            original.spec,
            original.supplier,
            original.manufacturer,
            original.herb,
            original.batch,
            original.expiry,
        )
        val idx = list.indexOfFirst {
            keyOf(it.name, it.spec, it.supplier, it.manufacturer, it.herb, it.batch, it.expiry) == oldKey
        }
        if (idx < 0) return false
        val newKey = keyOf(
            edited.name,
            edited.spec,
            edited.supplier,
            edited.manufacturer,
            edited.herb,
            edited.batch,
            edited.expiry,
        )
        if (list.indices.any { i ->
                i != idx && keyOf(
                    list[i].name,
                    list[i].spec,
                    list[i].supplier,
                    list[i].manufacturer,
                    list[i].herb,
                    list[i].batch,
                    list[i].expiry,
                ) == newKey
            }
        ) return false
        list[idx] = edited.copy(updatedAt = System.currentTimeMillis())
        save(context, list.sortedWith(compareBy({ it.category }, { it.name })))
        // 库存变化后同步备货清单；改名时旧名也检查一次，避免旧条目悬挂。
        runCatching {
            val nameChanged = original.name.trim() != edited.name.trim()
            if (edited.stock < original.stock) {
                com.example.ticketocr.prep.PrepRepository.onStockDecreased(context, edited.name)
                if (nameChanged) com.example.ticketocr.prep.PrepRepository.onStockDecreased(context, original.name)
            } else if (edited.stock > original.stock) {
                com.example.ticketocr.prep.PrepRepository.onStockIncreased(context, edited.name)
                if (nameChanged) com.example.ticketocr.prep.PrepRepository.onStockIncreased(context, original.name)
            }
        }
        return true
    }

    /** 库存文件的最后写入时间；0 表示从未导入。 */
    fun lastModified(context: Context): Long = file(context).lastModified()

    /** 按本次销售数量从库存码列表头部分离出要写入销售流水的追溯码。 */
    private fun splitCodes(item: Item, qty: Double, remainingStock: Double): Pair<List<String>, List<String>> {
        val codes = item.codes
        if (codes.isEmpty() || item.herb) return emptyList<String>() to emptyList()
        if (remainingStock <= 1e-9) return codes.toList() to emptyList()
        val count = qty.roundToInt().coerceAtLeast(1).coerceAtMost(codes.size)
        return codes.take(count) to codes.drop(count)
    }

    /**
     * 销售出库：按定位键扣减库存并写一条 OUT 流水（带日期）。
     * @return 更新后的条目；数量非法或库存不足时返回 null。
     */
    @Synchronized
    fun sell(context: Context, target: Item, qty: Double, note: String = "", at: Long = System.currentTimeMillis()): Item? {
        if (qty <= 0) return null
        val list = load(context).toMutableList()
        val key = keyOf(
            target.name,
            target.spec,
            target.supplier,
            target.manufacturer,
            target.herb,
            target.batch,
            target.expiry,
        )
        val idx = list.indexOfFirst {
            keyOf(it.name, it.spec, it.supplier, it.manufacturer, it.herb, it.batch, it.expiry) == key
        }
        if (idx < 0) return null
        val old = list[idx]
        if (qty > old.stock) return null
        val remaining = (old.stock - qty).coerceAtLeast(0.0)
        val (soldCodes, leftCodes) = splitCodes(old, qty, remaining)
        val newItem = old.copy(stock = remaining, codes = leftCodes, updatedAt = at)
        list[idx] = newItem
        save(context, list.sortedWith(compareBy({ it.category }, { it.name })))
        appendLogs(
            context,
            listOf(
                LogEntry(
                    at = at,
                    type = "OUT",
                    name = old.name,
                    spec = old.spec,
                    unit = old.unit,
                    qty = qty,
                    price = old.costPrice,
                    supplier = old.supplier,
                    manufacturer = old.manufacturer,
                    batch = old.batch,
                    expiry = old.expiry,
                    note = note,
                    codes = soldCodes,
                ),
            ),
        )
        runCatching { com.example.ticketocr.prep.PrepRepository.onStockDecreased(context, old.name) }
        return newItem
    }


    /**
     * 指定来源出库：只扣用户选中的厂商/供货商那一行，不跨来源、不按近效期分摊。
     * 库存不足或该行不存在时返回 null。
     */
    @Synchronized
    fun sellExact(
        context: Context,
        target: Item,
        qty: Double,
        note: String = "",
        at: Long = System.currentTimeMillis(),
    ): SaleResult? {
        if (qty <= 0) return null
        val list = load(context).toMutableList()
        val key = keyOf(
            target.name,
            target.spec,
            target.supplier,
            target.manufacturer,
            target.herb,
            target.batch,
            target.expiry,
        )
        val idx = list.indexOfFirst {
            keyOf(it.name, it.spec, it.supplier, it.manufacturer, it.herb, it.batch, it.expiry) == key
        }
        if (idx < 0) return null
        val old = list[idx]
        if (qty > old.stock + 1e-9) return null
        val saleId = "S$at-${(1000..9999).random()}"
        val remaining = (old.stock - qty).coerceAtLeast(0.0)
        val (soldCodes, leftCodes) = splitCodes(old, qty, remaining)
        list[idx] = old.copy(stock = remaining, codes = leftCodes, updatedAt = at)
        save(context, list.sortedWith(compareBy({ it.category }, { it.name })))
        appendLogs(
            context,
            listOf(
                LogEntry(
                    at = at,
                    type = "OUT",
                    name = old.name,
                    spec = old.spec,
                    unit = old.displayUnit,
                    qty = qty,
                    price = old.costPrice,
                    supplier = old.supplier,
                    manufacturer = old.manufacturer,
                    batch = old.batch,
                    expiry = old.expiry,
                    note = note,
                    saleId = saleId,
                    codes = soldCodes,
                ),
            ),
        )
        runCatching { com.example.ticketocr.prep.PrepRepository.onStockDecreased(context, old.name) }
        return SaleResult(saleId, listOf(SalePlanLine(old, qty)), old.stock)
    }

    /** 一次销售计划里的一行：从某个来源扣多少。 */
    data class SalePlanLine(val item: Item, val qty: Double)

    /** 销售结果：跨来源时调用方可据此提示用户。 */
    data class SaleResult(
        val saleId: String,
        val lines: List<SalePlanLine>,
        val totalBefore: Double,
    ) {
        val crossSource: Boolean get() = lines.size > 1
    }

    /** 效期排序权重：yyyy-MM-dd 升序，空效期排最后，保证近效期优先扣减。 */
    private fun expiryRank(expiry: String): Long {
        val text = expiry.trim()
        if (text.isBlank()) return Long.MAX_VALUE
        return runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).parse(text)?.time ?: Long.MAX_VALUE
        }.getOrDefault(Long.MAX_VALUE)
    }

    /** 按药名精确匹配（不接受前缀相同）生成扣减计划：近效期优先，不足时顺延下一个来源。 */
    fun planSale(items: List<Item>, name: String, qty: Double): List<SalePlanLine> {
        if (qty <= 0) return emptyList()
        val target = name.trim()
        val rows = items.filter { it.name.trim() == target && it.stock > 0 }
            .sortedWith(compareBy({ expiryRank(it.expiry) }, { it.expiry }, { it.costPrice }))
        var remain = qty
        val plan = mutableListOf<SalePlanLine>()
        rows.forEach { item ->
            if (remain <= 0) return@forEach
            val take = minOf(item.stock, remain)
            if (take > 0) {
                plan += SalePlanLine(item, take)
                remain -= take
            }
        }
        return if (remain > 1e-9) emptyList() else plan
    }

    /**
     * 销库存：按药名跨来源扣减。
     *  - 默认近效期优先，单来源不足自动分摊到下一个来源；
     *  - 药名总量归零时，把同名所有来源一并清零（历史数据对不上时以总量为准）；
     *  - 每次销售写一组同 saleId 的 OUT 流水，便于整单撤销。
     */
    @Synchronized
    fun sellAcross(
        context: Context,
        name: String,
        qty: Double,
        note: String = "",
        at: Long = System.currentTimeMillis(),
    ): SaleResult? {
        if (qty <= 0) return null
        val list = load(context).toMutableList()
        val plan = planSale(list, name, qty)
        if (plan.isEmpty()) return null
        val totalBefore = list.filter { it.name.trim() == name.trim() }.sumOf { it.stock }
        val saleId = "S$at-${(1000..9999).random()}"
        val soldCodesList = mutableListOf<List<String>>()
        plan.forEach { line ->
            val idx = list.indexOfFirst {
                keyOf(it.name, it.spec, it.supplier, it.manufacturer, it.herb, it.batch, it.expiry) ==
                    keyOf(
                        line.item.name,
                        line.item.spec,
                        line.item.supplier,
                        line.item.manufacturer,
                        line.item.herb,
                        line.item.batch,
                        line.item.expiry,
                    )
            }
            if (idx >= 0) {
                val current = list[idx]
                val remaining = (current.stock - line.qty).coerceAtLeast(0.0)
                val (soldCodes, leftCodes) = splitCodes(current, line.qty, remaining)
                soldCodesList.add(soldCodes)
                list[idx] = current.copy(stock = remaining, codes = leftCodes, updatedAt = at)
            } else {
                soldCodesList.add(emptyList())
            }
        }
        val remainingTotal = list.filter { it.name.trim() == name.trim() }.sumOf { it.stock }
        if (remainingTotal <= 1e-9) {
            for (i in list.indices) {
                if (list[i].name.trim() == name.trim()) {
                    list[i] = list[i].copy(stock = 0.0, codes = emptyList(), updatedAt = at)
                }
            }
        }
        save(context, list.sortedWith(compareBy({ it.category }, { it.name })))
        appendLogs(
            context,
            plan.mapIndexed { index, line ->
                LogEntry(
                    at = at,
                    type = "OUT",
                    name = line.item.name,
                    spec = line.item.spec,
                    unit = line.item.displayUnit,
                    qty = line.qty,
                    price = line.item.costPrice,
                    supplier = line.item.supplier,
                    manufacturer = line.item.manufacturer,
                    batch = line.item.batch,
                    expiry = line.item.expiry,
                    note = note,
                    saleId = saleId,
                    codes = soldCodesList.getOrElse(index) { emptyList() },
                )
            },
        )
        runCatching { com.example.ticketocr.prep.PrepRepository.onStockDecreased(context, name) }
        return SaleResult(saleId, plan, totalBefore)
    }

    /** 撤销整单销售：按 saleId 把数量加回对应来源，并标记流水已撤销。 */
    @Synchronized
    fun undoSale(context: Context, saleId: String): Boolean {
        if (saleId.isBlank()) return false
        val allLogs = logs(context)
        val outs = allLogs.filter { it.saleId == saleId && !it.isIn && !it.undone }
        if (outs.isEmpty()) return false
        val list = load(context).toMutableList()
        outs.forEach { log ->
            val idx = list.indexOfFirst {
                it.name.trim() == log.name.trim() && it.spec == log.spec &&
                    it.supplier == log.supplier && it.manufacturer == log.manufacturer &&
                    it.batch == log.batch && it.expiry == log.expiry
            }
            if (idx >= 0) {
                list[idx] = list[idx].copy(
                    stock = list[idx].stock + log.qty,
                    codes = (list[idx].codes + log.codes).distinct(),
                )
            }
        }
        save(context, list.sortedWith(compareBy({ it.category }, { it.name })))
        // 撤销整单后立刻同步备货状态，不用等下次进入备货页再扫描。
        outs.map { it.name }.distinct().forEach { name ->
            runCatching { com.example.ticketocr.prep.PrepRepository.onStockIncreased(context, name) }
        }
        // 重写流水：同 saleId 的记录标记 undone。
        val rewritten = allLogs.map { if (it.saleId == saleId) it.copy(undone = true) else it }
        writeLogFile(context, rewritten)
        return true
    }

    /** 撤销单条销售流水：只把这一笔数量加回，同单其他药品保留。 */
    @Synchronized
    fun undoLogEntry(context: Context, entry: LogEntry): Boolean {
        if (entry.isIn || entry.undone) return false
        val allLogs = logs(context)
        val idx = allLogs.indexOfFirst {
            it.at == entry.at && it.type == entry.type && it.name == entry.name &&
                it.spec == entry.spec && it.supplier == entry.supplier &&
                it.manufacturer == entry.manufacturer && it.qty == entry.qty &&
                it.batch == entry.batch && it.expiry == entry.expiry &&
                (entry.saleId.isBlank() || it.saleId == entry.saleId) && !it.undone
        }
        if (idx < 0) return false
        val list = load(context).toMutableList()
        val target = list.indexOfFirst {
            it.name.trim() == entry.name.trim() && it.spec == entry.spec &&
                it.supplier == entry.supplier && it.manufacturer == entry.manufacturer &&
                it.batch == entry.batch && it.expiry == entry.expiry
        }
        // 找不到原批次/效期的库存行时不能只把流水标撤销，否则会出现“流水已撤、库存没回”的账实不符。
        if (target < 0) return false
        list[target] = list[target].copy(
            stock = list[target].stock + entry.qty,
            codes = (list[target].codes + entry.codes).distinct(),
        )
        save(context, list.sortedWith(compareBy({ it.category }, { it.name })))
        runCatching { com.example.ticketocr.prep.PrepRepository.onStockIncreased(context, entry.name) }
        val rewritten = allLogs.toMutableList()
        rewritten[idx] = rewritten[idx].copy(undone = true)
        writeLogFile(context, rewritten)
        return true
    }

    /** 字典改名 / 常用属性调整后，批量更新库存与流水里的药品信息。 */
    @Synchronized
    fun replaceDrug(context: Context, oldName: String, newName: String, herb: Boolean, common: Boolean): Int {
        val oldTrim = oldName.trim()
        val newTrim = newName.trim()
        if (oldTrim.isEmpty() || newTrim.isEmpty()) return 0
        val list = load(context)
        var changed = 0
        val updated = list.map { item ->
            if (item.name.trim() != oldTrim) item
            else {
                changed++
                item.copy(
                    name = newTrim,
                    herb = herb,
                    common = common,
                    unit = if (herb) "kg" else "盒",
                    codes = if (herb) emptyList() else item.codes,
                )
            }
        }
        if (changed > 0) save(context, updated.sortedWith(compareBy({ it.category }, { it.name })))
        replaceLogs(context) { log ->
            if (log.name.trim() == oldTrim) log.copy(name = newTrim, unit = if (herb) "kg" else "盒") else log
        }
        return changed
    }

    /** 字典删除药品后，同步移除库存里的同名记录（流水保留，便于追溯）。 */
    @Synchronized
    fun removeDrug(context: Context, name: String): Int {
        val target = name.trim()
        if (target.isEmpty()) return 0
        val list = load(context)
        val kept = list.filterNot { it.name.trim() == target }
        val removed = list.size - kept.size
        if (removed > 0) save(context, kept)
        return removed
    }

    /** 企业改名后，同步替换库存与流水里的供货商 / 生产厂家。 */
    @Synchronized
    fun replaceCompany(context: Context, oldName: String, newName: String): Int {
        val oldTrim = oldName.trim()
        val newTrim = newName.trim()
        if (oldTrim.isEmpty() || newTrim.isEmpty()) return 0
        var changed = 0
        val list = load(context).map { item ->
            val supplierHit = item.supplier.trim() == oldTrim
            val makerHit = item.manufacturer.trim() == oldTrim
            if (!supplierHit && !makerHit) item
            else {
                changed++
                item.copy(
                    supplier = if (supplierHit) newTrim else item.supplier,
                    manufacturer = if (makerHit) newTrim else item.manufacturer,
                )
            }
        }
        if (changed > 0) save(context, list.sortedWith(compareBy({ it.category }, { it.name })))
        replaceLogs(context) { log ->
            log.copy(
                supplier = if (log.supplier.trim() == oldTrim) newTrim else log.supplier,
                manufacturer = if (log.manufacturer.trim() == oldTrim) newTrim else log.manufacturer,
            )
        }
        return changed
    }

    /** 重写流水文件（保持私有目录存储）。 */
    private fun replaceLogs(context: Context, transform: (LogEntry) -> LogEntry) {
        val rewritten = logs(context).map(transform)
        writeLogFile(context, rewritten)
    }

    /** 建议零售价：进货价 ÷ 除数，保留一位小数。 */
    private fun retail(price: Double, divisor: Double): Double {
        if (price <= 0) return 0.0
        return (price / divisor * 10).roundToLong() / 10.0
    }
}

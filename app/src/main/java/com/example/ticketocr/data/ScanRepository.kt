package com.example.ticketocr.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 追溯码本地仓储。
 *
 * 私有目录：`filesDir/scan_codes/sessions.json`。
 * 每次在相机页提交一批照片识别出的追溯码归为一个合集；合集内相同码自动去重，
 * 并保留本次提交的原始照片路径，供结果页照片条与历史回顾使用。
 */
class ScanRepository(private val context: Context) {

    private val root: File = File(context.filesDir, "scan_codes").apply { mkdirs() }
    private val imagesDir: File = File(root, "images").apply { mkdirs() }
    private val file: File = File(root, "sessions.json")

    private val sessions = mutableListOf<ScanSession>()

    init {
        load()
    }

    fun listSessions(): List<ScanSession> =
        sessions.sortedByDescending { it.startedAt }

    fun getSession(id: String): ScanSession? = sessions.firstOrNull { it.id == id }

    /** 提交一批照片与解码出的码，新建一个合集落盘；码按出现顺序去重，保留首个归属照片。 */
    fun saveBatch(
        paths: List<String>,
        codes: List<Pair<String, Int>>,
        purpose: String = ScanPurpose.NORMAL,
    ): ScanSession {
        val now = System.currentTimeMillis()
        val id = "s_$now"
        val distinct = linkedMapOf<String, Int>()
        codes.forEach { (value, index) ->
            val v = value.trim()
            if (v.isNotEmpty() && !distinct.containsKey(v)) distinct[v] = index
        }
        // 照片从缓存目录复制到私有持久目录，避免系统存储紧张回收导致历史图片不可查。
        val persistedPaths = persistImages(id, paths)
        val session = ScanSession(
            id = id,
            startedAt = now,
            codes = distinct.map { ScanCode(it.key, now, it.value) },
            imagePaths = persistedPaths,
            purpose = purpose,
        )
        sessions.add(session)
        persist()
        return session
    }

    /**
     * 向既有合集末尾追加一批照片与解码结果：新照片续接在原照片之后，
     * 新码按批次内相对下标映射到合集末尾，跳过与既有码重复的值。
     */
    fun appendBatch(
        sessionId: String,
        paths: List<String>,
        codes: List<Pair<String, Int>>,
    ): ScanSession? {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return null
        val baseIndex = session.imagePaths.size
        val imgDir = File(imagesDir, sessionId).apply { mkdirs() }
        val appendedPaths = paths.mapIndexed { offset, src ->
            val srcFile = File(src)
            val ext = srcFile.extension.ifBlank { "jpg" }
            val dst = File(imgDir, "${baseIndex + offset}.$ext")
            val copied = runCatching {
                if (srcFile.exists()) srcFile.copyTo(dst, overwrite = true)
                dst.exists()
            }.getOrDefault(false)
            if (copied) {
                deleteIfCacheTemp(srcFile)
                dst.absolutePath
            } else src
        }
        val seen = session.codes.map { it.value.trim() }.toMutableSet()
        val appendedCodes = mutableListOf<ScanCode>()
        codes.forEach { (value, localIndex) ->
            val v = value.trim()
            if (v.isNotEmpty() && seen.add(v)) {
                appendedCodes.add(ScanCode(v, System.currentTimeMillis(), baseIndex + localIndex))
            }
        }
        val updated = session.copy(
            imagePaths = session.imagePaths + appendedPaths,
            codes = session.codes + appendedCodes,
        )
        sessions[sessions.indexOf(session)] = updated
        persist()
        return updated
    }

    /** 把合集照片复制到 `images/<合集id>/`；源图缺失时回退原路径，保证记录不丢。 */
    private fun persistImages(sessionId: String, paths: List<String>): List<String> {
        val imgDir = File(imagesDir, sessionId).apply { mkdirs() }
        return paths.mapIndexed { index, src ->
            val srcFile = File(src)
            val ext = srcFile.extension.ifBlank { "jpg" }
            val dst = File(imgDir, "$index.$ext")
            val copied = runCatching {
                if (srcFile.exists()) srcFile.copyTo(dst, overwrite = true)
                dst.exists()
            }.getOrDefault(false)
            if (copied) {
                deleteIfCacheTemp(srcFile)
                dst.absolutePath
            } else src
        }
    }

    /** 仅当源图位于缓存目录时删除（持久目录文件不动），回收抓拍/导入临时件。 */
    private fun deleteIfCacheTemp(file: File) {
        runCatching {
            val cacheRoot = context.cacheDir.canonicalPath
            if (file.canonicalPath.startsWith(cacheRoot)) file.delete()
        }
    }

    /** 批量回写合集码值（用户编辑后保存）；数量不一致时按现有码列表收敛。 */
    fun updateCodes(sessionId: String, values: List<String>) {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        val codes = session.codes.mapIndexed { i, code ->
            code.copy(value = values.getOrElse(i) { code.value }.trim())
        }
        val updated = session.copy(codes = codes)
        sessions[sessions.indexOf(session)] = updated
        persist()
    }

    /** 回写合集内指定下条码值（用户编辑后保存）。 */
    fun updateCode(sessionId: String, index: Int, value: String) {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        val codes = session.codes.toMutableList()
        if (index in codes.indices) {
            codes[index] = codes[index].copy(value = value.trim())
        }
        val updated = session.copy(codes = codes)
        sessions[sessions.indexOf(session)] = updated
        persist()
    }

    /**
     * 删除合集内指定下标对应的照片；归属被删图的追溯码一并移除，
     * 剩余图的归属下标按新顺序重映射，避免图—码对应错乱。无明确归属（-1）的码保留。
     */
    fun deleteImages(sessionId: String, indexes: Set<Int>) {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        // 同步删除被移除照片的持久文件。
        indexes.forEach { idx ->
            session.imagePaths.getOrNull(idx)?.let { runCatching { File(it).delete() } }
        }
        val remaining = session.imagePaths.indices.filter { it !in indexes }
        val oldToNew = remaining.mapIndexed { newIdx, oldIdx -> oldIdx to newIdx }.toMap()
        val images = remaining.map { session.imagePaths[it] }
        val codes = session.codes.mapNotNull { code ->
            if (code.imageIndex < 0) code
            else oldToNew[code.imageIndex]?.let { code.copy(imageIndex = it) }
        }
        val updated = session.copy(imagePaths = images, codes = codes)
        sessions[sessions.indexOf(session)] = updated
        persist()
    }

    /** 刷新重解码后替换合集内的码列表，保留各码归属照片。 */
    fun replaceCodes(sessionId: String, codes: List<Pair<String, Int>>) {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        val now = System.currentTimeMillis()
        val distinct = linkedMapOf<String, Int>()
        codes.forEach { (value, index) ->
            val v = value.trim()
            if (v.isNotEmpty() && !distinct.containsKey(v)) distinct[v] = index
        }
        val updated = session.copy(codes = distinct.map { ScanCode(it.key, now, it.value) })
        sessions[sessions.indexOf(session)] = updated
        persist()
    }

    /**
     * 手动给指定照片补录一条追溯码；同值已存在则不重复添加。返回是否写入成功。
     * 插入位置按照片分组：该图已有码则插到其码组末尾；该图无码则插到最近前一张有码照片
     * 的码组末尾；首图无码则插到总列表开头。
     */
    fun addCode(sessionId: String, imageIndex: Int, value: String): Boolean {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return false
        val v = value.trim()
        if (v.isEmpty() || session.codes.any { it.value == v }) return false
        val codes = session.codes
        val insertAt = codes.indexOfLast { it.imageIndex == imageIndex }.let { same ->
            if (same >= 0) same + 1
            else {
                val prevPhoto = codes.filter { it.imageIndex in 0 until imageIndex }
                    .maxOfOrNull { it.imageIndex }
                if (prevPhoto == null) 0
                else codes.indexOfLast { it.imageIndex == prevPhoto } + 1
            }
        }
        val next = codes.toMutableList().apply {
            add(insertAt.coerceIn(0, size), ScanCode(v, System.currentTimeMillis(), imageIndex))
        }
        val updated = session.copy(codes = next)
        sessions[sessions.indexOf(session)] = updated
        persist()
        return true
    }

    /** 删除合集内指定下标的单条记录。 */
    fun deleteCode(sessionId: String, index: Int) {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        val codes = session.codes.filterIndexed { i, _ -> i != index }
        val updated = session.copy(codes = codes)
        val pos = sessions.indexOf(session)
        if (codes.isEmpty()) {
            sessions.removeAt(pos)
            deleteImageDir(sessionId)
        } else {
            sessions[pos] = updated
        }
        persist()
    }

    /** 删除整个合集及其持久照片目录。 */
    fun deleteSession(id: String) {
        sessions.removeAll { it.id == id }
        deleteImageDir(id)
        persist()
    }

    /** 清理保留期（默认 7 天）之前的合集及其照片。 */
    fun cleanupExpired(retentionDays: Int = 7) {
        val cutoff = System.currentTimeMillis() - retentionDays * DAY_MILLIS
        val expired = sessions.filter { it.startedAt < cutoff }
        if (expired.isEmpty()) return
        expired.forEach { deleteImageDir(it.id) }
        sessions.removeAll { it.startedAt < cutoff }
        persist()
    }

    /** 设置页手动清理全部追溯码合集及其持久照片。 */
    fun clearAll() {
        sessions.toList().forEach { deleteImageDir(it.id) }
        sessions.clear()
        imagesDir.listFiles()?.forEach { dir ->
            if (!RetentionPolicy.keepProtected(dir)) runCatching { dir.deleteRecursively() }
        }
        persist()
    }

    /** 旧版本记录的照片仍在缓存目录：文件尚在时迁入持久目录，已被回收的保留记录条目。 */
    fun migrateLegacyImages() {
        var changed = false
        sessions.forEach { session ->
            val imgDir = File(imagesDir, session.id).apply { mkdirs() }
            val migrated = session.imagePaths.mapIndexed { index, src ->
                val srcFile = File(src)
                val inPersistent = src.startsWith(imagesDir.absolutePath)
                if (!inPersistent && srcFile.exists()) {
                    val ext = srcFile.extension.ifBlank { "jpg" }
                    val dst = File(imgDir, "$index.$ext")
                    runCatching { srcFile.copyTo(dst, overwrite = true) }
                    if (dst.exists()) { changed = true; dst.absolutePath } else src
                } else src
            }
            if (migrated != session.imagePaths) {
                val pos = sessions.indexOf(session)
                sessions[pos] = session.copy(imagePaths = migrated)
                changed = true
            }
        }
        if (changed) persist()
    }

    private fun deleteImageDir(sessionId: String) {
        val dir = File(imagesDir, sessionId)
        if (RetentionPolicy.keepProtected(dir)) return
        runCatching { dir.deleteRecursively() }
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val arr = json.optJSONArray("sessions") ?: return
            sessions.clear()
            (0 until arr.length()).forEach { i ->
                val obj = arr.getJSONObject(i)
                val codesArr = obj.optJSONArray("codes")
                val codes = (0 until (codesArr?.length() ?: 0)).map { c ->
                    val cObj = codesArr!!.getJSONObject(c)
                    ScanCode(
                        cObj.optString("value"),
                        cObj.optLong("at"),
                        cObj.optInt("imageIndex", -1),
                    )
                }
                val images = obj.optJSONArray("imagePaths")?.let { imgs ->
                    (0 until imgs.length()).map { imgs.optString(it) }
                }.orEmpty()
                sessions.add(
                    ScanSession(
                        id = obj.optString("id"),
                        startedAt = obj.optLong("startedAt"),
                        codes = codes,
                        imagePaths = images,
                        purpose = obj.optString("purpose", ScanPurpose.NORMAL).ifBlank { ScanPurpose.NORMAL },
                    ),
                )
            }
        }
    }

    private fun persist() {
        runCatching {
            val arr = JSONArray()
            sessions.forEach { session ->
                val sessionObj = JSONObject()
                sessionObj.put("id", session.id)
                sessionObj.put("startedAt", session.startedAt)
                val codesArr = JSONArray()
                session.codes.forEach { code ->
                    val codeObj = JSONObject()
                    codeObj.put("value", code.value)
                    codeObj.put("at", code.at)
                    codeObj.put("imageIndex", code.imageIndex)
                    codesArr.put(codeObj)
                }
                sessionObj.put("codes", codesArr)
                sessionObj.put("imagePaths", JSONArray(session.imagePaths))
                sessionObj.put("purpose", session.purpose)
                arr.put(sessionObj)
            }
            val rootObj = JSONObject()
            rootObj.put("sessions", arr)
            file.writeText(rootObj.toString(2), Charsets.UTF_8)
        }
    }

    companion object {
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}

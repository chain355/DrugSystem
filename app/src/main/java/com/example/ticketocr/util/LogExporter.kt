package com.example.ticketocr.util

import android.content.Context
import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 把崩溃日志、OCR 诊断日志与最近识别的原始票据照片合并打包为 zip，便于回传复现测试。
 *
 * 压缩包结构：
 *  - `logs/00_导出说明.txt`  导出信息与图片清单
 *  - `logs/crash.log` / `crash-history.log` / `ocr-debug.log`  各诊断日志原文
 *  - `images/NN_<原名>`      最近记录关联的原始照片（限量 [MAX_IMAGES] 张，按识别时间倒序）
 *  - `traces/<合集>/NN.jpg`  最近追溯码合集的原图（限量 [MAX_TRACE_SESSIONS] 个合集 /
 *                            [MAX_TRACE_IMAGES] 张），配套 `logs/trace-sessions.txt` 写明
 *                            每张图识别出了哪些码，便于逐图核对漏码
 *
 * 需要“所有文件访问”权限（[PermissionUtil.hasAllFilesAccess]）；该授权一次授予后长期有效。
 */
object LogExporter {

    /** 导出类型：扫描识别链路 / 其他功能（崩溃与运行记录）。 */
    enum class Kind(val label: String) {
        SCAN("扫描类日志"),
        OTHER("其他功能日志"),
    }

    sealed interface Result {
        data class Success(val file: File) : Result
        data class Failure(val message: String) : Result
    }

    private const val TARGET_DIR = "000/Cache/扫一扫日志"
    private const val CRASH_LATEST = "crash.log"
    private const val CRASH_HISTORY = "crash-history.log"
    private const val OCR_DEBUG = "ocr-debug.log"
    private const val CORRECTION = "corrections.log"
    private const val PERF = "frame-perf.log"
    private const val TICKETS_DIR = "tickets"
    private const val RECORD_FILE = "record.json"

    /** 打包原图数量上限，避免压缩包过大。 */
    private const val MAX_IMAGES = 24

    /** 追溯码原图：最多打包几个合集 / 多少张图（追溯码图普遍比票据图小，额度单独给）。 */
    private const val MAX_TRACE_SESSIONS = 8
    private const val MAX_TRACE_IMAGES = 24

    fun export(context: Context, kind: Kind = Kind.SCAN): Result {
        if (!PermissionUtil.hasAllFilesAccess()) {
            return Result.Failure("尚未授予文件访问权限")
        }
        return runCatching {
            OcrDebugLog.flush(context)
            FramePerfLog.flush(context)
            val sourceDir = context.getExternalFilesDir(null) ?: context.filesDir

            val logFiles = linkedMapOf<String, File>().apply {
                put("crash.log", File(sourceDir, CRASH_LATEST))
                if (kind == Kind.SCAN) {
                    put("ocr-debug.log", File(sourceDir, OCR_DEBUG))
                    put("corrections.log", File(sourceDir, CORRECTION))
                    put("frame-perf.log", File(sourceDir, PERF))
                } else {
                    put("crash-history.log", File(sourceDir, CRASH_HISTORY))
                    put("frame-perf.log", File(sourceDir, PERF))
                }
            }

            val images = if (kind == Kind.SCAN) collectRecentImages(context) else emptyList()
            // 追溯码原图单独打包：光有待核码值没有原图，事后没法判断“这张图本该出几个码”。
            val traces = if (kind == Kind.SCAN) collectTraceSessions(context) else emptyList()
            val traceImageCount = traces.sumOf { it.images.size }

            val targetDir = File(Environment.getExternalStorageDirectory(), TARGET_DIR)
            targetDir.mkdirs()
            if (!targetDir.isDirectory) {
                return Result.Failure("无法创建目录：${targetDir.absolutePath}")
            }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val prefix = if (kind == Kind.SCAN) "票据日志" else "功能日志"
            val target = File(targetDir, "${prefix}_$stamp.zip")

            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                val header = buildString {
                    appendLine("票据信息提取 · ${kind.label}导出")
                    appendLine("导出时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}")
                    appendLine("设备：${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}")
                    appendLine("打包原图：${images.size} 张（上限 $MAX_IMAGES）")
                    appendLine(
                        "追溯码原图：$traceImageCount 张 / ${traces.size} 个合集" +
                            "（上限 $MAX_TRACE_IMAGES 张 / $MAX_TRACE_SESSIONS 合集）",
                    )
                    appendLine()
                    images.forEachIndexed { i, p -> appendLine("images/${i + 1}_${File(p).name}") }
                    traces.forEach { t ->
                        appendLine("traces/${t.id}/ 共 ${t.images.size} 张，码 ${t.codes.size} 个")
                    }
                }
                zip.putText("logs/00_导出说明.txt", header)
                if (kind == Kind.OTHER) {
                    zip.putText(
                        "logs/app-state.txt",
                        buildString {
                            val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
                            appendLine("应用：青柴药库 ${pkg.versionName} (${pkg.longVersionCode})")
                            appendLine("库存记录：${com.example.ticketocr.inventory.InventoryRepository.load(context).size} 条")
                            appendLine("流水记录：${com.example.ticketocr.inventory.InventoryRepository.logs(context).size} 条")
                            appendLine("票据记录：${com.example.ticketocr.data.RecordRepository(context).listAll().size} 条")
                        },
                    )
                }

                logFiles.forEach { (label, file) ->
                    val content = if (file.exists() && file.length() > 0) file.readText() else "（无）"
                    zip.putText("logs/$label", content)
                }

                images.forEachIndexed { i, path ->
                    val src = File(path)
                    if (src.exists()) {
                        zip.putFile("images/${i + 1}_${src.name}", src)
                    }
                }

                if (traces.isNotEmpty()) {
                    zip.putText("logs/trace-sessions.txt", buildTraceManifest(traces))
                    traces.forEach { t ->
                        t.images.forEachIndexed { i, path ->
                            val src = File(path)
                            if (src.exists()) zip.putFile("traces/${t.id}/${i + 1}_${src.name}", src)
                        }
                    }
                }
            }
            Result.Success(target)
        }.getOrElse { Result.Failure(it.message ?: "日志导出失败") }
    }

    /** 一个待打包的追溯码合集：合集信息 + 已限量的原图 + 图—码对应关系。 */
    private data class TraceBundle(
        val id: String,
        val startedAt: Long,
        val images: List<String>,
        val codes: List<com.example.ticketocr.data.ScanCode>,
    )

    /** 采集最近的追溯码合集（含原图）；合集与图片数量分别限量。 */
    private fun collectTraceSessions(context: Context): List<TraceBundle> {
        val sessions = runCatching {
            com.example.ticketocr.data.ScanRepository(context)
                .listSessions()
                .sortedByDescending { it.startedAt }
        }.getOrDefault(emptyList())

        val out = mutableListOf<TraceBundle>()
        var budget = MAX_TRACE_IMAGES
        for (session in sessions) {
            if (out.size >= MAX_TRACE_SESSIONS || budget <= 0) break
            val images = session.imagePaths.filter { it.isNotBlank() && File(it).exists() }
            if (images.isEmpty()) continue
            val kept = images.take(budget)
            if (kept.isEmpty()) continue
            budget -= kept.size
            // 图片被截断时按新下标重映射码归属，避免打包出去的码指到不存在的图。
            val remap = images.take(kept.size).withIndex().associate { (i, p) -> i to i }
            val codes = session.codes.mapNotNull { code ->
                when {
                    code.imageIndex < 0 -> code
                    remap.containsKey(code.imageIndex) -> code.copy(imageIndex = remap.getValue(code.imageIndex))
                    else -> null
                }
            }
            out += TraceBundle(session.id, session.startedAt, kept, codes)
        }
        return out
    }

    /** 供比对用的图—码清单：按合集列出每张原图识别出的码。 */
    private fun buildTraceManifest(traces: List<TraceBundle>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return buildString {
            appendLine("追溯码原图清单（按识别时间倒序）")
            appendLine("说明：每张图下列出该图识别出的码（条码 + 本地 OCR + 云端合并后的结果）；")
            appendLine("     「无归属」是合集内没能定位到具体照片的码。")
            appendLine()
            traces.forEach { t ->
                appendLine("合集 ${t.id}   ${fmt.format(Date(t.startedAt))}   图 ${t.images.size} 张 / 码 ${t.codes.size} 个")
                t.images.forEachIndexed { i, path ->
                    appendLine("  图 ${i + 1}→ traces/${t.id}/${i + 1}_${File(path).name}")
                    t.codes.filter { it.imageIndex == i }.forEach { appendLine("    ${it.value}") }
                }
                val loose = t.codes.filter { it.imageIndex < 0 }
                if (loose.isNotEmpty()) {
                    appendLine("  无归属：")
                    loose.forEach { appendLine("    ${it.value}") }
                }
                appendLine()
            }
        }
    }

    /** 按识别时间倒序收集最近记录关联的原始照片，去重后限量。 */
    private fun collectRecentImages(context: Context): List<String> {
        val ticketsDir = File(context.filesDir, TICKETS_DIR)
        if (!ticketsDir.isDirectory) return emptyList()

        data class Ref(val createdAt: Long, val images: List<String>)
        val refs = ticketsDir.listFiles()?.mapNotNull { dir ->
            val recordFile = File(dir, RECORD_FILE)
            if (!recordFile.exists()) return@mapNotNull null
            runCatching {
                val json = JSONObject(recordFile.readText())
                var imgs = json.optJSONArray("imagePaths").toStringList()
                if (imgs.isEmpty()) {
                    imgs = json.optJSONArray("items")?.let { arr ->
                        (0 until arr.length()).map { arr.getJSONObject(it).optString("imagePath") }
                    }.orEmpty()
                }
                Ref(json.optLong("createdAt", dir.lastModified()), imgs.filter { it.isNotBlank() })
            }.getOrNull()
        }?.sortedByDescending { it.createdAt } ?: emptyList()

        val seen = LinkedHashSet<String>()
        refs.forEach { ref -> ref.images.forEach { seen.add(it) } }
        return seen.take(MAX_IMAGES)
    }

    private fun ZipOutputStream.putText(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun ZipOutputStream.putFile(name: String, src: File) {
        src.inputStream().use { input ->
            putNextEntry(ZipEntry(name))
            input.copyTo(this)
            closeEntry()
        }
    }

    private fun org.json.JSONArray?.toStringList(): List<String> =
        this?.let { arr -> (0 until arr.length()).map { optString(it) } }.orEmpty()
}

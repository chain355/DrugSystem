package com.example.ticketocr.model

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * APP 运行所需的离线模型清单。
 *
 * 模型不打包进 APK：设置页「模型下载」按需从 GitHub 模型资源 Release 下载到
 * `filesDir/models/ocr` 私有目录；该目录不在备份范围内，也不会被当成用户数据。
 * 票据识别与追溯码扫码的 OCR 文本兜底共用同一组 PP-OCRv4 模型；
 * 追溯码条码主链路使用纯 Java 的 ZXing，无额外模型文件。
 */
data class AppModel(
    val id: String,
    val title: String,
    val description: String,
    val fileName: String,
    val directUrl: String,
    val expectedBytes: Long,
) {
    val sizeText: String get() = formatModelSize(expectedBytes)
}

/** 某个模型当前本地安装版本信息（首次安装默认 models-v1）。 */
data class ModelInstallInfo(
    val tag: String,
    val url: String,
    val expectedBytes: Long,
)

/** 检测到的新版模型资源。 */
data class ModelUpdateTarget(
    val tag: String,
    val url: String,
    val expectedBytes: Long,
)

object ModelStore {

    const val BASE_TAG = "models-v1"
    private const val MODEL_RELEASE = "https://github.com/chain355/DrugSystem/releases/download/$BASE_TAG"
    private const val PREF = "model_install_meta"

    val DET = AppModel(
        id = "ocr_det",
        title = "文本检测模型",
        description = "PP-OCRv4 det，定位票据与药盒照片中的文字区域",
        fileName = "ch_PP-OCRv4_det_infer.onnx",
        directUrl = "$MODEL_RELEASE/ch_PP-OCRv4_det_infer.onnx",
        expectedBytes = 4_745_517L,
    )
    val CLS = AppModel(
        id = "ocr_cls",
        title = "方向分类模型",
        description = "PP-OCRv4 cls，判断文字行是否需要 180° 翻转",
        fileName = "ch_ppocr_mobile_v2.0_cls_infer.onnx",
        directUrl = "$MODEL_RELEASE/ch_ppocr_mobile_v2.0_cls_infer.onnx",
        expectedBytes = 585_532L,
    )
    val REC = AppModel(
        id = "ocr_rec",
        title = "文本识别模型",
        description = "PP-OCRv4 rec，识别票据、表格与追溯码文字",
        fileName = "ch_PP-OCRv4_rec_infer.onnx",
        directUrl = "$MODEL_RELEASE/ch_PP-OCRv4_rec_infer.onnx",
        expectedBytes = 10_857_958L,
    )
    val KEYS = AppModel(
        id = "ocr_keys",
        title = "识别字典",
        description = "PP-OCRv4 中文字符表，与文本识别模型配套",
        fileName = "ppocr_keys_v1.txt",
        directUrl = "$MODEL_RELEASE/ppocr_keys_v1.txt",
        expectedBytes = 26_250L,
    )

    /** 设置页按此顺序展示；下载与就绪校验都以这份清单为准。 */
    val ALL: List<AppModel> = listOf(DET, CLS, REC, KEYS)

    fun dir(context: Context): File = File(File(context.filesDir, "models"), "ocr")

    fun file(context: Context, model: AppModel): File = File(dir(context), model.fileName)

    /** 当前安装记录；升级后新尺寸/直链/版本保存在私有 SharedPreferences。 */
    fun installInfo(context: Context, model: AppModel): ModelInstallInfo {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val tag = prefs.getString("${model.id}_tag", null)?.takeIf { it.isNotBlank() } ?: BASE_TAG
        val size = prefs.getLong("${model.id}_size", model.expectedBytes).takeIf { it > 0L } ?: model.expectedBytes
        val url = prefs.getString("${model.id}_url", null)?.takeIf { it.isNotBlank() } ?: model.directUrl
        return ModelInstallInfo(tag, url, size)
    }

    fun saveInstallInfo(context: Context, model: AppModel, info: ModelInstallInfo) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("${model.id}_tag", info.tag)
            .putLong("${model.id}_size", info.expectedBytes)
            .putString("${model.id}_url", info.url)
            .apply()
    }

    fun installedTag(context: Context, model: AppModel): String = installInfo(context, model).tag

    fun installedSizeText(context: Context, model: AppModel): String =
        formatModelSize(installInfo(context, model).expectedBytes)

    fun isReady(context: Context, model: AppModel): Boolean {
        val f = file(context, model)
        return f.isFile && f.length() == installInfo(context, model).expectedBytes
    }

    fun readyIds(context: Context): Set<String> =
        ALL.filter { isReady(context, it) }.map { it.id }.toSet()

    fun missing(context: Context): List<AppModel> =
        ALL.filter { !isReady(context, it) }

    fun isAllReady(context: Context): Boolean = missing(context).isEmpty()
}

/** 本地模型缺失时抛出，供识别链路在极端情况下给出明确报错。 */
class ModelMissingException(val missing: List<AppModel>) :
    IllegalStateException("缺少离线模型：${missing.joinToString("、") { it.title }}，请先在设置页下载")

/**
 * 模型下载：写临时文件 → 校验字节数 → 原子改名为正式模型文件 → 记录版本元数据。
 * 更新时旧文件在新文件校验通过前不会被删除。
 */
object ModelDownloader {

    /**
     * 下载单个模型（基础版 models-v1）。
     * @param onProgress 百分比（0..100）与已下载/总字节数。
     */
    suspend fun download(
        context: Context,
        model: AppModel,
        onProgress: (progress: Int, downloaded: Long, total: Long) -> Unit = { _, _, _ -> },
    ) {
        val target = ModelStore.file(context, model)
        val info = ModelStore.installInfo(context, model)
        if (target.isFile && target.length() == info.expectedBytes) {
            onProgress(100, info.expectedBytes, info.expectedBytes)
            return
        }
        downloadFile(
            context = context,
            model = model,
            url = info.url,
            expectedBytes = info.expectedBytes,
            tag = info.tag,
            onProgress = onProgress,
        )
    }

    /** 下载模型更新包；成功后覆盖旧文件并更新本地版本记录。 */
    suspend fun update(
        context: Context,
        model: AppModel,
        update: ModelUpdateTarget,
        onProgress: (progress: Int, downloaded: Long, total: Long) -> Unit = { _, _, _ -> },
    ) = downloadFile(
        context = context,
        model = model,
        url = update.url,
        expectedBytes = update.expectedBytes,
        tag = update.tag,
        onProgress = onProgress,
    )

    private suspend fun downloadFile(
        context: Context,
        model: AppModel,
        url: String,
        expectedBytes: Long,
        tag: String,
        onProgress: (progress: Int, downloaded: Long, total: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val target = ModelStore.file(context, model)
        val dir = ModelStore.dir(context)
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("无法创建模型目录")
        val part = File(dir, "${model.fileName}.part")
        runCatching { part.delete() }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "TicketOcr/Android")
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("下载失败（HTTP $code）")
            val total = expectedBytes.coerceAtLeast(1L)
            var downloaded = 0L
            var lastPercent = -1
            conn.inputStream.use { input ->
                part.outputStream().buffered().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                        if (pct != lastPercent) {
                            lastPercent = pct
                            onProgress(pct, downloaded, total)
                        }
                    }
                    out.flush()
                }
            }
            if (part.length() != expectedBytes) {
                throw IllegalStateException("模型文件大小不匹配（应为 $expectedBytes，实际 ${part.length()}）")
            }
            if (target.exists() && !target.delete()) throw IllegalStateException("无法覆盖旧模型文件")
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            ModelStore.saveInstallInfo(context, model, ModelInstallInfo(tag, url, expectedBytes))
            onProgress(100, expectedBytes, expectedBytes)
        } catch (t: Throwable) {
            runCatching { part.delete() }
            throw t
        } finally {
            conn.disconnect()
        }
    }

    /** 按顺序补齐全部缺失模型，进度按总字节数合并；已就绪的模型直接跳过。 */
    suspend fun downloadMissing(
        context: Context,
        onProgress: (progress: Int, current: AppModel?) -> Unit = { _, _ -> },
    ) = withContext(Dispatchers.IO) {
        val pending = ModelStore.missing(context)
        if (pending.isEmpty()) {
            onProgress(100, null)
            return@withContext
        }
        val totalBytes = pending.sumOf { ModelStore.installInfo(context, it).expectedBytes }.coerceAtLeast(1L)
        var doneBytes = 0L
        for (model in pending) {
            val info = ModelStore.installInfo(context, model)
            onProgress(((doneBytes * 100) / totalBytes).toInt().coerceIn(0, 99), model)
            download(context, model) { _, downloaded, _ ->
                val pct = (((doneBytes + downloaded) * 100) / totalBytes).toInt().coerceIn(0, 99)
                onProgress(pct, model)
            }
            doneBytes += info.expectedBytes
            onProgress(((doneBytes * 100) / totalBytes).toInt().coerceIn(0, 100), model)
        }
        val stillMissing = ModelStore.missing(context)
        if (stillMissing.isNotEmpty()) {
            throw IllegalStateException("模型校验失败：${stillMissing.joinToString("、") { it.title }}")
        }
    }
}

/**
 * 模型更新检测：从模型 GitHub 源仓库（chain355/DrugSystem）的 `models-v*` Release 中
 * 取版本号最高的资源，对比本地已安装 tag；有新版时返回对应的资产直链与大小。
 * 多个模型同时检测时共享同一次 GitHub API 查询结果（60 秒缓存 + 互斥锁），避免触发限流。
 */
object ModelUpdateRepository {

    private const val RELEASES_API = "https://api.github.com/repos/chain355/DrugSystem/releases?per_page=50"
    private val TAG_REGEX = Regex("^models-v(\\d+)$")
    private val mutex = Mutex()
    @Volatile private var cachedAt = 0L
    @Volatile private var cachedRelease: ReleaseSnapshot? = null

    private data class ReleaseAsset(val url: String, val size: Long)
    private data class ReleaseSnapshot(
        val tag: String,
        val versionCode: Int,
        val assets: Map<String, ReleaseAsset>,
    )

    /** 返回 null 表示已是最新版本。 */
    suspend fun findUpdate(context: Context, model: AppModel): ModelUpdateTarget? {
        val latest = latestRelease()
        val currentTag = ModelStore.installInfo(context, model).tag
        val currentCode = parseVersionCode(currentTag) ?: 1
        if (latest.versionCode <= currentCode) return null
        val asset = latest.assets[model.fileName]
            ?: throw IllegalStateException("最新模型资源 ${latest.tag} 缺少 ${model.fileName}")
        return ModelUpdateTarget(latest.tag, asset.url, asset.size)
    }

    private fun parseVersionCode(tag: String): Int? =
        TAG_REGEX.matchEntire(tag.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()

    private suspend fun latestRelease(): ReleaseSnapshot = mutex.withLock {
        val now = System.currentTimeMillis()
        val cached = cachedRelease
        if (cached != null && now - cachedAt < 60_000L) return cached
        val fetched = fetchLatestRelease()
        cachedAt = now
        cachedRelease = fetched
        return fetched
    }

    private suspend fun fetchLatestRelease(): ReleaseSnapshot = withContext(Dispatchers.IO) {
        val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "TicketOcr/Android")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("模型源返回 HTTP $code（可能请求过于频繁）")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            var best: ReleaseSnapshot? = null
            for (i in 0 until arr.length()) {
                val release = arr.optJSONObject(i) ?: continue
                if (release.optBoolean("draft", false)) continue
                val tag = release.optString("tag_name").trim()
                val versionCode = parseVersionCode(tag) ?: continue
                val assetsJson = release.optJSONArray("assets") ?: JSONArray()
                val assets = LinkedHashMap<String, ReleaseAsset>()
                for (j in 0 until assetsJson.length()) {
                    val a = assetsJson.optJSONObject(j) ?: continue
                    val name = a.optString("name")
                    val url = a.optString("browser_download_url")
                    val size = a.optLong("size", 0L)
                    if (name.isNotBlank() && url.isNotBlank() && size > 0L) {
                        assets[name] = ReleaseAsset(url, size)
                    }
                }
                if (best == null || versionCode > best.versionCode) {
                    best = ReleaseSnapshot(tag, versionCode, assets)
                }
            }
            best ?: throw IllegalStateException("模型源未找到 models-v* 版本资源")
        } finally {
            conn.disconnect()
        }
    }
}

fun formatModelSize(bytes: Long): String {
    val kb = bytes / 1024.0
    return if (kb < 1024.0) {
        if (kb < 1.0) "$bytes B" else "%.1f KB".format(Locale.CHINA, kb)
    } else {
        "%.1f MB".format(Locale.CHINA, kb / 1024.0)
    }
}

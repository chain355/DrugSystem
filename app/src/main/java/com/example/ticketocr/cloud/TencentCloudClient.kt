package com.example.ticketocr.cloud

import android.util.Base64
import com.example.ticketocr.ocr.OcrLine
import com.example.ticketocr.ocr.OcrPage
import com.example.ticketocr.util.OcrDebugLog
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 腾讯云 API 3.0（TC3-HMAC-SHA256）轻量客户端，仅依赖 JDK / Android 内置能力。
 *
 * 覆盖两个自用通道：
 * - GeneralBasicOCR：通用印刷体识别（标准版），返回逐行文本与四点坐标，结构对齐本地 [OcrLine]；
 * - QrcodeOCR：二维码 / 条形码识别，从码值文本中抽取 20 位纯数字追溯码。
 *
 * 所有调用在协程 IO 线程执行；网络或服务端异常由上层 catch 后回落本地离线结果。
 */
class TencentCloudClient(private val store: CloudCredentialStore) {

    /** 通用印刷体识别（标准版 GeneralBasicOCR）。阻塞网络调用固定切到 IO 线程，避免主线程网络拦截。 */
    suspend fun recognizeText(image: File): OcrPage = withContext(Dispatchers.IO) {
        val resp = call("GeneralBasicOCR", image)
        val detections = resp.optJSONArray("TextDetections") ?: JSONArray()
        val rawLines = ArrayList<OcrLine>(detections.length())
        for (i in 0 until detections.length()) {
            val item = detections.optJSONObject(i) ?: continue
            val text = item.optString("DetectedText").trim()
            if (text.isEmpty()) continue
            val polygon = item.optJSONArray("Polygon")?.let { poly ->
                List(poly.length()) { k ->
                    val p = poly.optJSONObject(k)
                    floatArrayOf(p?.optDouble("X", 0.0)?.toFloat() ?: 0f,
                        p?.optDouble("Y", 0.0)?.toFloat() ?: 0f)
                }
            }
            rawLines.add(OcrLine(text, polygon))
        }
        val lines = CloudLineMerger.merge(rawLines)
        OcrDebugLog.d("cloud", "云端块=${rawLines.size} 合并后行=${lines.size}")
        lines.take(24).forEach { line ->
            val box = line.box
            val top = box?.minOf { it[1] }?.toInt() ?: -1
            val left = box?.minOf { it[0] }?.toInt() ?: -1
            OcrDebugLog.d("cloud", "  行 top=$top left=$left text=\"${line.text}\"")
        }
        OcrPage(lines = lines, rawText = lines.joinToString("\n") { it.text })
    }

    /** 二维码 / 条形码识别；从码值中抽取 20 位纯数字追溯码。 */
    suspend fun recognizeBarcodes(image: File): List<String> = withContext(Dispatchers.IO) {
        val resp = call("QrcodeOCR", image)
        val codes = LinkedHashSet<String>()
        val results = resp.optJSONArray("CodeResults") ?: JSONArray()
        val regex = Regex("""\d{20}""")
        for (i in 0 until results.length()) {
            val url = results.optJSONObject(i)?.optString("Url").orEmpty()
            regex.find(url)?.value?.let { codes += it }
        }
        codes.toList()
    }

    /** 组装图片入参并发起一次 API 3.0 调用，返回 `Response` 对象。 */
    private fun call(action: String, image: File): JSONObject {
        if (!store.has) throw IllegalStateException("腾讯云密钥未配置")
        OcrDebugLog.d(
            "cloud",
            "$action 开始 image=${image.name} fileBytes=${image.length()} " +
                "idLen=${store.secretId.length} keyLen=${store.secretKey.length}",
        )
        val base64 = Base64.encodeToString(image.readBytes(), Base64.NO_WRAP)
        val body = JSONObject().apply { put("ImageBase64", base64) }.toString()
        val response = post(action, body)
        val error = response.optJSONObject("Error")
        if (error != null) {
            throw IllegalStateException("${error.optString("Code")}: ${error.optString("Message")}")
        }
        return response
    }

    private fun post(action: String, body: String): JSONObject {
        val timestamp = System.currentTimeMillis() / 1000
        val date = utcDate(timestamp)
        val payloadHash = sha256Hex(body)

        val canonicalHeaders =
            "content-type:application/json; charset=utf-8\nhost:${CloudConfig.ENDPOINT}\n"
        val signedHeaders = "content-type;host"
        val canonicalRequest = buildString {
            append("POST\n/\n\n")
            append(canonicalHeaders).append('\n')
            append(signedHeaders).append('\n')
            append(payloadHash)
        }
        val credentialScope = "$date/${CloudConfig.SERVICE}/tc3_request"
        val canonicalRequestHash = sha256Hex(canonicalRequest)
        val stringToSign = buildString {
            append("TC3-HMAC-SHA256\n")
            append(timestamp).append('\n')
            append(credentialScope).append('\n')
            append(canonicalRequestHash)
        }

        val kDate = hmac("TC3${store.secretKey}", date)
        val kService = hmac(kDate, CloudConfig.SERVICE)
        val kSigning = hmac(kService, "tc3_request")
        val signature = hex(hmac(kSigning, stringToSign))
        val authorization = "TC3-HMAC-SHA256 Credential=${store.secretId}/$credentialScope, " +
            "SignedHeaders=$signedHeaders, Signature=$signature"

        val conn = (URL("https://${CloudConfig.ENDPOINT}/").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Host", CloudConfig.ENDPOINT)
            setRequestProperty("X-TC-Action", action)
            setRequestProperty("X-TC-Version", CloudConfig.VERSION)
            setRequestProperty("X-TC-Timestamp", timestamp.toString())
            setRequestProperty("X-TC-Region", CloudConfig.REGION)
            setRequestProperty("Authorization", authorization)
            doOutput = true
        }

        return try {
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.readText().orEmpty()
            OcrDebugLog.d("cloud", "$action http=$code bodyBytes=${body.length}")
            val root = JSONObject(text)
            root.optJSONObject("Response")
                ?: throw IllegalStateException("云端返回缺少 Response：${text.take(200)}")
        } catch (t: Throwable) {
            logThrowable(action, t)
            throw t
        } finally {
            conn.disconnect()
        }
    }

    private fun utcDate(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(timestamp * 1000))

    private fun sha256Hex(input: String): String =
        hex(MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8)))

    private fun hmac(key: String, data: String): ByteArray =
        hmac(key.toByteArray(StandardCharsets.UTF_8), data)

    private fun hmac(key: ByteArray, data: String): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data.toByteArray(StandardCharsets.UTF_8))
        }

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    /** 把异常类型、message 与前若干帧堆栈落盘，避免 message=null 时无法定位抛错点。 */
    private fun logThrowable(action: String, t: Throwable) {
        OcrDebugLog.d("cloud", "$action 异常 ${t::class.java.name}: ${t.message}")
        t.stackTraceToString().lineSequence().drop(1).take(8).forEach {
            OcrDebugLog.d("cloud", "  $it")
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
    }
}

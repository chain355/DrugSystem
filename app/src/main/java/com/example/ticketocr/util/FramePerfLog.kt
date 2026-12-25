package com.example.ticketocr.util

import android.content.Context
import android.view.Choreographer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 列表滑动 / 卡片组合性能诊断日志：进程内环形缓冲 + 追加落盘。
 *
 * 用途：在没有 adb 的手机端定位“某张卡片滑入时轻微卡顿”——记录每个关键节点的
 * 时间戳、相对上一节点耗时（ms）与累计耗时（ms），导出 zip 后按时间线还原主线程被谁占住。
 *
 * 落盘位置：Android/data/com.example.ticketocr/files/frame-perf.log
 * 由 [LogExporter] 一并打包；环形缓冲上限避免长滑动把内存撑爆。
 */
object FramePerfLog {

    private const val FILE_NAME = "frame-perf.log"
    private const val MAX_LINES = 2000

    private val lock = Any()
    private val buffer = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    /** 上一条记录的系统毫秒时间戳，用于计算节点间间隔。 */
    private var lastTickMs = 0L
    /** 本轮（页面进入 / 最近一次 reset）起点，用于算累计耗时。 */
    private var sessionStartMs = System.nanoTime()

    // —— 帧级探针：Choreographer 每帧回调，记录掉帧帧（间隔 ≥18ms），定位卡顿落在哪一帧 ——
    private var choreographer: Choreographer? = null
    private var lastFrameNanos = 0L
    private var frameCount = 0L

    /** 启动帧探针（须在主线程）。掉帧帧会以 `[frame]` 节点写入缓冲。 */
    fun startFrameProbe() {
        stopFrameProbe()
        val ch = Choreographer.getInstance()
        choreographer = ch
        lastFrameNanos = System.nanoTime()
        frameCount = 0L
        ch.postFrameCallback(object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val now = System.nanoTime()
                val dt = (now - lastFrameNanos) / 1_000_000.0
                lastFrameNanos = now
                frameCount++
                if (dt >= 18.0) {
                    d("frame", "掉帧 #$frameCount 间隔 ${"%.1f".format(dt)}ms")
                }
                if (choreographer != null) choreographer?.postFrameCallback(this)
            }
        })
    }

    /** 停止帧探针。 */
    fun stopFrameProbe() {
        choreographer = null
    }

    /** 清空缓冲与落盘文件，并重置会话起点。 */
    fun reset(context: Context? = null) {
        synchronized(lock) {
            buffer.clear()
            lastTickMs = 0L
            sessionStartMs = System.nanoTime()
        }
        context?.let {
            runCatching {
                val dir = it.getExternalFilesDir(null) ?: it.filesDir
                File(dir, FILE_NAME).delete()
            }
        }
    }

    /**
     * 记录一个性能节点。
     *
     * @param tag 节点分组，如 `compose` / `card` / `field` / `search` / `scroll`
     * @param msg 节点描述（带卡片 / 字段标识，便于对齐录屏）
     * @param elapsedNanos 可选：该子步骤自身耗时（纳秒），由 [measure] 自动填入
     */
    fun d(tag: String, msg: String, elapsedNanos: Long = 0L) {
        val now = System.nanoTime()
        val nowMs = System.currentTimeMillis()
        val line = synchronized(lock) {
            val sinceLast = if (lastTickMs == 0L) 0L else (nowMs - lastTickMs)
            val sinceSession = (now - sessionStartMs) / 1_000_000
            lastTickMs = nowMs
            val selfMs = if (elapsedNanos > 0L) " self=${"%.2f".format(elapsedNanos / 1_000_000.0)}ms" else ""
            "${stamp.format(Date())} [$tag] +${sinceLast}ms ${selfMs} total=${sinceSession}ms $msg"
        }
        synchronized(lock) {
            buffer.addLast(line)
            while (buffer.size > MAX_LINES) buffer.removeFirst()
        }
    }

    /** 执行 [block] 并测量其耗时（纳秒），把结果作为 self 耗时写入日志。 */
    inline fun <T> measure(tag: String, msg: String, block: () -> T): T {
        val start = System.nanoTime()
        val result = block()
        d(tag, msg, System.nanoTime() - start)
        return result
    }

    /** 持久化到磁盘（追加）。 */
    fun flush(context: Context) {
        synchronized(lock) {
            if (buffer.isEmpty()) return
            runCatching {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                File(dir, FILE_NAME).appendText(buffer.joinToString("\n", postfix = "\n"))
            }
            buffer.clear()
        }
    }

    fun read(context: Context): String? {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(dir, FILE_NAME)
        return if (file.exists() && file.length() > 0) file.readText() else null
    }

    fun pathHint(context: Context): String {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(dir, FILE_NAME).absolutePath
    }
}

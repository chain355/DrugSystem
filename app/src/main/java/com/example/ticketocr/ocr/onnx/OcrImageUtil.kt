package com.example.ticketocr.ocr.onnx

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import com.example.ticketocr.util.OcrDebugLog
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * OCR 图像处理工具：解码（含 EXIF 方向校正）、缩放、裁剪、归一化为 NCHW FloatBuffer。
 *
 * 通道顺序与 PaddleOCR / OpenCV 保持一致：BGR；归一化采用 PP-OCRv4 口径
 * `(pixel/255 - 0.5) / 0.5`，即 `pixel/127.5 - 1`。
 */
internal object OcrImageUtil {

    private const val MAX_DECODE_SIDE = 2400
    private const val TRACE_MAX_SIDE = 2800

    /** 解码图片并按 EXIF 方向转正；过大时先保守采样，再精确缩到 2400 长边。 */
    fun decodeRotated(file: File): Bitmap? =
        decodeRotated(file, MAX_DECODE_SIDE, null, scaleExact = true)

    /** 条码解码专用入口：按档位采样，优先保留条/空宽度，避免 2 的幂跳档把分辨率压得过小。 */
    fun decodeBarcode(file: File): Bitmap? = decodeRotated(file, 0, ::barcodeSample)

    /**
     * 追溯码专用入口：尽量保留原图细节，长边上限 2800；采样后再精确缩到上限，
     * 避免 BitmapFactory 2 的幂跳档把 4976 长边直接压成 1244。
     */
    fun decodeTrace(file: File): Bitmap? =
        decodeRotated(file, TRACE_MAX_SIDE, ::traceSample, scaleExact = true)

    private fun decodeRotated(
        file: File,
        maxSide: Int,
        sampleResolver: ((longSide: Int) -> Int)?,
        scaleExact: Boolean = false,
    ): Bitmap? {
        val bound = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bound)
        if (bound.outWidth <= 0 || bound.outHeight <= 0) return null

        val sample = sampleResolver?.invoke(maxOf(bound.outWidth, bound.outHeight))
            ?: computeSampleSize(bound.outWidth, bound.outHeight, maxSide)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        OcrDebugLog.d("exif", "orientation=$orientation sample=$sample 解码=${bmp.width}x${bmp.height}")
        bmp = rotateByExif(bmp, file.absolutePath)
        if (scaleExact && maxSide > 0) {
            val scaled = scaleToMaxSide(bmp, maxSide)
            if (scaled != null) {
                bmp.recycle()
                bmp = scaled
            }
        }
        return bmp
    }

    /** 追溯码采样：长边 5200 内保持原图，随后再精确缩到 2800；更大图按 2 倍档降采样。 */
    private fun traceSample(longSide: Int): Int = when {
        longSide <= 5200 -> 1
        longSide <= 10400 -> 2
        else -> 4
    }

    /** 条码采样档位：≤1600 原图，其余减半；不再四等分，保证堆叠条码的条空宽度足够定位。 */
    private fun barcodeSample(longSide: Int): Int = when {
        // 追溯码条空很细，过度缩样会让模糊照片模块宽度不足而全灭；仅超大图才降采样。
        longSide <= 2600 -> 1
        else -> 2
    }

    /**
     * 识别前文字增强：先放大彩色通道饱和度，再转灰度并把对比度线性拉伸到满量程，
     * 让票据黑字 / 浅底对比更强烈，提升检测与识别成功率。返回新位图，入参由调用方回收。
     */
    fun enhanceForOcr(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val n = w * h
        val pixels = IntArray(n)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val saturation = 2.2f
        val gray = IntArray(n)
        var min = 255
        var max = 0
        for (i in 0 until n) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val lum = (0.299f * r + 0.587f * g + 0.114f * b)
            // 饱和度拉满：拉开各通道相对灰度均值的偏离。
            val rf = (lum + (r - lum) * saturation).coerceIn(0f, 255f)
            val gf = (lum + (g - lum) * saturation).coerceIn(0f, 255f)
            val bf = (lum + (b - lum) * saturation).coerceIn(0f, 255f)
            val y = (0.299f * rf + 0.587f * gf + 0.114f * bf).roundToInt()
            gray[i] = y
            if (y < min) min = y
            if (y > max) max = y
        }

        val range = max - min
        val out = IntArray(n)
        for (i in 0 until n) {
            // 对比度拉满：灰度线性拉伸到 0–255；动态范围极窄时归中灰，避免全黑 / 全白。
            val y = if (range <= 8) 128
            else ((gray[i] - min) * 255 / range).coerceIn(0, 255)
            out[i] = Color.argb(255, y, y, y)
        }
        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        dst.setPixels(out, 0, w, 0, 0, w, h)
        if (dst != src) src.recycle()
        return dst
    }

    /**
     * 采样率选择：优先保证解码后长边不低于目标的 80%，再用 [scaleToMaxSide] 精确缩到目标。
     * 旧逻辑只保证“不超过目标”，会让 4976 长边从 sample=2 直接跳到 sample=4（1244），
     * 小字票据在进入检测前就丢了细节。
     */
    private fun computeSampleSize(w: Int, h: Int, maxSide: Int): Int {
        if (maxSide <= 0) return 1
        val longSide = max(w, h)
        val floorSide = (maxSide * 0.8f).toInt()
        var sample = 1
        while (longSide / (sample * 2) >= floorSide) sample *= 2
        return sample
    }

    private fun rotateByExif(bmp: Bitmap, path: String): Bitmap {        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
        if (degrees == 0) return bmp
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        if (rotated != bmp) bmp.recycle()
        return rotated
    }

    /** 长边超过 [maxSide] 时精确等比缩小；无需缩放返回 null，入参不回收。 */
    fun scaleToMaxSide(src: Bitmap, maxSide: Int): Bitmap? {
        val longSide = maxOf(src.width, src.height)
        if (maxSide <= 0 || longSide <= maxSide) return null
        val scale = maxSide.toFloat() / longSide
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    /** 按倍数放大，长边不超过 [maxSide]；倍率无效时返回原图引用。 */
    fun scaleBy(src: Bitmap, factor: Float, maxSide: Int): Bitmap {
        if (factor <= 1f) return src
        var scale = factor
        val longSide = maxOf(src.width, src.height)
        if (maxSide > 0 && longSide * scale > maxSide) scale = maxSide.toFloat() / longSide
        if (scale <= 1f) return src
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    /** 按目标高度等比缩放，宽度不超过 [maxDstW]。 */
    fun resizeHeight(src: Bitmap, dstHeight: Int, maxDstW: Int): Bitmap {
        val ratio = dstHeight.toFloat() / src.height.toFloat()
        var dstW = ceil(src.width * ratio).toInt()
        dstW = min(dstW, maxDstW)
        dstW = max(dstW, 1)
        return Bitmap.createScaledBitmap(src, dstW, dstHeight, true)
    }

    /** 轴对齐裁剪，坐标越界自动收敛。 */
    fun crop(src: Bitmap, left: Int, top: Int, right: Int, bottom: Int): Bitmap? {
        val l = max(0, min(left, src.width - 1))
        val t = max(0, min(top, src.height - 1))
        val r = max(l + 1, min(right, src.width))
        val b = max(t + 1, min(bottom, src.height))
        return runCatching { Bitmap.createBitmap(src, l, t, r - l, b - t) }.getOrNull()
    }

    /** 按角度旋转（0/90/180/270）；返回新位图，入参不回收。 */
    fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return src
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    /** 旋转 180°（方向分类判定倒置时使用）。 */
    fun rotate180(src: Bitmap): Bitmap = rotate(src, 180)

    /**
     * 将 Bitmap 归一化为 NCHW（CHW 连续）FloatBuffer，尺寸取图片当前宽高。
     * 供检测模型使用。
     */
    fun toNchwBuffer(bmp: Bitmap): FloatBuffer {
        val h = bmp.height
        val w = bmp.width
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)

        val planeSize = w * h
        val buffer = FloatBuffer.allocate(3 * planeSize)
        // channel 0=B, 1=G, 2=R
        val b = FloatArray(planeSize)
        val g = FloatArray(planeSize)
        val r = FloatArray(planeSize)
        for (i in 0 until planeSize) {
            val p = pixels[i]
            r[i] = (((p shr 16) and 0xFF) / 127.5f) - 1f
            g[i] = (((p shr 8) and 0xFF) / 127.5f) - 1f
            b[i] = ((p and 0xFF) / 127.5f) - 1f
        }
        buffer.put(b).put(g).put(r).rewind()
        return buffer
    }

    /**
     * 将单行文本图缩放到固定高 [dstHeight]，右侧零填充到固定宽 [dstWidth]，
     * 输出 NCHW FloatBuffer。供识别 / 方向分类模型使用。
     */
    fun toPaddedBuffer(src: Bitmap, dstHeight: Int, dstWidth: Int): FloatBuffer {
        val resized = resizeHeight(src, dstHeight, dstWidth)
        val w = resized.width
        val h = resized.height
        val pixels = IntArray(w * h)
        resized.getPixels(pixels, 0, w, 0, 0, w, h)
        if (resized != src) resized.recycle()

        val planeSize = dstWidth * dstHeight
        val buffer = FloatBuffer.allocate(3 * planeSize)
        val planes = Array(3) { FloatArray(planeSize) }
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = pixels[y * w + x]
                val idx = y * dstWidth + x
                planes[0][idx] = ((p and 0xFF) / 127.5f) - 1f       // B
                planes[1][idx] = (((p shr 8) and 0xFF) / 127.5f) - 1f // G
                planes[2][idx] = (((p shr 16) and 0xFF) / 127.5f) - 1f // R
            }
        }
        planes.forEach { buffer.put(it) }
        buffer.rewind()
        return buffer
    }
}

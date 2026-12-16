package com.hpu.airboard.capture

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Android 平台图像：包装 [Bitmap]（RGBA_8888）。
 * 仅 androidMain 可以访问 [bitmap]；commonMain 只通过 PlatformImage 句柄传递。
 */
actual class PlatformImage internal constructor(
    internal val bitmap: Bitmap,
)

/**
 * Android JPEG 编码器：
 * 1. 保持宽高比，把最长边缩放到不超过 [maxLongEdge]（不放大）；
 * 2. 使用 `Bitmap.compress(JPEG, quality)` 输出 JPEG 字节；
 * 3. 仅回收自己创建的缩放临时 Bitmap，输入 Bitmap 由采集侧管理。
 */
class AndroidFrameEncoder : FrameEncoder {
    override fun encodeJpeg(image: PlatformImage, quality: Int, maxLongEdge: Int): EncodedJpeg? {
        require(quality in 1..100) { "JPEG quality 必须在 1..100" }
        require(maxLongEdge > 0) { "maxLongEdge 必须大于 0" }

        val source = image.bitmap
        if (source.isRecycled) return null
        val srcWidth = source.width
        val srcHeight = source.height
        if (srcWidth <= 0 || srcHeight <= 0) return null

        val longEdge = max(srcWidth, srcHeight)
        val scale = min(1.0, maxLongEdge.toDouble() / longEdge.toDouble())
        val dstWidth = max(1, (srcWidth * scale).roundToInt())
        val dstHeight = max(1, (srcHeight * scale).roundToInt())

        var scaled: Bitmap? = null
        val target: Bitmap = if (dstWidth == srcWidth && dstHeight == srcHeight) {
            source
        } else {
            try {
                Bitmap.createScaledBitmap(source, dstWidth, dstHeight, true).also { scaled = it }
            } catch (t: Throwable) {
                return null
            }
        }

        try {
            val out = ByteArrayOutputStream()
            val ok = target.compress(Bitmap.CompressFormat.JPEG, quality, out)
            val bytes = out.toByteArray()
            if (!ok || bytes.isEmpty()) return null
            return EncodedJpeg(bytes = bytes, width = dstWidth, height = dstHeight)
        } catch (t: Throwable) {
            return null
        } finally {
            // 只回收编码过程中自己创建的临时缩放位图
            scaled?.let { temp -> runCatching { temp.recycle() } }
        }
    }
}

actual fun createFrameEncoder(): FrameEncoder = AndroidFrameEncoder()

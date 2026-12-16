package com.hpu.airboard.capture

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Desktop 平台图像：包装 [BufferedImage]。
 * 仅 desktopMain 可以访问 [image]；commonMain 只通过 PlatformImage 句柄传递。
 */
actual class PlatformImage internal constructor(
    internal val image: BufferedImage,
)

/**
 * Desktop JPEG 编码器（与 Android 端语义一致）：
 * 1. 保持宽高比把最长边缩放到不超过 [maxLongEdge]（不放大）；
 * 2. Graphics2D 双线性缩放绘制到 TYPE_INT_RGB；
 * 3. 通过 ImageIO JPEG writer 按 [quality] 显式设置压缩质量。
 */
class DesktopFrameEncoder : FrameEncoder {
    override fun encodeJpeg(image: PlatformImage, quality: Int, maxLongEdge: Int): EncodedJpeg? {
        require(quality in 1..100) { "JPEG quality 必须在 1..100" }
        require(maxLongEdge > 0) { "maxLongEdge 必须大于 0" }

        val source = image.image
        val srcWidth = source.width
        val srcHeight = source.height
        if (srcWidth <= 0 || srcHeight <= 0) return null

        val longEdge = max(srcWidth, srcHeight)
        val scale = min(1.0, maxLongEdge.toDouble() / longEdge.toDouble())
        val dstWidth = max(1, (srcWidth * scale).roundToInt())
        val dstHeight = max(1, (srcHeight * scale).roundToInt())

        return try {
            // JPEG 不支持透明通道：统一绘制到不透明 RGB 画布（透明区域按黑色处理，与 Android 行为近似）
            val rgb = BufferedImage(dstWidth, dstHeight, BufferedImage.TYPE_INT_RGB)
            val g = rgb.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                g.drawImage(source, 0, 0, dstWidth, dstHeight, null)
            } finally {
                g.dispose()
            }

            val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
            try {
                val param = writer.defaultWriteParam
                if (param.canWriteCompressed()) {
                    param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                    param.compressionQuality = quality / 100f
                }
                val out = ByteArrayOutputStream()
                ImageIO.createImageOutputStream(out).use { stream ->
                    writer.output = stream
                    writer.write(null, IIOImage(rgb, null, null), param)
                }
                val bytes = out.toByteArray()
                if (bytes.isEmpty()) null else EncodedJpeg(bytes = bytes, width = dstWidth, height = dstHeight)
            } finally {
                writer.dispose()
            }
        } catch (t: Throwable) {
            null
        }
    }
}

actual fun createFrameEncoder(): FrameEncoder = DesktopFrameEncoder()

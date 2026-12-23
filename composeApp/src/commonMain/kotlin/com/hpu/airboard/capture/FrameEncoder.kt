package com.hpu.airboard.capture

import com.hpu.airboard.core.AppConfig

/**
 * 平台图像句柄（expect class）。
 *
 * - Android actual：包装 `android.graphics.Bitmap`
 * - Desktop actual：包装 `java.awt.image.BufferedImage`
 *
 * commonMain 不直接构造或读取像素，只作为 ScreenCapture 与 FrameEncoder 之间的类型安全桥梁。
 */
expect class PlatformImage

/** 编码后的 JPEG 数据（不含帧序号；序号与采集时间由 LatestFrameCache 在写入时分配）。 */
data class EncodedJpeg(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncodedJpeg) return false
        return width == other.width && height == other.height && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }
}

/**
 * 平台 JPEG 编码器抽象（commonMain）。
 *
 * 实现要求：
 * - 保持宽高比，把图像最长边缩放到不超过 [maxLongEdge]（不放大）；
 * - 使用 JPEG 压缩，质量参数 [quality] 默认取 [AppConfig.JPEG_QUALITY]（优化后 80）；
 * - 返回 [EncodedJpeg]；输入为空/无法编码时返回 null；参数非法抛出 [IllegalArgumentException]。
 */
interface FrameEncoder {
    fun encodeJpeg(
        image: PlatformImage,
        quality: Int = AppConfig.JPEG_QUALITY,
        maxLongEdge: Int = AppConfig.MAX_FRAME_LONG_EDGE,
    ): EncodedJpeg?
}

/** 创建平台默认 JPEG 编码器。 */
expect fun createFrameEncoder(): FrameEncoder

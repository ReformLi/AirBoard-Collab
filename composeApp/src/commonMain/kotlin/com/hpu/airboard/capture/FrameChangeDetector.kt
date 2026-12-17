package com.hpu.airboard.capture

import com.hpu.airboard.core.AppConfig

/**
 * 帧变化检测抽象（commonMain，Phase 3-2 按需推帧）。
 *
 * 采集端拿到新帧后先与“上一次已编码的帧”比较：只有显著变化才编码 JPEG 并写入
 * `LatestFrameCache`（seq 递增）；无变化时跳过编码、不递增 seq，浏览器通过 `/status.frameSeq`
 * 感知是否有新帧。
 *
 * 实现要求：不逐像素对比，按 [AppConfig.FRAME_CHANGE_SAMPLE_GRID]×[AppConfig.FRAME_CHANGE_SAMPLE_GRID]
 * 网格采样点比较，差异采样点占比 > [AppConfig.FRAME_CHANGE_THRESHOLD_RATIO] 才视为显著变化；
 * 尺寸变化一律视为显著变化。
 */
interface FrameChangeDetector {
    /**
     * 判断 [current] 相对 [previous] 是否存在显著变化。
     * 实现不得修改传入图像；单次比较耗时远小于 JPEG 编码。
     */
    fun hasSignificantChange(previous: PlatformImage, current: PlatformImage): Boolean
}

/** 创建平台默认变化检测器（Android 用 Bitmap 采样，Desktop 用 BufferedImage 采样）。 */
expect fun createFrameChangeDetector(): FrameChangeDetector

/**
 * 网格采样变化检测核心（commonMain 纯逻辑，Android / Desktop 共用，desktopTest 直接覆盖）。
 *
 * 采样点数 = [sampleGrid]²；差异采样点占比严格大于 [thresholdRatio] 时返回 true。
 * 对 32×32 = 1024 个采样点、阈值 0.5%：差异点 ≤ 5 个无变化，≥ 6 个判定为变化。
 */
class GridFrameChangeDetector(
    val sampleGrid: Int = AppConfig.FRAME_CHANGE_SAMPLE_GRID,
    val thresholdRatio: Double = AppConfig.FRAME_CHANGE_THRESHOLD_RATIO,
) {
    init {
        require(sampleGrid > 0) { "sampleGrid 必须大于 0" }
        require(thresholdRatio in 0.0..1.0) { "thresholdRatio 必须在 0.0..1.0" }
    }

    /** 两帧采样点数量（= sampleGrid²）。 */
    val sampleCount: Int get() = sampleGrid * sampleGrid

    /**
     * 对比两组采样点像素（ARGB 整数数组）。
     * 两组长度不一致（视为帧结构变化）或差异比例超过阈值时返回 true。
     */
    fun hasSignificantChange(previousSamples: IntArray, currentSamples: IntArray): Boolean {
        if (previousSamples.size != currentSamples.size) return true
        if (previousSamples.isEmpty()) return false
        var different = 0
        for (i in previousSamples.indices) {
            if (previousSamples[i] != currentSamples[i]) different += 1
        }
        return different.toDouble() / previousSamples.size.toDouble() > thresholdRatio
    }
}

/**
 * 第 [index] 个网格采样点在长度 [size] 维度上的像素坐标：取对应网格单元的中心点。
 * 保证不同分辨率下同一比例位置落在相同相对位置，避免边缘采样偏差。
 */
internal fun gridSampleCoordinate(index: Int, size: Int, grid: Int): Int {
    if (size <= 1) return 0
    return (((index * 2 + 1) * size) / (grid * 2)).coerceIn(0, size - 1)
}

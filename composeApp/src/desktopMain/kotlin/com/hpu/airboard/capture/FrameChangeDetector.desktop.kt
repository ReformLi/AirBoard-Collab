package com.hpu.airboard.capture

import java.awt.image.BufferedImage

/**
 * Desktop 变化检测器：按 32×32 网格从 `BufferedImage` 采样 ARGB 像素（`getRGB` 仅 1024 次），
 * 对比逻辑复用 commonMain [GridFrameChangeDetector]。
 */
class DesktopFrameChangeDetector(
    private val grid: GridFrameChangeDetector = GridFrameChangeDetector(),
) : FrameChangeDetector {
    override fun hasSignificantChange(previous: PlatformImage, current: PlatformImage): Boolean {
        val a = previous.image
        val b = current.image
        if (a.width != b.width || a.height != b.height) return true
        val gridSize = grid.sampleGrid
        return grid.hasSignificantChange(sample(a, gridSize), sample(b, gridSize))
    }

    internal fun sample(image: BufferedImage, gridSize: Int): IntArray {
        val out = IntArray(gridSize * gridSize)
        var index = 0
        for (gy in 0 until gridSize) {
            val y = gridSampleCoordinate(gy, image.height, gridSize)
            for (gx in 0 until gridSize) {
                val x = gridSampleCoordinate(gx, image.width, gridSize)
                out[index++] = image.getRGB(x, y)
            }
        }
        return out
    }
}

actual fun createFrameChangeDetector(): FrameChangeDetector = DesktopFrameChangeDetector()

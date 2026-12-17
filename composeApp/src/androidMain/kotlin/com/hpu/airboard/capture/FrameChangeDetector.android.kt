package com.hpu.airboard.capture

import android.graphics.Bitmap

/**
 * Android 变化检测器：按 32×32 网格从 `Bitmap` 采样 ARGB 像素（`getPixel` 仅 1024 次，
 * 远小于整帧拷贝/编码开销），对比逻辑复用 commonMain [GridFrameChangeDetector]。
 */
class AndroidFrameChangeDetector(
    private val grid: GridFrameChangeDetector = GridFrameChangeDetector(),
) : FrameChangeDetector {
    override fun hasSignificantChange(previous: PlatformImage, current: PlatformImage): Boolean {
        val a = previous.bitmap
        val b = current.bitmap
        if (a.isRecycled || b.isRecycled) return true
        if (a.width != b.width || a.height != b.height) return true
        val gridSize = grid.sampleGrid
        return grid.hasSignificantChange(sample(a, gridSize), sample(b, gridSize))
    }

    private fun sample(bitmap: Bitmap, gridSize: Int): IntArray {
        val out = IntArray(gridSize * gridSize)
        var index = 0
        for (gy in 0 until gridSize) {
            val y = gridSampleCoordinate(gy, bitmap.height, gridSize)
            for (gx in 0 until gridSize) {
                val x = gridSampleCoordinate(gx, bitmap.width, gridSize)
                out[index++] = bitmap.getPixel(x, y)
            }
        }
        return out
    }
}

actual fun createFrameChangeDetector(): FrameChangeDetector = AndroidFrameChangeDetector()

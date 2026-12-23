package com.hpu.airboard.capture

import com.hpu.airboard.core.AppConfig
import java.awt.Color
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 帧变化检测测试（Phase 3-2）：
 * 1. 网格采样核心：相同采样无变化；差异采样点占比低于/等于阈值无变化，超过阈值视为变化；样本长度不一致视为变化；
 * 2. Desktop 平台实现（BufferedImage 采样）：相同帧、轻微变化（< 0.2%）无变化，明显变化（> 0.2%）视为变化，尺寸变化视为变化；
 * 3. AppConfig 新增按需推帧常量取值符合预期。
 */
class FrameChangeDetectorTest {

    private fun solidImage(width: Int = 64, height: Int = 64, rgb: Int = 0x102030): BufferedImage =
        BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { img ->
            val g = img.createGraphics()
            try {
                g.color = Color(rgb)
                g.fillRect(0, 0, width, height)
            } finally {
                g.dispose()
            }
        }

    @Test
    fun gridDetectorCountsSampledDifferencesAgainstThreshold() {
        val detector = GridFrameChangeDetector()
        assertEquals(32, detector.sampleGrid)
        assertEquals(1024, detector.sampleCount)
        assertEquals(AppConfig.FRAME_CHANGE_SAMPLE_GRID, detector.sampleGrid)
        assertEquals(AppConfig.FRAME_CHANGE_THRESHOLD_RATIO, detector.thresholdRatio)

        val base = IntArray(1024) { 0xFF101010.toInt() }
        assertFalse(detector.hasSignificantChange(base, base.copyOf()), "完全相同采样无变化")

        // 2 / 1024 ≈ 0.195% <= 0.2%，不触发变化
        val twoChanged = base.copyOf().also { samples ->
            for (i in 0 until 2) samples[i] = 0xFFAABBCC.toInt()
        }
        assertFalse(detector.hasSignificantChange(base, twoChanged), "差异比例未超过 0.2% 不应视为变化")

        // 3 / 1024 ≈ 0.293% > 0.2%，视为变化
        val threeChanged = base.copyOf().also { samples ->
            for (i in 0 until 3) samples[i] = 0xFFAABBCC.toInt()
        }
        assertTrue(detector.hasSignificantChange(base, threeChanged), "差异比例超过 0.2% 应视为变化")

        assertTrue(detector.hasSignificantChange(base, IntArray(16)), "采样点数量不一致视为帧结构变化")
    }

    @Test
    fun desktopDetectorIdenticalFramesHaveNoChange() {
        val detector = DesktopFrameChangeDetector()
        val previous = PlatformImage(solidImage())
        val current = PlatformImage(solidImage())
        assertFalse(detector.hasSignificantChange(previous, current), "相同画面不应判定为变化")
        assertEquals(1024, detector.sample(solidImage(), AppConfig.FRAME_CHANGE_SAMPLE_GRID).size)
    }

    @Test
    fun desktopDetectorIgnoresSmallChangeBelowThreshold() {
        val detector = DesktopFrameChangeDetector()
        val previous = PlatformImage(solidImage())
        // 64×64 网格 32：采样坐标为奇数 (1,3,...,63)，修改 2 个采样点（2/1024 ≈ 0.195% < 0.2%）
        val altered = solidImage()
        for (i in 0 until 2) {
            val x = 1 + i * 2
            altered.setRGB(x, 1, 0xFFFFFFFF.toInt())
        }
        assertFalse(
            detector.hasSignificantChange(previous, PlatformImage(altered)),
            "微小变化（2 个采样点，< 0.2%）不应触发编码",
        )
    }

    @Test
    fun desktopDetectorDetectsObviousChange() {
        val detector = DesktopFrameChangeDetector()
        val previous = PlatformImage(solidImage())
        val changed = solidImage()
        val g = changed.createGraphics()
        try {
            g.color = Color(0xFF6B35)
            g.fillRect(32, 0, 32, 64) // 右半屏明显变化：512/1024 采样点不同
        } finally {
            g.dispose()
        }
        assertTrue(detector.hasSignificantChange(previous, PlatformImage(changed)), "明显变化应触发重新编码")
    }

    @Test
    fun desktopDetectorTreatsSizeChangeAsSignificant() {
        val detector = DesktopFrameChangeDetector()
        val previous = PlatformImage(solidImage(64, 64))
        val rotated = PlatformImage(solidImage(48, 64))
        assertTrue(detector.hasSignificantChange(previous, rotated), "分辨率/方向变化应视为显著变化")
    }

    @Test
    fun appConfigExposesFramePushDefaults() {
        assertEquals(0.002, AppConfig.FRAME_CHANGE_THRESHOLD_RATIO)
        assertEquals(32, AppConfig.FRAME_CHANGE_SAMPLE_GRID)
        assertEquals(15_000L, AppConfig.IDLE_PAUSE_TIMEOUT_MS)
        assertEquals(10, AppConfig.ADAPTIVE_IDLE_AFTER_N_UNCHANGED)
        assertEquals(1_000L, AppConfig.ADAPTIVE_IDLE_INTERVAL_MS)
        assertEquals(5_000L, AppConfig.ADAPTIVE_RECOVER_MS)
    }
}

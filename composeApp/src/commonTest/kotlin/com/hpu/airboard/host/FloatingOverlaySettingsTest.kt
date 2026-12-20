package com.hpu.airboard.host

import com.hpu.airboard.core.AppConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 悬浮批注层设置纯逻辑测试（组 3：设置弹框 / 持久化，不依赖 Android）：
 * 1. 默认值：红 #FF3B30 / 4 / 90%，与 AppConfig 色板与线宽档位同源；
 * 2. 颜色：规范化大写、非法忽略、相同值不产生新实例；
 * 3. 大小：仅接受 2 / 4 / 8，非法忽略；
 * 4. 透明度：夹取 30–100、吸附 5 步进、alpha 系数映射；
 * 5. 持久化解析：字段独立回退默认（非法颜色回退 UI 红而非协议 accent）、round-trip。
 */
class FloatingOverlaySettingsTest {

    @Test
    fun defaultsMatchUiSpecAndShareAppConfigSources() {
        val defaults = FloatingOverlaySettings()
        assertEquals("#FF3B30", defaults.color)
        assertEquals(AppConfig.STROKE_COLOR_UI_DEFAULT, defaults.color)
        assertEquals(4, defaults.lineWidth)
        assertEquals(90, defaults.panelAlphaPercent)
        assertEquals(0.9f, defaults.panelAlpha, 1e-6f)

        // 色板与线宽档位直接来自 AppConfig（UI 不硬编码）
        assertEquals(AppConfig.STROKE_COLOR_PRESETS, FloatingOverlaySettings.COLOR_PRESETS)
        assertEquals(6, FloatingOverlaySettings.COLOR_PRESETS.size)
        assertEquals("#FF3B30", FloatingOverlaySettings.COLOR_PRESETS.first())
        assertEquals(listOf(2, 4, 8), FloatingOverlaySettings.LINE_WIDTH_OPTIONS)
        assertEquals(30, FloatingOverlaySettings.MIN_PANEL_ALPHA_PERCENT)
        assertEquals(100, FloatingOverlaySettings.MAX_PANEL_ALPHA_PERCENT)
        assertEquals(5, FloatingOverlaySettings.PANEL_ALPHA_STEP)
    }

    @Test
    fun withColorNormalizesUppercaseAndIgnoresInvalidOrSame() {
        val defaults = FloatingOverlaySettings()
        val blue = defaults.withColor("#007aff")
        assertEquals("#007AFF", blue.color)
        // 其余字段保持不变
        assertEquals(4, blue.lineWidth)
        assertEquals(90, blue.panelAlphaPercent)

        // 相同颜色（含大小写差异规范化后相同）返回原实例
        assertSame(blue, blue.withColor("#007AFF"))
        assertSame(blue, blue.withColor("#007aff"))
        // 非法颜色忽略
        assertSame(blue, blue.withColor(null))
        assertSame(blue, blue.withColor(""))
        assertSame(blue, blue.withColor("not-a-color"))
        assertSame(blue, blue.withColor("#12345"))
        assertSame(blue, blue.withColor("#GGGGGG"))
        // 合法但非预设的自定义色（协议允许任意 #RRGGBB）可用
        assertEquals("#A1B2C3", blue.withColor("#a1b2c3").color)
        // 纯黑也是合法颜色（不能被当作“缺省”忽略）
        assertEquals("#000000", defaults.withColor("#000000").color)
    }

    @Test
    fun withLineWidthAcceptsOnlyAllowedOptions() {
        val defaults = FloatingOverlaySettings()
        assertEquals(2, defaults.withLineWidth(2).lineWidth)
        assertEquals(8, defaults.withLineWidth(8).lineWidth)
        assertSame(defaults, defaults.withLineWidth(4))
        assertSame(defaults, defaults.withLineWidth(3))
        assertSame(defaults, defaults.withLineWidth(0))
        assertSame(defaults, defaults.withLineWidth(-4))
        assertSame(defaults, defaults.withLineWidth(16))
        // 改线宽不影响其他字段
        val thick = defaults.withLineWidth(8)
        assertEquals(defaults.color, thick.color)
        assertEquals(defaults.panelAlphaPercent, thick.panelAlphaPercent)
    }

    @Test
    fun withPanelAlphaClampsSnapsAndMapsToAlphaFloat() {
        val defaults = FloatingOverlaySettings()
        // 夹取
        assertEquals(30, defaults.withPanelAlphaPercent(0).panelAlphaPercent)
        assertEquals(30, defaults.withPanelAlphaPercent(29).panelAlphaPercent)
        assertEquals(100, defaults.withPanelAlphaPercent(101).panelAlphaPercent)
        assertEquals(100, defaults.withPanelAlphaPercent(999).panelAlphaPercent)
        // 5 的步进吸附（30 / 35 / … / 100）
        assertEquals(30, defaults.withPanelAlphaPercent(30).panelAlphaPercent)
        assertEquals(30, defaults.withPanelAlphaPercent(32).panelAlphaPercent)
        assertEquals(35, defaults.withPanelAlphaPercent(33).panelAlphaPercent)
        assertEquals(45, defaults.withPanelAlphaPercent(47).panelAlphaPercent)
        assertEquals(50, defaults.withPanelAlphaPercent(48).panelAlphaPercent)
        assertEquals(50, defaults.withPanelAlphaPercent(50).panelAlphaPercent)
        assertEquals(50, defaults.withPanelAlphaPercent(52).panelAlphaPercent)
        assertEquals(55, defaults.withPanelAlphaPercent(53).panelAlphaPercent)
        assertEquals(95, defaults.withPanelAlphaPercent(93).panelAlphaPercent)
        assertEquals(100, defaults.withPanelAlphaPercent(98).panelAlphaPercent)
        // 相同值不产生新实例
        val half = defaults.withPanelAlphaPercent(50)
        assertSame(half, half.withPanelAlphaPercent(50))
        assertSame(half, half.withPanelAlphaPercent(51))
        // alpha 系数映射
        assertEquals(0.30f, defaults.withPanelAlphaPercent(30).panelAlpha, 1e-6f)
        assertEquals(0.50f, half.panelAlpha, 1e-6f)
        assertEquals(1.00f, defaults.withPanelAlphaPercent(100).panelAlpha, 1e-6f)
    }

    @Test
    fun parseStoredFallsBackPerFieldToUiDefaults() {
        // 全部缺失（SharedPreferences 默认值 0 / null）→ 默认 红 / 4 / 90%
        val missing = FloatingOverlaySettings.parseStored(null, 0, 0)
        assertEquals(FloatingOverlaySettings(), missing)

        // 合法存储值（小写颜色规范化为大写）
        val stored = FloatingOverlaySettings.parseStored("#007aff", 8, 50)
        assertEquals("#007AFF", stored.color)
        assertEquals(8, stored.lineWidth)
        assertEquals(50, stored.panelAlphaPercent)

        // 单字段非法只回退该字段：非法颜色回退 UI 默认红（#FF3B30，而不是协议 accent #FF6B35）
        val badColor = FloatingOverlaySettings.parseStored("oops", 2, 65)
        assertEquals("#FF3B30", badColor.color)
        assertTrue(badColor.color != AppConfig.STROKE_COLOR_DEFAULT, "非法颜色应回退 UI 红而非协议 accent")
        assertEquals(2, badColor.lineWidth)
        assertEquals(65, badColor.panelAlphaPercent)

        // 非法线宽回退 4，其余保留
        val badWidth = FloatingOverlaySettings.parseStored("#FFFFFF", 3, 75)
        assertEquals("#FFFFFF", badWidth.color)
        assertEquals(4, badWidth.lineWidth)
        assertEquals(75, badWidth.panelAlphaPercent)

        // 透明度越界回退 90；边界 30 / 100 接受；不强制 5 的倍数（兼容历史值）
        assertEquals(90, FloatingOverlaySettings.parseStored("#000000", 4, 29).panelAlphaPercent)
        assertEquals(90, FloatingOverlaySettings.parseStored("#000000", 4, -5).panelAlphaPercent)
        assertEquals(90, FloatingOverlaySettings.parseStored("#000000", 4, 101).panelAlphaPercent)
        assertEquals(30, FloatingOverlaySettings.parseStored("#000000", 4, 30).panelAlphaPercent)
        assertEquals(100, FloatingOverlaySettings.parseStored("#000000", 4, 100).panelAlphaPercent)
        assertEquals(77, FloatingOverlaySettings.parseStored("#000000", 4, 77).panelAlphaPercent)
        // 纯黑合法
        assertEquals("#000000", FloatingOverlaySettings.parseStored("#000000", 4, 90).color)
    }

    @Test
    fun modifiedSettingsRoundTripThroughStoredFields() {
        val saved = FloatingOverlaySettings()
            .withColor("#34c759")
            .withLineWidth(2)
            .withPanelAlphaPercent(48)
        assertEquals("#34C759", saved.color)
        assertEquals(2, saved.lineWidth)
        assertEquals(50, saved.panelAlphaPercent)

        val restored = FloatingOverlaySettings.parseStored(saved.color, saved.lineWidth, saved.panelAlphaPercent)
        assertEquals(saved, restored)
        assertTrue(restored.lineWidth in FloatingOverlaySettings.LINE_WIDTH_OPTIONS)
    }
}

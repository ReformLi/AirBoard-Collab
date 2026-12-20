package com.hpu.airboard.host

import com.hpu.airboard.core.AppConfig

/**
 * Android 悬浮批注层设置（组 3：画笔颜色 / 画笔大小 / 悬浮框透明度）。
 *
 * commonMain 纯逻辑，供 desktopTest 直接覆盖；Android 端用 SharedPreferences
 * （`airboard_overlay_settings`）读写，编码为：颜色 `#RRGGBB`、大小 `2/4/8`、透明度 `30–100`。
 *
 * 默认值：红 [AppConfig.STROKE_COLOR_UI_DEFAULT] / 4 / 90%（首次安装或存储值非法时回退）。
 * 透明度约定：透明度百分比只作用于工具栏面板整体（`alpha = percent / 100`），设置弹框本身不受影响。
 */
internal data class FloatingOverlaySettings(
    /** 新笔画颜色（`#RRGGBB` 大写，取自 [AppConfig.STROKE_COLOR_PRESETS] 或合法自定义色）。 */
    val color: String = AppConfig.STROKE_COLOR_UI_DEFAULT,
    /** 新笔画线宽档位（2 / 4 / 8）。 */
    val lineWidth: Int = FloatingOverlayDrawState.DEFAULT_LINE_WIDTH,
    /** 工具栏面板整体透明度百分比（30–100，步进 5）。 */
    val panelAlphaPercent: Int = DEFAULT_PANEL_ALPHA_PERCENT,
) {
    /** 工具栏面板整体透明度系数（0.30f–1.0f）。 */
    val panelAlpha: Float
        get() = panelAlphaPercent / 100f

    /** 选择画笔颜色：合法值规范化为大写；非法值或与当前相同则返回原实例。 */
    fun withColor(raw: String?): FloatingOverlaySettings {
        if (!AppConfig.isValidStrokeColor(raw)) return this
        val normalized = raw!!.uppercase()
        return if (normalized == color) this else copy(color = normalized)
    }

    /** 选择画笔大小：仅接受 2 / 4 / 8，非法值或与当前相同则返回原实例。 */
    fun withLineWidth(width: Int): FloatingOverlaySettings =
        if (!AppConfig.isValidLineWidth(width) || width == lineWidth) this else copy(lineWidth = width)

    /** 调整工具栏透明度：夹取到 30–100 并吸附到 5 的步进；与当前相同则返回原实例。 */
    fun withPanelAlphaPercent(percent: Int): FloatingOverlaySettings {
        val snapped = snapPanelAlphaPercent(percent)
        return if (snapped == panelAlphaPercent) this else copy(panelAlphaPercent = snapped)
    }

    companion object {
        /** 默认工具栏透明度（90%）。 */
        const val DEFAULT_PANEL_ALPHA_PERCENT: Int = 90
        /** 透明度下限（30%）：再低会导致工具栏按钮难以辨认。 */
        const val MIN_PANEL_ALPHA_PERCENT: Int = 30
        /** 透明度上限（100%）。 */
        const val MAX_PANEL_ALPHA_PERCENT: Int = 100
        /** 滑块步进（5%）。 */
        const val PANEL_ALPHA_STEP: Int = 5

        /** 6 色预设（与 [AppConfig.STROKE_COLOR_PRESETS] 同源，避免 UI 硬编码）。 */
        val COLOR_PRESETS: List<String> = AppConfig.STROKE_COLOR_PRESETS

        /** 画笔大小三档（与协议允许档位一致）。 */
        val LINE_WIDTH_OPTIONS: List<Int> = AppConfig.ALLOWED_LINE_WIDTHS

        /** 将任意百分比夹取到 [MIN_PANEL_ALPHA_PERCENT, MAX_PANEL_ALPHA_PERCENT]。 */
        fun clampPanelAlphaPercent(percent: Int): Int =
            percent.coerceIn(MIN_PANEL_ALPHA_PERCENT, MAX_PANEL_ALPHA_PERCENT)

        /** 夹取并吸附到 [PANEL_ALPHA_STEP] 的整数倍（30 / 35 / … / 100）。 */
        fun snapPanelAlphaPercent(percent: Int): Int {
            val clamped = clampPanelAlphaPercent(percent)
            val steps = (clamped - MIN_PANEL_ALPHA_PERCENT + PANEL_ALPHA_STEP / 2) / PANEL_ALPHA_STEP
            return (MIN_PANEL_ALPHA_PERCENT + steps * PANEL_ALPHA_STEP)
                .coerceIn(MIN_PANEL_ALPHA_PERCENT, MAX_PANEL_ALPHA_PERCENT)
        }

        /**
         * 解析持久化值（SharedPreferences 默认传 null / 0 表示缺失）：
         * - 颜色：合法 `#RRGGBB` 规范化为大写，否则回退 UI 默认红（不是协议 accent 兜底）；
         * - 大小：仅 2 / 4 / 8，否则回退 4；
         * - 透明度：必须落在 30–100（不强制 5 的倍数，兼容手工/旧值），否则回退 90。
         */
        fun parseStored(color: String?, lineWidth: Int, panelAlphaPercent: Int): FloatingOverlaySettings {
            val resolvedColor = if (AppConfig.isValidStrokeColor(color)) {
                color!!.uppercase()
            } else {
                AppConfig.STROKE_COLOR_UI_DEFAULT
            }
            val resolvedWidth = if (AppConfig.isValidLineWidth(lineWidth)) {
                lineWidth
            } else {
                FloatingOverlayDrawState.DEFAULT_LINE_WIDTH
            }
            val resolvedAlpha = if (panelAlphaPercent in MIN_PANEL_ALPHA_PERCENT..MAX_PANEL_ALPHA_PERCENT) {
                panelAlphaPercent
            } else {
                DEFAULT_PANEL_ALPHA_PERCENT
            }
            return FloatingOverlaySettings(resolvedColor, resolvedWidth, resolvedAlpha)
        }
    }
}

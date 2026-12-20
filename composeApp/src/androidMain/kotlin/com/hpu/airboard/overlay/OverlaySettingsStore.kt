package com.hpu.airboard.overlay

import android.content.Context
import com.hpu.airboard.host.FloatingOverlaySettings

/**
 * 悬浮批注层设置持久化（组 3，Android 专属）。
 *
 * 独立于工具栏位置文件 `airboard_overlay_toolbar`，使用 `airboard_overlay_settings`：
 * - `color`（String，`#RRGGBB` 大写）
 * - `line_width`（Int，2 / 4 / 8）
 * - `panel_alpha_percent`（Int，30–100）
 *
 * 读取时经 commonMain [FloatingOverlaySettings.parseStored] 校验，缺失或非法值回退默认（红 / 4 / 90%）。
 */
internal class OverlaySettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 读取已保存设置；未保存过或字段非法时按字段回退默认值。 */
    fun load(): FloatingOverlaySettings = FloatingOverlaySettings.parseStored(
        color = prefs.getString(KEY_COLOR, null),
        lineWidth = prefs.getInt(KEY_LINE_WIDTH, 0),
        panelAlphaPercent = prefs.getInt(KEY_PANEL_ALPHA_PERCENT, 0),
    )

    /** 写入完整设置（`apply()` 异步落盘）。 */
    fun save(settings: FloatingOverlaySettings) {
        runCatching {
            prefs.edit()
                .putString(KEY_COLOR, settings.color)
                .putInt(KEY_LINE_WIDTH, settings.lineWidth)
                .putInt(KEY_PANEL_ALPHA_PERCENT, settings.panelAlphaPercent)
                .apply()
        }
    }

    companion object {
        const val PREFS_NAME: String = "airboard_overlay_settings"
        const val KEY_COLOR: String = "color"
        const val KEY_LINE_WIDTH: String = "line_width"
        const val KEY_PANEL_ALPHA_PERCENT: String = "panel_alpha_percent"
    }
}

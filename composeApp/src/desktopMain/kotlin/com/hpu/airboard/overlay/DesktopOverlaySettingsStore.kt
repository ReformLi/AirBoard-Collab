package com.hpu.airboard.overlay

import com.hpu.airboard.host.desktopOverlayParseLineWidth
import com.hpu.airboard.host.desktopOverlayParseStrokeColor
import java.util.prefs.Preferences

/**
 * PC 置顶批注层画笔设置持久化（`java.util.prefs.Preferences`，与工具栏位置同一节点，无新依赖）。
 *
 * 键：`stroke_color`（`#RRGGBB`）、`stroke_line_width`（2 / 4 / 8）。
 * 读取经 [desktopOverlayParseStrokeColor] / [desktopOverlayParseLineWidth] 校验回退
 * （非法颜色 → `STROKE_COLOR_UI_DEFAULT` `#FF3B30`，非法线宽 → 4）；任何读写异常都吞掉并回落默认值，
 * 不影响置顶批注层功能。
 */
internal object DesktopOverlaySettingsStore {

    private const val NODE_PATH: String = "com/hpu/airboard/desktop-overlay"
    private const val KEY_COLOR: String = "stroke_color"
    private const val KEY_LINE_WIDTH: String = "stroke_line_width"

    /** 读取颜色 / 线宽；未保存时返回默认值。 */
    fun load(): Pair<String, Int> = runCatching {
        val node = Preferences.userRoot().node(NODE_PATH)
        desktopOverlayParseStrokeColor(node.get(KEY_COLOR, null)) to
            desktopOverlayParseLineWidth(node.getInt(KEY_LINE_WIDTH, -1))
    }.getOrDefault(desktopOverlayParseStrokeColor(null) to desktopOverlayParseLineWidth(-1))

    /** 保存颜色 / 线宽；失败忽略。 */
    fun save(color: String, lineWidth: Int) {
        runCatching {
            val node = Preferences.userRoot().node(NODE_PATH)
            node.put(KEY_COLOR, desktopOverlayParseStrokeColor(color))
            node.putInt(KEY_LINE_WIDTH, desktopOverlayParseLineWidth(lineWidth))
            node.flush()
        }
    }
}

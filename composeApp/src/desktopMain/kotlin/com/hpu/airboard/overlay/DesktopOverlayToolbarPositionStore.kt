package com.hpu.airboard.overlay

import java.util.prefs.Preferences

/**
 * PC 工具栏位置持久化（`java.util.prefs.Preferences`，系统自带无新依赖）。
 *
 * 仅保存工具栏锚点（左边缘 x + 顶边 y）在当前屏幕内的千分比（0..1000），读取时按当前屏幕尺寸换算并约束在屏幕内。
 * 顶边（主按钮所在边）锚点与折叠 / 展开一致（展开向下生长、折叠向上收回，顶边不动），与 Android 2.6
 * `SharedPreferences("airboard_overlay_toolbar")` 的 `edge + y_ratio` 思路一致（PC 不吸附）。
 * 组 4–6 的旧键 `toolbar_bottom_permille`（底边锚点）不再读取，保存时顺手移除。
 * 任何偏好读写异常（受限环境 / 无用户根节点）都被吞掉并按“未保存过”处理，不影响置顶批注层功能。
 */
internal object DesktopOverlayToolbarPositionStore {

    private const val NODE_PATH: String = "com/hpu/airboard/desktop-overlay"
    private const val KEY_X: String = "toolbar_x_permille"
    private const val KEY_TOP: String = "toolbar_top_permille"

    /** 旧版本底边锚点键（已废弃，仅用于保存时清理）。 */
    private const val KEY_LEGACY_BOTTOM: String = "toolbar_bottom_permille"

    /** 读取已保存位置（x 千分比, 顶边千分比）；未保存或读取失败返回 null。 */
    fun load(): Pair<Int, Int>? = runCatching {
        val node = Preferences.userRoot().node(NODE_PATH)
        val x = node.get(KEY_X, null)?.toIntOrNull() ?: return null
        val top = node.get(KEY_TOP, null)?.toIntOrNull() ?: return null
        x to top
    }.getOrNull()

    /** 保存位置（x 千分比, 顶边千分比）；失败忽略。 */
    fun save(xPermille: Int, topPermille: Int) {
        runCatching {
            val node = Preferences.userRoot().node(NODE_PATH)
            node.putInt(KEY_X, xPermille)
            node.putInt(KEY_TOP, topPermille)
            node.remove(KEY_LEGACY_BOTTOM)
            node.flush()
        }
    }
}

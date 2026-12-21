package com.hpu.airboard.host

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.overlay.DesktopToolbarAction
import com.hpu.airboard.protocol.Tool
import java.awt.Rectangle
import kotlin.math.roundToInt

/** 悬停工具按钮后显示二级子框的打开延迟（毫秒）。 */
internal const val DESKTOP_OVERLAY_HOVER_OPEN_DELAY_MS: Int = 280

/** 离开工具按钮与子框后关闭子框的延迟（毫秒，留出鼠标穿越空白区的时间）。 */
internal const val DESKTOP_OVERLAY_HOVER_CLOSE_DELAY_MS: Int = 280

/** 工具栏与子框之间的水平间隙（逻辑像素，随缩放因子放大）。 */
internal const val DESKTOP_OVERLAY_SUBPANEL_GAP: Int = 6

/** PC 工具栏 hover 二级子框的纯状态（桌面端独立实现，desktopTest 直接覆盖）。 */
internal data class DesktopOverlayHoverState(
    /** 当前悬停的工具按钮（4 个工具之一；null = 无或非工具按钮）。 */
    val hoverTool: Tool? = null,
    /** 打开二级子框的工具来源：鼠标离开按钮进入子框期间保持不变，避免颜色行 / 橡皮布局跳动。 */
    val subPanelTool: Tool? = null,
    /** 指针当前是否位于二级子框内（为真时取消关闭定时器）。 */
    val subPanelHovered: Boolean = false,
    /** 二级子框当前是否显示。 */
    val subPanelVisible: Boolean = false,
    /** 新笔画颜色（`#RRGGBB` 大写，取自 [AppConfig.STROKE_COLOR_PRESETS] 或合法自定义色）。 */
    val color: String = AppConfig.STROKE_COLOR_UI_DEFAULT,
    /** 新笔画线宽档位（2 / 4 / 8）。 */
    val lineWidth: Int = FloatingOverlayDrawState.DEFAULT_LINE_WIDTH,
) {
    /** 颜色行是否显示：由打开子框的工具决定，橡皮只显示线宽行。 */
    val showColorRow: Boolean get() = subPanelTool != null && subPanelTool != Tool.ERASER

    /** 是否仍有悬停焦点（工具按钮或子框），用于决定是否继续保留子框。 */
    val keepOpen: Boolean get() = hoverTool != null || subPanelHovered

    /** 选择颜色：非法的 `#RRGGBB` 忽略，合法值规范化为大写。 */
    fun withColor(raw: String?): DesktopOverlayHoverState {
        if (!AppConfig.isValidStrokeColor(raw)) return this
        val normalized = raw!!.uppercase()
        return if (normalized == color) this else copy(color = normalized)
    }

    /** 选择线宽：仅接受 2 / 4 / 8。 */
    fun withLineWidth(width: Int): DesktopOverlayHoverState =
        if (!AppConfig.isValidLineWidth(width) || width == lineWidth) this else copy(lineWidth = width)
}

/** 二级子框缩放后的尺寸（逻辑像素，随 [desktopOverlayToolbarScale] 等比放大）。 */
internal data class DesktopOverlaySubPanelSize(val width: Int, val height: Int)

/** 工具栏动作 → 触发 hover 子框的工具（仅画笔 / 矩形 / 箭头 / 橡皮）。 */
internal fun desktopOverlayHoverToolForAction(action: DesktopToolbarAction): Tool? = when (action) {
    DesktopToolbarAction.TOOL_PEN -> Tool.PEN
    DesktopToolbarAction.TOOL_RECT -> Tool.RECT
    DesktopToolbarAction.TOOL_ARROW -> Tool.ARROW
    DesktopToolbarAction.TOOL_ERASER -> Tool.ERASER
    else -> null
}

/**
 * 二级子框逻辑尺寸（未乘 Windows DPI）：
 * - 颜色行：6 色 × 28 + 5 间距 × 8 = 208；
 * - 线宽行：3 档 × 56 + 2 间距 × 8 = 184，故橡皮子框宽度自适应收窄；
 * - 内边距 10、行间距 10；颜色行高 34、线宽行高 34；圆角 12。
 */
internal fun desktopOverlaySubPanelSize(showColorRow: Boolean, scale: Float): DesktopOverlaySubPanelSize {
    val factor = desktopOverlayToolbarScale(scale)
    val width = (if (showColorRow) 228f else 204f) * factor
    val height = (if (showColorRow) 98f else 54f) * factor
    return DesktopOverlaySubPanelSize(width.roundToInt(), height.roundToInt())
}

/** 二级子框弹出侧：工具栏在屏幕左半 → 右侧；右半（含正中）→ 左侧。 */
internal enum class DesktopOverlaySubPanelSide { LEFT, RIGHT }

internal fun desktopOverlaySubPanelSide(
    toolbarBounds: Rectangle,
    screenBounds: Rectangle,
): DesktopOverlaySubPanelSide {
    val toolbarCenterX = toolbarBounds.x.toDouble() + toolbarBounds.width / 2.0
    val screenCenterX = screenBounds.x.toDouble() + screenBounds.width / 2.0
    return if (toolbarCenterX < screenCenterX) DesktopOverlaySubPanelSide.RIGHT else DesktopOverlaySubPanelSide.LEFT
}

/**
 * 计算二级子框窗口边界（纯函数）：
 * - 按工具栏中心与屏幕中心比较动态选侧，与工具栏保持 [gap] 间距、不重叠；
 * - 垂直以触发按钮中心对齐；
 * - 结果夹取在屏幕可用区内（支持负坐标副屏），必要时缩小到屏幕宽/高内，不出屏。
 *
 * @param buttonRect 触发按钮在工具栏内的矩形（与 [toolbarBounds] 同一坐标尺度，均已按 scale 放大）。
 */
internal fun desktopOverlaySubPanelBounds(
    toolbarBounds: Rectangle,
    buttonRect: Rectangle,
    screenBounds: Rectangle,
    subPanelWidth: Int,
    subPanelHeight: Int,
    gap: Int = DESKTOP_OVERLAY_SUBPANEL_GAP,
): Rectangle {
    val width = subPanelWidth.coerceIn(1, screenBounds.width.coerceAtLeast(1))
    val height = subPanelHeight.coerceIn(1, screenBounds.height.coerceAtLeast(1))
    val side = desktopOverlaySubPanelSide(toolbarBounds, screenBounds)
    val x = if (side == DesktopOverlaySubPanelSide.RIGHT) {
        toolbarBounds.x + toolbarBounds.width + gap
    } else {
        toolbarBounds.x - gap - width
    }
    val buttonCenterY = toolbarBounds.y + buttonRect.y + buttonRect.height / 2f
    val y = (buttonCenterY - height / 2f).roundToInt()
    val maxX = screenBounds.x + (screenBounds.width - width).coerceAtLeast(0)
    val maxY = screenBounds.y + (screenBounds.height - height).coerceAtLeast(0)
    return Rectangle(
        x.coerceIn(screenBounds.x, maxX),
        y.coerceIn(screenBounds.y, maxY),
        width,
        height,
    )
}

/** 触发按钮在屏幕坐标系下的矩形（[buttonRect] 为工具栏内部坐标，已按缩放因子放大）。 */
internal fun desktopOverlayHoverTriggerButtonBounds(
    toolbarBounds: Rectangle,
    buttonRect: Rectangle,
): Rectangle = Rectangle(
    toolbarBounds.x + buttonRect.x,
    toolbarBounds.y + buttonRect.y,
    buttonRect.width,
    buttonRect.height,
)

/**
 * 指针是否仍处于「触发按钮 ↔ 二级子框」的转移通道内：
 * - 指针在触发按钮或子框内 → true；
 * - 两者之间按并集矩形形成连续通道（直线 / 斜线穿越空白区均覆盖）→ true；
 * - 指针移到画布其他位置 → false（视为离开，应收起子框后才允许作画）。
 */
internal fun desktopOverlayHoverTransferZoneContains(
    pointerX: Int,
    pointerY: Int,
    triggerButtonBounds: Rectangle,
    subPanelBounds: Rectangle,
): Boolean = triggerButtonBounds.union(subPanelBounds).contains(pointerX, pointerY)

/** 从持久化值解析颜色：合法 `#RRGGBB` 大写，非法回退 [AppConfig.STROKE_COLOR_UI_DEFAULT]。 */
internal fun desktopOverlayParseStrokeColor(raw: String?): String =
    if (AppConfig.isValidStrokeColor(raw)) raw!!.uppercase() else AppConfig.STROKE_COLOR_UI_DEFAULT

/** 从持久化值解析线宽：仅 2 / 4 / 8，非法回退 [FloatingOverlayDrawState.DEFAULT_LINE_WIDTH]。 */
internal fun desktopOverlayParseLineWidth(raw: Int): Int =
    if (AppConfig.isValidLineWidth(raw)) raw else FloatingOverlayDrawState.DEFAULT_LINE_WIDTH

/** 是否允许显示二级子框（展开态 + 悬停 4 工具之一 + 不在拖动）。 */
internal fun desktopOverlayHoverShouldShow(
    hoverTool: Tool?,
    expanded: Boolean,
    dragging: Boolean,
): Boolean = hoverTool != null && expanded && !dragging

/** 是否应立即隐藏二级子框（折叠 / 拖动 / 工具与子框均已离开）。 */
internal fun desktopOverlayHoverShouldHide(
    hoverTool: Tool?,
    subPanelHovered: Boolean,
    expanded: Boolean,
    dragging: Boolean,
): Boolean = !expanded || dragging || (hoverTool == null && !subPanelHovered)

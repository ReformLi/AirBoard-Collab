package com.hpu.airboard.host

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.overlay.DesktopToolbarAction
import com.hpu.airboard.protocol.Tool
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PC 工具栏 hover 二级子框纯逻辑测试（颜色/线宽悬停面板）。 */
class DesktopOverlayHoverUiTest {

    @Test
    fun onlyFourToolActionsTriggerHoverSubPanel() {
        assertEquals(Tool.PEN, desktopOverlayHoverToolForAction(DesktopToolbarAction.TOOL_PEN))
        assertEquals(Tool.RECT, desktopOverlayHoverToolForAction(DesktopToolbarAction.TOOL_RECT))
        assertEquals(Tool.ARROW, desktopOverlayHoverToolForAction(DesktopToolbarAction.TOOL_ARROW))
        assertEquals(Tool.ERASER, desktopOverlayHoverToolForAction(DesktopToolbarAction.TOOL_ERASER))
        assertNull(desktopOverlayHoverToolForAction(DesktopToolbarAction.TOGGLE_PANEL))
        assertNull(desktopOverlayHoverToolForAction(DesktopToolbarAction.UNDO))
        assertNull(desktopOverlayHoverToolForAction(DesktopToolbarAction.HIDE_ANNOTATIONS))
        assertNull(desktopOverlayHoverToolForAction(DesktopToolbarAction.CLEAR))
    }

    @Test
    fun hoverShowsOnlyWhenExpandedAndNotDraggingAndCancelsOnLeave() {
        assertTrue(desktopOverlayHoverShouldShow(Tool.PEN, expanded = true, dragging = false))
        assertFalse(desktopOverlayHoverShouldShow(null, expanded = true, dragging = false))
        assertFalse(desktopOverlayHoverShouldShow(Tool.PEN, expanded = false, dragging = false))
        assertFalse(desktopOverlayHoverShouldShow(Tool.PEN, expanded = true, dragging = true))
        // 离开按钮后，只要指针仍在子框内就不应立即隐藏；两者都离开才隐藏
        assertFalse(desktopOverlayHoverShouldHide(null, subPanelHovered = true, expanded = true, dragging = false))
        assertTrue(desktopOverlayHoverShouldHide(null, subPanelHovered = false, expanded = true, dragging = false))
        // 折叠或拖动时无论悬停何处都立即隐藏
        assertTrue(desktopOverlayHoverShouldHide(Tool.PEN, subPanelHovered = true, expanded = false, dragging = false))
        assertTrue(desktopOverlayHoverShouldHide(Tool.PEN, subPanelHovered = true, expanded = true, dragging = true))
        assertEquals(280, DESKTOP_OVERLAY_HOVER_OPEN_DELAY_MS)
        assertEquals(280, DESKTOP_OVERLAY_HOVER_CLOSE_DELAY_MS)
    }

    @Test
    fun subPanelChoosesOppositeSideBasedOnToolbarHalfOfScreen() {
        val screen = Rectangle(0, 0, 1707, 1067)
        val leftToolbar = Rectangle(40, 300, 81, 441)
        val rightToolbar = Rectangle(1580, 300, 81, 441)
        assertEquals(DesktopOverlaySubPanelSide.RIGHT, desktopOverlaySubPanelSide(leftToolbar, screen))
        assertEquals(DesktopOverlaySubPanelSide.LEFT, desktopOverlaySubPanelSide(rightToolbar, screen))
        val buttonRect = Rectangle(7, 7, 66, 57)
        val size = desktopOverlaySubPanelSize(showColorRow = true, scale = 1.5f)
        val leftBounds = desktopOverlaySubPanelBounds(leftToolbar, buttonRect, screen, size.width, size.height)
        val rightBounds = desktopOverlaySubPanelBounds(rightToolbar, buttonRect, screen, size.width, size.height)
        assertEquals(leftToolbar.x + leftToolbar.width + DESKTOP_OVERLAY_SUBPANEL_GAP, leftBounds.x)
        assertEquals(rightToolbar.x - DESKTOP_OVERLAY_SUBPANEL_GAP - size.width, rightBounds.x)
        // 与工具栏不重叠
        assertTrue(leftBounds.x >= leftToolbar.x + leftToolbar.width)
        assertTrue(rightBounds.x + rightBounds.width <= rightToolbar.x)
    }

    @Test
    fun subPanelClampsInsideScreenIncludingNegativeOriginSecondaryScreen() {
        val screen = Rectangle(-1024, 0, 1024, 768)
        val toolbarTop = Rectangle(-990, 0, 81, 441)
        val toolbarBottom = Rectangle(-990, 700, 81, 441)
        val buttonRect = Rectangle(7, 7, 66, 57)
        val size = desktopOverlaySubPanelSize(showColorRow = true, scale = 1.5f)
        val topBounds = desktopOverlaySubPanelBounds(toolbarTop, buttonRect, screen, size.width, size.height)
        val bottomBounds = desktopOverlaySubPanelBounds(toolbarBottom, buttonRect, screen, size.width, size.height)
        assertEquals(screen.y, topBounds.y)
        assertEquals(screen.y + screen.height - size.height, bottomBounds.y)
        assertTrue(topBounds.x >= screen.x && topBounds.x + topBounds.width <= screen.x + screen.width)
        assertTrue(bottomBounds.y >= screen.y && bottomBounds.y + bottomBounds.height <= screen.y + screen.height)
        // 屏幕比子框还小：夹到屏内且不产生负尺寸
        val tiny = Rectangle(-100, -100, 80, 40)
        val tinyBounds = desktopOverlaySubPanelBounds(toolbarTop, buttonRect, tiny, size.width, size.height)
        assertEquals(Rectangle(-100, -100, 80, 40), tinyBounds)
    }

    @Test
    fun eraserUsesWidthOnlyPanelWithAdaptiveSize() {
        val full = desktopOverlaySubPanelSize(showColorRow = true, scale = 1.5f)
        val widthOnly = desktopOverlaySubPanelSize(showColorRow = false, scale = 1.5f)
        assertEquals(342, full.width)
        assertEquals(147, full.height)
        assertEquals(306, widthOnly.width)
        assertEquals(81, widthOnly.height)
        assertTrue(widthOnly.width < full.width && widthOnly.height < full.height)
        val eraserState = DesktopOverlayHoverState(hoverTool = Tool.ERASER, subPanelTool = Tool.ERASER)
        val penState = DesktopOverlayHoverState(hoverTool = Tool.PEN, subPanelTool = Tool.PEN)
        assertFalse(eraserState.showColorRow)
        assertTrue(penState.showColorRow)
        // 鼠标离开按钮进入子框期间 hoverTool=null，仍应保持颜色行不变
        assertTrue(penState.copy(hoverTool = null, subPanelHovered = true).showColorRow)
        assertFalse(eraserState.copy(hoverTool = null, subPanelHovered = true).showColorRow)
    }

    @Test
    fun transferZoneCoversButtonToSubPanelPathButNotCanvas() {
        val screen = Rectangle(0, 0, 2560, 1600)
        val toolbar = Rectangle(1900, 900, 81, 441) // 右半屏 → 子框弹左侧
        val buttonLocal = Rectangle(7, 64, 66, 57) // 画笔按钮（逻辑像素 × 1.5）
        val size = desktopOverlaySubPanelSize(showColorRow = true, scale = 1.5f)
        val subBounds = desktopOverlaySubPanelBounds(toolbar, buttonLocal, screen, size.width, size.height, gap = 9)
        val trigger = desktopOverlayHoverTriggerButtonBounds(toolbar, buttonLocal)
        assertEquals(Rectangle(1907, 964, 66, 57), trigger)

        // 按钮内 / 按钮与子框之间空白通道 / 子框内：均保持打开（路径合法，不消失）
        assertTrue(desktopOverlayHoverTransferZoneContains(trigger.x + 33, trigger.y + 28, trigger, subBounds))
        assertTrue(desktopOverlayHoverTransferZoneContains(toolbar.x - 4, trigger.y + 28, trigger, subBounds))
        assertTrue(desktopOverlayHoverTransferZoneContains(subBounds.x + 12, subBounds.y + 12, trigger, subBounds))

        // 画布其他位置：视为离开，应收起子框后才允许作画
        assertFalse(desktopOverlayHoverTransferZoneContains(subBounds.x - 60, subBounds.y + 20, trigger, subBounds))
        assertFalse(desktopOverlayHoverTransferZoneContains(subBounds.x + 20, subBounds.y - 30, trigger, subBounds))
        assertFalse(
            desktopOverlayHoverTransferZoneContains(
                subBounds.x + 20,
                subBounds.y + subBounds.height + 40,
                trigger,
                subBounds,
            ),
        )
    }

    @Test
    fun transferZoneWorksWithLeftSideToolbarAndNegativeOriginScreen() {
        val screen = Rectangle(-1920, 0, 1920, 1080)
        val toolbar = Rectangle(-1750, 420, 81, 441) // 负坐标屏左半 → 子框弹右侧
        val buttonLocal = Rectangle(7, 122, 66, 57) // 矩形按钮
        val size = desktopOverlaySubPanelSize(showColorRow = false, scale = 1.5f)
        val subBounds = desktopOverlaySubPanelBounds(toolbar, buttonLocal, screen, size.width, size.height, gap = 9)
        val trigger = desktopOverlayHoverTriggerButtonBounds(toolbar, buttonLocal)
        assertEquals(DesktopOverlaySubPanelSide.RIGHT, desktopOverlaySubPanelSide(toolbar, screen))
        assertTrue(
            desktopOverlayHoverTransferZoneContains(
                toolbar.x + toolbar.width + 4,
                trigger.y + 20,
                trigger,
                subBounds,
            ),
        )
        assertTrue(desktopOverlayHoverTransferZoneContains(subBounds.x + 10, subBounds.y + 10, trigger, subBounds))
        assertFalse(
            desktopOverlayHoverTransferZoneContains(
                subBounds.x + subBounds.width + 50,
                subBounds.y + 10,
                trigger,
                subBounds,
            ),
        )
        assertFalse(
            desktopOverlayHoverTransferZoneContains(
                toolbar.x + toolbar.width + 4,
                trigger.y - 80,
                trigger,
                subBounds,
            ),
        )
    }

    @Test
    fun repeatedSelectionsKeepSubPanelVisibleAndApplyLatestConfig() {
        val opened = DesktopOverlayHoverState(
            hoverTool = null,
            subPanelTool = Tool.PEN,
            subPanelHovered = true,
            subPanelVisible = true,
        )
        // 鼠标在子框内连续选色/线宽：子框持续显示，每次选择都更新状态，不自动收起
        var state = opened.withColor("#FFCC00").withLineWidth(2)
        state = state.withColor("#34C759").withLineWidth(8).withColor("#007AFF")
        assertTrue(state.subPanelVisible)
        assertTrue(state.subPanelHovered)
        assertEquals(Tool.PEN, state.subPanelTool)
        assertNull(state.hoverTool)
        assertTrue(state.showColorRow)
        assertEquals("#007AFF", state.color)
        assertEquals(8, state.lineWidth)
    }

    @Test
    fun colorAndLineWidthStateSwitchingAndStoredValueFallback() {
        val initial = DesktopOverlayHoverState()
        assertEquals(AppConfig.STROKE_COLOR_UI_DEFAULT, initial.color)
        assertEquals(FloatingOverlayDrawState.DEFAULT_LINE_WIDTH, initial.lineWidth)
        val blue = initial.withColor("#007aff")
        assertEquals("#007AFF", blue.color)
        assertEquals(blue, blue.withColor("invalid"))
        assertEquals(blue, blue.withColor("#007AFF"))
        val thick = blue.withLineWidth(8)
        assertEquals(8, thick.lineWidth)
        assertEquals(thick, thick.withLineWidth(5))
        assertEquals(thick, thick.withLineWidth(8))
        // 持久化解析：非法颜色回退 UI 默认红（非协议 accent），非法线宽回退 4
        assertEquals("#007AFF", desktopOverlayParseStrokeColor("#007aff"))
        assertEquals(AppConfig.STROKE_COLOR_UI_DEFAULT, desktopOverlayParseStrokeColor("bogus"))
        assertEquals(AppConfig.STROKE_COLOR_UI_DEFAULT, desktopOverlayParseStrokeColor(null))
        assertEquals(2, desktopOverlayParseLineWidth(2))
        assertEquals(4, desktopOverlayParseLineWidth(0))
        assertEquals(4, desktopOverlayParseLineWidth(6))
    }
}

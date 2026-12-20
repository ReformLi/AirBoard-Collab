package com.hpu.airboard.host

import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Tool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 悬浮层触摸绘制纯逻辑测试（Phase 3-2 子批次 1，不依赖 Android）：
 * 1. 模式切换状态机：默认观看 → 切换/进入/退出绘制，保留工具与线宽；
 * 2. 工具栏状态：工具与线宽档位切换，非法线宽忽略；
 * 3. 坐标归一化：裁剪到 [0,1]，非法尺寸/非有限值返回 null；
 * 4. 最小采样距离：与浏览器 0.0015 一致；
 * 5. 窗口标志：绘制模式移除 FLAG_NOT_TOUCHABLE、保持 NOT_FOCUSABLE 且永不 FLAG_SECURE。
 */
class OverlayDrawTest {

    @Test
    fun modeToggleSwitchesBetweenViewingAndDrawing() {
        val initial = FloatingOverlayDrawState()
        assertEquals(FloatingOverlayMode.VIEWING, initial.mode)
        assertFalse(initial.isDrawing)
        assertEquals(Tool.PEN, initial.tool)
        assertEquals(4, initial.lineWidth)

        val drawing = initial.toggleMode()
        assertEquals(FloatingOverlayMode.DRAWING, drawing.mode)
        assertTrue(drawing.isDrawing)

        val exited = drawing.toggleMode()
        assertEquals(FloatingOverlayMode.VIEWING, exited.mode)
        assertFalse(exited.isDrawing)

        assertEquals(FloatingOverlayMode.DRAWING, initial.enterDrawing().mode)
        assertEquals(FloatingOverlayMode.VIEWING, drawing.exitDrawing().mode)
        // 幂等
        assertEquals(FloatingOverlayMode.DRAWING, drawing.enterDrawing().mode)
        assertEquals(FloatingOverlayMode.VIEWING, exited.exitDrawing().mode)
    }

    @Test
    fun toolbarSelectionUpdatesToolAndLineWidth() {
        val state = FloatingOverlayDrawState()
        assertEquals(Tool.RECT, state.selectTool(Tool.RECT).tool)
        assertEquals(Tool.ARROW, state.selectTool(Tool.ARROW).tool)
        assertEquals(Tool.ERASER, state.selectTool(Tool.ERASER).tool)

        assertEquals(2, state.selectLineWidth(2).lineWidth)
        assertEquals(8, state.selectLineWidth(8).lineWidth)
        // 非法线宽（非 2 / 4 / 8）忽略，保持原状态
        assertEquals(4, state.selectLineWidth(3).lineWidth)
        assertEquals(4, state.selectLineWidth(0).lineWidth)
        assertEquals(4, state.selectLineWidth(16).lineWidth)

        // 切换模式不影响工具与线宽
        val configured = state.enterDrawing().selectTool(Tool.ARROW).selectLineWidth(8)
        assertEquals(FloatingOverlayMode.DRAWING, configured.mode)
        assertEquals(Tool.ARROW, configured.tool)
        assertEquals(8, configured.lineWidth)
        assertEquals(Tool.ARROW, configured.exitDrawing().tool)
        assertEquals(8, configured.exitDrawing().lineWidth)
    }

    @Test
    fun normalizePointMapsAndClampsToUnitSquare() {
        assertEquals(Point(0.5f, 0.25f), normalizeOverlayPoint(450f, 400f, 900f, 1600f))
        // 越界裁剪到 [0,1]（与 StrokeStore.clampedOrNull 一致）
        assertEquals(Point(0f, 0f), normalizeOverlayPoint(-10f, -20f, 900f, 1600f))
        assertEquals(Point(1f, 1f), normalizeOverlayPoint(950f, 1700f, 900f, 1600f))
        // 视图尺寸非法或坐标非有限：返回 null 忽略该点
        assertNull(normalizeOverlayPoint(10f, 10f, 0f, 100f))
        assertNull(normalizeOverlayPoint(10f, 10f, 100f, -1f))
        assertNull(normalizeOverlayPoint(Float.NaN, 10f, 100f, 100f))
        assertNull(normalizeOverlayPoint(10f, Float.POSITIVE_INFINITY, 100f, 100f))
    }

    @Test
    fun minPointDistanceSkipsTinyMovesLikeBrowser() {
        assertEquals(0.0015f, com.hpu.airboard.core.AppConfig.MIN_POINT_DISTANCE)
        val start = Point(0.5f, 0.5f)
        assertTrue(shouldAppendOverlayPoint(null, start), "首个点总是发送")
        assertFalse(shouldAppendOverlayPoint(start, Point(0.5005f, 0.5f)), "距离 < 0.0015 忽略")
        assertFalse(shouldAppendOverlayPoint(start, Point(0.5f, 0.5005f)), "距离 < 0.0015 忽略")
        assertTrue(shouldAppendOverlayPoint(start, Point(0.5015f, 0.5f)), "距离 = 0.0015 发送")
        assertTrue(shouldAppendOverlayPoint(start, Point(0.6f, 0.6f)), "明显移动发送")
    }

    @Test
    fun drawingModeWindowFlagsDropNotTouchable() {
        // 观看模式：保留触摸穿透
        val viewing = floatingOverlayWindowFlags(apiLevel = 35, drawing = false)
        assertTrue(viewing.notFocusable)
        assertTrue(viewing.notTouchable)
        assertTrue(viewing.layoutInScreen)
        assertTrue(viewing.layoutNoLimits)
        assertTrue(viewing.hardwareAccelerated)
        assertFalse(viewing.secure)

        // 绘制模式：移除 NOT_TOUCHABLE（拦截触摸），仍不抢焦点、不设 FLAG_SECURE
        for (api in listOf(26, 28, 29, 34, 35)) {
            val drawing = floatingOverlayWindowFlags(apiLevel = api, drawing = true)
            assertTrue(drawing.notFocusable, "API $api 绘制模式仍保持 FLAG_NOT_FOCUSABLE（不拦截返回/主页键）")
            assertFalse(drawing.notTouchable, "API $api 绘制模式必须移除 FLAG_NOT_TOUCHABLE")
            assertFalse(drawing.secure, "API $api 绘制模式不得请求 FLAG_SECURE（方案 A）")
            assertTrue(drawing.layoutInScreen)
            assertTrue(drawing.layoutNoLimits)
            assertTrue(drawing.hardwareAccelerated)
        }

        // 默认参数等价于观看模式
        val defaultFlags = floatingOverlayWindowFlags(29)
        assertNotNull(defaultFlags)
        assertTrue(defaultFlags.notTouchable)
    }

    // ------------------------------------------------------------------------
    // 组 2-C：悬浮框形态重构状态机（折叠/展开 ⇔ 非编辑/编辑）+ 吸附几何纯函数
    // ------------------------------------------------------------------------

    @Test
    fun defaultPanelStartsCollapsedAndViewing() {
        val initial = FloatingOverlayDrawState()
        assertFalse(initial.panelExpanded, "默认折叠（只显示主按钮）")
        assertTrue(initial.isCollapsed)
        assertFalse(initial.isDrawing)
        assertEquals(FloatingOverlayMode.VIEWING, initial.mode)
        assertEquals(Tool.PEN, initial.tool, "默认工具为画笔（编辑模式下工具单选默认项）")
        assertEquals(4, initial.lineWidth)
        assertFalse(initial.canUndo)
    }

    @Test
    fun mainButtonToggleSynchronizesPanelExpansionAndDrawingMode() {
        val collapsed = FloatingOverlayDrawState()
        val expanded = collapsed.togglePanel()
        assertTrue(expanded.panelExpanded)
        assertFalse(expanded.isCollapsed)
        assertTrue(expanded.isDrawing)
        assertEquals(FloatingOverlayMode.DRAWING, expanded.mode)

        val collapsedAgain = expanded.togglePanel()
        assertFalse(collapsedAgain.panelExpanded)
        assertTrue(collapsedAgain.isCollapsed)
        assertFalse(collapsedAgain.isDrawing)
        assertEquals(FloatingOverlayMode.VIEWING, collapsedAgain.mode)

        // expand / collapse 与 toggleMode 同步语义一致
        assertEquals(expanded, collapsed.enterDrawing())
        assertEquals(collapsed, expanded.exitDrawing())
        assertEquals(expanded, collapsed.toggleMode())
        assertEquals(collapsed, expanded.toggleMode())
    }

    @Test
    fun enterAndExitDrawingAreIdempotentAndPreserveToolAndLineWidth() {
        val configured = FloatingOverlayDrawState()
            .expand()
            .selectTool(Tool.ARROW)
            .selectLineWidth(8)
        assertTrue(configured.panelExpanded)
        assertEquals(configured, configured.expand(), "重复展开幂等")
        assertEquals(configured, configured.enterDrawing(), "重复进入编辑幂等")

        val collapsed = configured.exitDrawing()
        assertFalse(collapsed.panelExpanded)
        assertFalse(collapsed.isDrawing)
        assertEquals(Tool.ARROW, collapsed.tool, "折叠/退出编辑保留当前工具")
        assertEquals(8, collapsed.lineWidth, "折叠/退出编辑保留当前线宽")
        assertEquals(collapsed, collapsed.exitDrawing(), "重复折叠幂等")
        assertEquals(collapsed, collapsed.collapse(), "重复折叠幂等")
    }

    @Test
    fun toolSelectionIsSingleAndSelectingSameToolIsNoOp() {
        val expanded = FloatingOverlayDrawState().expand()
        var state = expanded
        for (tool in listOf(Tool.PEN, Tool.RECT, Tool.ARROW, Tool.ERASER)) {
            state = state.selectTool(tool)
            assertEquals(tool, state.tool, "当前选中工具唯一为 $tool")
            assertTrue(state.panelExpanded, "切换工具不折叠面板、不退出编辑")
        }
        val rect = expanded.selectTool(Tool.RECT)
        assertEquals(rect, rect.selectTool(Tool.RECT), "点击已选中工具状态不变")
        // 切换两次仍只有最后一次选中的工具生效（单选）
        val eraser = rect.selectTool(Tool.ERASER)
        assertEquals(Tool.ERASER, eraser.tool)
        assertFalse(eraser.tool == Tool.RECT)
    }

    @Test
    fun undoAvailabilityUpdatesIndependentlyOfPanelToolAndLineWidth() {
        val base = FloatingOverlayDrawState()
            .expand()
            .selectTool(Tool.RECT)
            .selectLineWidth(8)
        val canUndo = base.withUndoAvailable(true)
        assertTrue(canUndo.canUndo)
        assertEquals(base.panelExpanded, canUndo.panelExpanded)
        assertEquals(Tool.RECT, canUndo.tool)
        assertEquals(8, canUndo.lineWidth)
        assertEquals(canUndo, canUndo.withUndoAvailable(true), "写入相同撤销可用性幂等")
        val cannotUndo = canUndo.withUndoAvailable(false)
        assertFalse(cannotUndo.canUndo)
        assertEquals(Tool.RECT, cannotUndo.tool)
        assertTrue(cannotUndo.panelExpanded)
    }

    @Test
    fun dockEdgeSnapPicksNearestSideAndClampsPanelIntoAvailableArea() {
        assertEquals(OverlayDockEdge.LEFT, nearestOverlayDockEdge(panelX = 0f, panelWidth = 100f, screenWidth = 1000f))
        assertEquals(OverlayDockEdge.RIGHT, nearestOverlayDockEdge(panelX = 600f, panelWidth = 100f, screenWidth = 1000f))
        // 面板中心恰在屏幕中点时归左（<= 中点），略过中点归右
        assertEquals(OverlayDockEdge.LEFT, nearestOverlayDockEdge(panelX = 450f, panelWidth = 100f, screenWidth = 1000f))
        assertEquals(OverlayDockEdge.RIGHT, nearestOverlayDockEdge(panelX = 450.1f, panelWidth = 100f, screenWidth = 1000f))
        assertEquals(OverlayDockEdge.LEFT, nearestOverlayDockEdge(panelX = 449.9f, panelWidth = 100f, screenWidth = 1000f))
        assertEquals(OverlayDockEdge.RIGHT, nearestOverlayDockEdge(panelX = 451f, panelWidth = 100f, screenWidth = 1000f))
        assertEquals(OverlayDockEdge.LEFT, nearestOverlayDockEdge(panelX = 10f, panelWidth = 100f, screenWidth = 0f))

        // 吸附左右边缘各留 12dp 边距；小屏下约束在可用区内
        assertEquals(24, overlayDockX(OverlayDockEdge.LEFT, screenWidth = 1000, panelWidth = 136, marginPx = 24))
        assertEquals(840, overlayDockX(OverlayDockEdge.RIGHT, screenWidth = 1000, panelWidth = 136, marginPx = 24))
        assertEquals(0, overlayDockX(OverlayDockEdge.RIGHT, screenWidth = 100, panelWidth = 200, marginPx = 24))

        // 拖动越界约束：面板完全留在屏幕可用区
        assertEquals(864 to 1104, clampOverlayPanelPosition(2000, 9999, 1000, 1800, 136, 696))
        assertEquals(0 to 0, clampOverlayPanelPosition(-50, -50, 1000, 1800, 136, 696))
        assertEquals(864 to 0, clampOverlayPanelPosition(2000, 0, 1000, 500, 136, 696))
    }
}

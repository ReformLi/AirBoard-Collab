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

    // ------------------------------------------------------------------------
    // 组 18：隐藏批注层状态机 / 工具栏置灰 / 横屏压缩 + 滚动兜底
    // ------------------------------------------------------------------------

    @Test
    fun hiddenAnnotationsKeepPanelToggleableButNeverEnterDrawing() {
        // 编辑态点击“隐藏批注层”：面板保持展开但退出编辑，工具/线宽保留
        val editing = FloatingOverlayDrawState()
            .expand()
            .selectTool(Tool.RECT)
            .selectLineWidth(8)
            .withUndoAvailable(true)
        assertTrue(editing.isDrawing)
        val hidden = editing.withAnnotationsHidden(true)
        assertTrue(hidden.annotationsHidden)
        assertTrue(hidden.panelExpanded, "隐藏批注层不强制折叠面板")
        assertFalse(hidden.isDrawing, "隐藏批注层时必须退出编辑（不拦截触摸）")
        assertEquals(FloatingOverlayMode.VIEWING, hidden.mode)
        assertEquals(Tool.RECT, hidden.tool)
        assertEquals(8, hidden.lineWidth)
        assertTrue(hidden.canUndo)
        assertEquals(hidden, hidden.withAnnotationsHidden(true), "重复隐藏幂等")

        // 主按钮在隐藏态：只切换折叠/展开，展开仍保持非编辑
        val collapsed = hidden.togglePanel()
        assertFalse(collapsed.panelExpanded)
        assertFalse(collapsed.isDrawing)
        val expandedAgain = collapsed.togglePanel()
        assertTrue(expandedAgain.panelExpanded)
        assertFalse(expandedAgain.isDrawing, "隐藏态展开仅展示置灰面板，不进入编辑")
        assertEquals(FloatingOverlayMode.VIEWING, expandedAgain.mode)

        // 恢复批注层：若仍展开则回到编辑；折叠态保持观看
        val restored = expandedAgain.withAnnotationsHidden(false)
        assertFalse(restored.annotationsHidden)
        assertTrue(restored.isDrawing, "恢复时仍展开则回到编辑")
        assertFalse(collapsed.withAnnotationsHidden(false).isDrawing, "折叠态恢复仍为观看（不自动进入编辑）")
        assertEquals(editing, restored, "恢复后工具/线宽/撤销可用性均保留")
    }

    @Test
    fun hiddenToolbarPreservesPanelStateButExitsDrawingUntilRestored() {
        // 编辑态隐藏工具栏：面板展开状态保留（恢复后可回到原折叠状态），但退出编辑避免无工具栏时继续拦截触摸
        val editing = FloatingOverlayDrawState().expand().selectTool(Tool.ARROW)
        val hidden = editing.withToolbarHidden(true)
        assertTrue(hidden.toolbarHidden)
        assertTrue(hidden.panelExpanded, "隐藏工具栏保留面板展开状态")
        assertFalse(hidden.isDrawing, "工具栏隐藏时退出编辑（触摸穿透）")
        assertEquals(FloatingOverlayMode.VIEWING, hidden.mode)
        assertFalse(hidden.annotationsHidden, "隐藏工具栏不影响批注层开关")
        assertEquals(hidden, hidden.withToolbarHidden(true), "重复隐藏幂等")

        // 恢复工具栏：回到之前的展开/编辑状态，工具与线宽保留
        val restored = hidden.withToolbarHidden(false)
        assertTrue(restored.isDrawing, "恢复工具栏时若原先展开则回到编辑")
        assertEquals(Tool.ARROW, restored.tool)
        assertEquals(editing, restored)

        // 折叠态隐藏/恢复仍为观看；两个隐藏开关同时生效时只有都恢复才可编辑
        val collapsed = FloatingOverlayDrawState()
        assertFalse(collapsed.withToolbarHidden(true).isDrawing)
        val both = editing.withAnnotationsHidden(true).withToolbarHidden(true)
        assertFalse(both.withAnnotationsHidden(false).isDrawing, "仅恢复批注层而工具栏仍隐藏，仍不可编辑")
        assertFalse(both.withToolbarHidden(false).isDrawing, "仅恢复工具栏而批注层仍隐藏，仍不可编辑")
        assertTrue(both.withAnnotationsHidden(false).withToolbarHidden(false).isDrawing, "两个开关都恢复后才回到编辑")
    }

    @Test
    fun toolbarAvailabilityDisablesAllExceptMainAndAnnotationsToggleWhenHidden() {
        val visible = FloatingOverlayDrawState().expand()
        val noUndo = overlayToolbarAvailability(visible)
        assertTrue(noUndo.mainEnabled)
        assertTrue(noUndo.annotationsToggleEnabled)
        assertTrue(noUndo.toolsEnabled)
        assertTrue(noUndo.settingsEnabled)
        assertTrue(noUndo.clearEnabled, "批注层可见时清空可用")
        assertFalse(noUndo.undoEnabled, "批注层可见时撤销跟随 canUndo（无笔画禁用）")

        val withUndo = overlayToolbarAvailability(visible.withUndoAvailable(true))
        assertTrue(withUndo.undoEnabled, "有可撤销笔画时撤销可用")

        val hidden = overlayToolbarAvailability(visible.withUndoAvailable(true).withAnnotationsHidden(true))
        assertTrue(hidden.mainEnabled, "隐藏批注层时主按钮仍可折叠/展开")
        assertTrue(hidden.annotationsToggleEnabled, "隐藏批注层按钮本身可用（用于恢复）")
        assertFalse(hidden.toolsEnabled, "隐藏批注层时工具全部置灰")
        assertFalse(hidden.undoEnabled, "隐藏批注层时撤销置灰（即使有可撤销笔画）")
        assertFalse(hidden.settingsEnabled, "隐藏批注层时设置置灰")
        assertFalse(hidden.clearEnabled, "隐藏批注层时清空置灰（PC 工具栏末尾独立清空按钮复用）")
    }

    @Test
    fun toolbarMetricsCompactOnlyWhenAvailableHeightBelowThreshold() {
        // 竖屏（可用高度充足）：保持现有尺寸 44×38 / 内边距 5 / 间距 3
        val portrait = overlayToolbarMetrics(availableHeightDp = 800)
        assertFalse(portrait.compact)
        assertEquals(44, portrait.buttonWidthDp)
        assertEquals(38, portrait.buttonHeightDp)
        assertEquals(5, portrait.paddingDp)
        assertEquals(3, portrait.gapDp)
        assertEquals(portrait, overlayToolbarMetrics(480), "阈值 480dp 不压缩")

        // 横屏 / 矮可用高度（< 480dp）：高度 36、间距 2、内边距 6（与浏览器 max-height:480px 一致）
        val landscape = overlayToolbarMetrics(availableHeightDp = 390)
        assertTrue(landscape.compact)
        assertEquals(44, landscape.buttonWidthDp, "宽度保持 44dp 触摸目标")
        assertEquals(36, landscape.buttonHeightDp)
        assertEquals(6, landscape.paddingDp)
        assertEquals(2, landscape.gapDp)
        assertEquals(landscape, overlayToolbarMetrics(479))
        // 更矮（如小窗 / 分屏）同样压缩
        assertTrue(overlayToolbarMetrics(360).compact)
        assertEquals(480, OVERLAY_TOOLBAR_COMPACT_HEIGHT_THRESHOLD_DP)
    }

    @Test
    fun toolbarViewportClampsToAvailableHeightAndMaxScrollFallback() {
        // 展开 8 键（主按钮 + 4 工具 + 撤销 + 隐藏批注层 + 设置）高度计算：
        // 竖屏 8×38 + 7×3 + 2×5 = 335dp；横屏 8×36 + 7×2 + 2×6 = 314dp
        val portraitH = 8 * 38 + 7 * 3 + 2 * 5
        val landscapeH = 8 * 36 + 7 * 2 + 2 * 6
        assertEquals(335, portraitH)
        assertEquals(314, landscapeH)

        // 可用高度充足：窗口高 = 自然高度，不需要滚动
        assertEquals(landscapeH, overlayToolbarViewportHeight(landscapeH, availableHeightPx = 700))
        assertEquals(0, overlayToolbarMaxScroll(landscapeH, overlayToolbarViewportHeight(landscapeH, 700)))

        // 压缩后仍超出可用高度：窗口高夹取为可用高度，内容内部可滚动
        val viewport = overlayToolbarViewportHeight(landscapeH, availableHeightPx = 280)
        assertEquals(280, viewport)
        assertEquals(landscapeH - 280, overlayToolbarMaxScroll(landscapeH, viewport))

        // 折叠态（单主按钮）在极矮视口不滚动
        val collapsedH = 36 + 2 * 6
        assertEquals(collapsedH, overlayToolbarViewportHeight(collapsedH, 280))
        assertEquals(0, overlayToolbarMaxScroll(collapsedH, collapsedH))

        // 非法参数安全夹取
        assertEquals(0, overlayToolbarViewportHeight(0, 280))
        assertEquals(0, overlayToolbarViewportHeight(-10, 280))
        assertEquals(0, overlayToolbarMaxScroll(100, 280))
    }
}

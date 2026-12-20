package com.hpu.airboard.host

import com.hpu.airboard.DesktopOs
import com.hpu.airboard.protocol.Tool
import java.awt.Point
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.math.abs

/**
 * PC 桌面置顶批注层纯逻辑测试（Phase 3-3）：
 * 1. 入口卡片状态机（不支持 / 未共享 / 可开启 / 显示中 / 已隐藏）与穿透能力文案；
 * 2. 观看 / 绘制模式的窗口背景 alpha（0 穿透 / 1 整窗命中）；
 * 3. 三平台“透明区域点击穿透”能力判断（仅 Windows 实测成立）；
 * 4. 置顶层窗口边界与工具栏位置（多屏负坐标、非法尺寸）。
 */
class DesktopOverlayUiTest {

    private fun screen(
        id: String = "screen-0",
        bounds: Rectangle = Rectangle(0, 0, 1707, 1067),
        primary: Boolean = true,
    ) = DesktopScreenInfo(
        id = id,
        bounds = bounds,
        scaleX = 1.5,
        scaleY = 1.5,
        isPrimary = primary,
    )

    @Test
    fun unsupportedSystemShowsNoOpenButton() {
        val ui = desktopOverlayEntryUi(
            supported = false,
            isSharing = true,
            overlayAttached = false,
            overlayHidden = false,
        )
        assertEquals(DesktopOverlayEntryStatus.UNSUPPORTED, ui.status)
        assertEquals("不支持", ui.statusLabel)
        assertFalse(ui.primaryEnabled)
        assertFalse(ui.hideToggleVisible)
        assertTrue(ui.hint.contains("屏幕共享、浏览器访问与标注回传不受影响"), ui.hint)
    }

    @Test
    fun waitingForSharingDisablesOpenButton() {
        val ui = desktopOverlayEntryUi(
            supported = true,
            isSharing = false,
            overlayAttached = false,
            overlayHidden = false,
        )
        assertEquals(DesktopOverlayEntryStatus.WAITING_FOR_SHARING, ui.status)
        assertEquals("未开启", ui.statusLabel)
        assertEquals("开启置顶批注层", ui.primaryLabel)
        assertFalse(ui.primaryEnabled)
        assertFalse(ui.hideToggleVisible)
    }

    @Test
    fun readyToShowIsClickableOnlyWhenEnabled() {
        val ready = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = false,
            overlayHidden = false,
        )
        assertEquals(DesktopOverlayEntryStatus.READY_TO_SHOW, ready.status)
        assertTrue(ready.primaryEnabled)

        val busy = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = false,
            overlayHidden = false,
            enabled = false,
        )
        assertEquals(DesktopOverlayEntryStatus.READY_TO_SHOW, busy.status)
        assertFalse(busy.primaryEnabled)
    }

    @Test
    fun activeAndHiddenStatesExposeCloseButtonAndHideToggle() {
        val active = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = true,
            overlayHidden = false,
        )
        assertEquals(DesktopOverlayEntryStatus.ACTIVE, active.status)
        assertEquals("显示中", active.statusLabel)
        assertEquals("关闭置顶批注层", active.primaryLabel)
        assertTrue(active.primaryEnabled)
        assertTrue(active.hideToggleVisible)

        val hidden = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = true,
            overlayHidden = true,
        )
        assertEquals(DesktopOverlayEntryStatus.HIDDEN, hidden.status)
        assertEquals("已隐藏", hidden.statusLabel)
        assertTrue(hidden.hideToggleVisible)
        assertTrue(hidden.hint.contains("采集画面也不含标注"), hidden.hint)
    }

    @Test
    fun readyHintDependsOnPassThroughSupport() {
        val windows = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = false,
            overlayHidden = false,
            passThroughSupported = true,
        )
        assertTrue(windows.hint.contains("透明区域点击可穿透"), windows.hint)

        val macos = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = false,
            overlayHidden = false,
            passThroughSupported = false,
        )
        assertTrue(macos.hint.contains("不支持透明区域点击穿透"), macos.hint)
    }

    @Test
    fun backgroundAlphaIsZeroInViewingAndOneInDrawing() {
        assertEquals(0, desktopOverlayBackgroundAlpha(drawing = false))
        assertEquals(1, desktopOverlayBackgroundAlpha(drawing = true))
    }

    @Test
    fun toolbarModeToggleSwitchesViewingAndDrawing() {
        assertEquals(FloatingOverlayMode.DRAWING, desktopOverlayModeAfterToggle(FloatingOverlayMode.VIEWING))
        assertEquals(FloatingOverlayMode.VIEWING, desktopOverlayModeAfterToggle(FloatingOverlayMode.DRAWING))
        assertEquals("编辑", desktopOverlayModeLabel(FloatingOverlayMode.VIEWING))
        // 组 4 文案同步：展开态（绘制中）主按钮 tooltip 为“观看”，不再使用“完成”
        assertEquals("观看", desktopOverlayModeLabel(FloatingOverlayMode.DRAWING))
    }

    @Test
    fun activeHintUsesWatchCopyInsteadOfComplete() {
        val active = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = true,
            overlayHidden = false,
        )
        assertEquals(DesktopOverlayEntryStatus.ACTIVE, active.status)
        assertTrue(active.hint.contains("（再点“观看”恢复穿透）"), active.hint)
        assertFalse(active.hint.contains("“完成”"), active.hint)
    }

    @Test
    fun desktopToolbarReusesSharedDrawStateForCollapseAndToolSelection() {
        // 组 4：PC 端直接复用 commonMain FloatingOverlayDrawState（避免与 Android 状态机漂移）
        val initial = FloatingOverlayDrawState()
        assertTrue(initial.isCollapsed)
        assertFalse(initial.isDrawing)
        assertEquals(FloatingOverlayMode.VIEWING, initial.mode)
        assertEquals(Tool.PEN, initial.tool)
        assertEquals(4, initial.lineWidth)

        val expanded = initial.togglePanel()
        assertFalse(expanded.isCollapsed)
        assertTrue(expanded.isDrawing)
        assertEquals(FloatingOverlayMode.DRAWING, expanded.mode)

        val rectSelected = expanded.selectTool(Tool.RECT)
        assertEquals(Tool.RECT, rectSelected.tool)
        // 点击已选中项返回原实例（无变化）
        assertSame(rectSelected, rectSelected.selectTool(Tool.RECT))

        // 折叠保留工具选择（再次展开仍为矩形）
        val collapsed = rectSelected.collapse()
        assertTrue(collapsed.isCollapsed)
        assertEquals(Tool.RECT, collapsed.tool)
        assertEquals(Tool.RECT, collapsed.expand().tool)

        // 撤销可用性独立于展开 / 工具
        val undo = collapsed.withUndoAvailable(true)
        assertTrue(undo.canUndo)
        assertTrue(undo.isCollapsed)
        assertEquals(Tool.RECT, undo.tool)
    }

    @Test
    fun desktopToolbarDragThresholdIsStrictAndScaled() {
        // 与 Android “移动 > 8dp 才进入拖动”一致：恰好等于阈值不算移动
        assertFalse(desktopOverlayToolbarExceedsDragThreshold(0, 0, 8f))
        assertFalse(desktopOverlayToolbarExceedsDragThreshold(8, 0, 8f))
        assertFalse(desktopOverlayToolbarExceedsDragThreshold(0, -8, 8f))
        assertTrue(desktopOverlayToolbarExceedsDragThreshold(9, 0, 8f))
        assertTrue(desktopOverlayToolbarExceedsDragThreshold(0, -9, 8f))
        // 欧氏距离：6/6 → 8.49 > 8；5/6 → 7.81 < 8
        assertTrue(desktopOverlayToolbarExceedsDragThreshold(6, 6, 8f))
        assertFalse(desktopOverlayToolbarExceedsDragThreshold(5, 6, 8f))
        // 缩放后阈值（1.5x → 12px）
        assertFalse(desktopOverlayToolbarExceedsDragThreshold(12, 0, 12f))
        assertTrue(desktopOverlayToolbarExceedsDragThreshold(13, 0, 12f))
        // 非法阈值：任意非零位移视为移动
        assertTrue(desktopOverlayToolbarExceedsDragThreshold(1, 0, 0f))
        assertFalse(desktopOverlayToolbarExceedsDragThreshold(0, 0, 0f))
    }

    @Test
    fun desktopToolbarClampKeepsPanelInsideScreen() {
        val screen = Rectangle(0, 0, 1707, 1067)
        assertEquals(Point(0, 0), desktopOverlayToolbarClamp(-10, -10, screen, 68, 348))
        assertEquals(Point(1639, 719), desktopOverlayToolbarClamp(1900, 900, screen, 68, 348))
        assertEquals(Point(500, 300), desktopOverlayToolbarClamp(500, 300, screen, 68, 348))

        // 副屏在主屏左侧（负原点）
        val leftScreen = Rectangle(-1920, 0, 1920, 1080)
        assertEquals(Point(-1920, 732), desktopOverlayToolbarClamp(-3000, 2000, leftScreen, 68, 348))
        assertEquals(Point(-68, 0), desktopOverlayToolbarClamp(0, -100, leftScreen, 68, 348))

        // 面板大于屏幕时贴左上角，不出现非法区间
        val tiny = Rectangle(0, 0, 40, 40)
        assertEquals(Point(0, 0), desktopOverlayToolbarClamp(30, 30, tiny, 68, 348))
    }

    @Test
    fun desktopToolbarResizeKeepsBottomEdgeAndClamps() {
        val screen = Rectangle(0, 0, 1707, 1067)
        // 折叠态（高 60）在右下角，底边 995；展开向上生长到底边不变
        val collapsed = Rectangle(1627, 935, 68, 60)
        val expanded = desktopOverlayToolbarResizeBounds(collapsed, 68, 348, screen)
        assertEquals(Rectangle(1627, 647, 68, 348), expanded)
        // 再折叠回到原位置（底边保持）
        val collapsedAgain = desktopOverlayToolbarResizeBounds(expanded, 68, 60, screen)
        assertEquals(collapsed, collapsedAgain)

        // 底边超出屏幕时夹回屏内；x 同样约束
        val overflow = Rectangle(1650, 1040, 68, 60)
        val resized = desktopOverlayToolbarResizeBounds(overflow, 68, 348, screen)
        assertEquals(1639, resized.x)
        assertEquals(719, resized.y)
        assertEquals(348, resized.height)

        // 副屏负原点
        val leftScreen = Rectangle(-1920, 0, 1920, 1080)
        val onLeft = Rectangle(-80, 900, 68, 60)
        val grown = desktopOverlayToolbarResizeBounds(onLeft, 68, 348, leftScreen)
        assertEquals(-80 + 68 - 68, grown.x)
        assertEquals(960 - 348, grown.y)
    }

    @Test
    fun desktopToolbarAnchorRatioRoundTripsAndStableAcrossExpandCollapse() {
        val screen = Rectangle(0, 0, 1707, 1067)
        // 可用区 x: 0..1639（span 1639），底边 y: 0..1067
        assertEquals(0 to 0, desktopOverlayToolbarAnchorRatio(screen, 0, 0, 68))
        assertEquals(1000 to 1000, desktopOverlayToolbarAnchorRatio(screen, 1639, 1067, 68))
        assertEquals(
            Rectangle(1639, 719, 68, 348),
            desktopOverlayToolbarBoundsFromAnchorRatio(screen, 68, 348, 1000, 1000),
        )
        assertEquals(
            Rectangle(0, 0, 68, 60),
            desktopOverlayToolbarBoundsFromAnchorRatio(screen, 68, 60, 0, 0),
        )

        // 底边锚点：折叠（高 60）与展开（高 348）在相同底边下比例相同，会话结束时展开态不会导致下次折叠位置漂移
        val collapsed = Rectangle(1627, 935, 68, 60)
        assertEquals(995, collapsed.y + collapsed.height)
        val expanded = desktopOverlayToolbarResizeBounds(collapsed, 68, 348, screen)
        assertEquals(collapsed.y + collapsed.height, expanded.y + expanded.height)
        val collapsedRatio = desktopOverlayToolbarAnchorRatio(screen, collapsed.x, collapsed.y + collapsed.height, 68)
        val expandedRatio = desktopOverlayToolbarAnchorRatio(screen, expanded.x, expanded.y + expanded.height, 68)
        assertEquals(collapsedRatio, expandedRatio)
        val restoredCollapsed = desktopOverlayToolbarBoundsFromAnchorRatio(
            screen, 68, 60, collapsedRatio.first, collapsedRatio.second,
        )
        val restoredExpanded = desktopOverlayToolbarBoundsFromAnchorRatio(
            screen, 68, 348, collapsedRatio.first, collapsedRatio.second,
        )
        assertTrue(abs(restoredCollapsed.x - collapsed.x) <= 2, "x=$restoredCollapsed")
        assertTrue(
            abs(restoredExpanded.y + restoredExpanded.height - (collapsed.y + collapsed.height)) <= 2,
            "bottom=$restoredExpanded",
        )

        // 任意位置：比例往返误差不超过 2px（含 x 与底边）
        val (rx, rb) = desktopOverlayToolbarAnchorRatio(screen, 500, 800, 68)
        val restored = desktopOverlayToolbarBoundsFromAnchorRatio(screen, 68, 348, rx, rb)
        assertTrue(abs(restored.x - 500) <= 2, "x=$restored")
        assertTrue(abs(restored.y + restored.height - 800) <= 2, "bottom=$restored")

        // 负原点屏幕（副屏在主屏左侧）：右边缘 x = -1920 + 1920 - 68 = -68，底边 = 1080
        val leftScreen = Rectangle(-1920, 0, 1920, 1080)
        val rightEdge = desktopOverlayToolbarAnchorRatio(leftScreen, -68, 1080, 68)
        assertEquals(1000 to 1000, rightEdge)
        assertEquals(
            Rectangle(-68, 1080 - 348, 68, 348),
            desktopOverlayToolbarBoundsFromAnchorRatio(leftScreen, 68, 348, 1000, 1000),
        )

        // 越界千分比夹取到 0..1000
        assertEquals(
            Rectangle(1639, 719, 68, 348),
            desktopOverlayToolbarBoundsFromAnchorRatio(screen, 68, 348, 5000, 9999),
        )
        assertEquals(
            Rectangle(0, 0, 68, 60),
            desktopOverlayToolbarBoundsFromAnchorRatio(screen, 68, 60, -50, -50),
        )

        // 屏幕比工具栏还小：贴屏幕左上角（不崩溃、不产生负尺寸）
        val tiny = Rectangle(0, 0, 40, 40)
        assertEquals(
            Rectangle(0, 0, 68, 348),
            desktopOverlayToolbarBoundsFromAnchorRatio(tiny, 68, 348, 500, 500),
        )
    }

    @Test
    fun clearConfirmCopyMatchesAndroidAndBrowserBaseline() {
        assertEquals("清空所有标注？此操作不可撤销", DESKTOP_OVERLAY_CLEAR_CONFIRM_MESSAGE)
        assertEquals(0.90f, DESKTOP_OVERLAY_TOOLBAR_PANEL_ALPHA)
        assertEquals(8f, DESKTOP_OVERLAY_TOOLBAR_DRAG_THRESHOLD)
    }

    @Test
    fun verticalToolbarSizeScalesWithScreenFactor() {
        // 竖排基准：折叠 68×60、展开 68×348
        assertEquals(DesktopOverlayToolbarSize(68, 60), desktopOverlayToolbarSize(68, 60, 1f))
        assertEquals(DesktopOverlayToolbarSize(102, 90), desktopOverlayToolbarSize(68, 60, 1.5f))
        assertEquals(DesktopOverlayToolbarSize(68, 348), desktopOverlayToolbarSize(68, 348, 1f))
        assertEquals(DesktopOverlayToolbarSize(102, 522), desktopOverlayToolbarSize(68, 348, 1.5f))
        // 默认面积约束按展开态竖排基准（68×348）计算，小屏也不会被缩到 1.0 以下
        assertEquals(1.5f, desktopOverlayToolbarScale(1.5f, Rectangle(0, 0, 1920, 1080)))
        assertEquals(1.5f, desktopOverlayToolbarScale(2f, Rectangle(0, 0, 1920, 1080)))
    }

    @Test
    fun toolbarSizeScalesWithScreenFactor() {
        assertEquals(DesktopOverlayToolbarSize(292, 108), desktopOverlayToolbarSize(292, 108, 1f))
        assertEquals(DesktopOverlayToolbarSize(438, 162), desktopOverlayToolbarSize(292, 108, 1.5f))
        // 裁决 Q10：scale 上限 1.5，超过时按 1.5 放大
        assertEquals(DesktopOverlayToolbarSize(438, 162), desktopOverlayToolbarSize(292, 108, 2f))
        // 非法缩放因子按 1.0 处理，且不小于基准尺寸
        assertEquals(DesktopOverlayToolbarSize(292, 108), desktopOverlayToolbarSize(292, 108, 0f))
        assertEquals(DesktopOverlayToolbarSize(292, 108), desktopOverlayToolbarSize(292, 108, -1f))
        assertEquals(DesktopOverlayToolbarSize(292, 108), desktopOverlayToolbarSize(292, 108, Float.NaN))
    }

    @Test
    fun transparentPassThroughIsWindowsOnly() {
        assertTrue(desktopOverlayTransparentPassThroughSupported(DesktopOs.WINDOWS))
        assertFalse(desktopOverlayTransparentPassThroughSupported(DesktopOs.MACOS))
        assertFalse(desktopOverlayTransparentPassThroughSupported(DesktopOs.LINUX))
        assertFalse(desktopOverlayTransparentPassThroughSupported(DesktopOs.OTHER))
    }

    @Test
    fun overlayBoundsFollowSelectedScreen() {
        val primary = screen()
        assertEquals(Rectangle(0, 0, 1707, 1067), desktopOverlayBounds(primary))

        // 副屏在主屏左侧：负坐标必须原样保留
        val leftScreen = screen(id = "screen-1", bounds = Rectangle(-1920, 0, 1920, 1080), primary = false)
        assertEquals(Rectangle(-1920, 0, 1920, 1080), desktopOverlayBounds(leftScreen))

        assertNull(desktopOverlayBounds(null))
        assertNull(desktopOverlayBounds(screen(bounds = Rectangle(0, 0, 0, 0))))
        assertNull(desktopOverlayBounds(screen(bounds = Rectangle(0, 0, -10, 20))))
    }

    @Test
    fun toolbarLocationStaysInsideBottomRight() {
        val bounds = Rectangle(0, 0, 1707, 1067)
        val location = desktopOverlayToolbarLocation(bounds, 292, 108)
        assertEquals(bounds.width - 292 - DESKTOP_OVERLAY_TOOLBAR_MARGIN_RIGHT, location.x)
        assertEquals(bounds.height - 108 - DESKTOP_OVERLAY_TOOLBAR_MARGIN_BOTTOM, location.y)
        assertEquals(12, DESKTOP_OVERLAY_TOOLBAR_MARGIN_RIGHT)
        assertEquals(72, DESKTOP_OVERLAY_TOOLBAR_MARGIN_BOTTOM)

        // P6：边距随缩放因子同步放大（12 * 1.5 = 18、72 * 1.5 = 108）
        val scaled = desktopOverlayToolbarLocation(bounds, 438, 162, 1.5f)
        assertEquals(bounds.width - 438 - 18, scaled.x)
        assertEquals(bounds.height - 162 - 108, scaled.y)

        val negative = Rectangle(-1920, -200, 1920, 1080)
        val negativeLocation = desktopOverlayToolbarLocation(negative, 292, 108)
        assertEquals(-1920 + 1920 - 292 - 12, negativeLocation.x)
        assertEquals(-200 + 1080 - 108 - 72, negativeLocation.y)
    }
}

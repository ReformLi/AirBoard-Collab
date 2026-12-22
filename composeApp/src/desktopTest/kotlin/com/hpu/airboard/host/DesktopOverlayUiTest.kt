package com.hpu.airboard.host

import com.hpu.airboard.DesktopOs
import com.hpu.airboard.overlay.DesktopFloatingOverlayState
import com.hpu.airboard.overlay.DesktopOverlayIcon
import com.hpu.airboard.overlay.DesktopOverlayIcons
import com.hpu.airboard.overlay.DesktopOverlayToolbarView
import com.hpu.airboard.overlay.DesktopToolbarAction
import com.hpu.airboard.protocol.Tool
import java.awt.Point
import java.awt.Rectangle
import java.awt.image.BufferedImage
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
            annotationsHidden = false,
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
            annotationsHidden = false,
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
            annotationsHidden = false,
        )
        assertEquals(DesktopOverlayEntryStatus.READY_TO_SHOW, ready.status)
        assertTrue(ready.primaryEnabled)

        val busy = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = false,
            annotationsHidden = false,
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
            annotationsHidden = false,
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
            annotationsHidden = true,
        )
        assertEquals(DesktopOverlayEntryStatus.HIDDEN, hidden.status)
        assertEquals("已隐藏", hidden.statusLabel)
        assertEquals("关闭置顶批注层", hidden.primaryLabel)
        assertTrue(hidden.primaryEnabled)
        assertTrue(hidden.hideToggleVisible)
        assertTrue(hidden.hint.contains("浏览器端同步隐藏且当前为只读观看"), hidden.hint)
        assertTrue(hidden.hint.contains("标注数据仍保留"), hidden.hint)
        assertFalse(hidden.hint.contains("悬浮工具栏也已隐藏"), hidden.hint)
    }

    @Test
    fun desktopEntryUiTwoSwitchesAreIndependentAndReflectToolbarHidden() {
        // 组 18：两个独立开关——隐藏工具栏（纯本地）不影响状态文字，批注层仍“显示中”；两者同时隐藏时提示两者
        val toolbarHidden = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = false,
            toolbarHidden = true,
        )
        assertEquals(DesktopOverlayEntryStatus.ACTIVE, toolbarHidden.status, "仅隐藏工具栏时批注层仍显示中")
        assertEquals("显示中", toolbarHidden.statusLabel)
        assertTrue(toolbarHidden.hideToggleVisible)
        assertTrue(toolbarHidden.hint.contains("悬浮工具栏当前已隐藏"), toolbarHidden.hint)
        assertFalse(toolbarHidden.hint.contains("只读观看"), toolbarHidden.hint)

        val bothHidden = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = true,
            toolbarHidden = true,
        )
        assertEquals(DesktopOverlayEntryStatus.HIDDEN, bothHidden.status)
        assertEquals("已隐藏", bothHidden.statusLabel)
        assertTrue(bothHidden.hint.contains("悬浮工具栏也已隐藏"), bothHidden.hint)
        assertTrue(bothHidden.hint.contains("只读观看"), bothHidden.hint)
    }

    @Test
    fun desktopStateReadsSharedTwoToggleStateMachine() {
        // 组 18：PC 端直接复用 commonMain FloatingOverlayDrawState 的 annotationsHidden / toolbarHidden / isDrawing
        val initial = DesktopFloatingOverlayState()
        assertFalse(initial.annotationsHidden)
        assertFalse(initial.toolbarHidden)
        assertFalse(initial.isDrawing)
        assertFalse(initial.panelExpanded)

        val editing = initial.copy(draw = initial.draw.expand())
        assertTrue(editing.isDrawing)
        assertTrue(editing.panelExpanded)

        // 隐藏批注层：保留展开但退出编辑（主按钮只折叠/展开）；工具栏开关不受影响
        val hiddenAnnotations = editing.copy(draw = editing.draw.withAnnotationsHidden(true))
        assertTrue(hiddenAnnotations.annotationsHidden)
        assertFalse(hiddenAnnotations.toolbarHidden)
        assertTrue(hiddenAnnotations.panelExpanded)
        assertFalse(hiddenAnnotations.isDrawing)
        assertEquals(FloatingOverlayMode.VIEWING, hiddenAnnotations.mode)
        val toggledAgain = hiddenAnnotations.copy(draw = hiddenAnnotations.draw.collapse().togglePanel())
        assertTrue(toggledAgain.panelExpanded)
        assertFalse(toggledAgain.isDrawing, "隐藏批注层时主按钮展开不进入编辑")

        // 隐藏工具栏：独立开关，同样退出编辑；批注层开关不受影响
        val hiddenToolbar = editing.copy(draw = editing.draw.withToolbarHidden(true))
        assertTrue(hiddenToolbar.toolbarHidden)
        assertFalse(hiddenToolbar.annotationsHidden)
        assertTrue(hiddenToolbar.panelExpanded, "隐藏工具栏保留展开 / 折叠状态")
        assertFalse(hiddenToolbar.isDrawing)
        assertEquals(FloatingOverlayMode.VIEWING, hiddenToolbar.mode)

        // 两个开关同时生效时，只有都恢复才可编辑
        val bothHidden = editing.copy(draw = editing.draw.withAnnotationsHidden(true).withToolbarHidden(true))
        assertFalse(bothHidden.copy(draw = bothHidden.draw.withAnnotationsHidden(false)).isDrawing)
        assertFalse(bothHidden.copy(draw = bothHidden.draw.withToolbarHidden(false)).isDrawing)
        assertTrue(
            bothHidden.copy(draw = bothHidden.draw.withAnnotationsHidden(false).withToolbarHidden(false)).isDrawing,
        )
    }

    @Test
    fun desktopToolbarAvailabilityDisablesToolsUndoAndClearWhenAnnotationsHidden() {
        // 组 18：PC 端复用 commonMain overlayToolbarAvailability，且清空（PC 独立末尾按钮）同样置灰
        val visible = overlayToolbarAvailability(
            FloatingOverlayDrawState(panelExpanded = true).withUndoAvailable(true),
        )
        assertTrue(visible.mainEnabled)
        assertTrue(visible.annotationsToggleEnabled)
        assertTrue(visible.toolsEnabled)
        assertTrue(visible.undoEnabled)
        assertTrue(visible.settingsEnabled)
        assertTrue(visible.clearEnabled)

        val noUndo = overlayToolbarAvailability(FloatingOverlayDrawState(panelExpanded = true))
        assertFalse(noUndo.undoEnabled, "批注层可见时撤销跟随 canUndo")
        assertTrue(noUndo.clearEnabled)
        assertTrue(noUndo.toolsEnabled)

        val hidden = overlayToolbarAvailability(
            FloatingOverlayDrawState(panelExpanded = true, annotationsHidden = true).withUndoAvailable(true),
        )
        assertTrue(hidden.mainEnabled, "隐藏批注层时主按钮仍可折叠/展开")
        assertTrue(hidden.annotationsToggleEnabled, "隐藏批注层按钮本身可用（用于恢复）")
        assertFalse(hidden.toolsEnabled, "隐藏批注层时工具全部置灰")
        assertFalse(hidden.undoEnabled, "隐藏批注层时撤销置灰")
        assertFalse(hidden.clearEnabled, "隐藏批注层时清空置灰")
        assertFalse(hidden.settingsEnabled)
    }

    @Test
    fun readyHintDependsOnPassThroughSupport() {
        val windows = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = false,
            annotationsHidden = false,
            passThroughSupported = true,
        )
        assertTrue(windows.hint.contains("透明区域点击可穿透"), windows.hint)

        val macos = desktopOverlayEntryUi(
            supported = true,
            isSharing = true,
            overlayAttached = false,
            annotationsHidden = false,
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
            annotationsHidden = false,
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
        assertEquals(Point(0, 0), desktopOverlayToolbarClamp(-10, -10, screen, 54, 294))
        assertEquals(Point(1653, 773), desktopOverlayToolbarClamp(1900, 900, screen, 54, 294))
        assertEquals(Point(500, 300), desktopOverlayToolbarClamp(500, 300, screen, 54, 294))

        // 副屏在主屏左侧（负原点）
        val leftScreen = Rectangle(-1920, 0, 1920, 1080)
        assertEquals(Point(-1920, 786), desktopOverlayToolbarClamp(-3000, 2000, leftScreen, 54, 294))
        assertEquals(Point(-54, 0), desktopOverlayToolbarClamp(0, -100, leftScreen, 54, 294))

        // 面板大于屏幕时贴左上角，不出现非法区间
        val tiny = Rectangle(0, 0, 40, 40)
        assertEquals(Point(0, 0), desktopOverlayToolbarClamp(30, 30, tiny, 54, 294))
    }

    @Test
    fun desktopToolbarResizeKeepsTopEdgeAndClamps() {
        val screen = Rectangle(0, 0, 1707, 1067)
        // 组 7：以主按钮（面板顶边）为锚点——折叠态在屏幕中部，展开向下生长、顶边不变
        val collapsed = Rectangle(1627, 400, 54, 48)
        val expanded = desktopOverlayToolbarResizeBounds(collapsed, 54, 294, screen)
        assertEquals(Rectangle(1627, 400, 54, 294), expanded)
        // 再折叠回到原位置（顶边保持）
        assertEquals(collapsed, desktopOverlayToolbarResizeBounds(expanded, 54, 48, screen))

        // 下方空间不足：展开时整体上移到恰好贴底（y = 1067 - 294 = 773）；折叠后保持新顶边，不跳回 900
        val nearBottom = Rectangle(1627, 900, 54, 48)
        val shifted = desktopOverlayToolbarResizeBounds(nearBottom, 54, 294, screen)
        assertEquals(Rectangle(1627, 773, 54, 294), shifted)
        assertEquals(Rectangle(1627, 773, 54, 48), desktopOverlayToolbarResizeBounds(shifted, 54, 48, screen))

        // x 越界同样夹回屏内
        val overflow = Rectangle(1700, 1040, 54, 48)
        val resized = desktopOverlayToolbarResizeBounds(overflow, 54, 294, screen)
        assertEquals(1653, resized.x)
        assertEquals(773, resized.y)
        assertEquals(294, resized.height)

        // 副屏负原点：顶边 900 展开 294 会超出屏底 1080 → 上移到 1080 - 294 = 786，x 不动
        val leftScreen = Rectangle(-1920, 0, 1920, 1080)
        val onLeft = Rectangle(-80, 900, 54, 48)
        val grown = desktopOverlayToolbarResizeBounds(onLeft, 54, 294, leftScreen)
        assertEquals(-80, grown.x)
        assertEquals(1080 - 294, grown.y)
    }

    @Test
    fun desktopToolbarAnchorRatioRoundTripsAndStableAcrossExpandCollapse() {
        val screen = Rectangle(0, 0, 1707, 1067)
        // 可用区 x: 0..1653（span 1653），顶边 y: 0..1067
        assertEquals(0 to 0, desktopOverlayToolbarAnchorRatio(screen, 0, 0, 54))
        assertEquals(1000 to 1000, desktopOverlayToolbarAnchorRatio(screen, 1653, 1067, 54))
        assertEquals(
            Rectangle(1653, 773, 54, 294),
            desktopOverlayToolbarBoundsFromAnchorRatio(screen, 54, 294, 1000, 1000),
        )
        assertEquals(
            Rectangle(0, 0, 54, 48),
            desktopOverlayToolbarBoundsFromAnchorRatio(screen, 54, 48, 0, 0),
        )

        // 顶边锚点：折叠（高 48）与展开（高 294）在相同顶边下比例相同，会话结束时展开态不会导致下次折叠位置漂移
        val collapsed = Rectangle(1627, 600, 54, 48)
        val expanded = desktopOverlayToolbarResizeBounds(collapsed, 54, 294, screen)
        assertEquals(collapsed.y, expanded.y)
        val collapsedRatio = desktopOverlayToolbarAnchorRatio(screen, collapsed.x, collapsed.y, 54)
        val expandedRatio = desktopOverlayToolbarAnchorRatio(screen, expanded.x, expanded.y, 54)
        assertEquals(collapsedRatio, expandedRatio)
        val restoredCollapsed = desktopOverlayToolbarBoundsFromAnchorRatio(
            screen, 54, 48, collapsedRatio.first, collapsedRatio.second,
        )
        val restoredExpanded = desktopOverlayToolbarBoundsFromAnchorRatio(
            screen, 54, 294, collapsedRatio.first, collapsedRatio.second,
        )
        assertTrue(abs(restoredCollapsed.x - collapsed.x) <= 2, "x=$restoredCollapsed")
        assertTrue(abs(restoredExpanded.y - collapsed.y) <= 2, "top=$restoredExpanded")

        // 任意位置：比例往返误差不超过 2px（含 x 与顶边）
        val (rx, rt) = desktopOverlayToolbarAnchorRatio(screen, 500, 600, 54)
        val restored = desktopOverlayToolbarBoundsFromAnchorRatio(screen, 54, 294, rx, rt)
        assertTrue(abs(restored.x - 500) <= 2, "x=$restored")
        assertTrue(abs(restored.y - 600) <= 2, "top=$restored")

        // 负原点屏幕（副屏在主屏左侧）：右边缘 x = -1920 + 1920 - 54 = -54，顶边 1080 → 夹到 1080 - 294 = 786
        val leftScreen = Rectangle(-1920, 0, 1920, 1080)
        val rightEdge = desktopOverlayToolbarAnchorRatio(leftScreen, -54, 1080, 54)
        assertEquals(1000 to 1000, rightEdge)
        assertEquals(
            Rectangle(-54, 1080 - 294, 54, 294),
            desktopOverlayToolbarBoundsFromAnchorRatio(leftScreen, 54, 294, 1000, 1000),
        )

        // 越界千分比夹取到 0..1000
        assertEquals(
            Rectangle(1653, 773, 54, 294),
            desktopOverlayToolbarBoundsFromAnchorRatio(screen, 54, 294, 5000, 9999),
        )
        assertEquals(
            Rectangle(0, 0, 54, 48),
            desktopOverlayToolbarBoundsFromAnchorRatio(screen, 54, 48, -50, -50),
        )

        // 屏幕比工具栏还小：贴屏幕左上角（不崩溃、不产生负尺寸）
        val tiny = Rectangle(0, 0, 40, 40)
        assertEquals(
            Rectangle(0, 0, 54, 294),
            desktopOverlayToolbarBoundsFromAnchorRatio(tiny, 54, 294, 500, 500),
        )
    }

    @Test
    fun desktopToolbarGeometryMatchesCompactAndroidSpec() {
        // 组 7 / 组 18：PC 工具栏尺寸与 Android 一致（54×48 / 54×335、按钮 44×38、间距 3、内边距 5、圆角 12 / 8）
        assertEquals(54, DesktopOverlayToolbarView.PANEL_WIDTH)
        assertEquals(48, DesktopOverlayToolbarView.COLLAPSED_HEIGHT)
        assertEquals(335, DesktopOverlayToolbarView.PANEL_HEIGHT)
        assertEquals(44, DesktopOverlayToolbarView.BUTTON_WIDTH)
        assertEquals(38, DesktopOverlayToolbarView.BUTTON_HEIGHT)
        assertEquals(3, DesktopOverlayToolbarView.GAP)
        assertEquals(5, DesktopOverlayToolbarView.PADDING)
        assertEquals(12, DesktopOverlayToolbarView.PANEL_RADIUS)
        assertEquals(8, DesktopOverlayToolbarView.BUTTON_RADIUS)
        // 索引 0 固定为主按钮（TOGGLE_PANEL），拖动仅允许从该按钮触发
        // 组 18：隐藏批注层按钮位于撤销之后、清空之前（倒数第二，清空固定在末尾）
        assertEquals(8, DesktopOverlayToolbarView.ACTIONS.size)
        assertEquals(DesktopToolbarAction.TOGGLE_PANEL, DesktopOverlayToolbarView.ACTIONS.first())
        assertEquals(
            listOf(
                DesktopToolbarAction.TOGGLE_PANEL,
                DesktopToolbarAction.TOOL_PEN,
                DesktopToolbarAction.TOOL_RECT,
                DesktopToolbarAction.TOOL_ARROW,
                DesktopToolbarAction.TOOL_ERASER,
                DesktopToolbarAction.UNDO,
                DesktopToolbarAction.HIDE_ANNOTATIONS,
                DesktopToolbarAction.CLEAR,
            ),
            DesktopOverlayToolbarView.ACTIONS,
        )
        assertEquals(DesktopToolbarAction.HIDE_ANNOTATIONS, DesktopOverlayToolbarView.ACTIONS[6])
        assertEquals(DesktopToolbarAction.CLEAR, DesktopOverlayToolbarView.ACTIONS.last())
    }

    @Test
    fun desktopEyeOffIconDrawsDiagonalSlashLikeAndroidVector() {
        // 组 18：眼睛斜线图标（隐藏态）与眼睛图标（可见态）同源、斜线从左上 (4,4) 到右下 (20,20) 经过中心 (12,12)
        fun render(icon: DesktopOverlayIcon): BufferedImage {
            val image = BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            try {
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                DesktopOverlayIcons.paint(g, icon, 0f, 0f, java.awt.Color.WHITE)
            } finally {
                g.dispose()
            }
            return image
        }
        fun alphaAt(image: BufferedImage, x: Int, y: Int): Int = (image.getRGB(x, y) ushr 24) and 0xFF

        val eye = render(DesktopOverlayIcon.EYE)
        val eyeOff = render(DesktopOverlayIcon.EYE_OFF)
        assertTrue(alphaAt(eyeOff, 12, 12) > 100, "眼睛斜线应经过图标中心 (12,12)")
        assertTrue(alphaAt(eyeOff, 4, 4) > 50, "斜线起点 (4,4) 应有描边")
        assertTrue(alphaAt(eyeOff, 20, 20) > 50, "斜线终点 (20,20) 应有描边")
        assertTrue(alphaAt(eye, 4, 4) < 50, "普通眼睛在 (4,4) 不应有像素")
        assertTrue(alphaAt(eye, 12, 12) < 100, "普通眼睛中心 (12,12) 为空心")
    }

    @Test
    fun expandedMainButtonUsesNormalButtonColorAndThreeLineIcon() {
        // 组 10：PC 展开态主按钮与 Android 组 9 一致——普通深灰底 + 白色三横线（MAIN），不再实心 accent + 眼睛
        fun isDarkButton(rgb: Int): Boolean {
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            return r < 80 && g < 80 && b < 100 && b > r
        }
        fun isWhiteIcon(rgb: Int): Boolean {
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            return r > 200 && g > 200 && b > 200
        }

        val collapsed = DesktopOverlayToolbarView().apply {
            render(FloatingOverlayDrawState(panelExpanded = false))
            setSize(54, 48)
        }
        val collapsedImage = BufferedImage(54, 48, BufferedImage.TYPE_INT_ARGB)
        collapsed.paint(collapsedImage.graphics)
        // 折叠态保持普通深灰底 + 橙色铅笔
        assertTrue(isDarkButton(collapsedImage.getRGB(8, 8)), "折叠态主按钮应为 surfaceRaised 深灰底")
        assertTrue(
            (0 until 48).any { y ->
                (0 until 54).any { x ->
                    val r = (collapsedImage.getRGB(x, y) shr 16) and 0xFF
                    val g = (collapsedImage.getRGB(x, y) shr 8) and 0xFF
                    val b = collapsedImage.getRGB(x, y) and 0xFF
                    r > 200 && g in 70..150 && b < 100
                }
            },
            "折叠态主按钮应保留 accent 铅笔图标",
        )

        val expanded = DesktopOverlayToolbarView().apply {
            render(FloatingOverlayDrawState(panelExpanded = true, tool = Tool.PEN))
            setSize(54, DesktopOverlayToolbarView.PANEL_HEIGHT)
        }
        val expandedImage = BufferedImage(54, DesktopOverlayToolbarView.PANEL_HEIGHT, BufferedImage.TYPE_INT_ARGB)
        expanded.paint(expandedImage.graphics)
        // 主按钮角落（无图标处）与下方普通按钮同色，均非实心 #FF6B35
        val mainCorner = expandedImage.getRGB(8, 8)
        assertTrue(isDarkButton(mainCorner), "展开态主按钮不得为实心 accent")
        // 与未选中的普通按钮（索引 2“矩形”，y=87..125）同色；索引 1“画笔”默认选中为 accentSoft 故不比较
        assertEquals(mainCorner, expandedImage.getRGB(8, 90), "展开态主按钮与普通按钮底色一致")
        // 三横线路径与 ic_overlay_main.xml 同源：三条 20×2 矩形描边 1.5，矩形上下边缘 y = 5.5/7.5、10.5/12.5、15.5/17.5
        // 按钮内图标左上角 (15, 12)，取每条线的上边缘采样
        val iconLeft = 15
        val iconTop = 12
        for (lineY in listOf(5, 10, 15)) {
            assertTrue(
                isWhiteIcon(expandedImage.getRGB(iconLeft + 12, iconTop + lineY)),
                "三横线第 $lineY 行应为 text 白色",
            )
        }
        // 线与线之间（icon y = 9，介于两条描边之间）明显暗于线条，确保是三条分离的横线
        val gapRgb = expandedImage.getRGB(iconLeft + 12, iconTop + 9)
        assertFalse(isWhiteIcon(gapRgb))
        assertTrue(((gapRgb shr 16) and 0xFF) < 120, "线与线之间应为深色间隙")
    }

    @Test
    fun clearConfirmCopyMatchesAndroidAndBrowserBaseline() {
        assertEquals("清空所有标注？此操作不可撤销", DESKTOP_OVERLAY_CLEAR_CONFIRM_MESSAGE)
        assertEquals(0.90f, DESKTOP_OVERLAY_TOOLBAR_PANEL_ALPHA)
        assertEquals(8f, DESKTOP_OVERLAY_TOOLBAR_DRAG_THRESHOLD)
    }

    @Test
    fun verticalToolbarSizeScalesWithScreenFactor() {
        // 竖排紧凑基准（组 7 / 组 18）：折叠 54×48、展开 54×335（8 键）
        assertEquals(DesktopOverlayToolbarSize(54, 48), desktopOverlayToolbarSize(54, 48, 1f))
        assertEquals(DesktopOverlayToolbarSize(81, 72), desktopOverlayToolbarSize(54, 48, 1.5f))
        assertEquals(DesktopOverlayToolbarSize(54, 335), desktopOverlayToolbarSize(54, 335, 1f))
        assertEquals(DesktopOverlayToolbarSize(81, 503), desktopOverlayToolbarSize(54, 335, 1.5f))
        // 默认面积约束按展开态竖排基准（54×335）计算，小屏也不会被缩到 1.0 以下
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

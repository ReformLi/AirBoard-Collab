package com.hpu.airboard.host

import com.hpu.airboard.DesktopOs
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        assertEquals("完成", desktopOverlayModeLabel(FloatingOverlayMode.DRAWING))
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

package com.hpu.airboard.host

import com.hpu.airboard.DesktopGuidance
import com.hpu.airboard.DesktopOs
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 桌面 UI 纯状态测试（不依赖 Compose 运行时与真实窗口）：
 * 1. 屏幕下拉文案映射：主屏标记、逻辑宽高与缩放比格式化；
 * 2. 共享中屏幕选择被禁用并给出提示；
 * 3. Windows 防火墙提示进程内只显示一次且可关闭；
 * 4. 非 Windows 平台不触发防火墙提示。
 */
class DesktopUiStateTest {

    private fun screen(
        id: String,
        x: Int = 0,
        y: Int = 0,
        width: Int = 1920,
        height: Int = 1080,
        scaleX: Double = 1.0,
        scaleY: Double = 1.0,
        primary: Boolean = false,
    ) = DesktopScreenInfo(
        id = id,
        bounds = Rectangle(x, y, width, height),
        scaleX = scaleX,
        scaleY = scaleY,
        isPrimary = primary,
    )

    @Test
    fun formatsScreenOptionsWithPrimaryMarkerAndScale() {
        val primary = screen("screen-0", width = 1920, height = 1080, scaleX = 2.0, scaleY = 2.0, primary = true)
        val secondary = screen("screen-1", x = 1920, width = 1280, height = 720, scaleX = 1.5, scaleY = 1.5)

        assertEquals("屏幕 1（主屏 / 1920×1080 @2x）", formatScreenOption(0, primary))
        assertEquals("屏幕 2（1280×720 @1.5x）", formatScreenOption(1, secondary))

        assertEquals("1x", formatScreenScale(1.0))
        assertEquals("1.25x", formatScreenScale(1.25))
        assertEquals("2x", formatScreenScale(2.0))
        assertFalse(formatScreenOption(1, secondary).contains("主屏"), "非主屏不应出现主屏标记")
    }

    @Test
    fun screenSelectorIsDisabledWhileSharing() {
        assertFalse(
            screenSelectorEnabled(isSharing = true, enabled = true, screenCount = 2),
            "共享中下拉必须禁用",
        )
        assertFalse(
            screenSelectorEnabled(isSharing = false, enabled = false, screenCount = 2),
            "busy（启动/停止中）时下拉必须禁用",
        )
        assertFalse(
            screenSelectorEnabled(isSharing = false, enabled = true, screenCount = 0),
            "无屏幕时下拉不可用",
        )
        assertTrue(screenSelectorEnabled(isSharing = false, enabled = true, screenCount = 2))

        assertEquals(DesktopGuidance.SWITCH_SCREEN_WHILE_SHARING, screenSelectorHint(isSharing = true))
        assertNull(screenSelectorHint(isSharing = false))
    }

    @Test
    fun firewallHintShowsOnlyOnceOnWindowsAndCanBeDismissed() {
        var consumed = false
        val gate = FirewallHintState(DesktopOs.WINDOWS) {
            if (consumed) {
                false
            } else {
                consumed = true
                true
            }
        }

        assertFalse(gate.visible)
        assertTrue(gate.onSharingStarted(), "首次共享成功应显示一次提示")
        assertTrue(gate.visible)
        assertTrue(consumed)

        gate.dismiss()
        assertFalse(gate.visible, "点击知道了后应关闭提示")

        assertFalse(gate.onSharingStarted(), "进程内第二次共享不再显示")
        assertFalse(gate.visible)
    }

    @Test
    fun firewallHintNeverTriggersOnNonWindowsPlatforms() {
        var consumeCalls = 0
        val mac = FirewallHintState(DesktopOs.MACOS) {
            consumeCalls += 1
            true
        }
        assertFalse(mac.onSharingStarted())
        assertFalse(mac.visible)

        val linux = FirewallHintState(DesktopOs.LINUX) {
            consumeCalls += 1
            true
        }
        assertFalse(linux.onSharingStarted())
        assertFalse(linux.visible)
        assertEquals(0, consumeCalls, "非 Windows 平台不应消耗一次性提示标记")
    }
}

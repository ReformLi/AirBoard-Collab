package com.hpu.airboard.tray

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 托盘与关窗策略纯函数/状态机测试（不依赖真实托盘、窗口或 Compose 运行时）：
 * 1. 关窗行为决策覆盖 共享/未共享 × 托盘可用/不可用 组合；
 * 2. 托盘菜单“停止共享”可用性随 isSharing 变化；
 * 3. 托盘不可用/注册失败时的降级路径不抛异常、返回 false 且记录日志；
 * 4. 托盘图标由 Graphics2D 生成且尺寸正确。
 */
class DesktopTrayTest {

    @Test
    fun closeDecisionCoversSharingAndTrayCombinations() {
        // 未共享：不弹窗，无论托盘是否可用、如何选择都直接退出
        for (trayAvailable in listOf(true, false)) {
            for (choice in CloseChoice.entries) {
                assertEquals(
                    CloseAction.EXIT_DIRECTLY,
                    decideCloseAction(isSharing = false, trayAvailable = trayAvailable, choice = choice),
                    "未共享时（tray=$trayAvailable, choice=$choice）应直接退出",
                )
            }
        }

        // 共享 + 托盘可用：三选项各自生效
        assertEquals(
            CloseAction.MINIMIZE_TO_TRAY,
            decideCloseAction(isSharing = true, trayAvailable = true, choice = CloseChoice.MINIMIZE_TO_TRAY),
        )
        assertEquals(
            CloseAction.STOP_AND_EXIT,
            decideCloseAction(isSharing = true, trayAvailable = true, choice = CloseChoice.STOP_AND_EXIT),
        )
        assertEquals(
            CloseAction.CANCEL,
            decideCloseAction(isSharing = true, trayAvailable = true, choice = CloseChoice.CANCEL),
        )

        // 共享 + 托盘不可用：退化为两选项；最小化选项不存在，保守保持窗口
        assertEquals(
            CloseAction.STOP_AND_EXIT,
            decideCloseAction(isSharing = true, trayAvailable = false, choice = CloseChoice.STOP_AND_EXIT),
        )
        assertEquals(
            CloseAction.CANCEL,
            decideCloseAction(isSharing = true, trayAvailable = false, choice = CloseChoice.CANCEL),
        )
        assertEquals(
            CloseAction.CANCEL,
            decideCloseAction(isSharing = true, trayAvailable = false, choice = CloseChoice.MINIMIZE_TO_TRAY),
            "托盘不可用时最小化选择不能静默停止共享",
        )

        // 对话框选项列表：托盘可用三选项，不可用两选项
        assertEquals(
            listOf(CloseChoice.MINIMIZE_TO_TRAY, CloseChoice.STOP_AND_EXIT, CloseChoice.CANCEL),
            closeDialogChoices(trayAvailable = true),
        )
        assertEquals(
            listOf(CloseChoice.STOP_AND_EXIT, CloseChoice.CANCEL),
            closeDialogChoices(trayAvailable = false),
        )
    }

    @Test
    fun trayMenuStopSharingFollowsSharingState() {
        val idle = trayMenuState(isSharing = false)
        assertFalse(idle.stopSharingEnabled, "未共享时“停止共享”必须禁用")
        assertEquals("显示主窗口", idle.showWindowLabel)
        assertEquals("停止共享", idle.stopSharingLabel)
        assertEquals("退出", idle.exitLabel)

        val sharing = trayMenuState(isSharing = true)
        assertTrue(sharing.stopSharingEnabled, "共享中“停止共享”必须可用")
        assertEquals(idle.copy(stopSharingEnabled = true), sharing)
    }

    @Test
    fun trayUnavailableDegradesGracefullyWithoutThrowing() {
        val logs = mutableListOf<String>()
        val controller = DesktopTrayController(
            isTraySupported = { false },
            logger = { logs += it },
        )

        val installed = controller.install(
            onShowWindow = {},
            onStopSharing = {},
            onExit = {},
        )

        assertFalse(installed, "托盘不可用时 install 应返回 false")
        assertFalse(controller.available)
        assertTrue(logs.any { it.contains("托盘不可用") }, "应记录一条降级日志：$logs")

        // 未安装时其余操作必须是安全空操作
        controller.updateSharing(true)
        controller.updateSharing(false)
        controller.updateTooltip("AirBoard 正在共享（端口 8080）")
        controller.uninstall()
        assertFalse(controller.available)
    }

    @Test
    fun trayInstallFailureIsCaughtAndDegradesToFalse() {
        val logs = mutableListOf<String>()
        val controller = DesktopTrayController(
            isTraySupported = { true },
            iconImageFactory = { throw IllegalStateException("模拟图标创建失败") },
            logger = { logs += it },
        )

        val installed = controller.install(
            onShowWindow = {},
            onStopSharing = {},
            onExit = {},
        )

        assertFalse(installed, "注册异常时 install 应返回 false 而非抛出")
        assertFalse(controller.available)
        assertTrue(logs.any { it.contains("注册系统托盘失败") }, "应记录失败日志：$logs")
    }

    @Test
    fun trayIconImageIsDrawnWithExpectedSize() {
        val image = createTrayIconImage(size = 32)
        assertEquals(32, image.width)
        assertEquals(32, image.height)
        assertEquals(TRAY_ICON_SIZE, createTrayIconImage().width)
        // 中心像素不透明（有实际绘制内容）
        assertNotEquals(0, image.getRGB(16, 16) ushr 24, "托盘图标中心应不透明")
    }
}

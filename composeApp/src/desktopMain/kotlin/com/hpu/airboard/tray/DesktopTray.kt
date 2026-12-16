package com.hpu.airboard.tray

import java.awt.Color
import java.awt.EventQueue
import java.awt.Font
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities

// ---------------------------------------------------------------------------
// 纯函数 / 状态机（desktopTest 直接覆盖，不依赖真实托盘与窗口）
// ---------------------------------------------------------------------------

/** 托盘菜单动作。 */
enum class TrayAction {
    SHOW_WINDOW,
    STOP_SHARING,
    EXIT,
}

/**
 * 托盘菜单状态：菜单项文案固定；“停止共享”仅在共享进行中可用。
 */
data class TrayMenuState(
    val showWindowLabel: String = "显示主窗口",
    val stopSharingLabel: String = "停止共享",
    val exitLabel: String = "退出",
    val stopSharingEnabled: Boolean = false,
)

/** 根据共享状态计算托盘菜单可用性：“停止共享”随 `isSharing` 变化。 */
internal fun trayMenuState(isSharing: Boolean): TrayMenuState =
    TrayMenuState(stopSharingEnabled = isSharing)

/** 共享中关窗对话框的用户选择。 */
enum class CloseChoice {
    MINIMIZE_TO_TRAY,
    STOP_AND_EXIT,
    CANCEL,
}

/** 关窗行为决策结果。 */
enum class CloseAction {
    /** 未共享：不弹窗直接退出。 */
    EXIT_DIRECTLY,

    /** 共享中 + 托盘可用：隐藏窗口到托盘，服务与采集继续运行。 */
    MINIMIZE_TO_TRAY,

    /** 共享中：停止共享（采集 + 本地服务）后退出。 */
    STOP_AND_EXIT,

    /** 保持窗口与共享不变。 */
    CANCEL,
}

/**
 * 关窗行为决策函数（纯函数）：
 * - 未共享时无论托盘是否可用、用户如何选择，都直接退出（UI 层不弹窗）；
 * - 共享中 + 托盘可用：按用户选择执行最小化到托盘 / 停止共享并退出 / 取消；
 * - 共享中 + 托盘不可用：对话框不提供“最小化到托盘”；若仍收到该选择，
 *   保守返回 [CloseAction.CANCEL] 保持共享不中断，不静默停止服务。
 */
internal fun decideCloseAction(
    isSharing: Boolean,
    trayAvailable: Boolean,
    choice: CloseChoice,
): CloseAction = when {
    !isSharing -> CloseAction.EXIT_DIRECTLY
    choice == CloseChoice.CANCEL -> CloseAction.CANCEL
    choice == CloseChoice.MINIMIZE_TO_TRAY && trayAvailable -> CloseAction.MINIMIZE_TO_TRAY
    choice == CloseChoice.MINIMIZE_TO_TRAY -> CloseAction.CANCEL
    else -> CloseAction.STOP_AND_EXIT
}

/** 共享中关窗对话框展示的选项顺序：托盘可用时三选项，不可用时退化为两选项。 */
internal fun closeDialogChoices(trayAvailable: Boolean): List<CloseChoice> =
    if (trayAvailable) {
        listOf(CloseChoice.MINIMIZE_TO_TRAY, CloseChoice.STOP_AND_EXIT, CloseChoice.CANCEL)
    } else {
        listOf(CloseChoice.STOP_AND_EXIT, CloseChoice.CANCEL)
    }

/** 托盘图标尺寸（像素）。Windows/Linux 推荐 16/32，macOS 由系统自动缩放适配。 */
internal const val TRAY_ICON_SIZE: Int = 32

/**
 * 用 JDK 内置 `BufferedImage` + `Graphics2D` 绘制托盘图标（不引入二进制资源文件）：
 * 深色圆角方块底 + 品牌橙圆角内块 + 白色字母 "A"。
 * macOS 会把托盘图标当模板图标自适应为单色轮廓，Windows/Linux 显示原色。
 */
internal fun createTrayIconImage(size: Int = TRAY_ICON_SIZE): BufferedImage {
    val imageSize = size.coerceAtLeast(16)
    val image = BufferedImage(imageSize, imageSize, BufferedImage.TYPE_INT_ARGB)
    val g: Graphics2D = image.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        val arc = (imageSize * 0.28).toInt().coerceAtLeast(2)

        g.color = Color(0x0E, 0x10, 0x14, 255)
        g.fillRoundRect(0, 0, imageSize, imageSize, arc, arc)

        g.color = Color(0xFF, 0x6B, 0x35, 255)
        val inset = (imageSize * 0.12).toInt()
        g.fillRoundRect(inset, inset, imageSize - inset * 2, imageSize - inset * 2, arc, arc)

        g.color = Color.WHITE
        val fontSize = (imageSize * 0.56).toInt().coerceAtLeast(8)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, fontSize)
        val metrics = g.fontMetrics
        val text = "A"
        val x = (imageSize - metrics.stringWidth(text)) / 2
        val y = (imageSize - metrics.height) / 2 + metrics.ascent
        g.drawString(text, x, y)
    } finally {
        g.dispose()
    }
    return image
}

// ---------------------------------------------------------------------------
// SystemTray 封装（可注入可用性判断与图标工厂，便于测试降级路径）
// ---------------------------------------------------------------------------

private fun isSystemTraySupported(): Boolean =
    !GraphicsEnvironment.isHeadless() && runCatching { SystemTray.isSupported() }.getOrDefault(false)

/**
 * 桌面托盘控制器（JDK `java.awt.SystemTray`，不引入新依赖）。
 *
 * - 托盘可用时注册图标与菜单（显示主窗口 / 停止共享 / 退出），双击图标显示主窗口；
 * - 托盘不可用（`SystemTray.isSupported() == false`、headless、无桌面环境）或注册抛异常时
 *   不注册托盘、记录一条日志并返回 false，不抛异常、不阻塞主流程；
 * - 未安装时调用 [updateSharing] / [updateTooltip] / [uninstall] 均为安全的空操作。
 */
internal class DesktopTrayController(
    private val isTraySupported: () -> Boolean = { isSystemTraySupported() },
    private val iconImageFactory: () -> Image = { createTrayIconImage() },
    private val logger: (String) -> Unit = { message -> println(message) },
) {
    private var trayIcon: TrayIcon? = null
    private var stopItem: MenuItem? = null

    /** 最近一次共享状态；安装托盘时用于初始化“停止共享”菜单项可用性。 */
    private var lastSharingState: Boolean = false

    /** 托盘当前是否已成功注册。 */
    var available: Boolean = false
        private set

    /**
     * 尝试注册托盘。成功返回 true；托盘不可用或注册失败返回 false（已记录日志）。
     */
    fun install(
        onShowWindow: () -> Unit,
        onStopSharing: () -> Unit,
        onExit: () -> Unit,
    ): Boolean {
        if (trayIcon != null) return true

        val supported = runCatching { isTraySupported() }.getOrDefault(false)
        if (!supported) {
            logger("[AirBoard] 系统托盘不可用（headless 或当前桌面环境不支持），已降级为无托盘模式")
            available = false
            return false
        }

        return try {
            val initial = trayMenuState(lastSharingState)
            val showWindowItem = MenuItem(initial.showWindowLabel).apply {
                addActionListener { onShowWindow() }
            }
            val stopSharingItem = MenuItem(initial.stopSharingLabel).apply {
                isEnabled = initial.stopSharingEnabled
                addActionListener { onStopSharing() }
            }
            val exitItem = MenuItem(initial.exitLabel).apply {
                addActionListener { onExit() }
            }
            val popup = PopupMenu().apply {
                add(showWindowItem)
                addSeparator()
                add(stopSharingItem)
                addSeparator()
                add(exitItem)
            }
            val icon = TrayIcon(iconImageFactory(), "AirBoard 同屏批注", popup).apply {
                isImageAutoSize = true
                addMouseListener(object : MouseAdapter() {
                    override fun mouseClicked(event: MouseEvent) {
                        if (event.clickCount >= 2 && SwingUtilities.isLeftMouseButton(event)) {
                            onShowWindow()
                        }
                    }
                })
            }
            SystemTray.getSystemTray().add(icon)
            trayIcon = icon
            stopItem = stopSharingItem
            available = true
            logger("[AirBoard] 已注册系统托盘图标")
            true
        } catch (t: Throwable) {
            logger("[AirBoard] 注册系统托盘失败（${t.message ?: t::class.simpleName}），已降级为无托盘模式")
            trayIcon = null
            stopItem = null
            available = false
            false
        }
    }

    /** 共享状态变化时更新“停止共享”菜单项可用性；托盘未安装时仅记录状态。 */
    fun updateSharing(isSharing: Boolean) {
        lastSharingState = isSharing
        val enabled = trayMenuState(isSharing).stopSharingEnabled
        val item = stopItem ?: return
        val apply = Runnable { item.isEnabled = enabled }
        if (EventQueue.isDispatchThread()) apply.run() else EventQueue.invokeLater(apply)
    }

    /** 更新托盘悬停提示文本（托盘未安装时为空操作）。 */
    fun updateTooltip(text: String) {
        val icon = trayIcon ?: return
        val apply = Runnable { icon.toolTip = text }
        if (EventQueue.isDispatchThread()) apply.run() else EventQueue.invokeLater(apply)
    }

    /** 移除托盘图标并复位状态；可重复调用。 */
    fun uninstall() {
        val icon = trayIcon
        if (icon != null) {
            runCatching { SystemTray.getSystemTray().remove(icon) }
        }
        trayIcon = null
        stopItem = null
        available = false
    }
}

package com.hpu.airboard

/** 桌面端操作系统识别（仅用于文案与已知平台差异判断，不用于功能裁剪）。 */
enum class DesktopOs {
    MACOS,
    WINDOWS,
    LINUX,
    OTHER;

    companion object {
        fun detect(osName: String = System.getProperty("os.name").orEmpty()): DesktopOs {
            val name = osName.lowercase()
            return when {
                name.contains("mac") || name.contains("darwin") -> MACOS
                name.contains("win") -> WINDOWS
                name.contains("linux") -> LINUX
                else -> OTHER
            }
        }

        val current: DesktopOs get() = detect()
    }
}

/**
 * Desktop 端引导与错误文案常量（desktopMain 专用，不在 commonMain 引用）。
 *
 * - 仅提供文案，不做系统设置自动跳转；
 * - macOS 不主动检测屏幕录制权限（纯 JDK 无法调用 CGPreflightScreenCaptureAccess），
 *   而是在采集失败信息中附带引导文案；
 * - Windows 不主动探测防火墙，只提供提示文案，由批次 2 的 UI 在首次共享成功后展示一次。
 */
object DesktopGuidance {
    /** headless 环境的统一失败原因（包含关键字 headless environment）。 */
    const val HEADLESS_FAILURE_REASON: String = "headless environment：当前桌面环境无图形界面，无法采集屏幕"

    /** macOS 屏幕录制权限引导（采集失败时附带，首页在 macOS 上也可展示）。 */
    const val MACOS_SCREEN_RECORDING_HINT: String =
        "macOS 需在 系统设置 > 隐私与安全性 > 屏幕录制 中为本应用授权后重启应用"

    /** Windows 防火墙提示（首次共享成功后由 UI 展示一次）。 */
    const val WINDOWS_FIREWALL_HINT: String =
        "如浏览器无法访问，请允许 Windows 防火墙的专用网络访问"

    /** 共享进行中切换屏幕的拒绝原因。 */
    const val SWITCH_SCREEN_WHILE_SHARING: String = "共享中不能切换屏幕，请先停止共享"

    /**
     * 为采集失败信息补充平台引导：
     * macOS 追加屏幕录制授权说明；其他平台原样返回。已包含提示时不重复追加。
     */
    fun withPlatformHint(message: String, os: DesktopOs): String {
        if (os != DesktopOs.MACOS) return message
        if (message.contains(MACOS_SCREEN_RECORDING_HINT)) return message
        return "$message；$MACOS_SCREEN_RECORDING_HINT"
    }
}

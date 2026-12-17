package com.hpu.airboard.host

import androidx.compose.runtime.Composable

/**
 * 平台差异 UI 的最小抽象（commonMain 不出现平台名判断，也不引用 JDK/AWT/Android 类型）。
 *
 * - Desktop：显示屏幕选择下拉（[PlatformScreenSelector]）与 macOS / Windows 平台提示（[PlatformSharingHints]）；
 * - Android：显示全屏悬浮批注层入口（[PlatformFloatingOverlayEntry]），屏幕选择与桌面提示为空实现。
 */

/**
 * 屏幕选择控件（桌面端显示在状态卡片上方、主按钮所在卡片之前；Android 不显示）。
 *
 * @param isSharing 当前是否处于共享中（共享中下拉禁用并显示“共享中不能切换屏幕”提示）；
 * @param enabled 是否允许交互（例如启动中/停止中为 false）。
 */
@Composable
expect fun PlatformScreenSelector(isSharing: Boolean, enabled: Boolean)

/**
 * 平台提示区（桌面端显示在主状态卡片下方；Android 不显示）。
 *
 * - macOS：未共享时展示屏幕录制授权引导文案；
 * - Windows：首次共享成功后展示一次防火墙提示，可点击“知道了”关闭；
 * - Linux / 其他：不展示。
 *
 * @param isSharing 当前是否处于共享中（用于判断“首次共享成功”与隐藏 macOS 引导）。
 */
@Composable
expect fun PlatformSharingHints(isSharing: Boolean)

/**
 * 全屏悬浮批注层入口（Android 显示在主状态卡片下方、标注预览卡片之前；Desktop 不显示）。
 *
 * - 未授予悬浮窗权限：仅展示提示与“去系统设置开启”，由用户主动点击跳转，不静默申请、不自动跳转；
 * - 已授权未共享：按钮禁用并提示先开始共享；
 * - 共享中：可开启 / 关闭悬浮批注层，并提供“隐藏悬浮层”兜底开关（默认关闭，见 [FloatingOverlayEntryUi]）；
 * - 状态与文案由 commonMain 纯函数 [floatingOverlayEntryUi] 计算，Android 实现只负责窗口与权限交互。
 *
 * @param isSharing 当前是否处于共享中（本地服务运行）；
 * @param enabled 是否允许交互（启动中 / 停止中为 false）。
 */
@Composable
expect fun PlatformFloatingOverlayEntry(isSharing: Boolean, enabled: Boolean)

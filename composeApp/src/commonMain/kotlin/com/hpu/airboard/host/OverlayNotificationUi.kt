package com.hpu.airboard.host

/**
 * Android 前台服务通知中“悬浮工具栏”动态文案与快捷操作（commonMain 纯逻辑，desktopTest 直接覆盖）。
 *
 * 组 18 起通知栏**只管悬浮工具栏**（不体现批注层状态；批注层显隐由首页卡片 / 工具栏按钮控制）：
 * - ContentTitle 固定“AirBoard 正在共享屏幕”；
 * - ContentText 由 [overlayNotificationStateFor] 给出 4 种状态文案；
 * - Action 1 按状态变化（[OverlayNotificationAction]），Action 2 固定“停止共享”；
 * - 状态变化由 `ScreenCaptureService` 监听 `AndroidFloatingOverlay.state` 合并节流后刷新通知。
 */
enum class OverlayNotificationAction {
    /** 未授予 `SYSTEM_ALERT_WINDOW`：跳转系统“显示在其他应用上层”设置页。 */
    GRANT_PERMISSION,

    /** 已授权但悬浮层未开启：调用悬浮层开启逻辑（开启整体）。 */
    ENABLE,

    /** 悬浮层已开启且工具栏显示中：隐藏工具栏（纯本地，批注层保留，不广播浏览器）。 */
    HIDE_TOOLBAR,

    /** 悬浮层已开启且工具栏已隐藏：恢复显示工具栏（纯本地，批注层保留，不广播浏览器）。 */
    SHOW_TOOLBAR,
}

/** 通知 ContentText 与动态 Action 的映射结果。 */
data class OverlayNotificationState(
    val contentText: String,
    val actionTitle: String,
    val action: OverlayNotificationAction,
)

/**
 * 计算通知中悬浮工具栏状态文案与 Action。
 *
 * 唯一真相表（ContentText 采用“状态 · 点下方动作”格式，让用户理解点击 Action 的效果）：
 * | 状态 | ContentText | Action 标题 | 行为 |
 * | --- | --- | --- | --- |
 * | 未授权 | 悬浮工具栏需要权限 · 点下方授权 | 去设置授权 | [OverlayNotificationAction.GRANT_PERMISSION] |
 * | 已授权、悬浮层未开启 | 悬浮工具栏未开启 · 点下方开启 | 开启批注层 | [OverlayNotificationAction.ENABLE] |
 * | 已开启、工具栏显示 | 悬浮工具栏已显示 · 点下方隐藏 | 隐藏工具栏 | [OverlayNotificationAction.HIDE_TOOLBAR] |
 * | 已开启、工具栏隐藏 | 悬浮工具栏已隐藏 · 点下方显示 | 显示工具栏 | [OverlayNotificationAction.SHOW_TOOLBAR] |
 *
 * @param hasPermission 是否已授予悬浮窗权限（`Settings.canDrawOverlays`）。
 * @param toolbarEnabled 悬浮层整体是否已开启（窗口已附加到 WindowManager；工具栏随悬浮层开启而存在）。
 * @param toolbarVisible 已开启时工具栏是否显示（即 `toolbarEnabled && !toolbarHidden`）；`toolbarEnabled = false` 时忽略。
 */
fun overlayNotificationStateFor(
    hasPermission: Boolean,
    toolbarEnabled: Boolean,
    toolbarVisible: Boolean,
): OverlayNotificationState = when {
    !hasPermission -> OverlayNotificationState(
        contentText = "悬浮工具栏需要权限 · 点下方授权",
        actionTitle = "去设置授权",
        action = OverlayNotificationAction.GRANT_PERMISSION,
    )

    !toolbarEnabled -> OverlayNotificationState(
        contentText = "悬浮工具栏未开启 · 点下方开启",
        actionTitle = "开启批注层",
        action = OverlayNotificationAction.ENABLE,
    )

    toolbarVisible -> OverlayNotificationState(
        contentText = "悬浮工具栏已显示 · 点下方隐藏",
        actionTitle = "隐藏工具栏",
        action = OverlayNotificationAction.HIDE_TOOLBAR,
    )

    else -> OverlayNotificationState(
        contentText = "悬浮工具栏已隐藏 · 点下方显示",
        actionTitle = "显示工具栏",
        action = OverlayNotificationAction.SHOW_TOOLBAR,
    )
}

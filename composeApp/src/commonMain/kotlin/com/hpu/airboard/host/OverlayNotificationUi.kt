package com.hpu.airboard.host

/**
 * Android 前台服务通知中“悬浮批注层”动态文案与快捷操作（commonMain 纯逻辑，desktopTest 直接覆盖）。
 *
 * 通知结构（仅 Android 端消费，Desktop 不使用）：
 * - ContentTitle 固定“AirBoard 正在共享屏幕”；
 * - ContentText 由 [overlayNotificationStateFor] 给出 4 种状态文案；
 * - Action 1 按状态变化（[OverlayNotificationAction]），Action 2 固定“停止共享”；
 * - 状态变化由 `ScreenCaptureService` 监听 `AndroidFloatingOverlay.state` 合并节流后刷新通知。
 */
enum class OverlayNotificationAction {
    /** 未授予 `SYSTEM_ALERT_WINDOW`：跳转系统“显示在其他应用上层”设置页。 */
    GRANT_PERMISSION,

    /** 已授权但悬浮层未开启：调用悬浮层开启逻辑。 */
    ENABLE,

    /** 悬浮层已开启且显示中：隐藏悬浮层（保留窗口与订阅，不销毁）。 */
    HIDE,

    /** 悬浮层已开启但已隐藏：恢复显示。 */
    SHOW,
}

/** 通知 ContentText 与动态 Action 的映射结果。 */
data class OverlayNotificationState(
    val contentText: String,
    val actionTitle: String,
    val action: OverlayNotificationAction,
)

/**
 * 计算通知中悬浮批注层状态文案与 Action。
 *
 * 唯一真相表（ContentText 采用“状态 · 点下方动作”格式，让用户理解点击 Action 的效果）：
 * | 状态 | ContentText | Action 标题 | 行为 |
 * | --- | --- | --- | --- |
 * | 未授权 | 悬浮批注层需要权限 · 点下方授权 | 去设置授权 | [OverlayNotificationAction.GRANT_PERMISSION] |
 * | 已授权、未开启 | 悬浮批注层未开启 · 点下方开启 | 开启批注层 | [OverlayNotificationAction.ENABLE] |
 * | 已开启且显示中 | 悬浮批注层已显示 · 点下方隐藏 | 隐藏悬浮框 | [OverlayNotificationAction.HIDE] |
 * | 已开启且隐藏 | 悬浮批注层已隐藏 · 点下方显示 | 显示悬浮框 | [OverlayNotificationAction.SHOW] |
 *
 * @param hasPermission 是否已授予悬浮窗权限（`Settings.canDrawOverlays`）。
 * @param overlayEnabled 悬浮层窗口是否已附加到 WindowManager（已开启）。
 * @param overlayVisible 已开启时是否处于显示状态（即 `overlayEnabled && !hidden`）；`overlayEnabled = false` 时忽略。
 */
fun overlayNotificationStateFor(
    hasPermission: Boolean,
    overlayEnabled: Boolean,
    overlayVisible: Boolean,
): OverlayNotificationState = when {
    !hasPermission -> OverlayNotificationState(
        contentText = "悬浮批注层需要权限 · 点下方授权",
        actionTitle = "去设置授权",
        action = OverlayNotificationAction.GRANT_PERMISSION,
    )

    !overlayEnabled -> OverlayNotificationState(
        contentText = "悬浮批注层未开启 · 点下方开启",
        actionTitle = "开启批注层",
        action = OverlayNotificationAction.ENABLE,
    )

    overlayVisible -> OverlayNotificationState(
        contentText = "悬浮批注层已显示 · 点下方隐藏",
        actionTitle = "隐藏悬浮框",
        action = OverlayNotificationAction.HIDE,
    )

    else -> OverlayNotificationState(
        contentText = "悬浮批注层已隐藏 · 点下方显示",
        actionTitle = "显示悬浮框",
        action = OverlayNotificationAction.SHOW,
    )
}

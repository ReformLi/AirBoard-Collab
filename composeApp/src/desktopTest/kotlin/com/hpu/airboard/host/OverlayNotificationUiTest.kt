package com.hpu.airboard.host

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Android 通知栏悬浮批注层快捷操作纯函数测试（不依赖 Android）：
 * 1. 4 种状态映射的 ContentText / Action 标题 / Action 类型与设计表一致；
 * 2. 未授权优先于其它状态（即使窗口已附加且可见）；
 * 3. 未开启时忽略 overlayVisible（不会是 HIDE / SHOW）。
 */
class OverlayNotificationUiTest {

    @Test
    fun noPermissionMapsToGrantPermissionAction() {
        val state = overlayNotificationStateFor(
            hasPermission = false,
            overlayEnabled = false,
            overlayVisible = false,
        )
        assertEquals("悬浮批注层需要权限 · 点下方授权", state.contentText)
        assertEquals("去设置授权", state.actionTitle)
        assertEquals(OverlayNotificationAction.GRANT_PERMISSION, state.action)
    }

    @Test
    fun permissionGrantedButNotEnabledMapsToEnableAction() {
        val state = overlayNotificationStateFor(
            hasPermission = true,
            overlayEnabled = false,
            overlayVisible = false,
        )
        assertEquals("悬浮批注层未开启 · 点下方开启", state.contentText)
        assertEquals("开启批注层", state.actionTitle)
        assertEquals(OverlayNotificationAction.ENABLE, state.action)
    }

    @Test
    fun enabledAndVisibleMapsToHideAction() {
        val state = overlayNotificationStateFor(
            hasPermission = true,
            overlayEnabled = true,
            overlayVisible = true,
        )
        assertEquals("悬浮批注层已显示 · 点下方隐藏", state.contentText)
        assertEquals("隐藏悬浮框", state.actionTitle)
        assertEquals(OverlayNotificationAction.HIDE, state.action)
    }

    @Test
    fun enabledButHiddenMapsToShowAction() {
        val state = overlayNotificationStateFor(
            hasPermission = true,
            overlayEnabled = true,
            overlayVisible = false,
        )
        assertEquals("悬浮批注层已隐藏 · 点下方显示", state.contentText)
        assertEquals("显示悬浮框", state.actionTitle)
        assertEquals(OverlayNotificationAction.SHOW, state.action)
    }

    @Test
    fun noPermissionTakesPrecedenceOverEnabledAndVisible() {
        val state = overlayNotificationStateFor(
            hasPermission = false,
            overlayEnabled = true,
            overlayVisible = true,
        )
        assertEquals("悬浮批注层需要权限 · 点下方授权", state.contentText)
        assertEquals("去设置授权", state.actionTitle)
        assertEquals(OverlayNotificationAction.GRANT_PERMISSION, state.action)
    }

    @Test
    fun notEnabledIgnoresOverlayVisibleFlag() {
        val state = overlayNotificationStateFor(
            hasPermission = true,
            overlayEnabled = false,
            overlayVisible = true,
        )
        assertEquals("悬浮批注层未开启 · 点下方开启", state.contentText)
        assertEquals("开启批注层", state.actionTitle)
        assertEquals(OverlayNotificationAction.ENABLE, state.action)
    }
}

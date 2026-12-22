package com.hpu.airboard.host

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Android 通知栏悬浮工具栏快捷操作纯函数测试（不依赖 Android，组 18 改为围绕悬浮工具栏）：
 * 1. 4 种状态映射的 ContentText / Action 标题 / Action 类型与设计表一致；
 * 2. 未授权优先于其它状态（即使悬浮层已开启且工具栏可见）；
 * 3. 未开启时忽略 toolbarVisible（不会是 HIDE_TOOLBAR / SHOW_TOOLBAR）；
 * 4. 批注层隐藏与否不影响通知栏（通知只管工具栏，仅取决于 toolbarVisible）。
 */
class OverlayNotificationUiTest {

    @Test
    fun noPermissionMapsToGrantPermissionAction() {
        val state = overlayNotificationStateFor(
            hasPermission = false,
            toolbarEnabled = false,
            toolbarVisible = false,
        )
        assertEquals("悬浮工具栏需要权限 · 点下方授权", state.contentText)
        assertEquals("去设置授权", state.actionTitle)
        assertEquals(OverlayNotificationAction.GRANT_PERMISSION, state.action)
    }

    @Test
    fun permissionGrantedButNotEnabledMapsToEnableAction() {
        val state = overlayNotificationStateFor(
            hasPermission = true,
            toolbarEnabled = false,
            toolbarVisible = false,
        )
        assertEquals("悬浮工具栏未开启 · 点下方开启", state.contentText)
        assertEquals("开启批注层", state.actionTitle)
        assertEquals(OverlayNotificationAction.ENABLE, state.action)
    }

    @Test
    fun enabledAndToolbarVisibleMapsToHideToolbarAction() {
        val state = overlayNotificationStateFor(
            hasPermission = true,
            toolbarEnabled = true,
            toolbarVisible = true,
        )
        assertEquals("悬浮工具栏已显示 · 点下方隐藏", state.contentText)
        assertEquals("隐藏工具栏", state.actionTitle)
        assertEquals(OverlayNotificationAction.HIDE_TOOLBAR, state.action)
    }

    @Test
    fun enabledButToolbarHiddenMapsToShowToolbarAction() {
        val state = overlayNotificationStateFor(
            hasPermission = true,
            toolbarEnabled = true,
            toolbarVisible = false,
        )
        assertEquals("悬浮工具栏已隐藏 · 点下方显示", state.contentText)
        assertEquals("显示工具栏", state.actionTitle)
        assertEquals(OverlayNotificationAction.SHOW_TOOLBAR, state.action)
    }

    @Test
    fun noPermissionTakesPrecedenceOverEnabledAndVisible() {
        val state = overlayNotificationStateFor(
            hasPermission = false,
            toolbarEnabled = true,
            toolbarVisible = true,
        )
        assertEquals("悬浮工具栏需要权限 · 点下方授权", state.contentText)
        assertEquals("去设置授权", state.actionTitle)
        assertEquals(OverlayNotificationAction.GRANT_PERMISSION, state.action)
    }

    @Test
    fun notEnabledIgnoresToolbarVisibleFlag() {
        val state = overlayNotificationStateFor(
            hasPermission = true,
            toolbarEnabled = false,
            toolbarVisible = true,
        )
        assertEquals("悬浮工具栏未开启 · 点下方开启", state.contentText)
        assertEquals("开启批注层", state.actionTitle)
        assertEquals(OverlayNotificationAction.ENABLE, state.action)
    }
}

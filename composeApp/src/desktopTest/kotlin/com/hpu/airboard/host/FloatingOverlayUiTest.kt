package com.hpu.airboard.host

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 悬浮批注层入口状态与重绘节流测试（Phase 3-1，纯函数，不依赖 Compose / Android）：
 * 1. 未授权：提示 + “去系统设置开启”，不自动跳转，按钮始终可点；
 * 2. 已授权未共享：按钮禁用并提示先开始共享；
 * 3. 已授权且共享中、未开启：可点击“开启悬浮批注层”（busy 时禁用）；
 * 4. 已开启：状态“显示中”，主按钮为“关闭悬浮批注层”，提供“隐藏悬浮层”开关且默认不隐藏；
 * 5. 已隐藏：状态“已隐藏”，仍可关闭，busy 时按钮禁用；
 * 6. 版本支持：Android 8.0（API 26，与 minSdk 一致）及以上支持，API 25 及以下仅保留“不支持”兜底；
 *    不支持时入口优先展示“不支持”状态，不提供开启/隐藏操作；
 * 6b. 窗口标志：任何 API 都不请求 FLAG_SECURE（方案 A），其余穿透/全屏/硬件加速标志保持；
 * 6c. 窗口类型：API 26+ 一律 TYPE_APPLICATION_OVERLAY（含 API 26/27），仅 API < 26 回退 TYPE_PHONE；
 * 6d. 工具栏纵向定位（组 6）：以主按钮（顶边）为锚点向下展开 / 向上折叠；仅下方空间不足时上移到恰好放得下；
 * 7. 节流：30fps 上限（33ms 间隔），首帧立即绘制。
 */
class FloatingOverlayUiTest {

    @Test
    fun supportThresholdMatchesMinSdkAndroid8() {
        assertEquals(26, FLOATING_OVERLAY_MIN_API)
        assertFalse(isFloatingOverlaySupported(25), "Android 7.1（API 25）不支持悬浮批注层")
        assertTrue(isFloatingOverlaySupported(26), "Android 8.0（API 26）支持悬浮批注层")
        assertTrue(isFloatingOverlaySupported(27), "Android 8.1（API 27）支持悬浮批注层")
        assertTrue(isFloatingOverlaySupported(28), "Android 9（API 28）支持悬浮批注层")
        assertTrue(isFloatingOverlaySupported(29), "Android 10（API 29）支持悬浮批注层")
        assertTrue(isFloatingOverlaySupported(34), "Android 14（API 34）支持悬浮批注层")
    }

    @Test
    fun windowTypeUsesApplicationOverlayFromApi26() {
        assertEquals(FloatingOverlayWindowType.PHONE, floatingOverlayWindowType(25))
        for (api in listOf(26, 27, 28, 29, 34, 35)) {
            assertEquals(
                FloatingOverlayWindowType.APPLICATION_OVERLAY,
                floatingOverlayWindowType(api),
                "API $api 必须使用 TYPE_APPLICATION_OVERLAY（TYPE_PHONE 在 Android 8.0+ 对 targetSdk ≥ 26 会抛异常）",
            )
        }
    }

    @Test
    fun windowFlagsNeverRequestSecureOnAnyApiLevel() {
        // 方案 A：放弃 FLAG_SECURE（Android 9 / Android 15 模拟器均实测整屏黑屏），所有版本都不设置
        for (api in listOf(26, 28, 29, 30, 34, 35)) {
            val flags = floatingOverlayWindowFlags(api)
            assertFalse(flags.secure, "API $api 不得请求 FLAG_SECURE")
            assertTrue(flags.notFocusable, "API $api 保持 FLAG_NOT_FOCUSABLE")
            assertTrue(flags.notTouchable, "API $api 保持 FLAG_NOT_TOUCHABLE")
            assertTrue(flags.layoutInScreen, "API $api 保持 FLAG_LAYOUT_IN_SCREEN")
            assertTrue(flags.layoutNoLimits, "API $api 保持 FLAG_LAYOUT_NO_LIMITS")
            assertTrue(flags.hardwareAccelerated, "API $api 保持 FLAG_HARDWARE_ACCELERATED")
        }
    }

    @Test
    fun unsupportedEntryShowsUnsupportedStatusWithoutOpenAction() {
        val authorized = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = false,
            annotationsHidden = false,
            enabled = true,
            supported = false,
        )
        assertEquals(FloatingOverlayEntryStatus.UNSUPPORTED, authorized.status)
        assertEquals("不支持", authorized.statusLabel)
        assertFalse(authorized.primaryEnabled, "不支持版本不允许开启悬浮层")
        assertFalse(authorized.hideToggleVisible, "不支持版本不显示隐藏开关")
        assertTrue(authorized.hint.contains("Android 8.0"), "文案必须明确需要 Android 8.0+")
        assertEquals("仅支持 Android 8.0+", authorized.primaryLabel)
        assertTrue(authorized.hint.contains("不支持"), "文案必须明确当前系统不支持")

        val unauthorized = floatingOverlayEntryUi(
            permissionGranted = false,
            isSharing = false,
            overlayAttached = false,
            annotationsHidden = false,
            supported = false,
        )
        assertEquals(
            FloatingOverlayEntryStatus.UNSUPPORTED,
            unauthorized.status,
            "版本不支持优先于未授权状态，不引导用户去系统设置",
        )
    }


    @Test
    fun unpermissionedEntryAsksForSettingsWithoutAutoLaunch() {
        val ui = floatingOverlayEntryUi(
            permissionGranted = false,
            isSharing = false,
            overlayAttached = false,
            annotationsHidden = false,
            enabled = false,
        )
        assertEquals(FloatingOverlayEntryStatus.NEED_PERMISSION, ui.status)
        assertEquals("未授权", ui.statusLabel)
        assertEquals("去系统设置开启", ui.primaryLabel)
        assertTrue(ui.primaryEnabled, "去系统设置开启由用户主动点击，不受共享/busy 状态限制")
        assertTrue(ui.hint.contains("悬浮窗权限"), "未授权时必须明确提示需要悬浮窗权限")
        assertFalse(ui.hideToggleVisible, "未授权时不显示隐藏开关")
    }

    @Test
    fun authorizedEntryWaitsForSharingThenAllowsOpening() {
        val notSharing = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = false,
            overlayAttached = false,
            annotationsHidden = false,
            enabled = true,
        )
        assertEquals(FloatingOverlayEntryStatus.WAITING_FOR_SHARING, notSharing.status)
        assertEquals("未开启", notSharing.statusLabel)
        assertEquals("开启悬浮批注层", notSharing.primaryLabel)
        assertFalse(notSharing.primaryEnabled, "未共享时不允许开启悬浮层")
        assertTrue(notSharing.hint.contains("开始共享"))

        val ready = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = false,
            annotationsHidden = false,
            enabled = true,
        )
        assertEquals(FloatingOverlayEntryStatus.READY_TO_SHOW, ready.status)
        assertEquals("开启悬浮批注层", ready.primaryLabel)
        assertTrue(ready.primaryEnabled)
        assertFalse(ready.hideToggleVisible, "未开启时不显示隐藏开关")

        val busy = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = false,
            annotationsHidden = false,
            enabled = false,
        )
        assertFalse(busy.primaryEnabled, "启动中/停止中（busy）应禁用开启按钮")
    }

    @Test
    fun attachedEntryIsActiveAndOffersHideToggleDisabledByDefault() {
        val ui = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = false,
            enabled = true,
        )
        assertEquals(FloatingOverlayEntryStatus.ACTIVE, ui.status)
        assertEquals("显示中", ui.statusLabel)
        assertEquals("关闭悬浮批注层", ui.primaryLabel)
        assertTrue(ui.primaryEnabled)
        assertTrue(ui.hideToggleVisible, "已开启时提供“隐藏悬浮层”兜底开关")
    }

    @Test
    fun hiddenEntryShowsHiddenStatusAndKeepsCloseAction() {
        val hidden = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = true,
            enabled = true,
        )
        assertEquals(FloatingOverlayEntryStatus.HIDDEN, hidden.status)
        assertEquals("已隐藏", hidden.statusLabel)
        assertEquals("关闭悬浮批注层", hidden.primaryLabel)
        assertTrue(hidden.primaryEnabled)
        assertTrue(hidden.hideToggleVisible)

        val busy = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = true,
            enabled = false,
        )
        assertFalse(busy.primaryEnabled, "停止中（busy）应禁用关闭按钮")
    }

    @Test
    fun activeHintUsesWatchCopyInsteadOfComplete() {
        // 组 3 文案同步：主按钮展开态 tooltip/无障碍描述为“观看”，入口提示不得再写“完成”
        val active = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = false,
            enabled = true,
        )
        assertEquals(FloatingOverlayEntryStatus.ACTIVE, active.status)
        assertTrue(active.hint.contains("（再点“观看”恢复触摸穿透）"), "显示中提示应改为“再点‘观看’”")
        assertFalse(active.hint.contains("再点“完成”"), "不得残留旧的“再点‘完成’”文案")
        assertTrue(active.hint.contains("点右下角工具栏“编辑”"), "进入编辑的入口文案保持不变")
    }

    @Test
    fun androidToolbarExpandsDownwardAndShiftsOnlyWhenBottomSpaceInsufficient() {
        // 空间充足：顶边（主按钮）固定，展开向下生长、折叠向上收回（顶边均不变）
        assertEquals(300, overlayToolbarYKeepingTop(anchorY = 300, panelHeight = 294, screenHeight = 1200))
        assertEquals(300, overlayToolbarYKeepingTop(anchorY = 300, panelHeight = 48, screenHeight = 1200))
        // 下方空间不足：上移到恰好放得下（1200 - 294 = 906），主按钮随面板一起上移
        assertEquals(906, overlayToolbarYKeepingTop(anchorY = 1000, panelHeight = 294, screenHeight = 1200))
        // 上移后的新顶边即当前位置：折叠时保持不动，不再跳回旧位置
        assertEquals(906, overlayToolbarYKeepingTop(anchorY = 906, panelHeight = 48, screenHeight = 1200))
        // 边界：顶部越界夹到 0；面板高于屏幕可用区时贴顶
        assertEquals(0, overlayToolbarYKeepingTop(anchorY = -20, panelHeight = 48, screenHeight = 1200))
        assertEquals(0, overlayToolbarYKeepingTop(anchorY = 500, panelHeight = 2000, screenHeight = 1200))
    }

    @Test
    fun overlayVisibilityTwoTogglesAreIndependentAndResetToVisible() {
        val initial = FloatingOverlayVisibility()
        assertTrue(initial.annotationsVisible, "默认批注层可见")
        assertTrue(initial.toolbarVisible, "默认工具栏显示")
        assertFalse(initial.annotationsHidden)
        assertFalse(initial.toolbarHidden)

        // 仅隐藏批注层：工具栏保持显示
        val annotationsOnly = initial.withAnnotationsHidden(true)
        assertFalse(annotationsOnly.annotationsVisible)
        assertTrue(annotationsOnly.toolbarVisible, "隐藏批注层不影响工具栏开关")
        assertEquals(annotationsOnly, annotationsOnly.withAnnotationsHidden(true), "重复设置幂等")
        assertEquals(initial, annotationsOnly.withAnnotationsHidden(false), "恢复批注层")

        // 仅隐藏工具栏：批注层保持可见
        val toolbarOnly = initial.withToolbarHidden(true)
        assertTrue(toolbarOnly.annotationsVisible, "隐藏工具栏不影响批注层开关")
        assertFalse(toolbarOnly.toolbarVisible)
        assertEquals(toolbarOnly, toolbarOnly.withToolbarHidden(true), "重复设置幂等")
        assertEquals(initial, toolbarOnly.withToolbarHidden(false), "恢复工具栏")

        // 两个开关独立组合，互不覆盖；reset 回到全显示（不持久化）
        val bothHidden = annotationsOnly.withToolbarHidden(true)
        assertTrue(bothHidden.annotationsHidden && bothHidden.toolbarHidden)
        assertEquals(toolbarOnly, bothHidden.withAnnotationsHidden(false), "恢复批注层不改变工具栏隐藏")
        assertEquals(annotationsOnly, bothHidden.withToolbarHidden(false), "恢复工具栏不改变批注层隐藏")
        assertEquals(FloatingOverlayVisibility(), bothHidden.reset())
    }

    @Test
    fun entryUiStatusDependsOnAnnotationsHiddenAndShowsBothTogglesWhenAttached() {
        val activeWithToolbarHidden = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = false,
            toolbarHidden = true,
            enabled = true,
        )
        // 仅隐藏工具栏：批注层仍在屏幕上显示 → 仍为“显示中”，两个开关都可见
        assertEquals(FloatingOverlayEntryStatus.ACTIVE, activeWithToolbarHidden.status)
        assertEquals("显示中", activeWithToolbarHidden.statusLabel)
        assertTrue(activeWithToolbarHidden.hideToggleVisible)
        assertTrue(activeWithToolbarHidden.hint.contains("悬浮工具栏当前已隐藏"))

        val annotationsHiddenToolbarVisible = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = true,
            toolbarHidden = false,
            enabled = true,
        )
        // 隐藏批注层：已隐藏，工具栏开关可见且独立
        assertEquals(FloatingOverlayEntryStatus.HIDDEN, annotationsHiddenToolbarVisible.status)
        assertEquals("已隐藏", annotationsHiddenToolbarVisible.statusLabel)
        assertTrue(annotationsHiddenToolbarVisible.hideToggleVisible)
        assertTrue(annotationsHiddenToolbarVisible.hint.contains("浏览器端同步隐藏且当前为只读观看"))
        assertFalse(annotationsHiddenToolbarVisible.hint.contains("悬浮工具栏也已隐藏"))

        val bothHidden = floatingOverlayEntryUi(
            permissionGranted = true,
            isSharing = true,
            overlayAttached = true,
            annotationsHidden = true,
            toolbarHidden = true,
            enabled = true,
        )
        assertEquals(FloatingOverlayEntryStatus.HIDDEN, bothHidden.status)
        assertTrue(bothHidden.hideToggleVisible, "两个开关同时隐藏时仍可从首页恢复")
        assertTrue(bothHidden.hint.contains("悬浮工具栏也已隐藏"))
    }

    @Test
    fun refreshPolicyThrottlesToThirtyFps() {
        assertEquals(30, FloatingOverlayRefresh.MAX_FPS)
        assertEquals(33L, FloatingOverlayRefresh.MIN_INTERVAL_MS)

        // 首帧（尚未重绘）立即绘制
        assertEquals(0L, FloatingOverlayRefresh.delayBeforeNextDrawMs(nowMs = 1_000L, lastDrawMs = 0L))
        // 间隔内：返回剩余等待时间
        assertEquals(23L, FloatingOverlayRefresh.delayBeforeNextDrawMs(nowMs = 1_010L, lastDrawMs = 1_000L))
        assertEquals(1L, FloatingOverlayRefresh.delayBeforeNextDrawMs(nowMs = 1_032L, lastDrawMs = 1_000L))
        // 达到或超过最小间隔：立即绘制
        assertEquals(0L, FloatingOverlayRefresh.delayBeforeNextDrawMs(nowMs = 1_033L, lastDrawMs = 1_000L))
        assertEquals(0L, FloatingOverlayRefresh.delayBeforeNextDrawMs(nowMs = 1_500L, lastDrawMs = 1_000L))
        // 时钟回退（理论异常）：最多等待一个完整间隔，不出现负值
        assertEquals(33L, FloatingOverlayRefresh.delayBeforeNextDrawMs(nowMs = 900L, lastDrawMs = 1_000L))
    }
}

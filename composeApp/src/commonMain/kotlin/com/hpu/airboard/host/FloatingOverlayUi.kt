package com.hpu.airboard.host

/**
 * Android 全屏悬浮批注层的入口状态与刷新节流（commonMain 纯逻辑，desktopTest 直接覆盖）。
 *
 * 平台实现：
 * - Android：`androidMain/.../overlay/AndroidFloatingOverlay.kt`（`TYPE_APPLICATION_OVERLAY` 透明全屏窗口，**不使用 `FLAG_SECURE`**）
 *   与 `host/PlatformFloatingOverlayEntry.android.kt`（首页入口卡片）；
 * - Desktop：入口为空实现，本批不提供 PC 透明置顶批注层。
 */

/**
 * 悬浮批注层支持的最低 Android API（Android 8.0，与 manifest minSdk 26 一致）。
 *
 * 背景：全屏 `FLAG_SECURE` 悬浮窗在 Android 9 与 Android 15 模拟器上均导致 MediaProjection
 * 采集整屏黑屏（`SurfaceFlinger: FB is protected`），因此采用方案 A：**放弃 `FLAG_SECURE`**，
 * 悬浮层标注会被采集进 `/frame.jpg`（浏览器端二次渲染）。版本分流（原“仅 API 29+ 启用”）已无必要：
 * Phase 3-2 子批次 0 恢复为 minSdk 全版本支持——API 26+ 启用悬浮层；API 25 及以下仅保留安全拒绝兜底
 * （minSdk 26 下实际不可达）。
 */
internal const val FLOATING_OVERLAY_MIN_API: Int = 26

/** 判断指定 Android API 级别是否支持悬浮批注层（Android 8.0+）。 */
internal fun isFloatingOverlaySupported(apiLevel: Int): Boolean = apiLevel >= FLOATING_OVERLAY_MIN_API

/**
 * 悬浮层窗口类型（与 Android 平台常量解耦，便于 desktopTest 校验）。
 *
 * 注意：Android 8.0（API 26）起新增 `TYPE_APPLICATION_OVERLAY`，且 targetSdk ≥ 26 的应用使用
 * `TYPE_PHONE` 会抛 `BadTokenException`；因此 API 26/27 也必须用 `TYPE_APPLICATION_OVERLAY`，
 * `TYPE_PHONE` 仅在 API < 26（minSdk 26 下不可达）作为历史兼容兜底保留。
 */
internal enum class FloatingOverlayWindowType {
    /** API 26+：`TYPE_APPLICATION_OVERLAY`。 */
    APPLICATION_OVERLAY,

    /** API < 26（不可达）：`TYPE_PHONE` 兼容兜底。 */
    PHONE,
}

/** 计算指定 API 级别的悬浮层窗口类型：API 26+ 一律 `TYPE_APPLICATION_OVERLAY`，仅 API < 26 回退 `TYPE_PHONE`。 */
internal fun floatingOverlayWindowType(apiLevel: Int): FloatingOverlayWindowType =
    if (apiLevel >= FLOATING_OVERLAY_MIN_API) {
        FloatingOverlayWindowType.APPLICATION_OVERLAY
    } else {
        FloatingOverlayWindowType.PHONE
    }

/**
 * 悬浮层窗口标志策略（与 Android 平台常量解耦，便于 desktopTest 校验“不再包含 FLAG_SECURE”）。
 *
 * 平台映射见 `AndroidFloatingOverlay.buildLayoutParams()`：
 * `notFocusable → FLAG_NOT_FOCUSABLE`、`notTouchable → FLAG_NOT_TOUCHABLE`、
 * `layoutInScreen → FLAG_LAYOUT_IN_SCREEN`、`layoutNoLimits → FLAG_LAYOUT_NO_LIMITS`、
 * `hardwareAccelerated → FLAG_HARDWARE_ACCELERATED`、`secure → FLAG_SECURE`。
 */
internal data class FloatingOverlayWindowFlags(
    val notFocusable: Boolean = true,
    val notTouchable: Boolean = true,
    val layoutInScreen: Boolean = true,
    val layoutNoLimits: Boolean = true,
    val hardwareAccelerated: Boolean = true,
    /** 始终为 false：方案 A 接受悬浮层标注被采集进 `/frame.jpg`，避免整屏黑屏。 */
    val secure: Boolean = false,
)

/**
 * 计算指定 API 级别的悬浮层窗口标志策略；`secure` 在所有版本均为 false（方案 A）。
 *
 * @param drawing 是否处于绘制模式（Phase 3-2 子批次 1）：观看模式保留 `notTouchable = true`
 *   （触摸穿透），绘制模式 `notTouchable = false`（拦截触摸），其余标志不变。
 */
@Suppress("UNUSED_PARAMETER")
internal fun floatingOverlayWindowFlags(
    apiLevel: Int,
    drawing: Boolean = false,
): FloatingOverlayWindowFlags =
    // apiLevel 保留参数：历史上 API 29+ 曾启用 FLAG_SECURE，现统一关闭；保留签名便于后续按版本调整。
    FloatingOverlayWindowFlags(notTouchable = !drawing, secure = false)

/** 低于最低支持版本（API < 26）时安全拒绝开启 / 显示请求的统一提示（不抛异常）。 */
internal const val FLOATING_OVERLAY_UNSUPPORTED_MESSAGE: String =
    "当前系统版本不支持悬浮批注层：悬浮批注层需要 Android 8.0 及以上系统"

/** 首页“悬浮批注层”入口状态。 */
enum class FloatingOverlayEntryStatus {
    /**
     * 当前系统版本不支持（API 25 及以下；minSdk 26 后实际不可达，保留兜底）：
     * 仅展示说明，不提供开启操作。
     */
    UNSUPPORTED,

    /** 未授予悬浮窗权限：仅提示 + 提供“去系统设置开启”，不自动跳转。 */
    NEED_PERMISSION,

    /** 已授权但尚未开始共享：入口按钮禁用并提示先开始共享。 */
    WAITING_FOR_SHARING,

    /** 已授权且共享中、悬浮层未开启：可点击“开启悬浮批注层”。 */
    READY_TO_SHOW,

    /** 悬浮层已开启且可见：可隐藏（隐藏开关兜底）或关闭。 */
    ACTIVE,

    /** 悬浮层已开启但被用户隐藏：可恢复显示或关闭。 */
    HIDDEN,
}

/** 入口卡片的文案与可交互状态（不依赖 Compose 运行时，便于单测）。 */
data class FloatingOverlayEntryUi(
    val status: FloatingOverlayEntryStatus,
    /** 右上角状态文字：未授权 / 未开启 / 显示中 / 已隐藏。 */
    val statusLabel: String,
    /** 卡片内的说明 / 引导文案。 */
    val hint: String,
    /** 主按钮文字。 */
    val primaryLabel: String,
    /** 主按钮是否可用（“去系统设置开启”始终可用；其余受 [floatingOverlayEntryUi] 的 enabled 控制）。 */
    val primaryEnabled: Boolean,
    /** 仅已开启（[FloatingOverlayEntryStatus.ACTIVE] / [FloatingOverlayEntryStatus.HIDDEN]）时显示“隐藏悬浮层”开关。 */
    val hideToggleVisible: Boolean = false,
)

/**
 * 计算首页悬浮批注层入口的展示状态。
 *
 * @param permissionGranted 是否已授予 `SYSTEM_ALERT_WINDOW`（`Settings.canDrawOverlays`）；
 * @param isSharing 当前是否处于共享中（本地服务运行）；
 * @param overlayAttached 悬浮层窗口是否已附加到 WindowManager；
 * @param overlayHidden 用户是否开启了“隐藏悬浮层”开关（默认 false）；
 * @param enabled 是否允许交互（启动中 / 停止中为 false，此时按钮禁用但文案不变）；
 * @param supported 当前系统版本是否支持悬浮批注层（Android 8.0+；false 时优先展示“不支持”状态）。
 */
internal fun floatingOverlayEntryUi(
    permissionGranted: Boolean,
    isSharing: Boolean,
    overlayAttached: Boolean,
    overlayHidden: Boolean,
    enabled: Boolean = true,
    supported: Boolean = true,
): FloatingOverlayEntryUi = when {
    !supported -> FloatingOverlayEntryUi(
        status = FloatingOverlayEntryStatus.UNSUPPORTED,
        statusLabel = "不支持",
        hint = "当前系统版本低于 Android 8.0，不支持悬浮批注层；共享、浏览器访问与标注回传不受影响。",
        primaryLabel = "仅支持 Android 8.0+",
        primaryEnabled = false,
        hideToggleVisible = false,
    )

    !permissionGranted -> FloatingOverlayEntryUi(
        status = FloatingOverlayEntryStatus.NEED_PERMISSION,
        statusLabel = "未授权",
        hint = "需要悬浮窗权限：点击下方按钮前往系统设置，手动允许“显示在其他应用上层”后返回即可。",
        primaryLabel = "去系统设置开启",
        primaryEnabled = true,
    )

    overlayAttached && overlayHidden -> FloatingOverlayEntryUi(
        status = FloatingOverlayEntryStatus.HIDDEN,
        statusLabel = "已隐藏",
        hint = "悬浮批注层已隐藏：屏幕上不显示标注，录屏画面也不含标注。",
        primaryLabel = "关闭悬浮批注层",
        primaryEnabled = enabled,
        hideToggleVisible = true,
    )

    overlayAttached -> FloatingOverlayEntryUi(
        status = FloatingOverlayEntryStatus.ACTIVE,
        statusLabel = "显示中",
        hint = "悬浮批注层已显示：浏览器标注实时叠加在当前屏幕上；点右下角工具栏“编辑”可直接在当前屏幕上绘制（再点“观看”恢复触摸穿透）；标注也会随屏幕被采入共享画面（浏览器端本地渲染与画面中的标注重合，属当前已知设计）。",
        primaryLabel = "关闭悬浮批注层",
        primaryEnabled = enabled,
        hideToggleVisible = true,
    )

    !isSharing -> FloatingOverlayEntryUi(
        status = FloatingOverlayEntryStatus.WAITING_FOR_SHARING,
        statusLabel = "未开启",
        hint = "开始共享后可开启全屏悬浮批注层，浏览器标注将实时叠加显示在当前屏幕上。",
        primaryLabel = "开启悬浮批注层",
        primaryEnabled = false,
    )

    else -> FloatingOverlayEntryUi(
        status = FloatingOverlayEntryStatus.READY_TO_SHOW,
        statusLabel = "未开启",
        hint = "开启后以全透明悬浮层显示浏览器回传的标注，可随时隐藏或关闭。",
        primaryLabel = "开启悬浮批注层",
        primaryEnabled = enabled,
    )
}

/**
 * 悬浮层重绘节流：标注变化时整层重绘，但限制到 [MAX_FPS] 帧/秒，
 * 与采集/编码线程解耦（绘制只在主线程按节流节奏 invalidate）。
 */
internal object FloatingOverlayRefresh {
    /** 悬浮层观看模式的最大重绘帧率。 */
    const val MAX_FPS: Int = 30

    /** 两次重绘的最小间隔（毫秒）：1000 / 30 向下取整为 33ms。 */
    const val MIN_INTERVAL_MS: Long = 1000L / MAX_FPS

    /**
     * 距离下一次允许重绘还需等待的毫秒数。
     *
     * @param nowMs 当前单调时钟（与 [lastDrawMs] 同一时基）；
     * @param lastDrawMs 上一次重绘时刻；`<= 0` 表示尚未重绘（首帧立即绘制）。
     */
    fun delayBeforeNextDrawMs(nowMs: Long, lastDrawMs: Long): Long {
        if (lastDrawMs <= 0L) return 0L
        val elapsed = (nowMs - lastDrawMs).coerceAtLeast(0L)
        return (MIN_INTERVAL_MS - elapsed).coerceAtLeast(0L)
    }
}

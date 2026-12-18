package com.hpu.airboard.host

import com.hpu.airboard.DesktopOs
import java.awt.Rectangle
import kotlin.math.roundToInt

/**
 * PC 桌面置顶批注层的入口状态与窗口策略（desktopMain 纯逻辑，desktopTest 直接覆盖）。
 *
 * 平台实现：`overlay/DesktopFloatingOverlay.kt`（AWT `JWindow` 全屏透明置顶窗口 + AWT 自绘工具栏）。
 *
 * 与 Android 悬浮层（[floatingOverlayEntryUi]）的差异：
 * - PC 没有 `SYSTEM_ALERT_WINDOW` 权限环节，不存在 `NEED_PERMISSION` 状态；
 * - 透明能力由 `GraphicsDevice.isWindowTranslucencySupported(PERPIXEL_TRANSLUCENT)` 检测，
 *   不支持时进入 [DesktopOverlayEntryStatus.UNSUPPORTED]（不创建窗口，不影响共享/浏览器批注）；
 * - 点击穿透依赖“分层窗口透明像素命中测试”（已在 Windows 实测），见 [desktopOverlayWindowSpec]。
 */

/** 首页“置顶批注层”入口状态（Desktop）。 */
enum class DesktopOverlayEntryStatus {
    /** 当前系统不支持透明置顶窗口（无合成器 / 无 per-pixel translucency / headless）：仅展示说明，无开启按钮。 */
    UNSUPPORTED,

    /** 尚未开始共享：入口按钮禁用并提示先开始共享。 */
    WAITING_FOR_SHARING,

    /** 共享中、置顶层未开启：可点击“开启置顶批注层”。 */
    READY_TO_SHOW,

    /** 置顶层已开启且可见：可隐藏（隐藏开关兜底）或关闭。 */
    ACTIVE,

    /** 置顶层已开启但被用户隐藏：可恢复显示或关闭。 */
    HIDDEN,
}

/** 入口卡片的文案与可交互状态（不依赖 Compose 运行时，便于单测）。 */
data class DesktopOverlayEntryUi(
    val status: DesktopOverlayEntryStatus,
    /** 右上角状态文字：不支持 / 未开启 / 显示中 / 已隐藏。 */
    val statusLabel: String,
    /** 卡片内的说明 / 引导文案。 */
    val hint: String,
    /** 主按钮文字。 */
    val primaryLabel: String,
    /** 主按钮是否可用。 */
    val primaryEnabled: Boolean,
    /** 仅已开启（[DesktopOverlayEntryStatus.ACTIVE] / [DesktopOverlayEntryStatus.HIDDEN]）时显示“隐藏置顶批注层”开关。 */
    val hideToggleVisible: Boolean = false,
)

/**
 * 计算 Desktop 置顶批注层入口的展示状态。
 *
 * @param supported 当前系统是否支持透明置顶窗口（不支持时优先展示“不支持”状态）；
 * @param isSharing 当前是否处于共享中（本地服务运行）；
 * @param overlayAttached 置顶层窗口是否已创建并附加；
 * @param overlayHidden 用户是否开启了“隐藏置顶批注层”开关（默认 false）；
 * @param enabled 是否允许交互（启动中 / 停止中为 false，按钮禁用但文案不变）。
 */
internal fun desktopOverlayEntryUi(
    supported: Boolean,
    isSharing: Boolean,
    overlayAttached: Boolean,
    overlayHidden: Boolean,
    enabled: Boolean = true,
    passThroughSupported: Boolean = true,
): DesktopOverlayEntryUi = when {
    !supported -> DesktopOverlayEntryUi(
        status = DesktopOverlayEntryStatus.UNSUPPORTED,
        statusLabel = "不支持",
        hint = "当前系统不支持透明置顶批注层（缺少窗口透明/合成器支持）；屏幕共享、浏览器访问与标注回传不受影响。",
        primaryLabel = "当前系统不支持",
        primaryEnabled = false,
        hideToggleVisible = false,
    )

    overlayAttached && overlayHidden -> DesktopOverlayEntryUi(
        status = DesktopOverlayEntryStatus.HIDDEN,
        statusLabel = "已隐藏",
        hint = "置顶批注层已隐藏：屏幕上不显示标注，采集画面也不含标注。",
        primaryLabel = "关闭置顶批注层",
        primaryEnabled = enabled,
        hideToggleVisible = true,
    )

    overlayAttached -> DesktopOverlayEntryUi(
        status = DesktopOverlayEntryStatus.ACTIVE,
        statusLabel = "显示中",
        hint = "置顶批注层已显示：浏览器与 Android 端标注实时叠加在当前屏幕上；点右下角工具栏“编辑”可直接在当前屏幕上绘制（再点“完成”恢复穿透）；标注也会随屏幕被采入共享画面（浏览器端本地渲染与画面中的标注重合，属当前已知设计）。",
        primaryLabel = "关闭置顶批注层",
        primaryEnabled = enabled,
        hideToggleVisible = true,
    )

    !isSharing -> DesktopOverlayEntryUi(
        status = DesktopOverlayEntryStatus.WAITING_FOR_SHARING,
        statusLabel = "未开启",
        hint = "开始共享后可开启桌面置顶批注层，浏览器与 Android 端标注将实时叠加显示在当前屏幕上。",
        primaryLabel = "开启置顶批注层",
        primaryEnabled = false,
    )

    else -> DesktopOverlayEntryUi(
        status = DesktopOverlayEntryStatus.READY_TO_SHOW,
        statusLabel = "未开启",
        hint = if (passThroughSupported) {
            "开启后以全透明置顶窗口显示回传标注；透明区域点击可穿透到下层应用（笔画像素与工具栏区域除外）。"
        } else {
            "开启后以全透明置顶窗口显示回传标注；当前系统不支持透明区域点击穿透，需要操作下层应用时请先隐藏置顶批注层。"
        },
        primaryLabel = "开启置顶批注层",
        primaryEnabled = enabled,
    )
}

/**
 * 置顶层窗口背景 alpha：
 * - 观看模式 `0`：分层窗口透明像素不参与命中测试 → 透明区域点击穿透（Windows 实测）；
 * - 绘制模式 `1`：视觉上仍为全透明（1/255），但整窗参与命中测试 → 可全屏绘制。
 */
internal fun desktopOverlayBackgroundAlpha(drawing: Boolean): Int = if (drawing) 1 else 0

/** 工具栏“编辑 / 完成”模式键切换：观看 ↔ 绘制（纯函数，置顶层与单测共用）。 */
internal fun desktopOverlayModeAfterToggle(mode: FloatingOverlayMode): FloatingOverlayMode =
    if (mode == FloatingOverlayMode.DRAWING) FloatingOverlayMode.VIEWING else FloatingOverlayMode.DRAWING

/** 工具栏模式键文案：绘制中显示“完成”，观看中显示“编辑”。 */
internal fun desktopOverlayModeLabel(mode: FloatingOverlayMode): String =
    if (mode == FloatingOverlayMode.DRAWING) "完成" else "编辑"

/** 置顶层工具栏按屏幕缩放因子放大后的逻辑尺寸。 */
internal data class DesktopOverlayToolbarSize(val width: Int, val height: Int)

/** 工具栏放大上限（裁决 Q10：scale 上限 1.5，超过时按 1.5 放大）。 */
internal const val DESKTOP_OVERLAY_TOOLBAR_MAX_SCALE: Float = 1.5f

/** 工具栏面板占屏幕面积上限（裁决 Q10：不超过约 30%）。 */
private const val DESKTOP_OVERLAY_TOOLBAR_MAX_SCREEN_AREA_FRACTION: Double = 0.30

/** 2.6 基准面板尺寸（未放大时的逻辑尺寸）。 */
private const val DESKTOP_OVERLAY_TOOLBAR_BASE_WIDTH: Int = 292
private const val DESKTOP_OVERLAY_TOOLBAR_BASE_HEIGHT: Int = 108

/**
 * 计算工具栏生效缩放因子（裁决 Q10 / P6）：
 * - 非有限值或 ≤ 0 时按 1.0 处理；
 * - 上限 1.5（2.0 等高缩放屏按 1.5 放大，避免按钮过大）；
 * - 提供屏幕尺寸时，若放大后面板面积超过屏幕面积约 30%，进一步收缩（不低于 1.0）。
 */
internal fun desktopOverlayToolbarScale(
    scaleFactor: Float,
    screenBounds: Rectangle? = null,
    baseWidth: Int = DESKTOP_OVERLAY_TOOLBAR_BASE_WIDTH,
    baseHeight: Int = DESKTOP_OVERLAY_TOOLBAR_BASE_HEIGHT,
): Float {
    val raw = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f
    var factor = raw.coerceAtMost(DESKTOP_OVERLAY_TOOLBAR_MAX_SCALE)
    if (screenBounds != null && screenBounds.width > 0 && screenBounds.height > 0) {
        val screenArea = screenBounds.width.toDouble() * screenBounds.height.toDouble()
        val baseArea = baseWidth.toDouble() * baseHeight.toDouble()
        if (baseArea > 0.0) {
            val areaLimit = kotlin.math.sqrt(
                DESKTOP_OVERLAY_TOOLBAR_MAX_SCREEN_AREA_FRACTION * screenArea / baseArea,
            ).toFloat()
            if (areaLimit.isFinite() && areaLimit > 0f && factor > areaLimit) {
                factor = maxOf(1f, areaLimit)
            }
        }
    }
    return factor
}

/**
 * 按屏幕缩放因子放大工具栏尺寸（保持 2.6 节基准比例），解决 4K / 高缩放屏上工具栏过小、难以点击的问题。
 *
 * @param scale 屏幕缩放因子（`GraphicsConfiguration.defaultTransform.scaleX`）；
 *              非有限值或 ≤ 0 时按 1.0 处理；上限 1.5（裁决 Q10）；结果不小于基准尺寸。
 */
internal fun desktopOverlayToolbarSize(
    baseWidth: Int,
    baseHeight: Int,
    scale: Float,
): DesktopOverlayToolbarSize {
    val factor = desktopOverlayToolbarScale(scale, null, baseWidth, baseHeight)
    return DesktopOverlayToolbarSize(
        width = (baseWidth * factor).roundToInt().coerceAtLeast(baseWidth),
        height = (baseHeight * factor).roundToInt().coerceAtLeast(baseHeight),
    )
}

/**
 * 透明区域点击穿透是否可用：Windows 的分层窗口按像素 alpha 命中（alpha=0 穿透），
 * 已在 Windows 10/11 + JDK 17/21 实测；macOS / Linux 的 AWT 窗口按窗口矩形命中，
 * 透明区域仍会拦截点击（需原生 `setIgnoresMouseEvents` / 输入区域 API，本批不引入依赖）。
 */
internal fun desktopOverlayTransparentPassThroughSupported(os: DesktopOs): Boolean =
    os == DesktopOs.WINDOWS

/**
 * 置顶层窗口边界：与采集目标屏完全一致（`DesktopSharingHost.selectedScreen.bounds`），
 * 保证归一化坐标与 `/frame.jpg` 的画面矩形 1:1 对齐；多屏时可能为负坐标。
 */
internal fun desktopOverlayBounds(screen: DesktopScreenInfo?): Rectangle? {
    val bounds = screen?.bounds ?: return null
    if (bounds.width <= 0 || bounds.height <= 0) return null
    return Rectangle(bounds)
}

/** 置顶层工具栏相对屏幕右下角的边距（逻辑像素）：右 12、下 72（避开任务栏/手势区）。 */
internal const val DESKTOP_OVERLAY_TOOLBAR_MARGIN_RIGHT: Int = 12
internal const val DESKTOP_OVERLAY_TOOLBAR_MARGIN_BOTTOM: Int = 72

/**
 * 计算工具栏窗口位置（屏幕逻辑坐标）；尺寸来自工具栏面板常量。
 *
 * P6：右 12 / 下 72 的边距随生效缩放因子同步放大（`right = 12 * scale`、`bottom = 72 * scale`），
 * 且缩放因子同样受 Q10 上限 1.5 与占屏面积约束（与面板尺寸使用同一函数）。
 */
internal fun desktopOverlayToolbarLocation(
    screen: Rectangle,
    toolbarWidth: Int,
    toolbarHeight: Int,
    scaleFactor: Float = 1f,
): java.awt.Point {
    val factor = desktopOverlayToolbarScale(scaleFactor, screen)
    val marginRight = (DESKTOP_OVERLAY_TOOLBAR_MARGIN_RIGHT * factor).roundToInt()
    val marginBottom = (DESKTOP_OVERLAY_TOOLBAR_MARGIN_BOTTOM * factor).roundToInt()
    return java.awt.Point(
        screen.x + screen.width - toolbarWidth - marginRight,
        screen.y + screen.height - toolbarHeight - marginBottom,
    )
}

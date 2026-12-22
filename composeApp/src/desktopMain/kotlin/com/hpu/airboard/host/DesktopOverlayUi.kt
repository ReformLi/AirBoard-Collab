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
    /** 仅已开启（[DesktopOverlayEntryStatus.ACTIVE] / [DesktopOverlayEntryStatus.HIDDEN]）时同时显示两个独立开关（隐藏批注层 / 隐藏工具栏）。 */
    val hideToggleVisible: Boolean = false,
)

/**
 * 计算 Desktop 置顶批注层入口的展示状态。
 *
 * 组 18：原单个“隐藏置顶批注层”开关拆为两个独立开关（与 Android 组 2 语义一致）：
 * - [annotationsHidden]：隐藏批注层（与工具栏“隐藏批注层”按钮共用，同步服务端并广播浏览器；决定状态是否为“已隐藏”）；
 * - [toolbarHidden]：隐藏工具栏（纯本地，不影响状态文字，批注层仍显示）。
 *
 * @param supported 当前系统是否支持透明置顶窗口（不支持时优先展示“不支持”状态）；
 * @param isSharing 当前是否处于共享中（本地服务运行）；
 * @param overlayAttached 置顶层窗口是否已创建并附加；
 * @param annotationsHidden 用户是否开启了“隐藏批注层”开关（默认 false；应与服务端 `annotationsHidden` 一致）；
 * @param toolbarHidden 用户是否开启了“隐藏工具栏”开关（默认 false；纯本地状态）；
 * @param enabled 是否允许交互（启动中 / 停止中为 false，按钮禁用但文案不变）。
 */
internal fun desktopOverlayEntryUi(
    supported: Boolean,
    isSharing: Boolean,
    overlayAttached: Boolean,
    annotationsHidden: Boolean,
    toolbarHidden: Boolean = false,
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

    overlayAttached && annotationsHidden -> DesktopOverlayEntryUi(
        status = DesktopOverlayEntryStatus.HIDDEN,
        statusLabel = "已隐藏",
        hint = if (toolbarHidden) {
            "置顶批注层已隐藏：屏幕上不显示标注，浏览器端同步隐藏且当前为只读观看；悬浮工具栏也已隐藏，可从本卡片重新显示或关闭。"
        } else {
            "置顶批注层已隐藏：屏幕上不显示标注，浏览器端同步隐藏且当前为只读观看；标注数据仍保留，重新打开“隐藏批注层”即可恢复。"
        },
        primaryLabel = "关闭置顶批注层",
        primaryEnabled = enabled,
        hideToggleVisible = true,
    )

    overlayAttached -> DesktopOverlayEntryUi(
        status = DesktopOverlayEntryStatus.ACTIVE,
        statusLabel = "显示中",
        hint = if (toolbarHidden) {
            "置顶批注层已显示：浏览器与 Android 端标注实时叠加在当前屏幕上；悬浮工具栏当前已隐藏（可打开“隐藏工具栏”开关恢复）；标注也会随屏幕被采入共享画面（浏览器端本地渲染与画面中的标注重合，属当前已知设计）。"
        } else {
            "置顶批注层已显示：浏览器与 Android 端标注实时叠加在当前屏幕上；点右下角工具栏“编辑”可直接在当前屏幕上绘制（再点“观看”恢复穿透）；标注也会随屏幕被采入共享画面（浏览器端本地渲染与画面中的标注重合，属当前已知设计）。"
        },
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

/** 工具栏主按钮模式切换：观看 ↔ 绘制（纯函数，置顶层与单测共用）。 */
internal fun desktopOverlayModeAfterToggle(mode: FloatingOverlayMode): FloatingOverlayMode =
    if (mode == FloatingOverlayMode.DRAWING) FloatingOverlayMode.VIEWING else FloatingOverlayMode.DRAWING

/** 工具栏主按钮 tooltip 文案：绘制中（展开态）显示“观看”，观看中（折叠态）显示“编辑”。 */
internal fun desktopOverlayModeLabel(mode: FloatingOverlayMode): String =
    if (mode == FloatingOverlayMode.DRAWING) "观看" else "编辑"

/** 清空图层二次确认文案（与 Android 设置弹框 / 浏览器端 5.1 基线一致）。 */
internal const val DESKTOP_OVERLAY_CLEAR_CONFIRM_MESSAGE: String = "清空所有标注？此操作不可撤销"

/** 工具栏面板整体不透明度（组 4 本批固定 90%，后续设置入口由 hover 二级子框提供）。 */
internal const val DESKTOP_OVERLAY_TOOLBAR_PANEL_ALPHA: Float = 0.90f

/** 工具栏拖动判定阈值（逻辑像素，随缩放因子放大；与 Android 8dp 约定一致）。 */
internal const val DESKTOP_OVERLAY_TOOLBAR_DRAG_THRESHOLD: Float = 8f

/** 工具栏位置持久化千分比刻度（0..1000）。 */
internal const val DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE: Int = 1000

/** 置顶层工具栏按屏幕缩放因子放大后的逻辑尺寸。 */
internal data class DesktopOverlayToolbarSize(val width: Int, val height: Int)

/** 工具栏放大上限（裁决 Q10：scale 上限 1.5，超过时按 1.5 放大）。 */
internal const val DESKTOP_OVERLAY_TOOLBAR_MAX_SCALE: Float = 1.5f

/** 工具栏面板占屏幕面积上限（裁决 Q10：不超过约 30%）。 */
private const val DESKTOP_OVERLAY_TOOLBAR_MAX_SCREEN_AREA_FRACTION: Double = 0.30

/** 竖排工具栏展开态基准面板尺寸（未放大时的逻辑尺寸，组 7 与 Android 2.6 一致）：宽 54 = 内边距 10 + 按钮 44，高 335 = 按钮 8×38 + 间距 7×3 + 内边距 10（组 18 PC 新增“隐藏批注层”按钮）。 */
private const val DESKTOP_OVERLAY_TOOLBAR_BASE_WIDTH: Int = 54
private const val DESKTOP_OVERLAY_TOOLBAR_BASE_HEIGHT: Int = 335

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

/**
 * 工具栏移动量是否超过拖动阈值（纯函数）：dx / dy 为局部坐标像素差，阈值为已按缩放因子换算的像素值。
 * 严格大于阈值才进入拖动（与 Android 手势"移动 > 8dp"一致）；阈值非法时任意非零位移都算移动。
 */
internal fun desktopOverlayToolbarExceedsDragThreshold(dx: Int, dy: Int, thresholdPx: Float): Boolean {
    if (!thresholdPx.isFinite() || thresholdPx <= 0f) return dx != 0 || dy != 0
    return dx.toDouble() * dx.toDouble() + dy.toDouble() * dy.toDouble() > thresholdPx.toDouble() * thresholdPx.toDouble()
}

/**
 * 工具栏窗口位置约束（纯函数）：完全限制在屏幕可用区内（拖动到屏幕外时贴边）。
 * 屏幕坐标可能为负（副屏在主屏左侧），约束按 screen.x / screen.y 偏移计算。
 */
internal fun desktopOverlayToolbarClamp(
    x: Int,
    y: Int,
    screen: Rectangle,
    toolbarWidth: Int,
    toolbarHeight: Int,
): java.awt.Point {
    val maxX = screen.x + (screen.width - toolbarWidth).coerceAtLeast(0)
    val maxY = screen.y + (screen.height - toolbarHeight).coerceAtLeast(0)
    return java.awt.Point(
        x.coerceIn(screen.x, maxX),
        y.coerceIn(screen.y, maxY),
    )
}

/**
 * 折叠 / 展开导致尺寸变化时的窗口边界（纯函数，组 7 与 Android 2.6 对齐）：以面板**顶边**（主按钮所在边）
 * 与左缘为锚点——展开向下生长、折叠向上收回，主按钮位置不动；仅当展开后下方空间不足时整体上移到
 * 恰好放得下（`y = 屏底 − 新高度`），此后以新顶边为准（再次折叠不跳回旧位置）。结果始终约束在屏幕可用区内。
 */
internal fun desktopOverlayToolbarResizeBounds(
    current: Rectangle,
    newWidth: Int,
    newHeight: Int,
    screen: Rectangle,
): Rectangle {
    val width = newWidth.coerceAtLeast(1)
    val height = newHeight.coerceAtLeast(1)
    val clamped = desktopOverlayToolbarClamp(current.x, current.y, screen, width, height)
    return Rectangle(clamped.x, clamped.y, width, height)
}

/**
 * 工具栏锚点（左边缘 x + 顶边 y）在屏幕内的千分比（0..1000，纯函数），用于跨会话位置持久化。
 *
 * 锚点取顶边（主按钮所在边）：折叠 / 展开保持顶边不变（展开向下生长、折叠向上收回），
 * 与 Android 2.6 的主按钮锚点一致，因此无论会话结束时处于折叠态还是展开态，恢复出的面板顶边位置都一致；
 * x 按（屏幕宽 - 工具栏宽）归一化（竖排工具栏折叠 / 展开宽度相同）。
 */
internal fun desktopOverlayToolbarAnchorRatio(
    screen: Rectangle,
    x: Int,
    topY: Int,
    toolbarWidth: Int,
): Pair<Int, Int> {
    val spanX = (screen.width - toolbarWidth).coerceAtLeast(1)
    val height = screen.height.coerceAtLeast(1)
    val rx = ((x - screen.x).toDouble() / spanX * DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE)
        .roundToInt()
        .coerceIn(0, DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE)
    val rt = ((topY - screen.y).toDouble() / height * DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE)
        .roundToInt()
        .coerceIn(0, DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE)
    return rx to rt
}

/**
 * 千分比锚点（左边缘 x + 顶边 y）→ 工具栏窗口边界（纯函数）：按当前屏幕（尺寸 / 原点可能变化）
 * 与工具栏当前尺寸换算，保持顶边并约束在屏幕可用区内。非法千分比夹取到 0..1000。
 */
internal fun desktopOverlayToolbarBoundsFromAnchorRatio(
    screen: Rectangle,
    toolbarWidth: Int,
    toolbarHeight: Int,
    xPermille: Int,
    topPermille: Int,
): Rectangle {
    val width = toolbarWidth.coerceAtLeast(1)
    val height = toolbarHeight.coerceAtLeast(1)
    val spanX = (screen.width - width).coerceAtLeast(0)
    val rx = xPermille.coerceIn(0, DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE)
    val rt = topPermille.coerceIn(0, DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE)
    val x = screen.x + (spanX.toDouble() * rx / DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE).roundToInt()
    val top = screen.y + (screen.height.toDouble() * rt / DESKTOP_OVERLAY_TOOLBAR_POSITION_SCALE).roundToInt()
    val clamped = desktopOverlayToolbarClamp(x, top, screen, width, height)
    return Rectangle(clamped.x, clamped.y, width, height)
}

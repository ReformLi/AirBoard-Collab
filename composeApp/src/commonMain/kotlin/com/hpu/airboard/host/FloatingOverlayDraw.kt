package com.hpu.airboard.host

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Tool
import kotlin.math.hypot

/**
 * Android 悬浮批注层的绘制模式与工具栏状态（commonMain 纯逻辑，desktopTest 直接覆盖）。
 *
 * 设计要点（Phase 3-2 子批次 1）：
 * - 默认 [FloatingOverlayMode.VIEWING]（触摸穿透）；只有用户显式点击工具栏“编辑”才进入
 *   [FloatingOverlayMode.DRAWING]（拦截触摸），点击“完成”恢复观看模式（用户主动原则，不自动切换）；
 * - 工具与线宽档位与浏览器完全一致：`pen / rect / arrow / eraser` 与 `lineWidth ∈ {2, 4, 8}`；
 * - 坐标统一使用归一化 `[0, 1]`（相对整个悬浮层/显示区），与协议 [Point] 一致。
 */
internal enum class FloatingOverlayMode {
    /** 观看模式：窗口带 `FLAG_NOT_TOUCHABLE`，触摸穿透到下层应用，仅工具栏可点击。 */
    VIEWING,

    /** 绘制模式：移除 `FLAG_NOT_TOUCHABLE`，悬浮层拦截触摸并提交本地笔画。 */
    DRAWING,
}

/** 悬浮层绘制状态（模式 / 当前工具 / 当前线宽 / 是否可撤销）。 */
internal data class FloatingOverlayDrawState(
    val mode: FloatingOverlayMode = FloatingOverlayMode.VIEWING,
    val tool: Tool = Tool.PEN,
    val lineWidth: Int = DEFAULT_LINE_WIDTH,
    /** 是否存在自己（对应 clientId）的已完成笔画；无时撤销按钮禁用（规范 2.6 / 3.4 / Q7）。 */
    val canUndo: Boolean = false,
) {
    /** 当前是否处于绘制模式。 */
    val isDrawing: Boolean get() = mode == FloatingOverlayMode.DRAWING

    /** 切换观看 / 绘制模式（由工具栏“编辑 / 完成”按钮触发）。 */
    fun toggleMode(): FloatingOverlayDrawState =
        copy(mode = if (isDrawing) FloatingOverlayMode.VIEWING else FloatingOverlayMode.DRAWING)

    /** 进入绘制模式（幂等）。 */
    fun enterDrawing(): FloatingOverlayDrawState = copy(mode = FloatingOverlayMode.DRAWING)

    /** 退出绘制模式，回到观看模式（幂等；保留当前工具与线宽）。 */
    fun exitDrawing(): FloatingOverlayDrawState = copy(mode = FloatingOverlayMode.VIEWING)

    /** 选择工具。 */
    fun selectTool(newTool: Tool): FloatingOverlayDrawState = copy(tool = newTool)

    /** 选择线宽；非法档位（不是 2 / 4 / 8）忽略并保持原状态。 */
    fun selectLineWidth(newWidth: Int): FloatingOverlayDrawState =
        if (AppConfig.isValidLineWidth(newWidth)) copy(lineWidth = newWidth) else this

    /** 更新撤销按钮可用性（由本地 StrokeSnapshot 派生，不影响模式/工具/线宽）。 */
    fun withUndoAvailable(canUndo: Boolean): FloatingOverlayDrawState = copy(canUndo = canUndo)

    companion object {
        /** 默认线宽档位，与浏览器初始值一致。 */
        const val DEFAULT_LINE_WIDTH: Int = 4
    }
}

/**
 * 撤销按钮可用性判定（规范 2.6 / 2.7 / 裁决 Q7）：
 * 是否存在归属 [clientId]（Android 为 `android-overlay`，PC 为 `desktop-overlay`）的已完成笔画；
 * 数据来自本地 [StrokeSnapshot]。
 */
internal fun StrokeSnapshot.hasFinishedStrokeFrom(clientId: String): Boolean =
    strokes.any { it.clientId == clientId && it.finished }

/**
 * 视图坐标 → 归一化坐标：`x / width, y / height`，裁剪到 `[0, 1]`。
 *
 * 视图宽高非法或坐标非有限数值时返回 null（忽略该点，不提交非法笔画）。
 */
internal fun normalizeOverlayPoint(x: Float, y: Float, width: Float, height: Float): Point? {
    if (!x.isFinite() || !y.isFinite() || width <= 0f || height <= 0f) return null
    return Point(
        x = (x / width).coerceIn(0f, 1f),
        y = (y / height).coerceIn(0f, 1f),
    )
}

/**
 * 是否应向服务端追加该采样点：与浏览器 `CONFIG.minPointDistance` 一致的归一化最小距离
 * ([AppConfig.MIN_POINT_DISTANCE] = 0.0015)，避免触摸高频事件产生过密点。
 */
internal fun shouldAppendOverlayPoint(
    lastSent: Point?,
    next: Point,
    minDistance: Float = AppConfig.MIN_POINT_DISTANCE,
): Boolean {
    if (lastSent == null) return true
    return hypot(next.x - lastSent.x, next.y - lastSent.y) >= minDistance
}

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
 * - 默认 [FloatingOverlayMode.VIEWING]（触摸穿透）；只有用户显式点击工具栏主按钮（铅笔图标“编辑”）才进入
 *   [FloatingOverlayMode.DRAWING]（拦截触摸），展开后主按钮为眼睛图标“观看”，点击恢复观看模式（用户主动原则，不自动切换）；
 * - 工具与线宽档位与浏览器完全一致：`pen / rect / arrow / eraser` 与 `lineWidth ∈ {2, 4, 8}`；
 * - 坐标统一使用归一化 `[0, 1]`（相对整个悬浮层/显示区），与协议 [Point] 一致。
 */
internal enum class FloatingOverlayMode {
    /** 观看模式：窗口带 `FLAG_NOT_TOUCHABLE`，触摸穿透到下层应用，仅工具栏可点击。 */
    VIEWING,

    /** 绘制模式：移除 `FLAG_NOT_TOUCHABLE`，悬浮层拦截触摸并提交本地笔画。 */
    DRAWING,
}

/**
 * 悬浮层绘制状态（工具 / 线宽 / 是否可撤销 / 面板是否展开）。
 *
 * 形态重构（组 2-C）：悬浮框默认折叠（只显示主按钮铅笔图标）；点击主按钮切换为展开（眼睛图标）并同步进入编辑模式——
 * 展开 ⇔ [FloatingOverlayMode.DRAWING]（拦截触摸可绘制），折叠 ⇔ [FloatingOverlayMode.VIEWING]（触摸穿透）。
 * [mode] 由 [panelExpanded] 单向派生，避免两套状态漂移。
 */
internal data class FloatingOverlayDrawState(
    val tool: Tool = Tool.PEN,
    val lineWidth: Int = DEFAULT_LINE_WIDTH,
    /** 是否存在自己（对应 clientId）的已完成笔画；无时撤销按钮禁用（规范 2.6 / 3.4 / Q7）。 */
    val canUndo: Boolean = false,
    /** 悬浮框是否展开（默认折叠，只显示主按钮）；与编辑模式同步。 */
    val panelExpanded: Boolean = false,
) {
    /** 观看 / 绘制模式由面板展开状态派生（展开 ⇔ 绘制）。 */
    val mode: FloatingOverlayMode
        get() = if (panelExpanded) FloatingOverlayMode.DRAWING else FloatingOverlayMode.VIEWING

    /** 当前是否处于绘制模式（= 面板已展开）。 */
    val isDrawing: Boolean get() = panelExpanded

    /** 当前悬浮框是否处于折叠态（主按钮 + 铅笔图标）。 */
    val isCollapsed: Boolean get() = !panelExpanded

    /** 主按钮切换：折叠 ↔ 展开，同时同步 非编辑 ↔ 编辑（幂等）。 */
    fun togglePanel(): FloatingOverlayDrawState = if (panelExpanded) collapse() else expand()

    /** 展开面板并进入编辑模式（幂等）。 */
    fun expand(): FloatingOverlayDrawState = if (panelExpanded) this else copy(panelExpanded = true)

    /** 折叠面板并退出编辑模式（幂等）。 */
    fun collapse(): FloatingOverlayDrawState = if (!panelExpanded) this else copy(panelExpanded = false)

    /** 切换观看 / 绘制模式（兼容旧调用名；等价于 [togglePanel]，同步面板展开）。 */
    fun toggleMode(): FloatingOverlayDrawState = togglePanel()

    /** 进入绘制模式并展开面板（幂等）。 */
    fun enterDrawing(): FloatingOverlayDrawState = expand()

    /** 退出绘制模式并折叠面板（幂等；保留当前工具与线宽）。 */
    fun exitDrawing(): FloatingOverlayDrawState = collapse()

    /** 选择工具（单选；点击已选中项返回原状态实例，不触发变化）。 */
    fun selectTool(newTool: Tool): FloatingOverlayDrawState =
        if (newTool == tool) this else copy(tool = newTool)

    /** 选择线宽；非法档位（不是 2 / 4 / 8）或重复选择忽略并保持原状态。 */
    fun selectLineWidth(newWidth: Int): FloatingOverlayDrawState =
        if (AppConfig.isValidLineWidth(newWidth) && newWidth != lineWidth) copy(lineWidth = newWidth) else this

    /** 更新撤销按钮可用性（由本地 StrokeSnapshot 派生，不影响模式/工具/线宽/展开状态）。 */
    fun withUndoAvailable(canUndo: Boolean): FloatingOverlayDrawState =
        if (canUndo == this.canUndo) this else copy(canUndo = canUndo)

    companion object {
        /** 默认线宽档位，与浏览器初始值一致。 */
        const val DEFAULT_LINE_WIDTH: Int = 4
    }
}

/** 悬浮框吸附边缘（左 / 右；横竖屏均吸附左右边缘）。 */
internal enum class OverlayDockEdge { LEFT, RIGHT }

/**
 * 计算松手后吸附的边缘：以面板中心与屏幕水平中点比较，取最近边缘。
 * 屏幕宽度非法时回退左边缘。
 */
internal fun nearestOverlayDockEdge(panelX: Float, panelWidth: Float, screenWidth: Float): OverlayDockEdge {
    if (screenWidth <= 0f) return OverlayDockEdge.LEFT
    return if (panelX + panelWidth / 2f <= screenWidth / 2f) OverlayDockEdge.LEFT else OverlayDockEdge.RIGHT
}

/**
 * 吸附后（或重排时）的面板左上角 x 坐标（像素）：左右边缘各留 [marginPx] 边距，
 * 小屏下自动约束到屏幕可用区内（不小于 0、不超出右边界）。
 */
internal fun overlayDockX(
    edge: OverlayDockEdge,
    screenWidth: Int,
    panelWidth: Int,
    marginPx: Int,
): Int {
    val maxX = (screenWidth - panelWidth).coerceAtLeast(0)
    val margin = marginPx.coerceIn(0, maxX)
    return when (edge) {
        OverlayDockEdge.LEFT -> margin
        OverlayDockEdge.RIGHT -> (maxX - margin).coerceAtLeast(0)
    }
}

/**
 * 拖动时的位置约束（像素）：面板完全限制在屏幕可用区内（拖到屏幕外时贴边）。
 */
internal fun clampOverlayPanelPosition(
    x: Int,
    y: Int,
    screenWidth: Int,
    screenHeight: Int,
    panelWidth: Int,
    panelHeight: Int,
): Pair<Int, Int> {
    val clampedX = x.coerceIn(0, (screenWidth - panelWidth).coerceAtLeast(0))
    val clampedY = y.coerceIn(0, (screenHeight - panelHeight).coerceAtLeast(0))
    return clampedX to clampedY
}

/**
 * Android 悬浮工具栏（组 6）以主按钮（面板顶边）为锚点的纵向定位（像素）：
 * - 折叠 / 展开都从 [anchorY] 开始布置——展开向下生长、折叠向上收回，主按钮位置保持不动；
 * - 仅当展开后下方空间不足（`anchorY + panelHeight > screenHeight`）时，把面板上移到恰好放得下
 *   （`y = screenHeight - panelHeight`）；调用方后续以新位置作为 [anchorY]，折叠时顶边同样不动；
 * - `anchorY < 0` 或屏幕高度非法时夹到 0，面板高于屏幕时贴顶（`y = 0`）。
 */
internal fun overlayToolbarYKeepingTop(anchorY: Int, panelHeight: Int, screenHeight: Int): Int {
    val maxY = (screenHeight - panelHeight.coerceAtLeast(0)).coerceAtLeast(0)
    return anchorY.coerceIn(0, maxY)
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

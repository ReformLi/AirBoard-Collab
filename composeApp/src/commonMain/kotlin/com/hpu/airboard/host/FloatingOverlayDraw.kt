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
 * 悬浮层绘制状态（工具 / 线宽 / 是否可撤销 / 面板是否展开 / 批注层是否隐藏）。
 *
 * 形态重构（组 2-C）：悬浮框默认折叠（只显示主按钮铅笔图标）；点击主按钮切换为展开（三横线图标）并同步进入编辑模式——
 * 展开 ⇔ [FloatingOverlayMode.DRAWING]（拦截触摸可绘制），折叠 ⇔ [FloatingOverlayMode.VIEWING]（触摸穿透）。
 * 组 18：批注层隐藏时（[annotationsHidden] = true）悬浮层 GONE 且不可编辑，但主按钮仍可折叠 / 展开面板
 * （展开仅展示置灰工具栏，保持非编辑）；[mode] / [isDrawing] 由 [panelExpanded] 与 [annotationsHidden] 派生，
 * 避免两套状态漂移。
 */
internal data class FloatingOverlayDrawState(
    val tool: Tool = Tool.PEN,
    val lineWidth: Int = DEFAULT_LINE_WIDTH,
    /** 是否存在自己（对应 clientId）的已完成笔画；无时撤销按钮禁用（规范 2.6 / 3.4 / Q7）。 */
    val canUndo: Boolean = false,
    /** 悬浮框是否展开（默认折叠，只显示主按钮）；批注层可见时与编辑模式同步，隐藏时可独立展开/折叠。 */
    val panelExpanded: Boolean = false,
    /** 批注层是否被发起端隐藏（与工具栏“隐藏批注层”按钮 / 首页开关共用服务端状态）；隐藏时只展示不编辑。 */
    val annotationsHidden: Boolean = false,
    /** 悬浮工具栏是否被隐藏（首页开关 / 通知栏，纯本地）；隐藏时保留面板展开状态但退出编辑（不拦截触摸）。 */
    val toolbarHidden: Boolean = false,
) {
    /** 观看 / 绘制模式：仅“面板展开且批注层可见且工具栏显示”为绘制，其余一律观看（触摸穿透）。 */
    val mode: FloatingOverlayMode
        get() = if (isDrawing) FloatingOverlayMode.DRAWING else FloatingOverlayMode.VIEWING

    /** 当前是否处于编辑 / 绘制模式（= 面板已展开且批注层未隐藏且工具栏未隐藏）。 */
    val isDrawing: Boolean get() = panelExpanded && !annotationsHidden && !toolbarHidden

    /** 当前悬浮框是否处于折叠态（主按钮 + 铅笔图标）。 */
    val isCollapsed: Boolean get() = !panelExpanded

    /** 主按钮切换：折叠 ↔ 展开；批注层可见时同步 非编辑 ↔ 编辑，隐藏时只切换展开/折叠、保持非编辑（幂等）。 */
    fun togglePanel(): FloatingOverlayDrawState = if (panelExpanded) collapse() else expand()

    /** 展开面板（批注层可见时进入编辑；隐藏时仅展开置灰面板、保持非编辑；幂等）。 */
    fun expand(): FloatingOverlayDrawState = if (panelExpanded) this else copy(panelExpanded = true)

    /** 折叠面板并退出编辑模式（幂等；保留隐藏状态与工具 / 线宽）。 */
    fun collapse(): FloatingOverlayDrawState = if (!panelExpanded) this else copy(panelExpanded = false)

    /** 切换批注层隐藏状态（保留面板展开、工具、线宽；隐藏时自动退出编辑，恢复时若仍展开则回到编辑；幂等）。 */
    fun withAnnotationsHidden(hidden: Boolean): FloatingOverlayDrawState =
        if (hidden == annotationsHidden) this else copy(annotationsHidden = hidden)

    /** 切换工具栏隐藏状态（保留面板展开、工具、线宽；隐藏时自动退出编辑，恢复时若仍展开则回到编辑；幂等）。 */
    fun withToolbarHidden(hidden: Boolean): FloatingOverlayDrawState =
        if (hidden == toolbarHidden) this else copy(toolbarHidden = hidden)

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

/**
 * 工具栏各控件可用性（组 18）：批注层隐藏时仅主按钮 + 隐藏批注层按钮可用，
 * 工具 / 撤销 / 设置 / 清空全部置灰不可点；可见时撤销可用性跟随 [FloatingOverlayDrawState.canUndo]。
 *
 * Android 的“清空”位于设置弹框内（[settingsEnabled] 一并置灰）；PC 工具栏末尾有独立“清空”按钮，使用 [clearEnabled]。
 */
internal data class OverlayToolbarAvailability(
    val mainEnabled: Boolean = true,
    val annotationsToggleEnabled: Boolean = true,
    val toolsEnabled: Boolean = true,
    val undoEnabled: Boolean = true,
    val settingsEnabled: Boolean = true,
    val clearEnabled: Boolean = true,
)

/** 计算工具栏控件可用性（纯函数，供 [OverlayToolbarView] / PC DesktopOverlayToolbarView 置灰渲染与 desktopTest 断言）。 */
internal fun overlayToolbarAvailability(state: FloatingOverlayDrawState): OverlayToolbarAvailability =
    if (state.annotationsHidden) {
        OverlayToolbarAvailability(
            mainEnabled = true,
            annotationsToggleEnabled = true,
            toolsEnabled = false,
            undoEnabled = false,
            settingsEnabled = false,
            clearEnabled = false,
        )
    } else {
        OverlayToolbarAvailability(undoEnabled = state.canUndo)
    }

/** 横屏 / 矮可用高度触发工具栏紧凑尺寸的阈值（dp，与浏览器端 `max-height: 480px` 对应）。 */
internal const val OVERLAY_TOOLBAR_COMPACT_HEIGHT_THRESHOLD_DP: Int = 480

/**
 * 悬浮工具栏尺寸规格（组 18 横屏适配）：
 * - 竖屏（可用高度 ≥ 480dp）：保持组 6 紧凑尺寸——按钮 44×38dp、内边距 5dp、间距 3dp；
 * - 横屏 / 可用高度不足（< 480dp）：按钮高度 38→36dp（宽度保持 44dp 触摸目标）、内边距 6dp、间距 2dp
 *   （与浏览器端 `@media (max-height: 480px)` 的 padding 6 / gap 2 / height 36 一致）。
 */
internal data class OverlayToolbarMetrics(
    val buttonWidthDp: Int,
    val buttonHeightDp: Int,
    val paddingDp: Int,
    val gapDp: Int,
    val compact: Boolean,
)

/** 按屏幕可用高度（dp）选择工具栏尺寸规格（纯函数，判断依据是可用高度而非 orientation 本身）。 */
internal fun overlayToolbarMetrics(availableHeightDp: Int): OverlayToolbarMetrics =
    if (availableHeightDp < OVERLAY_TOOLBAR_COMPACT_HEIGHT_THRESHOLD_DP) {
        OverlayToolbarMetrics(
            buttonWidthDp = 44,
            buttonHeightDp = 36,
            paddingDp = 6,
            gapDp = 2,
            compact = true,
        )
    } else {
        OverlayToolbarMetrics(
            buttonWidthDp = 44,
            buttonHeightDp = 38,
            paddingDp = 5,
            gapDp = 3,
            compact = false,
        )
    }

/**
 * 滚动兜底：工具栏窗口可视高度 = min(自然内容高度, 可用高度)（像素，非法值安全夹取）。
 * 自然高度超出可用高度时窗口固定为可用高度，面板内容内部垂直滚动。
 */
internal fun overlayToolbarViewportHeight(naturalHeightPx: Int, availableHeightPx: Int): Int {
    if (naturalHeightPx <= 0) return 0
    return naturalHeightPx.coerceAtMost(availableHeightPx.coerceAtLeast(1))
}

/** 滚动兜底：面板内容可滚动最大偏移（像素），内容未超出可视高度时为 0（不滚动）。 */
internal fun overlayToolbarMaxScroll(contentHeightPx: Int, viewportHeightPx: Int): Int =
    (contentHeightPx - viewportHeightPx).coerceAtLeast(0)

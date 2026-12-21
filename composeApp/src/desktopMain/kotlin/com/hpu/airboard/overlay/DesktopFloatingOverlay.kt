package com.hpu.airboard.overlay

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.AirBoardController
import com.hpu.airboard.host.DESKTOP_OVERLAY_CLEAR_CONFIRM_MESSAGE
import com.hpu.airboard.host.DESKTOP_OVERLAY_HOVER_CLOSE_DELAY_MS
import com.hpu.airboard.host.DESKTOP_OVERLAY_HOVER_OPEN_DELAY_MS
import com.hpu.airboard.host.DESKTOP_OVERLAY_SUBPANEL_GAP
import com.hpu.airboard.host.DesktopOverlayHoverState
import com.hpu.airboard.host.DesktopScreenInfo
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.host.FloatingOverlayMode
import com.hpu.airboard.host.FloatingOverlayRefresh
import com.hpu.airboard.host.desktopOverlayBounds
import com.hpu.airboard.host.desktopOverlayHoverShouldShow
import com.hpu.airboard.host.desktopOverlayHoverToolForAction
import com.hpu.airboard.host.desktopOverlayHoverTransferZoneContains
import com.hpu.airboard.host.desktopOverlayHoverTriggerButtonBounds
import com.hpu.airboard.host.desktopOverlaySubPanelBounds
import com.hpu.airboard.host.desktopOverlaySubPanelSize
import com.hpu.airboard.host.desktopOverlayToolbarAnchorRatio
import com.hpu.airboard.host.desktopOverlayToolbarBoundsFromAnchorRatio
import com.hpu.airboard.host.desktopOverlayToolbarClamp
import com.hpu.airboard.host.desktopOverlayToolbarLocation
import com.hpu.airboard.host.desktopOverlayToolbarResizeBounds
import com.hpu.airboard.host.desktopOverlayToolbarScale
import com.hpu.airboard.host.desktopOverlayToolbarSize
import com.hpu.airboard.host.hasFinishedStrokeFrom
import com.hpu.airboard.platform.currentEpochMs
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Tool
import com.hpu.airboard.server.ServerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.awt.Color
import java.awt.EventQueue
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.event.KeyEvent
import javax.swing.JWindow
import javax.swing.Timer
import kotlin.math.roundToInt

/** PC 桌面置顶批注层状态（首页入口卡片展示与交互 + 工具栏状态）。 */
internal data class DesktopFloatingOverlayState(
    /** 当前系统是否支持透明置顶窗口（headless / 无 per-pixel translucency 时为 false）。 */
    val supported: Boolean = true,
    /** 置顶层窗口是否已创建并附加（与共享状态联动，停止共享自动移除）。 */
    val attached: Boolean = false,
    /** 用户是否开启“隐藏置顶批注层”（默认 false，隐藏不销毁窗口与订阅）。 */
    val hidden: Boolean = false,
    /**
     * 工具栏 / 绘制状态：复用 commonMain [FloatingOverlayDrawState]（与 Android 同一套状态机，
     * `panelExpanded` 为单一真源，派生 `mode / isDrawing / isCollapsed`；工具单选、撤销可用性）。
     */
    val draw: FloatingOverlayDrawState = FloatingOverlayDrawState(),
    /** 工具按钮 hover 二级子框状态 + 当前画笔颜色 / 线宽（桌面端由 java.util.prefs 持久化）。 */
    val hover: DesktopOverlayHoverState = DesktopOverlayHoverState(),
    /** 最近一次操作失败/被拒绝的提示（显示在入口卡片，成功操作后清除）。 */
    val message: String? = null,
) {
    val mode: FloatingOverlayMode get() = draw.mode
    val tool: Tool get() = draw.tool
    /** 当前新笔画颜色（来自持久化的画笔设置，不再是固定默认红）。 */
    val color: String get() = hover.color
    /** 当前新笔画线宽（来自持久化的画笔设置，不再是固定 4；与 [draw.lineWidth] 同步）。 */
    val lineWidth: Int get() = hover.lineWidth
    /** 当前悬停的工具按钮（null = 无）。 */
    val hoverTool: Tool? get() = hover.hoverTool
    /** 二级子框是否显示。 */
    val subPanelVisible: Boolean get() = hover.subPanelVisible
    /** 是否存在自己（clientId=desktop-overlay）的已完成笔画；无时撤销按钮禁用（规范 2.7 / Q7）。 */
    val canUndo: Boolean get() = draw.canUndo
    /** 悬浮框是否展开（默认折叠，只显示主按钮）；展开 ⇔ 编辑 / 绘制模式。 */
    val panelExpanded: Boolean get() = draw.panelExpanded
    val isDrawing: Boolean get() = draw.isDrawing
}

/**
 * PC 桌面透明置顶批注层控制器（进程级单例，AWT 实现）。
 *
 * 设计要点（Phase 3-3；组 4 重构工具栏）：
 * - 窗口：`JWindow` 全屏覆盖**当前采集屏幕**（`DesktopSharingHost.selectedScreen.bounds`），
 *   `alwaysOnTop` + `focusableWindowState = false` + per-pixel 透明背景；不使用 Compose 透明窗口，
 *   因为 Compose 1.7.3 在 Windows 会把背景设为 alpha=1 以阻止透明像素点击穿透；
 * - 观看模式（折叠态）：背景 alpha=0（分层窗口透明像素不参与命中测试 → 透明区域点击穿透；Windows 实测）；
 *   绘制模式（展开态）：背景 alpha=1（视觉仍全透明，但整窗命中 → 可全屏绘制）；
 * - 工具栏（组 4）：竖排形态（主按钮 → 画笔 → 矩形 → 箭头 → 橡皮 → 撤销 → 清空），默认折叠只显示主按钮；
 *   状态复用 commonMain [FloatingOverlayDrawState]；主按钮同步切换折叠/展开与编辑/非编辑；
 *   组 7 与 Android 2.6 对齐：紧凑尺寸（54 / 48 / 294）、以主按钮（面板顶边）为锚点向下展开 / 向上折叠
 *   （下方空间不足时上移到恰好放得下，此后以新顶边为准），仅主按钮按住直接拖动（移动超过 8 逻辑像素、
 *   无需长按、不吸附），松手停当前位置并持久化（java.util.prefs）；
 *   清空按钮点击后弹出轻量 AWT 二次确认弹框（遮罩 + 卡片），确认才调用 `submitLocalClear`；
 *   hover 二级子框（画笔 / 矩形 / 箭头 6 色 + 2/4/8 线宽，橡皮仅线宽）提供颜色 / 线宽设置，
 *   与位置共用 `java.util.prefs` 持久化，面板 alpha 固定 90%；
 * - 渲染：订阅 `AirBoardController.strokes`，按 [FloatingOverlayRefresh] 30fps 节流整层重绘；
 * - 本地提交：固定 `clientId = AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID`，走
 *   `AirBoardController.submitLocalDraw*`（与浏览器 / Android 悬浮层同一 StrokeStore + 广播语义）；
 * - 用户主动原则：只有用户点击“开启置顶批注层”才创建窗口，不自动弹出；
 * - 生命周期：订阅共享状态，停止共享 / 系统结束采集时自动移除；进程退出由系统回收。
 */
internal object DesktopFloatingOverlay {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(DesktopFloatingOverlayState())
    val state: StateFlow<DesktopFloatingOverlayState> = _state.asStateFlow()

    private var overlayWindow: JWindow? = null
    private var overlayView: DesktopOverlayView? = null
    private var toolbarWindow: JWindow? = null
    private var toolbarView: DesktopOverlayToolbarView? = null
    /** hover 二级子框（独立不可聚焦 JWindow，与工具栏并排不重叠；同一时刻最多一个）。 */
    private var subPanelWindow: JWindow? = null
    private var subPanelView: DesktopOverlayHoverSubPanel? = null
    private var hoverOpenTimer: Timer? = null
    private var hoverCloseTimer: Timer? = null
    /** 触发当前 hover 子框的工具按钮（屏幕坐标矩形；用于判定指针是否处于“按钮 ↔ 子框”转移通道）。 */
    private var subPanelTriggerBounds: Rectangle? = null
    private var controller: AirBoardController? = null

    /** 工具栏当前生效的缩放因子（attach 时按 Q10 计算并缓存，用于尺寸 / 拖动阈值 / 弹框缩放）。 */
    private var toolbarScale: Float = 1f

    /** 当前共享屏幕边界（工具栏拖动约束、位置持久化、确认弹框覆盖范围）。 */
    private var overlayScreenBounds: Rectangle? = null

    /** 清空二次确认弹框（同一时刻最多一个；隐藏 / 关闭置顶层时静默销毁）。 */
    private var confirmDialog: DesktopOverlayConfirmDialog? = null
    private var confirmingClear: Boolean = false

    private var strokesJob: Job? = null
    private var lifecycleJob: Job? = null
    private var lastRevision: Long = -1L
    private var lastDrawMs: Long = 0L

    /** 全局 Esc 监听（仅置顶层可见且处于绘制模式时注册；见规范 4.1 / 裁决 Q9）。 */
    private var escapeDispatcher: KeyEventDispatcher? = null

    /** 置顶层显示失败时的固定文案（规范 5.1 / 5.2：不暴露异常类名/堆栈）。 */
    private const val OVERLAY_SHOW_FAILED_MESSAGE: String =
        "无法显示置顶批注层：当前系统窗口透明支持异常，请检查显示设置后重试"

    /** 工具栏交互回调：点击动作 + 拖动（不吸附，松手停在当前位置）。 */
    private val toolbarListener = object : DesktopOverlayToolbarListener {
        override fun onAction(action: DesktopToolbarAction) = handleToolbarAction(action)

        override fun onHoverToolChanged(tool: Tool?) = handleHoverToolChanged(tool)

        override fun onDragStart() = hideSubPanel()

        override fun onDragMove(deltaX: Int, deltaY: Int) = moveToolbarBy(deltaX, deltaY)

        override fun onDragEnd() = saveToolbarPosition()
    }

    // ------------------------------------------------------------------------
    // 入口卡片调用的公开操作
    // ------------------------------------------------------------------------

    /** 检测当前系统是否支持透明置顶窗口（入口卡片首次组合时调用；不创建可见窗口）。 */
    fun refreshSupport() {
        val supported = detectSupport()
        if (_state.value.supported != supported) {
            _state.update { it.copy(supported = supported) }
        }
        if (!supported && _state.value.attached) {
            runOnEdtAndWait { detachWindows() }
        }
    }

    /**
     * 开启置顶批注层（用户主动触发）。
     *
     * @param screen 当前采集屏幕（`DesktopSharingHost.selectedScreen`）；为 null 或尺寸非法时返回 false。
     * @return 窗口是否成功显示。
     */
    fun show(controller: AirBoardController, screen: DesktopScreenInfo?): Boolean {
        if (EventQueue.isDispatchThread()) return showOnEdt(controller, screen)
        var result = false
        try {
            EventQueue.invokeAndWait { result = showOnEdt(controller, screen) }
        } catch (t: Throwable) {
            // P2：固定文案，不暴露异常 message / 类名
            reportMessage(OVERLAY_SHOW_FAILED_MESSAGE)
            result = false
        }
        return result
    }

    /** 关闭置顶批注层（销毁窗口、取消订阅，保留标注状态）。 */
    fun hide() {
        runOnEdtAndWait { detachWindows() }
    }

    /** 隐藏开关：隐藏时窗口不可见（不销毁窗口与订阅），恢复后立即显示当前标注。 */
    fun setHidden(hidden: Boolean) {
        runOnEdtAndWait {
            if (!_state.value.attached) return@runOnEdtAndWait
            _state.update { it.copy(hidden = hidden) }
            applyState()
        }
    }

    /** 观看 ↔ 绘制模式切换（等价工具栏主按钮：折叠 ↔ 展开，同步编辑 / 非编辑）。 */
    fun setDrawingMode(drawing: Boolean) {
        runOnEdtAndWait {
            if (!_state.value.attached) return@runOnEdtAndWait
            _state.update {
                it.copy(draw = if (drawing) it.draw.expand() else it.draw.collapse())
            }
            applyState()
        }
    }

    /** 关闭入口卡片上的错误提示。 */
    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    // ------------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------------

    private fun showOnEdt(controller: AirBoardController, screen: DesktopScreenInfo?): Boolean {
        val current = _state.value
        if (!current.supported) {
            reportMessage("当前系统不支持透明置顶批注层")
            return false
        }
        if (current.attached) return true
        if (controller.ui.value.serverState !is ServerState.Running) {
            reportMessage("请先开始共享再开启置顶批注层")
            return false
        }
        val bounds = desktopOverlayBounds(screen)
        if (bounds == null) {
            reportMessage("无法获取当前共享屏幕，无法开启置顶批注层")
            return false
        }
        return try {
            attach(controller, bounds)
            true
        } catch (t: Throwable) {
            detachWindows()
            // P2：固定文案（发生了什么 + 下一步），不暴露异常类名/堆栈
            reportMessage(OVERLAY_SHOW_FAILED_MESSAGE)
            false
        }
    }

    private fun attach(controller: AirBoardController, bounds: Rectangle) {
        this.controller = controller
        lastRevision = -1L
        lastDrawMs = 0L
        overlayScreenBounds = Rectangle(bounds)

        val storedSettings = DesktopOverlaySettingsStore.load()
        val initialHover = DesktopOverlayHoverState(
            color = storedSettings.first,
            lineWidth = storedSettings.second,
        )
        val view = DesktopOverlayView()
        view.strokeListener = object : DesktopOverlayStrokeListener {
            override fun onStrokeStart(tool: Tool, lineWidth: Int, point: Point) {
                // PC 端本地笔画颜色 / 线宽取自持久化的 hover 子框设置；
                // DesktopOverlayView 按 BoardStrokeRenderer 规划产物的 colorArgb 着色
                controller.submitLocalDrawStart(
                    AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
                    tool,
                    lineWidth,
                    point,
                    _state.value.color,
                )
            }

            override fun onStrokeMove(point: Point) {
                controller.submitLocalDrawMove(point)
            }

            override fun onStrokeEnd(point: Point) {
                controller.submitLocalDrawEnd(point)
            }
        }
        view.inputListener = object : DesktopOverlayInputListener {
            override fun onOverlayPointerMoved(screenX: Int, screenY: Int) = handleOverlayPointerMoved(screenX, screenY)

            override fun onBeforeStrokeStart() = hideSubPanelForStrokeStart()
        }

        val window = JWindow()
        window.background = Color(0, 0, 0, 0)
        window.isAlwaysOnTop = true
        window.focusableWindowState = false
        window.bounds = bounds
        window.contentPane = view

        // Q10 / P6：生效缩放因子不超过 1.5 且面板占屏面积 ≤ 约 30%，边距与尺寸随同一因子放大
        val scale = desktopOverlayToolbarScale(screenScaleFactor(bounds), bounds)
        toolbarScale = scale
        // 默认折叠（只显示主按钮），状态机与 Android 共用 FloatingOverlayDrawState；线宽取持久化设置
        val initialDraw = FloatingOverlayDrawState().selectLineWidth(initialHover.lineWidth)
        val toolbar = DesktopOverlayToolbarView(scale, toolbarListener).apply {
            render(initialDraw)
        }
        val baseSize = DesktopOverlayToolbarView.preferredPanelSize(initialDraw.panelExpanded)
        val size = desktopOverlayToolbarSize(baseSize.width, baseSize.height, scale)
        val storedPosition = DesktopOverlayToolbarPositionStore.load()
        val toolbarBounds = if (storedPosition != null) {
            desktopOverlayToolbarBoundsFromAnchorRatio(
                screen = bounds,
                toolbarWidth = size.width,
                toolbarHeight = size.height,
                xPermille = storedPosition.first,
                topPermille = storedPosition.second,
            )
        } else {
            val location = desktopOverlayToolbarLocation(bounds, size.width, size.height, scale)
            Rectangle(location.x, location.y, size.width, size.height)
        }
        val toolbarWin = JWindow()
        toolbarWin.background = Color(0, 0, 0, 0)
        toolbarWin.isAlwaysOnTop = true
        toolbarWin.focusableWindowState = false
        toolbarWin.bounds = toolbarBounds
        toolbarWin.contentPane = toolbar

        // hover 二级子框（独立不可聚焦 JWindow，初始隐藏；与工具栏并排不重叠）
        val subPanelListener = object : DesktopOverlayHoverSubPanelListener {
            override fun onSelectColor(color: String) = selectStrokeColor(color)
            override fun onSelectLineWidth(lineWidth: Int) = selectStrokeLineWidth(lineWidth)
            override fun onPointerEnter() = cancelHoverClose()
            override fun onPointerExit() = handleSubPanelPointerExit()
        }
        val subPanel = DesktopOverlayHoverSubPanel(scale, subPanelListener)
        val subWin = JWindow().apply {
            background = Color(0, 0, 0, 0)
            isAlwaysOnTop = true
            focusableWindowState = false
            contentPane = subPanel
            isVisible = false
        }

        window.isVisible = true
        toolbarWin.isVisible = true
        toolbarWin.toFront()

        overlayWindow = window
        overlayView = view
        toolbarWindow = toolbarWin
        toolbarView = toolbar
        subPanelWindow = subWin
        subPanelView = subPanel

        _state.update {
            it.copy(
                attached = true,
                hidden = false,
                message = null,
                draw = initialDraw,
                hover = initialHover,
            )
        }
        applyState()
        startSubscriptions(controller)
    }

    private fun startSubscriptions(controller: AirBoardController) {
        strokesJob?.cancel()
        lifecycleJob?.cancel()
        strokesJob = scope.launch {
            controller.strokes.collect { snapshot -> renderSnapshot(controller, snapshot) }
        }
        lifecycleJob = scope.launch {
            controller.ui.collect { ui ->
                val serverState = ui.serverState
                if (_state.value.attached &&
                    serverState !is ServerState.Running &&
                    serverState !is ServerState.Starting
                ) {
                    // 停止共享（首页 / 托盘 / 系统结束采集）：自动移除置顶层，与 Android 悬浮层一致
                    detachWindows()
                }
            }
        }
    }

    private suspend fun renderSnapshot(controller: AirBoardController, snapshot: StrokeSnapshot) {
        if (snapshot.revision == lastRevision) return
        val waitMs = FloatingOverlayRefresh.delayBeforeNextDrawMs(currentEpochMs(), lastDrawMs)
        if (waitMs > 0L) delay(waitMs)
        val latest = controller.strokes.value
        val view = overlayView ?: return
        view.updateSnapshot(latest)
        lastRevision = latest.revision
        lastDrawMs = currentEpochMs()
        // P1 / Q7：撤销可用性随快照实时刷新（clientId=desktop-overlay 且 finished 的笔画）
        val canUndo = latest.hasFinishedStrokeFrom(AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID)
        val current = _state.value
        if (current.draw.canUndo != canUndo) {
            val updatedDraw = current.draw.withUndoAvailable(canUndo)
            _state.update { it.copy(draw = updatedDraw) }
            toolbarView?.render(updatedDraw)
        }
    }

    private fun handleToolbarAction(action: DesktopToolbarAction) {
        // 主按钮 / 撤销 / 清空不触发 hover 子框；点击这些按钮时若子框打开则隐藏
        if (desktopOverlayHoverToolForAction(action) == null) hideSubPanel()
        when (action) {
            DesktopToolbarAction.TOGGLE_PANEL -> togglePanel()
            DesktopToolbarAction.TOOL_PEN -> selectTool(Tool.PEN)
            DesktopToolbarAction.TOOL_RECT -> selectTool(Tool.RECT)
            DesktopToolbarAction.TOOL_ARROW -> selectTool(Tool.ARROW)
            DesktopToolbarAction.TOOL_ERASER -> selectTool(Tool.ERASER)
            DesktopToolbarAction.UNDO -> {
                // 无可撤销笔画时本地拦截，不发送 undo（规范 2.7 / 3.4）
                if (_state.value.draw.canUndo) {
                    controller?.submitLocalUndo(AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID)
                }
            }

            DesktopToolbarAction.CLEAR -> requestClearConfirmation()
        }
    }

    /** 主按钮：折叠 ↔ 展开，同时同步 非编辑 ↔ 编辑（状态机复用 [FloatingOverlayDrawState.togglePanel]）。 */
    private fun togglePanel() {
        if (!_state.value.attached) return
        _state.update { it.copy(draw = it.draw.togglePanel()) }
        applyState()
    }

    private fun selectTool(tool: Tool) {
        if (!_state.value.attached) return
        _state.update { it.copy(draw = it.draw.selectTool(tool)) }
        applyState()
    }

    // ------------------------------------------------------------------------
    // hover 二级子框：280ms 延迟打开 / 延迟关闭 + 动态选侧 + 设置持久化
    // ------------------------------------------------------------------------

    /** 工具栏悬停工具变化（仅画笔/矩形/箭头/橡皮有值）；非工具按钮或离开传 null。 */
    private fun handleHoverToolChanged(tool: Tool?) {
        val current = _state.value
        if (!current.attached || current.hidden || !current.draw.panelExpanded) return
        stopHoverTimers()
        if (tool != null && desktopOverlayHoverShouldShow(tool, expanded = true, dragging = false)) {
            val sameToolVisible = current.subPanelVisible && current.hoverTool == tool
            _state.update {
                it.copy(
                    hover = it.hover.copy(
                        hoverTool = tool,
                        subPanelTool = tool,
                        subPanelHovered = false,
                    ),
                )
            }
            when {
                sameToolVisible -> Unit // 同一工具且子框已显示：保持打开
                current.subPanelVisible -> showSubPanelNow() // 从另一工具切换：直接刷新内容与位置，不闪烁
                else -> {
                    hoverOpenTimer = Timer(DESKTOP_OVERLAY_HOVER_OPEN_DELAY_MS) { showSubPanelNow() }.apply {
                        isRepeats = false
                        start()
                    }
                }
            }
        } else {
            _state.update { it.copy(hover = it.hover.copy(hoverTool = null)) }
            if (current.subPanelVisible && !current.hover.subPanelHovered) scheduleHideSubPanel()
        }
    }

    /** 指针进入子框：取消关闭定时器，避免鼠标穿越工具栏与子框间空白区时子框消失。 */
    private fun cancelHoverClose() {
        hoverCloseTimer?.stop()
        hoverCloseTimer = null
        _state.update { it.copy(hover = it.hover.copy(subPanelHovered = true)) }
    }

    /** 指针离开子框：若已不在工具按钮上，延迟关闭。 */
    private fun handleSubPanelPointerExit() {
        _state.update { it.copy(hover = it.hover.copy(subPanelHovered = false)) }
        val current = _state.value
        if (current.hoverTool == null && current.subPanelVisible) scheduleHideSubPanel()
    }

    /**
     * 指针在置顶画布上移动 / 进入时的处理：
     * - 仍在“触发按钮 ↔ 子框”转移通道内：取消关闭定时器，子框保持打开（允许慢速或斜线穿越空白区）；
     * - 移到通道外的画布：立即收起子框（配置确认；之后按下/拖动才开始作画）。
     */
    private fun handleOverlayPointerMoved(screenX: Int, screenY: Int) {
        val current = _state.value
        if (!current.attached || current.hidden || !current.hover.subPanelVisible) return
        val trigger = subPanelTriggerBounds ?: return
        val sub = subPanelWindow?.bounds ?: return
        if (desktopOverlayHoverTransferZoneContains(screenX, screenY, trigger, sub)) {
            hoverCloseTimer?.stop()
            hoverCloseTimer = null
        } else {
            hideSubPanel()
        }
    }

    /** 开始新笔画前强制收起子框：先让子框消失，再开始作画（由 [DesktopOverlayView] 在 mousePressed 中调用）。 */
    private fun hideSubPanelForStrokeStart() {
        if (_state.value.hover.subPanelVisible) hideSubPanel()
    }

    /** 启动延迟关闭（留 280ms 供鼠标在按钮与子框间移动；到期若指针仍在通道/子框内则保留）。 */
    private fun scheduleHideSubPanel() {
        hoverOpenTimer?.stop()
        hoverOpenTimer = null
        hoverCloseTimer?.stop()
        hoverCloseTimer = Timer(DESKTOP_OVERLAY_HOVER_CLOSE_DELAY_MS) { hideSubPanelIfPointerLeft() }.apply {
            isRepeats = false
            start()
        }
    }

    /** 延迟结束时的兜底判断：指针若仍处于按钮↔子框通道或子框内（事件丢失/慢速移动）则暂不关闭。 */
    private fun hideSubPanelIfPointerLeft() {
        val current = _state.value
        if (!current.attached || current.hidden || !current.hover.subPanelVisible) return
        val trigger = subPanelTriggerBounds
        val sub = subPanelWindow?.bounds
        val pointer = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
        if (trigger != null && sub != null && pointer != null &&
            desktopOverlayHoverTransferZoneContains(pointer.x, pointer.y, trigger, sub)
        ) {
            return
        }
        hideSubPanel()
    }

    /** 按当前工具栏位置与触发按钮矩形定位并显示子框。 */
    private fun showSubPanelNow() {
        stopHoverTimers()
        val current = _state.value
        val toolbar = toolbarView ?: return
        val toolbarWin = toolbarWindow ?: return
        val subPanel = subPanelView ?: return
        val subWin = subPanelWindow ?: return
        val screen = overlayScreenBounds ?: return
        val hoverTool = current.hover.subPanelTool ?: current.hoverTool ?: return
        if (!current.attached || current.hidden || !current.draw.panelExpanded) return
        val action = when (hoverTool) {
            Tool.PEN -> DesktopToolbarAction.TOOL_PEN
            Tool.RECT -> DesktopToolbarAction.TOOL_RECT
            Tool.ARROW -> DesktopToolbarAction.TOOL_ARROW
            Tool.ERASER -> DesktopToolbarAction.TOOL_ERASER
            else -> return
        }
        val logicalRect = toolbar.buttonRectFor(action) ?: return
        val s = toolbar.scaleFactor
        val buttonRect = Rectangle(
            (logicalRect.x * s).roundToInt(),
            (logicalRect.y * s).roundToInt(),
            (logicalRect.width * s).roundToInt(),
            (logicalRect.height * s).roundToInt(),
        )
        val showColorRow = hoverTool != Tool.ERASER
        subPanel.render(showColorRow, current.color, current.lineWidth)
        val size = desktopOverlaySubPanelSize(showColorRow, s)
        subPanelTriggerBounds = desktopOverlayHoverTriggerButtonBounds(toolbarWin.bounds, buttonRect)
        subWin.bounds = desktopOverlaySubPanelBounds(
            toolbarBounds = toolbarWin.bounds,
            buttonRect = buttonRect,
            screenBounds = screen,
            subPanelWidth = size.width,
            subPanelHeight = size.height,
            gap = (DESKTOP_OVERLAY_SUBPANEL_GAP * s).roundToInt(),
        )
        subWin.isVisible = true
        subWin.toFront()
        toolbar.isSubPanelVisible = true
        toolbar.cancelTooltip()
        _state.update { it.copy(hover = it.hover.copy(subPanelVisible = true)) }
    }

    /** 立即隐藏子框（折叠 / 拖动 / 离开转移通道并移入画布 / 点击非工具按钮 / 隐藏或关闭置顶层）。 */
    private fun hideSubPanel() {
        stopHoverTimers()
        subPanelTriggerBounds = null
        subPanelWindow?.isVisible = false
        toolbarView?.isSubPanelVisible = false
        _state.update {
            it.copy(
                hover = it.hover.copy(
                    hoverTool = null,
                    subPanelTool = null,
                    subPanelHovered = false,
                    subPanelVisible = false,
                ),
            )
        }
    }

    private fun stopHoverTimers() {
        hoverOpenTimer?.stop()
        hoverOpenTimer = null
        hoverCloseTimer?.stop()
        hoverCloseTimer = null
    }

    /** 选择画笔颜色：立即生效于新笔画，子框保持打开并持久化。 */
    private fun selectStrokeColor(raw: String) {
        val current = _state.value
        val updated = current.hover.withColor(raw)
        if (updated == current.hover) return
        _state.update { it.copy(hover = updated) }
        DesktopOverlaySettingsStore.save(updated.color, updated.lineWidth)
        subPanelView?.render(updated.showColorRow, updated.color, updated.lineWidth)
    }

    /** 选择线宽：同步 [FloatingOverlayDrawState] 与本地笔画宽度，子框保持打开并持久化。 */
    private fun selectStrokeLineWidth(width: Int) {
        val current = _state.value
        val updated = current.hover.withLineWidth(width)
        if (updated == current.hover) return
        _state.update { it.copy(hover = updated, draw = current.draw.selectLineWidth(width)) }
        DesktopOverlaySettingsStore.save(updated.color, updated.lineWidth)
        applyState()
        subPanelView?.render(updated.showColorRow, updated.color, updated.lineWidth)
    }

    /** 清空按钮：先弹轻量二次确认弹框，确认后才执行 [performClear]；取消则返回原界面。 */
    private fun requestClearConfirmation() {
        if (confirmingClear) return
        val screen = overlayScreenBounds ?: return
        val current = _state.value
        if (!current.attached || current.hidden) return
        confirmingClear = true
        val dialog = DesktopOverlayConfirmDialog(
            screen = screen,
            scaleFactor = toolbarScale,
            message = DESKTOP_OVERLAY_CLEAR_CONFIRM_MESSAGE,
        ) { confirmed ->
            // 弹框已自行 dispose：只清理引用并按结果执行
            confirmDialog = null
            confirmingClear = false
            if (confirmed) performClear()
        }
        confirmDialog = dialog
        runCatching { dialog.showDialog() }.onFailure {
            confirmDialog = null
            confirmingClear = false
        }
    }

    /** 确认清空：先收尾进行中笔画，再提交本地清空（与原有清空语义一致，广播 clear_ack）。 */
    private fun performClear() {
        overlayView?.finishActiveGesture()
        controller?.submitLocalClear(AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID)
    }

    private fun dismissConfirmDialog() {
        val dialog = confirmDialog
        confirmDialog = null
        confirmingClear = false
        if (dialog != null) {
            runCatching { dialog.dismissSilently() }
        }
    }

    /** 工具栏拖动（不吸附）：按增量移动窗口并约束在当前屏幕可用区内。 */
    private fun moveToolbarBy(deltaX: Int, deltaY: Int) {
        val window = toolbarWindow ?: return
        val screen = overlayScreenBounds ?: return
        val bounds = window.bounds ?: return
        val target = desktopOverlayToolbarClamp(
            x = bounds.x + deltaX,
            y = bounds.y + deltaY,
            screen = screen,
            toolbarWidth = bounds.width,
            toolbarHeight = bounds.height,
        )
        if (target.x != bounds.x || target.y != bounds.y) {
            hideSubPanel() // 拖动工具栏时隐藏 hover 子框
            window.bounds = Rectangle(target.x, target.y, bounds.width, bounds.height)
        }
    }

    /** 持久化工具栏当前位置（左边缘 x + 顶边 y 的千分比，按当前屏幕换算）；失败忽略。 */
    private fun saveToolbarPosition() {
        val window = toolbarWindow ?: return
        val screen = overlayScreenBounds ?: return
        val bounds = window.bounds ?: return
        val (xPermille, topPermille) = desktopOverlayToolbarAnchorRatio(
            screen = screen,
            x = bounds.x,
            topY = bounds.y,
            toolbarWidth = bounds.width,
        )
        DesktopOverlayToolbarPositionStore.save(xPermille, topPermille)
    }

    /**
     * 保持顶边不变地同步工具栏窗口尺寸（组 7：展开向下生长 / 折叠向上收回，主按钮位置不动），约束屏幕内并持久化位置。
     * 展开后下方空间不足时 [desktopOverlayToolbarResizeBounds] 会把面板上移到恰好放得下，
     * 此后窗口顶边即新位置（再次折叠不再跳回旧位置）。
     */
    private fun syncToolbarWindowBounds(toolbar: DesktopOverlayToolbarView, expanded: Boolean) {
        val window = toolbarWindow ?: return
        val screen = overlayScreenBounds ?: return
        toolbar.preferredSize = DesktopOverlayToolbarView.preferredPanelSize(expanded)
        val baseSize = DesktopOverlayToolbarView.preferredPanelSize(expanded)
        val size = desktopOverlayToolbarSize(baseSize.width, baseSize.height, toolbarScale)
        val current = window.bounds ?: return
        if (current.width == size.width && current.height == size.height) return
        window.bounds = desktopOverlayToolbarResizeBounds(current, size.width, size.height, screen)
        saveToolbarPosition()
    }

    /** 按当前状态刷新窗口可见性、背景 alpha（穿透 / 拦截）与工具栏状态。 */
    private fun applyState() {
        val current = _state.value
        val draw = current.draw
        val view = overlayView
        view?.setTool(draw.tool)
        view?.setLineWidth(current.lineWidth)
        view?.setDrawingMode(draw.mode == FloatingOverlayMode.DRAWING)

        val visible = current.attached && !current.hidden
        // 仅在可见性真正变化时才设置，避免对已显示窗口重复 isVisible=true 触发窗口重排/置前，
        // 把全屏置顶层抬到 hover 子框之上（导致子框仍可见却收不到点击、点击穿透直接开始作画）。
        val overlayWin = overlayWindow
        if (overlayWin != null && overlayWin.isVisible != visible) overlayWin.isVisible = visible
        val toolbarWin = toolbarWindow
        if (toolbarWin != null && toolbarWin.isVisible != visible) toolbarWin.isVisible = visible
        val toolbar = toolbarView
        if (toolbar != null) {
            toolbar.render(draw)
            syncToolbarWindowBounds(toolbar, draw.panelExpanded)
        }
        if (!visible || !draw.panelExpanded) hideSubPanel()
        // 子框显示期间始终保持在置顶层与工具栏之上（独立非聚焦窗口，避免任何重排改变层级）
        if (visible && _state.value.hover.subPanelVisible) subPanelWindow?.toFront()
        if (!visible) dismissConfirmDialog()
        // Q9：仅置顶层可见且处于绘制模式时注册全局 Esc 拦截；其余情况不安装（不拦截任何键）
        if (visible && current.mode == FloatingOverlayMode.DRAWING) {
            installEscapeDispatcher()
        } else {
            removeEscapeDispatcher()
        }
    }

    /**
     * Q9：全局 `KeyEventDispatcher` 实现 Esc 退出绘制。
     * - 仅置顶层可见时注册（退出绘制 / 隐藏 / 关闭时移除）；
     * - 清空确认弹框打开时：Esc 取消弹框（返回原界面）并消费事件；
     * - 仅在绘制模式拦截 Esc：折叠回观看模式（等价点击主按钮“观看”）并消费事件（返回 true）；
     * - 非绘制模式或隐藏时不拦截任何按键（返回 false）。
     */
    private fun installEscapeDispatcher() {
        if (escapeDispatcher != null) return
        val dispatcher = KeyEventDispatcher { event ->
            val current = _state.value
            if (!current.attached || current.hidden) {
                return@KeyEventDispatcher false
            }
            if (event.id != KeyEvent.KEY_PRESSED || event.keyCode != KeyEvent.VK_ESCAPE) {
                return@KeyEventDispatcher false
            }
            if (confirmDialog != null) {
                dismissConfirmDialog()
                return@KeyEventDispatcher true
            }
            if (current.mode != FloatingOverlayMode.DRAWING) {
                return@KeyEventDispatcher false
            }
            setDrawingMode(false)
            true
        }
        escapeDispatcher = dispatcher
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)
    }

    private fun removeEscapeDispatcher() {
        val dispatcher = escapeDispatcher ?: return
        escapeDispatcher = null
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher)
    }

    private fun detachWindows() {
        strokesJob?.cancel()
        strokesJob = null
        lifecycleJob?.cancel()
        lifecycleJob = null
        removeEscapeDispatcher()
        stopHoverTimers()
        subPanelTriggerBounds = null
        dismissConfirmDialog()
        subPanelWindow?.isVisible = false

        // 退出前以最后采样点收尾进行中笔画，避免悬挂
        overlayView?.finishActiveGesture()

        val window = overlayWindow
        val toolbar = toolbarWindow
        val subPanel = subPanelWindow
        overlayWindow = null
        overlayView = null
        toolbarWindow = null
        toolbarView = null
        subPanelWindow = null
        subPanelView = null
        controller = null
        toolbarScale = 1f
        overlayScreenBounds = null
        lastRevision = -1L
        lastDrawMs = 0L

        runCatching {
            window?.isVisible = false
            window?.dispose()
        }
        runCatching {
            toolbar?.isVisible = false
            toolbar?.dispose()
        }
        runCatching {
            subPanel?.isVisible = false
            subPanel?.dispose()
        }

        _state.update {
            it.copy(
                attached = false,
                hidden = false,
                draw = FloatingOverlayDrawState(),
                hover = DesktopOverlayHoverState(),
                message = null,
            )
        }
    }

    private fun reportMessage(message: String) {
        _state.update { it.copy(message = message) }
    }

    /** 透明能力检测：headless / 无 per-pixel translucency / 实际设置透明背景失败均视为不支持。 */
    private fun detectSupport(): Boolean {
        if (GraphicsEnvironment.isHeadless()) return false
        return try {
            val device = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
            if (!device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
                return false
            }
            runOnEdtAndWait {
                val probe = JWindow()
                try {
                    probe.background = Color(0, 0, 0, 0)
                } finally {
                    probe.dispose()
                }
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** 当前采集屏的缩放因子（多屏时按 bounds 匹配屏幕设备，匹配失败回退默认屏）。 */
    private fun screenScaleFactor(bounds: Rectangle): Float {
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val device = environment.screenDevices
            .firstOrNull { it.defaultConfiguration.bounds == bounds }
            ?: environment.defaultScreenDevice
        return device.defaultConfiguration.defaultTransform.scaleX.toFloat()
    }

    private fun runOnEdtAndWait(block: () -> Unit) {
        if (EventQueue.isDispatchThread()) {
            block()
        } else {
            EventQueue.invokeAndWait(block)
        }
    }
}

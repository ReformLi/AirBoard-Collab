package com.hpu.airboard.overlay

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.AirBoardController
import com.hpu.airboard.host.DESKTOP_OVERLAY_CLEAR_CONFIRM_MESSAGE
import com.hpu.airboard.host.DesktopScreenInfo
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.host.FloatingOverlayMode
import com.hpu.airboard.host.FloatingOverlayRefresh
import com.hpu.airboard.host.desktopOverlayBounds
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
import java.awt.Rectangle
import java.awt.event.KeyEvent
import javax.swing.JWindow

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
    /** 最近一次操作失败/被拒绝的提示（显示在入口卡片，成功操作后清除）。 */
    val message: String? = null,
) {
    val mode: FloatingOverlayMode get() = draw.mode
    val tool: Tool get() = draw.tool
    val lineWidth: Int get() = draw.lineWidth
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
 *   颜色固定 `STROKE_COLOR_UI_DEFAULT`（#FF3B30 红）、大小固定 4、面板 alpha 固定 90%（PC 设置入口后续提供）；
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

        override fun onDragStart() = Unit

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

        val view = DesktopOverlayView()
        view.strokeListener = object : DesktopOverlayStrokeListener {
            override fun onStrokeStart(tool: Tool, lineWidth: Int, point: Point) {
                // PC 端本地笔画颜色固定为 UI 默认红（#FF3B30），与 Android 一致；
                // DesktopOverlayView 按 BoardStrokeRenderer 规划产物的 colorArgb 着色
                controller.submitLocalDrawStart(
                    AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
                    tool,
                    lineWidth,
                    point,
                    AppConfig.STROKE_COLOR_UI_DEFAULT,
                )
            }

            override fun onStrokeMove(point: Point) {
                controller.submitLocalDrawMove(point)
            }

            override fun onStrokeEnd(point: Point) {
                controller.submitLocalDrawEnd(point)
            }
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
        // 默认折叠（只显示主按钮），状态机与 Android 共用 FloatingOverlayDrawState
        val initialDraw = FloatingOverlayDrawState()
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

        window.isVisible = true
        toolbarWin.isVisible = true
        toolbarWin.toFront()

        overlayWindow = window
        overlayView = view
        toolbarWindow = toolbarWin
        toolbarView = toolbar

        _state.update {
            it.copy(
                attached = true,
                hidden = false,
                message = null,
                draw = initialDraw,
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
        view?.setLineWidth(draw.lineWidth)
        view?.setDrawingMode(draw.mode == FloatingOverlayMode.DRAWING)

        val visible = current.attached && !current.hidden
        overlayWindow?.isVisible = visible
        toolbarWindow?.isVisible = visible
        val toolbar = toolbarView
        if (toolbar != null) {
            toolbar.render(draw)
            syncToolbarWindowBounds(toolbar, draw.panelExpanded)
        }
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
        dismissConfirmDialog()

        // 退出前以最后采样点收尾进行中笔画，避免悬挂
        overlayView?.finishActiveGesture()

        val window = overlayWindow
        val toolbar = toolbarWindow
        overlayWindow = null
        overlayView = null
        toolbarWindow = null
        toolbarView = null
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

        _state.update {
            it.copy(
                attached = false,
                hidden = false,
                draw = FloatingOverlayDrawState(),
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

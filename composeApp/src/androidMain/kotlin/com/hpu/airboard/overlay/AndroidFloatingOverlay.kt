package com.hpu.airboard.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.AirBoardController
import com.hpu.airboard.host.FLOATING_OVERLAY_UNSUPPORTED_MESSAGE
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.host.FloatingOverlayRefresh
import com.hpu.airboard.host.FloatingOverlaySettings
import com.hpu.airboard.host.FloatingOverlayWindowType
import com.hpu.airboard.host.OverlayDockEdge
import com.hpu.airboard.host.OverlayToolbarMetrics
import com.hpu.airboard.host.clampOverlayPanelPosition
import com.hpu.airboard.host.floatingOverlayWindowFlags
import com.hpu.airboard.host.floatingOverlayWindowType
import com.hpu.airboard.host.hasFinishedStrokeFrom
import com.hpu.airboard.host.isFloatingOverlaySupported
import com.hpu.airboard.host.nearestOverlayDockEdge
import com.hpu.airboard.host.overlayDockX
import com.hpu.airboard.host.overlayToolbarMetrics
import com.hpu.airboard.host.overlayToolbarViewportHeight
import com.hpu.airboard.host.overlayToolbarYKeepingTop
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Tool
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
import kotlin.math.roundToInt

/** 悬浮批注层的进程级 UI 状态（供首页入口卡片展示）。 */
data class FloatingOverlayState(
    /**
     * 当前系统版本是否支持悬浮批注层（Android 8.0 / API 26 及以上，与 minSdk 一致）。
     * API 25 及以下为 false（minSdk 26 后实际不可达）：入口卡片展示“不支持”，[AndroidFloatingOverlay.show] 安全拒绝。
     */
    val supported: Boolean = true,
    /** 当前是否已授予 `SYSTEM_ALERT_WINDOW`（`Settings.canDrawOverlays`）。 */
    val permissionGranted: Boolean = false,
    /** 悬浮层窗口是否已附加到 WindowManager（即使批注层 / 工具栏被临时隐藏）。 */
    val attached: Boolean = false,
    /**
     * 批注层是否被隐藏（组 18）：首页“隐藏悬浮批注层”Switch 与工具栏“隐藏批注层”按钮共用，
     * 与控制器 `annotationsHidden`（服务端进程内状态）保持同步；隐藏时悬浮层 GONE、浏览器同步隐藏且只读。
     */
    val annotationsHidden: Boolean = false,
    /**
     * 悬浮工具栏是否被隐藏（组 18）：首页“隐藏悬浮工具栏”Switch 与通知栏 Action 控制，
     * 纯本地状态、不广播浏览器（批注层保留在屏幕上）。
     */
    val toolbarHidden: Boolean = false,
    /** 最近一次失败 / 提示信息（例如未授权、无法显示悬浮层、无法打开系统设置）；成功动作后清空。 */
    val message: String? = null,
)

/**
 * Android 全屏悬浮批注层控制器（进程级单例）。
 *
 * 窗口设计（Phase 3-1 观看模式 + Phase 3-2 子批次 1 触摸绘制）：
 * - 类型：API 26+ `TYPE_APPLICATION_OVERLAY`，旧版本回退 `TYPE_PHONE`；
 * - 主窗口：`MATCH_PARENT × MATCH_PARENT`，覆盖整个显示区（含状态栏/导航栏/挖孔：`FLAG_LAYOUT_IN_SCREEN`、
 *   `FLAG_LAYOUT_NO_LIMITS`、`fitInsetsTypes = 0`、`layoutInDisplayCutoutMode`），完全透明（`PixelFormat.TRANSLUCENT`）；
 * - 交互（模式切换，不重建窗口，仅 `updateViewLayout` 更新 `flags`）：
 *   - 观看模式：`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE`，触摸穿透到底下的应用；
 *   - 绘制模式：保留 `FLAG_NOT_FOCUSABLE`（不抢焦点、不拦截返回/主页键），移除 `FLAG_NOT_TOUCHABLE` 拦截触摸；
 *   - 模式只能由用户点击工具栏主按钮（折叠态“编辑”铅笔 / 展开态“观看”三横线 `ic_overlay_main`）显式切换，不自动切换；
 * - 工具栏（方案 T1-a；组 2 重构、组 6 紧凑化）：独立小 `WindowManager` 窗口（`TYPE_APPLICATION_OVERLAY`、`FLAG_NOT_FOCUSABLE |
 *   `FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_HARDWARE_ACCELERATED`），
 *   竖排悬浮框默认折叠只显示主按钮（宽 54dp、高 48dp），点击主按钮展开为编辑模式（7 个图标按钮、高 294dp）；
 *   展开以主按钮（面板顶边）为锚点向下生长、折叠向上收回，主按钮位置保持不动，
 *   仅展开后下方空间不足时整体上移到恰好放得下（此后以新位置为准，折叠时保持不动）；
 *   只有主按钮支持按住直接拖动（无需长按），松手 200ms 吸附最近左 / 右边缘并持久化位置；工具栏内容见 [OverlayToolbarView]；
 * - 采集隔离（方案 A，已采用）：**不使用 `FLAG_SECURE`**。实测全屏 `FLAG_SECURE` 悬浮窗在 Android 9 真机与
 *   Android 15 模拟器上都会让 MediaProjection 采集整屏黑屏（`SurfaceFlinger: FB is protected`），
 *   因此接受悬浮层上的标注**以及工具栏**被采集进 `/frame.jpg`（浏览器端会出现与本地 canvas 重合的二次渲染）；
 * - 版本支持（Phase 3-2 子批次 0 恢复）：Android 8.0（API 26，与 minSdk 一致）及以上均启用悬浮层；
 *   API 25 及以下仅保留安全拒绝兜底（minSdk 26 下不可达）；
 * - 隐藏拆分（组 18）：批注层与工具栏是两个独立开关（均不持久化，关闭 / 停止共享 / 权限收回后复位）——
 *   “隐藏悬浮批注层”（首页 Switch / 工具栏眼睛斜线按钮，同步服务端 `annotationsHidden` 并广播浏览器）：
 *   主视图 `GONE`、退出编辑、工具栏除主按钮与隐藏批注层按钮外置灰、主按钮只折叠/展开、浏览器隐藏且只读；
 *   “隐藏悬浮工具栏”（首页 Switch / 通知栏 Action，纯本地）：移除工具栏窗口，批注层仍显示。
 *
 * 生命周期：
 * - 仅由用户在共享中主动点击“开启悬浮批注层”时调用 [show]（不自动展示）；
 * - 窗口通过 [Context.getApplicationContext] 附加到 WindowManager，与 Activity 生命周期无关：
 *   应用退到后台 / Activity 销毁时悬浮层保留（共享继续）；
 * - 共享停止或系统结束投影时 `ScreenCaptureService.onDestroy` 调用 [onSharingStopped] 自动移除；
 * - 屏幕旋转 / 分辨率变化由 `ScreenCaptureService.onConfigurationChanged` 调用 [onDisplayChanged] 重新布局并重定位工具栏。
 *
 * 渲染（策略 T4-a：始终从 StrokeStore 快照渲染）：收集 `AirBoardServer.strokes`（[StateFlow]），
 * 整层重绘但按 [FloatingOverlayRefresh] 限流到 30fps，仅在主线程 `invalidate`；本地提交经
 * [AirBoardController.submitLocalDrawStart] 等入口写入 StrokeStore 并广播给 WS 客户端，快照更新触发重绘。
 *
 * 线程约束：本对象所有公开方法都必须在主线程调用（Activity.onResume、Compose 点击、Service 生命周期回调、
 * 悬浮层触摸与工具栏点击）。
 */
object AndroidFloatingOverlay {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(
        FloatingOverlayState(supported = isFloatingOverlaySupported(Build.VERSION.SDK_INT)),
    )
    val state: StateFlow<FloatingOverlayState> = _state.asStateFlow()

    private var windowManager: WindowManager? = null
    private var overlayView: BoardOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var collectJob: Job? = null
    private var annotationsJob: Job? = null

    // 工具栏窗口（方案 T1-a；组 2-C 竖排；组 6 紧凑化 + 顶边锚点向下展开 + 仅主按钮按住拖动吸附左右边缘）
    private var appContextRef: Context? = null
    private var toolbarView: OverlayToolbarView? = null
    private var toolbarParams: WindowManager.LayoutParams? = null
    private var toolbarEdge: OverlayDockEdge = OverlayDockEdge.RIGHT
    private var toolbarTopY: Int = 0
    private var snapAnimator: ValueAnimator? = null
    private var dragStartX: Int = 0
    private var dragStartY: Int = 0

    // 本地绘制
    private var controllerRef: AirBoardController? = null
    private var drawState: FloatingOverlayDrawState = FloatingOverlayDrawState()

    // 设置（组 3：颜色 / 线宽 / 工具栏透明度，持久化于 airboard_overlay_settings）
    private var settings: FloatingOverlaySettings = FloatingOverlaySettings()
    private var settingsDialog: OverlaySettingsDialog? = null

    /** 悬浮层窗口当前是否已附加（供服务/调试判断）。 */
    val isAttached: Boolean get() = overlayView != null

    /** 当前是否处于绘制模式（供调试/测试观察；仅进程内状态）。 */
    val isDrawingMode: Boolean get() = drawState.isDrawing

    /** 当前系统版本是否支持悬浮批注层（Android 8.0 / API 26 及以上，与 minSdk 一致）。 */
    val isSupported: Boolean get() = isFloatingOverlaySupported(Build.VERSION.SDK_INT)

    private val toolbarListener = object : OverlayToolbarView.Listener {
        override fun onMainClick() {
            // 折叠 ↔ 展开；批注层可见时同步 非编辑 ↔ 编辑，隐藏批注层时只折叠/展开（状态机保证 isDrawing=false）
            updateDrawState(drawState.togglePanel())
        }

        override fun onSelectTool(tool: Tool) {
            updateDrawState(drawState.selectTool(tool))
        }

        override fun onUndo() {
            // 与浏览器 undo 语义一致：只撤销自己（本地 clientId）最近一条已完成笔画，不影响进行中笔画；
            // 无可撤销笔画或批注层隐藏（置灰）时本地拦截，不发送 undo（规范 2.6 / 3.4）
            if (drawState.annotationsHidden || !drawState.canUndo) return
            controllerRef?.submitLocalUndo()
        }

        override fun onToggleAnnotations() {
            // 工具栏“隐藏批注层”按钮：与首页 Switch 共用同一状态（走控制器本地提交队列 → 服务端广播）
            setAnnotationsHidden(!_state.value.annotationsHidden)
        }

        override fun onSettings() {
            openSettingsDialog()
        }

        override fun onDragStart() {
            beginToolbarDrag()
        }

        override fun onDragMove(deltaX: Float, deltaY: Float) {
            moveToolbarBy(deltaX, deltaY)
        }

        override fun onDragEnd() {
            endToolbarDrag()
        }
    }

    /** 设置弹框回调：变更即时应用（颜色/大小影响新笔画，透明度实时作用于工具栏面板），清空走控制器。 */
    private val settingsDialogListener = object : OverlaySettingsDialog.Listener {
        override fun onSettingsChanged(settings: FloatingOverlaySettings) {
            applySettings(settings)
        }

        override fun onClearConfirmed() {
            controllerRef?.submitLocalClear()
        }

        override fun onDismissed() {
            settingsDialog = null
        }
    }

    /** 悬浮层画布触摸回调 → 控制器本地提交入口。 */
    private val strokeListener = object : OverlayStrokeListener {
        override fun onStrokeStart(point: Point, tool: Tool, lineWidth: Int) {
            // 颜色取设置弹框中的画笔颜色（默认 UI 红 #FF3B30），随本地 draw_start.color 显式提交
            controllerRef?.submitLocalDrawStart(tool, lineWidth, point, settings.color)
        }

        override fun onStrokeMove(point: Point) {
            controllerRef?.submitLocalDrawMove(point)
        }

        override fun onStrokeEnd(point: Point) {
            controllerRef?.submitLocalDrawEnd(point)
        }
    }

    /**
     * 重新检查悬浮窗权限（`MainActivity.onResume` 与首页入口首次组合时调用）。
     * 若权限在悬浮层显示期间被收回，会同步清理已附加的窗口并刷新状态；不会自动跳转系统设置。
     * API 25 及以下（minSdk 26 后不可达）直接标记为“不支持”，不检查权限、不附加窗口。
     */
    fun refreshPermission(context: Context) {
        if (!isSupported) {
            detachInternal()
            _state.update {
                it.copy(
                    supported = false,
                    permissionGranted = false,
                    attached = false,
                    annotationsHidden = false,
                    toolbarHidden = false,
                )
            }
            return
        }
        val appContext = context.applicationContext
        val granted = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
        if (!granted && overlayView != null) {
            detachInternal()
        }
        _state.update { current ->
            current.copy(
                supported = true,
                permissionGranted = granted,
                attached = if (granted) current.attached else false,
                annotationsHidden = if (granted) current.annotationsHidden else false,
                toolbarHidden = if (granted) current.toolbarHidden else false,
                message = if (granted) null else current.message,
            )
        }
    }

    /**
     * 开启悬浮批注层（仅由用户点击触发）。
     *
     * 未授权、系统不支持或 `addView` 失败时不抛异常：返回 false 并在 [FloatingOverlayState.message] 给出明确提示。
     * 已附加但处于“隐藏”状态时，等价于恢复显示。
     * 成功时一并附加悬浮框工具栏窗口（默认停靠右边缘下部；工具栏附加失败不影响观看，仅无工具栏）。
     * API 25 及以下（minSdk 26 后不可达）安全拒绝并返回 false，不抛异常、不添加窗口。
     */
    fun show(context: Context, controller: AirBoardController): Boolean {
        if (!isSupported) {
            _state.update {
                it.copy(
                    supported = false,
                    attached = false,
                    annotationsHidden = false,
                    toolbarHidden = false,
                    message = FLOATING_OVERLAY_UNSUPPORTED_MESSAGE,
                )
            }
            return false
        }
        val appContext = context.applicationContext
        if (overlayView != null) {
            // 已附加时等价于恢复显示：批注层与工具栏都恢复（组 18 拆分为两个独立开关）
            setAnnotationsHidden(false)
            setToolbarHidden(false)
            return true
        }
        val granted = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
        if (!granted) {
            _state.update {
                it.copy(
                    permissionGranted = false,
                    message = "尚未授予悬浮窗权限：请先在系统设置中允许“显示在其他应用上层”后重试",
                )
            }
            return false
        }
        val manager = appContext.getSystemService(WindowManager::class.java)
        if (manager == null) {
            _state.update {
                it.copy(permissionGranted = granted, message = "当前系统不支持悬浮窗（WindowManager 不可用）")
            }
            return false
        }
        // 组 3：读取持久化设置（画笔颜色 / 大小 / 工具栏透明度；缺失或非法字段各自回退默认）
        settings = OverlaySettingsStore(appContext).load()
        drawState = FloatingOverlayDrawState(lineWidth = settings.lineWidth)
        val view = BoardOverlayView(appContext).apply {
            setStrokeListener(strokeListener)
            setDrawState(drawState)
        }
        val params = buildLayoutParams()
        val added = runCatching { manager.addView(view, params) }
        if (added.isFailure) {
            _state.update {
                it.copy(
                    permissionGranted = granted,
                    message = "无法显示悬浮批注层：${added.exceptionOrNull()?.message ?: "添加窗口失败"}",
                )
            }
            return false
        }
        windowManager = manager
        overlayView = view
        layoutParams = params
        appContextRef = appContext
        controllerRef = controller
        startCollecting(controller.strokes, view)
        startObservingAnnotationsHidden(controller)
        attachToolbar()
        _state.update {
            it.copy(
                permissionGranted = granted,
                attached = true,
                annotationsHidden = false,
                toolbarHidden = false,
                message = null,
            )
        }
        return true
    }

    /**
     * 进入 / 退出绘制模式（仅由工具栏主按钮“编辑 / 观看”触发，或隐藏/关闭时自动退出）。
     *
     * 只更新主悬浮窗 `flags` + `updateViewLayout`，不重建窗口；退出时自动收尾进行中笔画并恢复触摸穿透。
     */
    fun setDrawingMode(drawing: Boolean) {
        val view = overlayView ?: return
        // 批注层隐藏时不允许进入编辑（主按钮只折叠/展开）
        if (drawing && _state.value.annotationsHidden) return
        if (drawState.isDrawing == drawing) return
        if (!drawing) {
            view.finishActiveGesture()
        }
        drawState = if (drawing) drawState.enterDrawing() else drawState.exitDrawing()
        applyDrawStateToViews()
    }

    /** 关闭悬浮批注层并移除窗口（用户点击“关闭悬浮批注层”或共享停止时调用）。幂等。 */
    fun hide() {
        detachInternal()
        _state.update { it.copy(attached = false, annotationsHidden = false, toolbarHidden = false) }
    }

    /**
     * 隐藏 / 恢复批注层（组 18；首页“隐藏悬浮批注层”Switch 与工具栏“隐藏批注层”按钮共用）。
     *
     * - 隐藏：悬浮层视图 `GONE`（标注不显示，stroke 数据保留）、退出编辑（触摸穿透）、
     *   工具栏除主按钮 + 隐藏批注层按钮外全部置灰、主按钮只折叠/展开；并通过控制器本地提交
     *   `setAnnotationsHidden(true)` 广播浏览器（隐藏 canvas 标注 + 只读）。
     * - 恢复：悬浮层恢复显示、工具栏恢复可点、广播恢复；恢复后若面板仍展开则回到编辑。
     * 进程内状态、不持久化；关闭悬浮层 / 停止共享 / 权限收回时复位为 `false`。
     */
    fun setAnnotationsHidden(hidden: Boolean) {
        if (!isSupported) return
        if (_state.value.annotationsHidden == hidden) return
        if (overlayView == null) {
            _state.update { it.copy(annotationsHidden = hidden) }
            return
        }
        applyAnnotationsHidden(hidden)
        controllerRef?.setAnnotationsHidden(hidden)
    }

    /**
     * 隐藏 / 恢复悬浮工具栏（组 18；首页“隐藏悬浮工具栏”Switch 与通知栏 Action 控制）。
     * 纯本地状态：只移除 / 重新附加工具栏窗口，批注层与标注保持显示，不广播浏览器；
     * 工具栏恢复后沿用持久化的位置与当前折叠 / 展开状态。不持久化。
     */
    fun setToolbarHidden(hidden: Boolean) {
        if (!isSupported) return
        if (_state.value.toolbarHidden == hidden) return
        if (hidden) dismissSettingsDialog()
        drawState = drawState.withToolbarHidden(hidden)
        _state.update { it.copy(toolbarHidden = hidden) }
        if (overlayView == null) return
        if (hidden) {
            detachToolbar()
            applyDrawStateToViews()
        } else {
            applyDrawStateToViews()
            attachToolbar()
        }
    }

    /**
     * 屏幕旋转 / 分辨率变化时由 `ScreenCaptureService.onConfigurationChanged` 调用：
     * 重新应用全屏布局参数（含当前模式标志）并触发按新尺寸重绘（标注使用归一化坐标，自动适配新方向）；
     * 同时按新显示区重新计算工具栏位置（保持绘制模式与工具栏状态）。
     */
    fun onDisplayChanged() {
        val manager = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        params.flags = buildFlags(drawState.isDrawing)
        runCatching { manager.updateViewLayout(view, params) }
        view.requestLayout()
        view.invalidate()
        updateToolbarPosition()
    }

    /**
     * 停止共享（用户点“停止共享”/通知停止，或系统结束投影）时由 `ScreenCaptureService.onDestroy` 调用：
     * 自动移除悬浮层与工具栏并重置状态。
     */
    fun onSharingStopped() {
        detachInternal()
        _state.update {
            it.copy(attached = false, annotationsHidden = false, toolbarHidden = false, message = null)
        }
    }

    /** 记录入口提示信息（`null` 表示清除）；不改变已附加状态。 */
    fun reportMessage(message: String?) {
        _state.update { it.copy(message = message) }
    }

    // ------------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------------

    private fun updateDrawState(newState: FloatingOverlayDrawState) {
        if (newState == drawState) return
        drawState = newState
        applyDrawStateToViews()
    }

    private fun applyDrawStateToViews() {
        overlayView?.setDrawState(drawState)
        applyOverlayVisibility()
        applyOverlayTouchability()
        val toolbar = toolbarView
        toolbar?.render(drawState)
        relayoutToolbarKeepingTopAnchor()
    }

    /** 批注层视图显隐（组 18：隐藏批注层时 GONE，stroke 数据仍保留在服务端并继续接收快照）。 */
    private fun applyOverlayVisibility() {
        val view = overlayView ?: return
        view.visibility = if (_state.value.annotationsHidden) View.GONE else View.VISIBLE
    }

    /** 同步批注层隐藏状态到本地视图 / 工具栏 / 服务端状态流（主线程调用；幂等）。 */
    private fun applyAnnotationsHidden(hidden: Boolean) {
        if (hidden) dismissSettingsDialog()
        drawState = drawState.withAnnotationsHidden(hidden)
        _state.update { it.copy(annotationsHidden = hidden) }
        applyDrawStateToViews()
    }

    /** 订阅控制器 `annotationsHidden`（服务端进程内状态）：外部/服务端复位时同步本地 UI。 */
    private fun startObservingAnnotationsHidden(controller: AirBoardController) {
        annotationsJob?.cancel()
        annotationsJob = scope.launch {
            controller.annotationsHidden.collect { hidden ->
                if (overlayView == null) return@collect
                if (_state.value.annotationsHidden != hidden) {
                    applyAnnotationsHidden(hidden)
                }
            }
        }
    }

    /**
     * 展开 / 折叠后重算工具栏窗口尺寸与位置（组 6：向下展开、向上折叠）：
     * - 以当前面板顶边（主按钮所在边）为锚点：展开向下生长、折叠向上收回，主按钮位置不动；
     * - 仅当展开后下方空间不足时，把面板上移到恰好放得下（`y = screenHeight - newHeight`），
     *   此后以新位置为准（折叠时顶边仍不动，不再跳回旧位置）；
     * - 水平方向保持当前吸附边缘（左 / 右）。
     */
    private fun relayoutToolbarKeepingTopAnchor() {
        val manager = windowManager ?: return
        val toolbar = toolbarView ?: return
        val params = toolbarParams ?: return
        val (screenWidth, screenHeight) = currentScreenSize(manager)
        if (screenWidth <= 0 || screenHeight <= 0) return
        snapAnimator?.cancel()
        snapAnimator = null
        val (newWidth, newHeight) = measureToolbarBox(manager, toolbar)
        val (x, y) = clampOverlayPanelPosition(
            x = overlayDockX(toolbarEdge, screenWidth, newWidth, dp(TOOLBAR_MARGIN_DP)),
            y = overlayToolbarYKeepingTop(params.y, newHeight, screenHeight),
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            panelWidth = newWidth,
            panelHeight = newHeight,
        )
        params.width = newWidth
        params.height = newHeight
        params.x = x
        params.y = y
        toolbarTopY = y
        runCatching { manager.updateViewLayout(toolbar, params) }
        saveToolbarPosition(screenWidth, screenHeight)
    }

    /** 仅更新主悬浮窗的触摸标志（观看模式带 `FLAG_NOT_TOUCHABLE`，绘制模式移除）。 */
    private fun applyOverlayTouchability() {
        val manager = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        params.flags = buildFlags(drawState.isDrawing)
        runCatching { manager.updateViewLayout(view, params) }
    }

    private fun detachInternal() {
        // 先关闭设置弹框（若打开），避免窗口泄漏
        dismissSettingsDialog()
        // 收尾进行中笔画（若控制器仍在运行会补发 draw_end，避免悬挂未完成笔画）
        overlayView?.finishActiveGesture()
        collectJob?.cancel()
        collectJob = null
        annotationsJob?.cancel()
        annotationsJob = null
        // 关闭悬浮层时若批注层处于隐藏状态：同步恢复服务端可见（避免浏览器停留在隐藏只读且无入口恢复）
        if (_state.value.annotationsHidden) {
            controllerRef?.setAnnotationsHidden(false)
        }
        detachToolbar()
        val view = overlayView
        val manager = windowManager
        overlayView = null
        windowManager = null
        layoutParams = null
        appContextRef = null
        controllerRef = null
        drawState = FloatingOverlayDrawState()
        if (view != null && manager != null) {
            runCatching { manager.removeViewImmediate(view) }
        }
    }

    private fun startCollecting(strokes: StateFlow<StrokeSnapshot>, view: BoardOverlayView) {
        collectJob?.cancel()
        var lastRevision = Long.MIN_VALUE
        var lastDrawMs = 0L
        collectJob = scope.launch {
            strokes.collect {
                // 限流到 30fps：距上次重绘不足最小间隔时先等待，等待结束后取最新快照
                val wait = FloatingOverlayRefresh.delayBeforeNextDrawMs(SystemClock.elapsedRealtime(), lastDrawMs)
                if (wait > 0L) delay(wait)
                val latest = strokes.value
                if (latest.revision == lastRevision) return@collect
                lastRevision = latest.revision
                lastDrawMs = SystemClock.elapsedRealtime()
                view.updateSnapshot(latest)
                // A3 / Q7：撤销可用性随快照实时刷新（clientId=android-overlay 且 finished 的笔画）
                val canUndo = latest.hasFinishedStrokeFrom(AppConfig.LOCAL_OVERLAY_CLIENT_ID)
                if (drawState.canUndo != canUndo) {
                    drawState = drawState.withUndoAvailable(canUndo)
                    toolbarView?.render(drawState)
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // 工具栏窗口（方案 T1-a：竖排小窗口，可拖动并吸附左右边缘）
    // ------------------------------------------------------------------------

    // ------------------------------------------------------------------------
    // 设置弹框（组 3：颜色 / 大小 / 面板透明度）
    // ------------------------------------------------------------------------

    /** 打开设置弹框（屏幕中央 + 半透明遮罩；独立悬浮窗置于工具栏之上并拦截全部触摸）。 */
    private fun openSettingsDialog() {
        if (settingsDialog != null) return
        val manager = windowManager ?: return
        val appContext = appContextRef ?: return
        val dialog = OverlaySettingsDialog(
            context = appContext,
            windowManager = manager,
            windowType = resolveWindowType(),
            initialSettings = settings,
            listener = settingsDialogListener,
        )
        val shown = runCatching { dialog.show() }.getOrDefault(false)
        if (shown) settingsDialog = dialog
    }

    /** 关闭设置弹框（若已打开；幂等）。 */
    private fun dismissSettingsDialog() {
        val dialog = settingsDialog ?: return
        settingsDialog = null
        dialog.dismiss()
    }

    /**
     * 应用设置变更（弹框内每次颜色 / 大小 / 透明度变化即时调用）：
     * - 持久化到 `airboard_overlay_settings`；
     * - 工具栏面板整体透明度实时生效（`alpha = percent / 100`），弹框本身不受影响；
     * - 画笔大小同步到 [drawState]（影响后续新笔画），颜色由 [strokeListener] 读取 [settings] 提交。
     */
    private fun applySettings(newSettings: FloatingOverlaySettings) {
        if (newSettings == settings) return
        settings = newSettings
        appContextRef?.let { OverlaySettingsStore(it).save(newSettings) }
        toolbarView?.alpha = newSettings.panelAlpha
        updateDrawState(drawState.selectLineWidth(newSettings.lineWidth))
    }

    private fun attachToolbar() {
        val manager = windowManager ?: return
        val appContext = appContextRef ?: return
        if (toolbarView != null) return
        val toolbar = OverlayToolbarView(appContext).apply {
            listener = toolbarListener
            render(drawState)
            alpha = settings.panelAlpha
        }
        val (screenWidth, screenHeight) = currentScreenSize(manager)
        val (width, height) = measureToolbarBox(manager, toolbar)
        val (edge, yRatio) = loadToolbarPrefs()
        toolbarEdge = edge
        val maxY = (screenHeight - height).coerceAtLeast(0)
        val initialY = if (yRatio != null && screenHeight > 0) {
            (yRatio * screenHeight).roundToInt().coerceIn(0, maxY)
        } else {
            (screenHeight - height - dp(TOOLBAR_BOTTOM_MARGIN_DP)).coerceIn(0, maxY)
        }
        val params = buildToolbarLayoutParams(
            width = width,
            height = height,
            x = overlayDockX(edge, screenWidth, width, dp(TOOLBAR_MARGIN_DP)),
            y = initialY,
        )
        val added = runCatching { manager.addView(toolbar, params) }
        if (added.isFailure) {
            // 工具栏附加失败不崩溃：悬浮层仍可作为观看模式使用
            return
        }
        toolbarView = toolbar
        toolbarParams = params
        toolbarTopY = initialY
    }

    private fun detachToolbar() {
        snapAnimator?.cancel()
        snapAnimator = null
        val view = toolbarView
        val manager = windowManager
        toolbarView = null
        toolbarParams = null
        if (view != null && manager != null) {
            runCatching { manager.removeViewImmediate(view) }
        }
    }

    private fun beginToolbarDrag() {
        val params = toolbarParams ?: return
        snapAnimator?.cancel()
        snapAnimator = null
        dragStartX = params.x
        dragStartY = params.y
    }

    private fun moveToolbarBy(deltaX: Float, deltaY: Float) {
        val manager = windowManager ?: return
        val view = toolbarView ?: return
        val params = toolbarParams ?: return
        val (screenWidth, screenHeight) = currentScreenSize(manager)
        if (screenWidth <= 0 || screenHeight <= 0) return
        val (x, y) = clampOverlayPanelPosition(
            x = (dragStartX + deltaX).roundToInt(),
            y = (dragStartY + deltaY).roundToInt(),
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            panelWidth = params.width,
            panelHeight = params.height,
        )
        if (params.x != x || params.y != y) {
            params.x = x
            params.y = y
            toolbarTopY = y
            runCatching { manager.updateViewLayout(view, params) }
        }
    }

    private fun endToolbarDrag() {
        snapToolbarToNearestEdge()
    }

    /** 松手吸附：按面板中心与屏幕中点比较选择最近左 / 右边缘，200ms 减速动画平移过去。 */
    private fun snapToolbarToNearestEdge() {
        val manager = windowManager ?: return
        val view = toolbarView ?: return
        val params = toolbarParams ?: return
        val (screenWidth, screenHeight) = currentScreenSize(manager)
        if (screenWidth <= 0 || screenHeight <= 0) return
        val edge = nearestOverlayDockEdge(params.x.toFloat(), params.width.toFloat(), screenWidth.toFloat())
        toolbarEdge = edge
        val targetX = overlayDockX(edge, screenWidth, params.width, dp(TOOLBAR_MARGIN_DP))
        val startX = params.x
        snapAnimator?.cancel()
        if (startX == targetX) {
            params.x = targetX
            runCatching { manager.updateViewLayout(view, params) }
            saveToolbarPosition(screenWidth, screenHeight)
            return
        }
        val animator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = SNAP_ANIMATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { animation ->
                params.x = animation.animatedValue as Int
                runCatching { manager.updateViewLayout(view, params) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (snapAnimator === animation) snapAnimator = null
                    params.x = targetX
                    runCatching { manager.updateViewLayout(view, params) }
                    saveToolbarPosition(screenWidth, screenHeight)
                }
            })
        }
        snapAnimator = animator
        animator.start()
    }

    private fun updateToolbarPosition() {
        // 旋转 / 分辨率变化：保持吸附边缘，垂直位置按持久化比例映射到新屏幕高度并约束在可用区内；
        // 此处不回写比例——否则被临时夹取后的 y 会覆盖持久化位置，旋回原方向时无法还原
        // （例如竖屏底部展开态旋转到横屏被夹到顶部，再旋回竖屏会停在顶部而非回到原位置）
        val manager = windowManager ?: return
        val view = toolbarView ?: return
        val params = toolbarParams ?: return
        val (screenWidth, screenHeight) = currentScreenSize(manager)
        if (screenWidth <= 0 || screenHeight <= 0) return
        snapAnimator?.cancel()
        snapAnimator = null
        // 组 18：屏幕旋转 / 分辨率变化后按新可用高度重新选择尺寸规格（竖屏 / 横屏压缩），并重新测量可视高度
        val (newWidth, newHeight) = measureToolbarBox(manager, view)
        val (_, yRatio) = loadToolbarPrefs()
        val desiredY = if (yRatio != null) {
            (yRatio * screenHeight).roundToInt()
        } else {
            toolbarTopY
        }
        val (x, y) = clampOverlayPanelPosition(
            x = overlayDockX(toolbarEdge, screenWidth, newWidth, dp(TOOLBAR_MARGIN_DP)),
            y = overlayToolbarYKeepingTop(desiredY, newHeight, screenHeight),
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            panelWidth = newWidth,
            panelHeight = newHeight,
        )
        params.width = newWidth
        params.height = newHeight
        params.x = x
        params.y = y
        toolbarTopY = y
        runCatching { manager.updateViewLayout(view, params) }
    }

    /**
     * 测量工具栏自然尺寸并夹取窗口可视高度（组 18）：
     * - 先按当前屏幕可用高度（dp）选择尺寸规格（≥480dp 竖屏尺寸，<480dp 横屏压缩尺寸）应用到工具栏；
     * - 自然高度超出 `屏幕高度 − 上下各 12dp 边距` 时，窗口高夹取为可用高度，由工具栏内部滚动兜底。
     */
    private fun measureToolbarBox(manager: WindowManager, toolbar: OverlayToolbarView): Pair<Int, Int> {
        val (_, screenHeight) = currentScreenSize(manager)
        val density = appContextRef?.resources?.displayMetrics?.density ?: 1f
        val heightDp = if (density > 0f) (screenHeight / density).roundToInt() else 0
        toolbar.applyMetrics(currentToolbarMetrics(heightDp))
        toolbar.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val naturalWidth = toolbar.measuredWidth.coerceAtLeast(1)
        val naturalHeight = toolbar.measuredHeight.coerceAtLeast(1)
        val maxHeight = (screenHeight - 2 * dp(TOOLBAR_MARGIN_DP)).coerceAtLeast(1)
        val viewportHeight = overlayToolbarViewportHeight(naturalHeight, maxHeight).coerceAtLeast(1)
        return naturalWidth to viewportHeight
    }

    /** 按屏幕可用高度（dp）选择工具栏尺寸规格（判断依据是可用高度而非 orientation 本身）。 */
    private fun currentToolbarMetrics(availableHeightDp: Int): OverlayToolbarMetrics =
        overlayToolbarMetrics(availableHeightDp)

    private fun buildToolbarLayoutParams(
        width: Int,
        height: Int,
        x: Int,
        y: Int,
    ): WindowManager.LayoutParams {
        val type = resolveWindowType()
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        return WindowManager.LayoutParams(width, height, type, flags, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
    }

    /** 读取工具栏位置持久化（吸附边缘 + 垂直位置比例）；无记录时回退默认右边缘 / 底部 72dp 基准。 */
    private fun loadToolbarPrefs(): Pair<OverlayDockEdge, Float?> {
        val prefs = appContextRef?.getSharedPreferences(TOOLBAR_PREFS_NAME, Context.MODE_PRIVATE)
        val edge = if (prefs?.getString(TOOLBAR_KEY_EDGE, null) == TOOLBAR_EDGE_LEFT) {
            OverlayDockEdge.LEFT
        } else {
            OverlayDockEdge.RIGHT
        }
        val ratio = prefs?.getFloat(TOOLBAR_KEY_Y_RATIO, -1f)?.takeIf { it in 0f..1f }
        return edge to ratio
    }

    /** 持久化吸附边缘与主按钮（面板顶边）垂直位置比例（y / 屏幕可用高度），旋转后按新高度等比还原。 */
    private fun saveToolbarPosition(screenWidth: Int, screenHeight: Int) {
        val context = appContextRef ?: return
        val params = toolbarParams ?: return
        if (screenWidth <= 0 || screenHeight <= 0) return
        val ratio = (params.y.toFloat() / screenHeight.toFloat()).coerceIn(0f, 1f)
        runCatching {
            context.getSharedPreferences(TOOLBAR_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(
                    TOOLBAR_KEY_EDGE,
                    if (toolbarEdge == OverlayDockEdge.LEFT) TOOLBAR_EDGE_LEFT else TOOLBAR_EDGE_RIGHT,
                )
                .putFloat(TOOLBAR_KEY_Y_RATIO, ratio)
                .apply()
        }
    }

    /**
     * 工具栏定位基准的可用区尺寸（像素，裁决 Q8）：
     * - API 30+ 统一使用 `currentWindowMetrics.bounds`（已扣系统栏的可用区，而非物理屏幕）；
     * - API 26–29 无 `currentWindowMetrics`，回退到 `Display.getMetrics`（同样排除导航栏的可用区），
     *   不再使用 `resources.displayMetrics` 的物理屏幕尺寸，保证底部 72dp 基准一致。
     */
    private fun currentScreenSize(manager: WindowManager): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = runCatching { manager.currentWindowMetrics.bounds }.getOrNull()
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        runCatching { manager.defaultDisplay.getMetrics(metrics) }
        return metrics.widthPixels to metrics.heightPixels
    }

    private fun dp(value: Int): Int =
        (value * (appContextRef?.resources?.displayMetrics?.density ?: 1f) + 0.5f).roundToInt()

    // ------------------------------------------------------------------------
    // 窗口参数
    // ------------------------------------------------------------------------

    /**
     * 悬浮层窗口类型：API 26+ 一律 `TYPE_APPLICATION_OVERLAY`（含 API 26/27；`TYPE_PHONE` 在 Android 8.0+
     * 对 targetSdk ≥ 26 的应用会抛 `BadTokenException`）；仅 API < 26 回退 `TYPE_PHONE`（minSdk 26 下不可达）。
     */
    private fun resolveWindowType(): Int = when (floatingOverlayWindowType(Build.VERSION.SDK_INT)) {
        FloatingOverlayWindowType.APPLICATION_OVERLAY -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        FloatingOverlayWindowType.PHONE -> {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    /** 根据当前模式构建主悬浮窗 flags：观看模式带 `FLAG_NOT_TOUCHABLE`，绘制模式移除；永不使用 `FLAG_SECURE`。 */
    private fun buildFlags(drawing: Boolean): Int {
        val policy = floatingOverlayWindowFlags(Build.VERSION.SDK_INT, drawing)
        var flags = 0
        if (policy.notFocusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (policy.notTouchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (policy.layoutInScreen) flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (policy.layoutNoLimits) flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (policy.hardwareAccelerated) flags = flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (policy.secure) flags = flags or WindowManager.LayoutParams.FLAG_SECURE
        return flags
    }

    private fun buildLayoutParams(): WindowManager.LayoutParams {
        val type = resolveWindowType()
        val flags = buildFlags(drawState.isDrawing)
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            alpha = 1f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // 不因状态栏 / 导航栏 / 输入法收窄悬浮层：覆盖整个显示区
                fitInsetsTypes = 0
            }
        }
    }

    private const val TOOLBAR_MARGIN_DP: Int = 12
    private const val TOOLBAR_BOTTOM_MARGIN_DP: Int = 72
    /** 松手吸附动画时长（毫秒）。 */
    private const val SNAP_ANIMATION_MS: Long = 200L
    private const val TOOLBAR_PREFS_NAME: String = "airboard_overlay_toolbar"
    private const val TOOLBAR_KEY_EDGE: String = "edge"
    private const val TOOLBAR_KEY_Y_RATIO: String = "y_ratio"
    private const val TOOLBAR_EDGE_LEFT: String = "left"
    private const val TOOLBAR_EDGE_RIGHT: String = "right"
}

/**
 * 打开系统“显示在其他应用上层”设置页（优先带包名 `package:<applicationId>`）。
 *
 * 仅在用户主动点击“去系统设置开启”时调用，不自动跳转；个别 ROM 无对应 Activity 时依次回退到
 * 不带包名的悬浮窗设置页、应用详情页，全部失败返回 false（由调用方展示手动引导文案）。
 */
fun openOverlaySettings(context: Context): Boolean {
    val packageUri = Uri.parse("package:${context.packageName}")
    val candidates = listOf(
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri),
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri),
    )
    for (intent in candidates) {
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
    }
    return false
}

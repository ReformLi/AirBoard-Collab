package com.hpu.airboard.overlay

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
import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.AirBoardController
import com.hpu.airboard.host.FLOATING_OVERLAY_UNSUPPORTED_MESSAGE
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.host.FloatingOverlayRefresh
import com.hpu.airboard.host.FloatingOverlayWindowType
import com.hpu.airboard.host.floatingOverlayWindowFlags
import com.hpu.airboard.host.floatingOverlayWindowType
import com.hpu.airboard.host.hasFinishedStrokeFrom
import com.hpu.airboard.host.isFloatingOverlaySupported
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
    /** 悬浮层窗口是否已附加到 WindowManager（即使被用户临时隐藏）。 */
    val attached: Boolean = false,
    /** 方案 C 兜底开关：用户主动隐藏悬浮层（默认 false，不隐藏）。 */
    val hidden: Boolean = false,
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
 *   - 模式只能由用户点击工具栏“编辑 / 完成”显式切换，不自动切换；
 * - 工具栏（方案 T1-a）：独立小 `WindowManager` 窗口（`TYPE_APPLICATION_OVERLAY`、`FLAG_NOT_FOCUSABLE |
 *   FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_HARDWARE_ACCELERATED`），
 *   贴屏幕右下角（宽约 292dp、高约 108dp），在任何 App 上都能看到并点击；工具栏内容见 [OverlayToolbarView]；
 * - 采集隔离（方案 A，已采用）：**不使用 `FLAG_SECURE`**。实测全屏 `FLAG_SECURE` 悬浮窗在 Android 9 真机与
 *   Android 15 模拟器上都会让 MediaProjection 采集整屏黑屏（`SurfaceFlinger: FB is protected`），
 *   因此接受悬浮层上的标注**以及工具栏**被采集进 `/frame.jpg`（浏览器端会出现与本地 canvas 重合的二次渲染）；
 * - 版本支持（Phase 3-2 子批次 0 恢复）：Android 8.0（API 26，与 minSdk 一致）及以上均启用悬浮层；
 *   API 25 及以下仅保留安全拒绝兜底（minSdk 26 下不可达）；
 * - 隐藏兜底：用户可通过“隐藏悬浮层”开关把主视图置为 `GONE` 并一并移除工具栏窗口（不默认启用）；
 *   隐藏前自动退出绘制模式，避免不可见悬浮层继续拦截触摸。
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

    // 工具栏窗口（方案 T1-a）
    private var appContextRef: Context? = null
    private var toolbarView: OverlayToolbarView? = null
    private var toolbarParams: WindowManager.LayoutParams? = null

    // 本地绘制
    private var controllerRef: AirBoardController? = null
    private var drawState: FloatingOverlayDrawState = FloatingOverlayDrawState()

    /** 悬浮层窗口当前是否已附加（供服务/调试判断）。 */
    val isAttached: Boolean get() = overlayView != null

    /** 当前是否处于绘制模式（供调试/测试观察；仅进程内状态）。 */
    val isDrawingMode: Boolean get() = drawState.isDrawing

    /** 当前系统版本是否支持悬浮批注层（Android 8.0 / API 26 及以上，与 minSdk 一致）。 */
    val isSupported: Boolean get() = isFloatingOverlaySupported(Build.VERSION.SDK_INT)

    private val toolbarListener = object : OverlayToolbarView.Listener {
        override fun onToggleMode() {
            setDrawingMode(!drawState.isDrawing)
        }

        override fun onSelectTool(tool: Tool) {
            updateDrawState(drawState.selectTool(tool))
        }

        override fun onSelectLineWidth(lineWidth: Int) {
            updateDrawState(drawState.selectLineWidth(lineWidth))
        }

        override fun onUndo() {
            // 与浏览器 undo 语义一致：只撤销自己（本地 clientId）最近一条已完成笔画，不影响进行中笔画；
            // 无可撤销笔画时本地拦截，不发送 undo（规范 2.6 / 3.4）
            if (!drawState.canUndo) return
            controllerRef?.submitLocalUndo()
        }

        override fun onClear() {
            // 与浏览器 clear_all 语义一致：结束当前手势后清空全部标注
            overlayView?.finishActiveGesture()
            controllerRef?.submitLocalClear()
        }
    }

    /** 悬浮层画布触摸回调 → 控制器本地提交入口。 */
    private val strokeListener = object : OverlayStrokeListener {
        override fun onStrokeStart(point: Point, tool: Tool, lineWidth: Int) {
            controllerRef?.submitLocalDrawStart(tool, lineWidth, point)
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
                it.copy(supported = false, permissionGranted = false, attached = false, hidden = false)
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
                hidden = if (granted) current.hidden else false,
                message = if (granted) null else current.message,
            )
        }
    }

    /**
     * 开启悬浮批注层（仅由用户点击触发）。
     *
     * 未授权、系统不支持或 `addView` 失败时不抛异常：返回 false 并在 [FloatingOverlayState.message] 给出明确提示。
     * 已附加但处于“隐藏”状态时，等价于恢复显示。
     * 成功时一并附加右下角工具栏窗口（工具栏附加失败不影响观看，仅无工具栏）。
     * API 25 及以下（minSdk 26 后不可达）安全拒绝并返回 false，不抛异常、不添加窗口。
     */
    fun show(context: Context, controller: AirBoardController): Boolean {
        if (!isSupported) {
            _state.update {
                it.copy(
                    supported = false,
                    attached = false,
                    hidden = false,
                    message = FLOATING_OVERLAY_UNSUPPORTED_MESSAGE,
                )
            }
            return false
        }
        val appContext = context.applicationContext
        if (overlayView != null) {
            setHidden(false)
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
        drawState = FloatingOverlayDrawState()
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
        attachToolbar()
        _state.update {
            it.copy(permissionGranted = granted, attached = true, hidden = false, message = null)
        }
        return true
    }

    /**
     * 进入 / 退出绘制模式（仅由工具栏“编辑 / 完成”触发，或隐藏/关闭时自动退出）。
     *
     * 只更新主悬浮窗 `flags` + `updateViewLayout`，不重建窗口；退出时自动收尾进行中笔画并恢复触摸穿透。
     */
    fun setDrawingMode(drawing: Boolean) {
        val view = overlayView ?: return
        if (drawState.isDrawing == drawing) return
        if (!drawing) {
            view.finishActiveGesture()
        }
        drawState = if (drawing) drawState.enterDrawing() else drawState.exitDrawing()
        applyDrawStateToViews()
        applyOverlayTouchability()
    }

    /** 关闭悬浮批注层并移除窗口（用户点击“关闭悬浮批注层”或共享停止时调用）。幂等。 */
    fun hide() {
        detachInternal()
        _state.update { it.copy(attached = false, hidden = false) }
    }

    /**
     * 方案 C：隐藏 / 恢复悬浮层（保持窗口与监听，仅切换视图可见性；默认不隐藏）。
     * 隐藏时一并退出绘制模式并移除工具栏窗口；恢复时重新附加工具栏并刷新当前状态。
     */
    fun setHidden(hidden: Boolean) {
        if (!isSupported) return
        val view = overlayView ?: return
        if (_state.value.hidden == hidden) return
        if (hidden) {
            if (drawState.isDrawing) setDrawingMode(false)
            detachToolbar()
        }
        view.visibility = if (hidden) View.GONE else View.VISIBLE
        if (!hidden) {
            attachToolbar()
            applyDrawStateToViews()
        }
        _state.update { it.copy(hidden = hidden) }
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
        _state.update { it.copy(attached = false, hidden = false, message = null) }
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
        toolbarView?.render(drawState)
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
        // 收尾进行中笔画（若控制器仍在运行会补发 draw_end，避免悬挂未完成笔画）
        overlayView?.finishActiveGesture()
        collectJob?.cancel()
        collectJob = null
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
    // 工具栏窗口（方案 T1-a：独立小窗口，贴屏幕右下角）
    // ------------------------------------------------------------------------

    private fun attachToolbar() {
        val manager = windowManager ?: return
        val appContext = appContextRef ?: return
        if (toolbarView != null) return
        val toolbar = OverlayToolbarView(appContext).apply {
            listener = toolbarListener
            render(drawState)
        }
        toolbar.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val width = toolbar.measuredWidth.coerceAtLeast(1)
        val height = toolbar.measuredHeight.coerceAtLeast(1)
        val params = buildToolbarLayoutParams(manager, width, height)
        val added = runCatching { manager.addView(toolbar, params) }
        if (added.isFailure) {
            // 工具栏附加失败不崩溃：悬浮层仍可作为观看模式使用
            return
        }
        toolbarView = toolbar
        toolbarParams = params
    }

    private fun detachToolbar() {
        val view = toolbarView
        val manager = windowManager
        toolbarView = null
        toolbarParams = null
        if (view != null && manager != null) {
            runCatching { manager.removeViewImmediate(view) }
        }
    }

    private fun updateToolbarPosition() {
        val manager = windowManager ?: return
        val view = toolbarView ?: return
        val params = toolbarParams ?: return
        val (screenWidth, screenHeight) = currentScreenSize(manager)
        if (screenWidth <= 0 || screenHeight <= 0) return
        val margin = dp(TOOLBAR_MARGIN_DP)
        val bottomMargin = dp(TOOLBAR_BOTTOM_MARGIN_DP)
        params.x = (screenWidth - params.width - margin).coerceAtLeast(0)
        params.y = (screenHeight - params.height - bottomMargin).coerceAtLeast(0)
        runCatching { manager.updateViewLayout(view, params) }
    }

    private fun buildToolbarLayoutParams(manager: WindowManager, width: Int, height: Int): WindowManager.LayoutParams {
        val type = resolveWindowType()
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        val (screenWidth, screenHeight) = currentScreenSize(manager)
        val margin = dp(TOOLBAR_MARGIN_DP)
        val bottomMargin = dp(TOOLBAR_BOTTOM_MARGIN_DP)
        return WindowManager.LayoutParams(width, height, type, flags, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth - width - margin).coerceAtLeast(0)
            y = (screenHeight - height - bottomMargin).coerceAtLeast(0)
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

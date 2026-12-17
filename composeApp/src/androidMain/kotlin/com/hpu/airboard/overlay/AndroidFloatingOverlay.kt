package com.hpu.airboard.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.FLOATING_OVERLAY_UNSUPPORTED_MESSAGE
import com.hpu.airboard.host.FloatingOverlayRefresh
import com.hpu.airboard.host.FloatingOverlayWindowType
import com.hpu.airboard.host.floatingOverlayWindowFlags
import com.hpu.airboard.host.floatingOverlayWindowType
import com.hpu.airboard.host.isFloatingOverlaySupported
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
 * 窗口设计（Phase 3-1 观看模式）：
 * - 类型：API 26+ `TYPE_APPLICATION_OVERLAY`，旧版本回退 `TYPE_PHONE`；
 * - 尺寸：`MATCH_PARENT × MATCH_PARENT`，覆盖整个显示区（含状态栏/导航栏/挖孔：`FLAG_LAYOUT_IN_SCREEN`、
 *   `FLAG_LAYOUT_NO_LIMITS`、`fitInsetsTypes = 0`、`layoutInDisplayCutoutMode`），完全透明（`PixelFormat.TRANSLUCENT`）；
 * - 交互：`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE`，观看模式不拦截系统触摸，触摸穿透到底下的应用；
 * - 采集隔离（方案 A，已采用）：**不使用 `FLAG_SECURE`**。实测全屏 `FLAG_SECURE` 悬浮窗在 Android 9 真机与
 *   Android 15 模拟器上都会让 MediaProjection 采集整屏黑屏（`SurfaceFlinger: FB is protected`），
 *   因此接受悬浮层上的标注被采集进 `/frame.jpg`（浏览器端会出现与本地 canvas 重合的二次渲染）；
 * - 版本支持（Phase 3-2 子批次 0 恢复）：Android 8.0（API 26，与 minSdk 一致）及以上均启用悬浮层；
 *   API 25 及以下仅保留安全拒绝兜底（minSdk 26 下不可达）；
 * - 隐藏兜底：用户可通过“隐藏悬浮层”开关把视图置为 `GONE`（不默认启用）。
 *
 * 生命周期：
 * - 仅由用户在共享中主动点击“开启悬浮批注层”时调用 [show]（不自动展示）；
 * - 窗口通过 [Context.getApplicationContext] 附加到 WindowManager，与 Activity 生命周期无关：
 *   应用退到后台 / Activity 销毁时悬浮层保留（共享继续）；
 * - 共享停止或系统结束投影时 `ScreenCaptureService.onDestroy` 调用 [onSharingStopped] 自动移除；
 * - 屏幕旋转 / 分辨率变化由 `ScreenCaptureService.onConfigurationChanged` 调用 [onDisplayChanged] 重新布局。
 *
 * 渲染：收集 `AirBoardServer.strokes`（[StateFlow]，由 WS 广播驱动），整层重绘但按
 * [FloatingOverlayRefresh] 限流到 30fps，仅在主线程 `invalidate`；与采集线程（HandlerThread）和
 * 编码线程（Dispatchers.Default）无共享锁，互不竞争。
 *
 * 线程约束：本对象所有公开方法都必须在主线程调用（Activity.onResume、Compose 点击、Service 生命周期回调）。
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

    /** 悬浮层窗口当前是否已附加（供服务/调试判断）。 */
    val isAttached: Boolean get() = overlayView != null

    /** 当前系统版本是否支持悬浮批注层（Android 8.0 / API 26 及以上，与 minSdk 一致）。 */
    val isSupported: Boolean get() = isFloatingOverlaySupported(Build.VERSION.SDK_INT)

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
     * API 25 及以下（minSdk 26 后不可达）安全拒绝并返回 false，不抛异常、不添加窗口。
     */
    fun show(context: Context, strokes: StateFlow<StrokeSnapshot>): Boolean {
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
        val view = BoardOverlayView(appContext)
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
        startCollecting(strokes, view)
        _state.update {
            it.copy(permissionGranted = granted, attached = true, hidden = false, message = null)
        }
        return true
    }

    /** 关闭悬浮批注层并移除窗口（用户点击“关闭悬浮批注层”或共享停止时调用）。幂等。 */
    fun hide() {
        detachInternal()
        _state.update { it.copy(attached = false, hidden = false) }
    }

    /**
     * 方案 C：隐藏 / 恢复悬浮层（保持窗口与监听，仅切换视图可见性；默认不隐藏）。
     * 隐藏后悬浮层不绘制任何内容，屏幕上不显示标注。
     */
    fun setHidden(hidden: Boolean) {
        if (!isSupported) return
        val view = overlayView ?: return
        if (_state.value.hidden == hidden) return
        view.visibility = if (hidden) View.GONE else View.VISIBLE
        _state.update { it.copy(hidden = hidden) }
    }

    /**
     * 屏幕旋转 / 分辨率变化时由 `ScreenCaptureService.onConfigurationChanged` 调用：
     * 重新应用全屏布局参数并触发按新尺寸重绘（标注使用归一化坐标，自动适配新方向）。
     */
    fun onDisplayChanged() {
        val manager = windowManager ?: return
        val view = overlayView ?: return
        val params = layoutParams ?: return
        runCatching { manager.updateViewLayout(view, params) }
        view.requestLayout()
        view.invalidate()
    }

    /**
     * 停止共享（用户点“停止共享”/通知停止，或系统结束投影）时由 `ScreenCaptureService.onDestroy` 调用：
     * 自动移除悬浮层并重置状态。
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

    private fun detachInternal() {
        collectJob?.cancel()
        collectJob = null
        val view = overlayView
        val manager = windowManager
        overlayView = null
        windowManager = null
        layoutParams = null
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
            }
        }
    }

    private fun buildLayoutParams(): WindowManager.LayoutParams {
        // 窗口类型：API 26+ 一律 TYPE_APPLICATION_OVERLAY（含 API 26/27；TYPE_PHONE 在 Android 8.0+
        // 对 targetSdk ≥ 26 的应用会抛 BadTokenException）；仅 API < 26 回退 TYPE_PHONE（minSdk 26 下不可达）。
        val type = when (floatingOverlayWindowType(Build.VERSION.SDK_INT)) {
            FloatingOverlayWindowType.APPLICATION_OVERLAY -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

            FloatingOverlayWindowType.PHONE -> {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
        }
        // 方案 A：不使用 FLAG_SECURE（会整屏保护导致 MediaProjection 黑屏），其余标志不变
        val policy = floatingOverlayWindowFlags(Build.VERSION.SDK_INT)
        var flags = 0
        if (policy.notFocusable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (policy.notTouchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (policy.layoutInScreen) flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (policy.layoutNoLimits) flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (policy.hardwareAccelerated) flags = flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (policy.secure) flags = flags or WindowManager.LayoutParams.FLAG_SECURE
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

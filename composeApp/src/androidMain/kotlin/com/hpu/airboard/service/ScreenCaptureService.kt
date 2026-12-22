package com.hpu.airboard.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import com.hpu.airboard.MainActivity
import com.hpu.airboard.R
import com.hpu.airboard.capture.AndroidScreenCapture
import com.hpu.airboard.capture.CaptureStartResult
import com.hpu.airboard.host.AirBoardRuntime
import com.hpu.airboard.host.OverlayNotificationAction
import com.hpu.airboard.host.overlayNotificationStateFor
import com.hpu.airboard.overlay.AndroidFloatingOverlay
import com.hpu.airboard.overlay.openOverlaySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 屏幕共享前台服务（`foregroundServiceType="mediaProjection"`）。
 *
 * 启动顺序（Android 14+ 强制要求）：
 * 1. Activity 通过 MediaProjection 授权弹窗拿到 resultCode / data；
 * 2. 本服务 `onStartCommand` 中先 `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)`；
 * 3. 再调用 [AndroidScreenCapture.beginProjection] 创建 MediaProjection 与 VirtualDisplay。
 *
 * 停止：首页「停止共享」或通知上的「停止共享」→ `stopService` → `onDestroy` 释放采集资源。
 * 系统结束投影（状态栏停止共享/权限被回收）由 MediaProjection.Callback.onStop 回调 `stopSelf()`。
 * 服务不返回 START_STICKY：进程被杀后 MediaProjection 授权已失效，必须由用户重新点击开始共享。
 *
 * 全屏悬浮批注层（Phase 3-1）：由本服务生命周期承载——共享中用户在首页主动开启后才附加窗口；
 * 应用退到后台时服务存活、悬浮层保留；`onConfigurationChanged` 通知悬浮层随屏幕旋转/分辨率变化重新布局；
 * `onDestroy`（用户停止共享或系统结束投影）统一移除悬浮层，避免标注残留。
 *
 * 通知栏悬浮工具栏快捷操作（组 18 起只管工具栏，不体现批注层状态）：通知常驻两个纯文字 Action——
 * 动态 Action 1（授权 / 开启 / 隐藏工具栏 / 显示工具栏）与固定 Action 2「停止共享」；
 * ContentText 同步展示悬浮工具栏当前状态（映射见 [overlayNotificationStateFor]）。
 * 服务监听 [AndroidFloatingOverlay.state]，状态变化后经 100ms 合并节流在主线程刷新通知；
 * 未授权时低频检查系统悬浮窗权限，用户从设置页授权返回桌面后无需回到 App 即可自动刷新。
 */
class ScreenCaptureService : Service() {

    companion object {
        private const val ACTION_START = "com.hpu.airboard.action.START_CAPTURE"
        private const val ACTION_STOP = "com.hpu.airboard.action.STOP_CAPTURE"
        private const val ACTION_OVERLAY = "com.hpu.airboard.action.OVERLAY_OPERATION"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "airboard_capture"
        private const val NOTIFICATION_ID = 1001

        /** 通知刷新合并窗口：100ms 内的多次状态变化只触发一次 `notify`。 */
        private const val NOTIFICATION_REFRESH_THROTTLE_MS = 100L

        /** 未授权时检查系统悬浮窗权限的间隔（用户从“去设置授权”返回桌面后自动刷新通知）。 */
        private const val OVERLAY_PERMISSION_WATCH_INTERVAL_MS = 1000L

        /** 启动前台服务并把系统录屏授权结果交给它（调用前必须先取得用户授权）。 */
        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(intent)
        }

        /** 停止前台服务（触发 onDestroy → 释放采集资源）。 */
        fun stop(context: Context) {
            context.stopService(Intent(context, ScreenCaptureService::class.java))
        }
    }

    /** 通知状态收集、节流刷新与权限轮询统一在主线程调度（Service 生命周期回调本身也在主线程）。 */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var foregroundStarted = false
    private var overlayStateJob: Job? = null
    private var refreshJob: Job? = null
    private var permissionWatchJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> {
                AndroidScreenCapture.instance.stopCaptureNow()
                stopSelfSafely()
            }
            ACTION_OVERLAY -> handleOverlayAction()
            else -> stopSelfSafely()
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        // 通知文案依赖悬浮窗权限：进入前台构建首条通知前先同步一次系统授权状态
        AndroidFloatingOverlay.refreshPermission(applicationContext)
        // 必须先进入前台（带 mediaProjection 类型），之后才能创建 MediaProjection
        if (!startAsForeground()) {
            stopSelfSafely()
            return
        }
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelfSafely()
            return
        }
        val result = AndroidScreenCapture.instance.beginProjection(
            context = applicationContext,
            resultCode = resultCode,
            data = data,
            onSystemStop = { stopSelfSafely() },
        )
        if (result !is CaptureStartResult.Started) {
            stopSelfSafely()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Android 14+ 由 MediaProjection.Callback.onCapturedContentResize 处理；旧版本在这里处理横竖屏切换
        AndroidScreenCapture.instance.resizeToDisplay(this)
        // 悬浮批注层随屏幕旋转 / 分辨率变化重新布局并重绘（归一化坐标自动适配新方向）
        AndroidFloatingOverlay.onDisplayChanged()
    }

    override fun onDestroy() {
        foregroundStarted = false
        serviceScope.cancel()
        // 停止共享 / 系统结束投影：先移除悬浮批注层，避免标注残留在屏幕上
        AndroidFloatingOverlay.onSharingStopped()
        AndroidScreenCapture.instance.stopCaptureNow()
        runCatching { stopForegroundWithRemove() }
        super.onDestroy()
    }

    private fun startAsForeground(): Boolean {
        return try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
            observeOverlayState()
            true
        } catch (t: Throwable) {
            // Android 12+ 后台启动限制或权限缺失时可能抛出异常：安全退出，不静默采集
            false
        }
    }

    private fun stopSelfSafely() {
        foregroundStarted = false
        refreshJob?.cancel()
        refreshJob = null
        runCatching { stopForegroundWithRemove() }
        runCatching { stopSelf() }
    }

    private fun stopForegroundWithRemove() {
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    // ------------------------------------------------------------------------
    // 通知栏悬浮批注层快捷操作
    // ------------------------------------------------------------------------

    /**
     * 处理通知 Action 1（动态，围绕悬浮工具栏）：先同步最新悬浮窗权限，再按当前状态分派到
     * 去设置授权 / 开启悬浮层 / 隐藏工具栏 / 显示工具栏（纯本地，批注层保留、不广播浏览器）。
     */
    private fun handleOverlayAction() {
        // 用户可能刚从系统设置授权返回：先刷新权限与窗口状态，避免按旧状态执行
        AndroidFloatingOverlay.refreshPermission(applicationContext)
        val overlayState = AndroidFloatingOverlay.state.value
        val notificationState = overlayNotificationStateFor(
            hasPermission = overlayState.permissionGranted,
            toolbarEnabled = overlayState.attached,
            toolbarVisible = overlayState.attached && !overlayState.toolbarHidden,
        )
        when (notificationState.action) {
            OverlayNotificationAction.GRANT_PERMISSION -> {
                // Service 非 Activity：openOverlaySettings 内部会补 FLAG_ACTIVITY_NEW_TASK（优先带包名）
                if (!openOverlaySettings(this)) {
                    AndroidFloatingOverlay.reportMessage(
                        "无法打开系统设置，请手动前往：系统设置 → 应用 → 特殊应用权限 → 显示在其他应用上层",
                    )
                }
            }

            OverlayNotificationAction.ENABLE -> {
                AndroidFloatingOverlay.show(applicationContext, AirBoardRuntime.controller)
            }

            OverlayNotificationAction.HIDE_TOOLBAR -> AndroidFloatingOverlay.setToolbarHidden(true)

            OverlayNotificationAction.SHOW_TOOLBAR -> AndroidFloatingOverlay.setToolbarHidden(false)
        }
        // 状态可能未变化（例如 show 失败或与当前一致）：仍确保通知刷新一次
        scheduleNotificationRefresh()
    }

    /** 订阅悬浮层状态（attached / hidden / permissionGranted）：变化后合并节流刷新通知。 */
    private fun observeOverlayState() {
        overlayStateJob?.cancel()
        overlayStateJob = serviceScope.launch {
            AndroidFloatingOverlay.state.collect { overlayState ->
                updatePermissionWatch(overlayState.permissionGranted)
                scheduleNotificationRefresh()
            }
        }
    }

    /**
     * 未授权时低频检查系统悬浮窗权限：用户点击通知“去设置授权”完成授权并返回桌面后，
     * 无需回到 App 也能触发 state 更新与通知刷新；已授权 / 服务停止时立即取消轮询。
     */
    private fun updatePermissionWatch(permissionGranted: Boolean) {
        if (permissionGranted) {
            permissionWatchJob?.cancel()
            permissionWatchJob = null
            return
        }
        if (permissionWatchJob?.isActive == true) return
        permissionWatchJob = serviceScope.launch {
            while (isActive) {
                delay(OVERLAY_PERMISSION_WATCH_INTERVAL_MS)
                val granted = runCatching { Settings.canDrawOverlays(applicationContext) }.getOrDefault(false)
                if (granted) {
                    AndroidFloatingOverlay.refreshPermission(applicationContext)
                    break
                }
            }
        }
    }

    /** 合并 100ms 内的多次状态变化为一次通知刷新（主线程执行）。 */
    private fun scheduleNotificationRefresh() {
        if (!foregroundStarted) return
        if (refreshJob?.isActive == true) return
        refreshJob = serviceScope.launch {
            delay(NOTIFICATION_REFRESH_THROTTLE_MS)
            refreshJob = null
            updateNotification()
        }
    }

    /** 用最新悬浮层状态重建并更新前台通知（同 NOTIFICATION_ID，已存在通知原地刷新）。 */
    private fun updateNotification() {
        if (!foregroundStarted) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val overlayState = AndroidFloatingOverlay.state.value
        val overlayNotification = overlayNotificationStateFor(
            hasPermission = overlayState.permissionGranted,
            toolbarEnabled = overlayState.attached,
            toolbarVisible = overlayState.attached && !overlayState.toolbarHidden,
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 纯文字 Action：icon 传 null（不新增 drawable / 图标库）
        val stopAction = Notification.Action.Builder(
            null,
            getString(R.string.notification_action_stop),
            stopIntent,
        ).build()
        val overlayIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, ScreenCaptureService::class.java).setAction(ACTION_OVERLAY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val overlayAction = Notification.Action.Builder(
            null,
            overlayNotification.actionTitle,
            overlayIntent,
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_airboard)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(overlayNotification.contentText)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(overlayAction)
            .addAction(stopAction)
            .build()
    }
}

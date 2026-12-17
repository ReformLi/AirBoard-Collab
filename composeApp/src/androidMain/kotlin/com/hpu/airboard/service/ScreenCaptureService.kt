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
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import com.hpu.airboard.MainActivity
import com.hpu.airboard.R
import com.hpu.airboard.capture.AndroidScreenCapture
import com.hpu.airboard.capture.CaptureStartResult
import com.hpu.airboard.overlay.AndroidFloatingOverlay

/**
 * 屏幕共享前台服务（`foregroundServiceType="mediaProjection"`）。
 *
 * 启动顺序（Android 14+ 强制要求）：
 * 1. Activity 通过 MediaProjection 授权弹窗拿到 resultCode / data；
 * 2. 本服务 `onStartCommand` 中先 `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)`；
 * 3. 再调用 [AndroidScreenCapture.beginProjection] 创建 MediaProjection 与 VirtualDisplay。
 *
 * 停止：首页「停止共享」或通知上的「停止」→ `stopService` → `onDestroy` 释放采集资源。
 * 系统结束投影（状态栏停止共享/权限被回收）由 MediaProjection.Callback.onStop 回调 `stopSelf()`。
 * 服务不返回 START_STICKY：进程被杀后 MediaProjection 授权已失效，必须由用户重新点击开始共享。
 *
 * 全屏悬浮批注层（Phase 3-1）：由本服务生命周期承载——共享中用户在首页主动开启后才附加窗口；
 * 应用退到后台时服务存活、悬浮层保留；`onConfigurationChanged` 通知悬浮层随屏幕旋转/分辨率变化重新布局；
 * `onDestroy`（用户停止共享或系统结束投影）统一移除悬浮层，避免标注残留。
 */
class ScreenCaptureService : Service() {

    companion object {
        private const val ACTION_START = "com.hpu.airboard.action.START_CAPTURE"
        private const val ACTION_STOP = "com.hpu.airboard.action.STOP_CAPTURE"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "airboard_capture"
        private const val NOTIFICATION_ID = 1001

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
            else -> stopSelfSafely()
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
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
            true
        } catch (t: Throwable) {
            // Android 12+ 后台启动限制或权限缺失时可能抛出异常：安全退出，不静默采集
            false
        }
    }

    private fun stopSelfSafely() {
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
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            getString(R.string.notification_action_stop),
            stopIntent,
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_airboard)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(stopAction)
            .build()
    }
}

package com.hpu.airboard.host

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.hpu.airboard.capture.CaptureStartResult
import com.hpu.airboard.service.ScreenCaptureService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 组合内 ActivityResult 启动器与挂起请求之间的桥（同一实例跨重组复用）。 */
private class AndroidSharingBridge {
    var launchProjection: (() -> Unit)? = null
    var launchNotificationRequest: (() -> Unit)? = null
    var projectionResult: CompletableDeferred<Boolean>? = null
    var notificationResult: CompletableDeferred<Boolean>? = null
}

private class AndroidSharingHost(
    private val appContext: Context,
    private val bridge: AndroidSharingBridge,
) : SharingHost {

    override suspend fun requestScreenCapture(): CaptureStartResult {
        // Android 13+ 先请求通知权限；拒绝不阻塞共享（仅前台服务通知不可见），最多等待 10 秒
        if (Build.VERSION.SDK_INT >= 33 &&
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            val permissionDeferred = CompletableDeferred<Boolean>()
            bridge.notificationResult = permissionDeferred
            val launched = withContext(Dispatchers.Main.immediate) {
                val launch = bridge.launchNotificationRequest
                if (launch == null) {
                    bridge.notificationResult = null
                    false
                } else {
                    launch()
                    true
                }
            }
            if (launched) {
                withTimeoutOrNull(10_000L) { permissionDeferred.await() }
            }
        }

        // 请求系统录屏授权：必须由用户主动点击后触发，用户可随时取消/拒绝
        val projectionDeferred = CompletableDeferred<Boolean>()
        bridge.projectionResult = projectionDeferred
        val launchedProjection = withContext(Dispatchers.Main.immediate) {
            val launch = bridge.launchProjection
            if (launch == null) {
                bridge.projectionResult = null
                false
            } else {
                launch()
                true
            }
        }
        if (!launchedProjection) {
            return CaptureStartResult.Failure("当前界面无法发起录屏授权请求，请回到首页重试")
        }
        val granted = withTimeoutOrNull(PROJECTION_CONSENT_TIMEOUT_MS) { projectionDeferred.await() } ?: false
        return if (granted) CaptureStartResult.Started else CaptureStartResult.PermissionRequired
    }

    override suspend fun stopScreenCapture() {
        runCatching { ScreenCaptureService.stop(appContext) }
    }

    private companion object {
        const val PROJECTION_CONSENT_TIMEOUT_MS: Long = 300_000L
    }
}

@Composable
actual fun rememberSharingHost(): SharingHost {
    val appContext = LocalContext.current.applicationContext
    val bridge = remember { AndroidSharingBridge() }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val deferred = bridge.projectionResult
        bridge.projectionResult = null
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            // 用户已确认授权：启动 mediaProjection 前台服务（服务内先 startForeground 再创建 MediaProjection）
            val started = runCatching {
                ScreenCaptureService.start(appContext, result.resultCode, data)
            }.isSuccess
            deferred?.complete(started)
        } else {
            // 用户取消或拒绝授权：不启动任何采集/服务
            deferred?.complete(false)
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val deferred = bridge.notificationResult
        bridge.notificationResult = null
        deferred?.complete(granted)
    }

    SideEffect {
        bridge.launchProjection = {
            val manager = appContext.getSystemService(MediaProjectionManager::class.java)
            val intent = if (manager == null) {
                null
            } else {
                runCatching { manager.createScreenCaptureIntent() }.getOrNull()
            }
            if (intent == null) {
                bridge.projectionResult?.complete(false)
            } else {
                projectionLauncher.launch(intent)
            }
        }
        bridge.launchNotificationRequest = {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    return remember(appContext) { AndroidSharingHost(appContext, bridge) }
}

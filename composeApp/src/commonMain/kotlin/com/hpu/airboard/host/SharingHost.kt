package com.hpu.airboard.host

import androidx.compose.runtime.Composable
import com.hpu.airboard.capture.CaptureStartResult

/**
 * 平台“开始/停止共享”的桥接接口。
 *
 * 采集必须由用户在首页主动点击「开始共享」后触发；Android 需要先走系统录屏授权
 * （ActivityResult + MediaProjection 前台服务），Desktop 直接启动桌面采集。
 */
interface SharingHost {
    /**
     * 请求屏幕采集授权并启动平台采集。
     * - [CaptureStartResult.Started]：授权成功，平台采集已启动（或正在启动）；
     * - [CaptureStartResult.PermissionRequired]：用户取消/拒绝授权；
     * - [CaptureStartResult.Unsupported] / [CaptureStartResult.Failure]：平台不支持或启动失败。
     */
    suspend fun requestScreenCapture(): CaptureStartResult

    /** 停止平台采集（Android 同时停止前台服务）。重复调用应安全。 */
    suspend fun stopScreenCapture()
}

/** 创建与当前界面绑定的平台共享宿主（Android 使用 ActivityResult 启动器，Desktop 直接调用桌面采集）。 */
@Composable
expect fun rememberSharingHost(): SharingHost

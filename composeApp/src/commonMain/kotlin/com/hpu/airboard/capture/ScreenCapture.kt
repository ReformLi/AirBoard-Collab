package com.hpu.airboard.capture

import kotlinx.coroutines.flow.StateFlow

/** 采集生命周期状态（供首页服务/采集状态展示）。 */
sealed interface CaptureState {
    data object Idle : CaptureState
    data object Starting : CaptureState
    data object Running : CaptureState
    data object Stopped : CaptureState
    data class Error(val message: String) : CaptureState
}

/** start() 的结果；Android 的 MediaProjection 授权由平台实现内部/上层协调。 */
sealed interface CaptureStartResult {
    data object Started : CaptureStartResult
    data object PermissionRequired : CaptureStartResult
    data class Unsupported(val reason: String) : CaptureStartResult
    data class Failure(val message: String) : CaptureStartResult
}

/**
 * 跨平台屏幕采集抽象（commonMain）。
 *
 * 设计为“拉取最新帧”模型：实现方在内部用回调持续接收平台帧并只保留最新一张，
 * 上层编码协程按需调用 [latestFrame]；旧帧直接被覆盖，不排队、不积压。
 *
 * 具体实现由平台提供：
 * - Android：`AndroidScreenCapture`（后续接入 MediaProjection + VirtualDisplay + ImageReader(RGBA_8888)）
 * - Desktop：`DesktopScreenCapture`（后续接入 AWT Robot / 系统屏幕捕获）
 */
interface ScreenCapture {
    val state: StateFlow<CaptureState>

    /** 开始采集。Android 需要先取得用户录屏授权；拒绝授权时返回 [CaptureStartResult.PermissionRequired] 或 Failure。 */
    suspend fun start(): CaptureStartResult

    /** 停止采集并释放平台资源（VirtualDisplay / ImageReader / Image 等）。重复调用应安全。 */
    suspend fun stop()

    /** 返回当前最新一帧（没有则返回 null）；调用方不得长期持有并修改平台图像。 */
    fun latestFrame(): PlatformImage?

    /**
     * 采集节奏控制（Phase 3-2 按需推帧）：
     * - [paused] 为 true 时暂停帧产出（不更新 [latestFrame]，但保留最后一帧，供恢复时对比）；
     * - [minIntervalMs] 为两次接受新帧的最小间隔（毫秒），用于自适应降频（如 120ms / 1000ms）。
     *
     * 默认空实现，仅供不关心节奏控制的测试替身使用；平台实现需保证线程安全、幂等。
     */
    fun setCaptureMode(paused: Boolean, minIntervalMs: Long) {}
}

/** 创建平台默认采集实现。 */
expect fun createScreenCapture(): ScreenCapture

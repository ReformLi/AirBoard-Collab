package com.hpu.airboard.capture

import com.hpu.airboard.core.AppConfig

/**
 * 按需推帧的自适应频率状态机（commonMain 纯逻辑，desktopTest 直接覆盖）。
 *
 * - 连续 [AppConfig.ADAPTIVE_IDLE_AFTER_N_UNCHANGED] 次无变化后降频到 [AppConfig.ADAPTIVE_IDLE_INTERVAL_MS]（1fps）；
 * - 检测到变化立即恢复高频，并在随后 [AppConfig.ADAPTIVE_RECOVER_MS] 内保持高频
 *   （即使又连续无变化，也等恢复窗口结束后才允许再次降频）；
 * - [intervalMs] 同时用于采集端最小帧间隔与帧管线轮询间隔。
 */
class AdaptiveFramePacer(
    private val highIntervalMs: Long = HIGH_FREQ_INTERVAL_MS,
    private val lowIntervalMs: Long = LOW_FREQ_INTERVAL_MS,
    private val idleAfterNUnchanged: Int = AppConfig.ADAPTIVE_IDLE_AFTER_N_UNCHANGED,
    private val recoverMs: Long = AppConfig.ADAPTIVE_RECOVER_MS,
) {
    init {
        require(idleAfterNUnchanged > 0) { "idleAfterNUnchanged 必须大于 0" }
        require(highIntervalMs > 0L) { "highIntervalMs 必须大于 0" }
        require(lowIntervalMs > 0L) { "lowIntervalMs 必须大于 0" }
        require(recoverMs >= 0L) { "recoverMs 不能为负" }
    }

    /** 连续无变化帧计数（检测到变化时清零）。 */
    var unchangedCount: Int = 0
        private set

    /** 当前是否处于降频档。 */
    var lowFrequency: Boolean = false
        private set

    /** 变化后保持高频的截止时间（与传入的 nowMs 同一时基）。 */
    var highFrequencyUntilMs: Long = 0L
        private set

    /**
     * 记录一帧的对比结果。
     * @param nowMs 当前时刻（毫秒，单调时基或 epoch 均可，调用方保持一致）；
     * @param changed 该帧相对上一已编码帧是否发生显著变化。
     */
    fun onFrameCompared(nowMs: Long, changed: Boolean) {
        if (changed) {
            unchangedCount = 0
            highFrequencyUntilMs = nowMs + recoverMs
            lowFrequency = false
            return
        }
        unchangedCount += 1
        if (unchangedCount >= idleAfterNUnchanged && nowMs >= highFrequencyUntilMs) {
            lowFrequency = true
        }
    }

    /** 当前档位对应的帧间隔（毫秒）。 */
    fun intervalMs(): Long = if (lowFrequency) lowIntervalMs else highIntervalMs

    /** 重置为初始高频状态（重新开始共享 / 从暂停恢复时调用）。 */
    fun reset() {
        unchangedCount = 0
        lowFrequency = false
        highFrequencyUntilMs = 0L
    }

    companion object {
        /** 高频档：约 8fps，与既有帧管线轮询间隔一致。 */
        const val HIGH_FREQ_INTERVAL_MS: Long = 120L

        /** 低频档：静止 1fps（[AppConfig.ADAPTIVE_IDLE_INTERVAL_MS] = 1000ms）。 */
        val LOW_FREQ_INTERVAL_MS: Long = AppConfig.ADAPTIVE_IDLE_INTERVAL_MS
    }
}

/**
 * 无客户端暂停判定（commonMain 纯逻辑）。
 *
 * 判定条件：已认证 WS 客户端数为 0，且最近 [idleTimeoutMs] 内没有 `/status` 或 `/frame.jpg` 请求；
 * 连续空闲达到超时后进入暂停。任一“活动信号”（客户端连接或 HTTP 请求）到来时立即恢复。
 */
class CaptureIdleGate(
    private val idleTimeoutMs: Long = AppConfig.IDLE_PAUSE_TIMEOUT_MS,
) {
    init {
        require(idleTimeoutMs > 0L) { "idleTimeoutMs 必须大于 0" }
    }

    /** 当前是否处于“无客户端暂停”状态。 */
    var paused: Boolean = false
        private set

    /** 最近一次观察到活动信号的时刻（用于计算空闲时长）。 */
    var lastActiveAtMs: Long = 0L
        private set

    /** 帧管线启动时调用：以当前时刻作为空闲计时起点。 */
    fun onPipelineStarted(nowMs: Long) {
        lastActiveAtMs = nowMs
        paused = false
    }

    /**
     * 更新暂停状态。
     *
     * @param nowMs 当前时刻（毫秒，与 [onPipelineStarted] / [lastHttpActivityMs] 同一时基）；
     * @param hasClients 当前是否有已认证的 WS 客户端（`clientCount > 0`）；
     * @param lastHttpActivityMs 最近一次 `/status` 或 `/frame.jpg` 请求时刻（0 表示从未收到）。
     * @return true 表示应暂停采集与编码。
     */
    fun update(nowMs: Long, hasClients: Boolean, lastHttpActivityMs: Long): Boolean {
        val recentHttp = lastHttpActivityMs > 0L && nowMs - lastHttpActivityMs < idleTimeoutMs
        if (hasClients) {
            lastActiveAtMs = nowMs
            paused = false
        } else if (recentHttp) {
            if (lastHttpActivityMs > lastActiveAtMs) lastActiveAtMs = lastHttpActivityMs
            paused = false
        } else if (!paused && nowMs - lastActiveAtMs >= idleTimeoutMs) {
            paused = true
        }
        return paused
    }
}

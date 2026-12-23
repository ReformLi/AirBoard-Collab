package com.hpu.airboard.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 按需推帧状态机测试（Phase 3-2，纯逻辑）：
 * 1. 自适应频率：连续 10 次无变化降频（120ms → 1000ms，1fps），检测到变化立即恢复高频并清零计数；
 * 2. 恢复窗口：变化后 5 秒内即使连续无变化也保持高频，窗口结束后才允许降频；
 * 3. 无客户端暂停：15 秒无 WS 客户端且无 HTTP 请求后暂停；客户端连接或 HTTP 请求到来立即恢复。
 */
class FramePushPolicyTest {

    @Test
    fun adaptivePacerLowersAfterNUnchangedAndRecoversOnChange() {
        val pacer = AdaptiveFramePacer()
        assertEquals(120L, pacer.intervalMs(), "初始为高频 120ms（约 8fps）")
        assertEquals(1000L, AdaptiveFramePacer.LOW_FREQ_INTERVAL_MS, "1fps 对应 1000ms")

        for (i in 1..9) {
            pacer.onFrameCompared(nowMs = i * 100L, changed = false)
            assertFalse(pacer.lowFrequency, "第 $i 次无变化尚未达到 N=10，保持高频")
            assertEquals(i, pacer.unchangedCount)
        }
        pacer.onFrameCompared(nowMs = 10_000L, changed = false)
        assertTrue(pacer.lowFrequency, "连续第 10 次无变化应降频")
        assertEquals(10, pacer.unchangedCount)
        assertEquals(1000L, pacer.intervalMs(), "降频后间隔 1000ms")

        pacer.onFrameCompared(nowMs = 10_100L, changed = true)
        assertFalse(pacer.lowFrequency, "检测到变化应立即恢复高频")
        assertEquals(0, pacer.unchangedCount, "变化后无变化计数清零")
        assertEquals(120L, pacer.intervalMs())
        assertEquals(15_100L, pacer.highFrequencyUntilMs, "变化后保持高频 5 秒")
    }

    @Test
    fun adaptivePacerKeepsHighFrequencyDuringRecoverWindow() {
        val pacer = AdaptiveFramePacer()
        pacer.onFrameCompared(nowMs = 1_000L, changed = true)
        assertEquals(6_000L, pacer.highFrequencyUntilMs)

        // 5 秒恢复窗口内连续 12 次无变化：仍保持高频
        repeat(12) { i ->
            pacer.onFrameCompared(nowMs = 1_000L + (i + 1) * 120L, changed = false)
        }
        assertFalse(pacer.lowFrequency, "恢复窗口内不降频")
        assertEquals(120L, pacer.intervalMs())

        // 恢复窗口结束（now >= highFrequencyUntilMs）后再次无变化才允许降频
        pacer.onFrameCompared(nowMs = 6_000L, changed = false)
        assertTrue(pacer.lowFrequency)
        assertEquals(1000L, pacer.intervalMs())

        // reset 回到初始高频状态（暂停恢复 / 重新开始共享）
        pacer.reset()
        assertFalse(pacer.lowFrequency)
        assertEquals(0, pacer.unchangedCount)
        assertEquals(120L, pacer.intervalMs())
    }

    @Test
    fun idleGatePausesAfterTimeoutAndResumesOnClientOrHttp() {
        val gate = CaptureIdleGate()
        gate.onPipelineStarted(1_000L)
        assertFalse(gate.update(nowMs = 15_999L, hasClients = false, lastHttpActivityMs = 0L))
        assertTrue(
            gate.update(nowMs = 16_000L, hasClients = false, lastHttpActivityMs = 0L),
            "无客户端且无 HTTP 请求 15 秒后应暂停",
        )

        // 客户端连接：立即恢复
        assertFalse(gate.update(nowMs = 16_100L, hasClients = true, lastHttpActivityMs = 0L))
        assertFalse(gate.update(nowMs = 20_000L, hasClients = true, lastHttpActivityMs = 0L))
        // 客户端断开后重新计时：15 秒内不暂停，满 15 秒暂停
        assertFalse(gate.update(nowMs = 20_100L, hasClients = false, lastHttpActivityMs = 0L))
        assertFalse(gate.update(nowMs = 34_999L, hasClients = false, lastHttpActivityMs = 0L))
        assertTrue(gate.update(nowMs = 35_000L, hasClients = false, lastHttpActivityMs = 0L))

        // 新的 /status 或 /frame.jpg 请求：立即恢复，并从请求时刻起再计时 15 秒
        assertFalse(gate.update(nowMs = 36_000L, hasClients = false, lastHttpActivityMs = 35_900L))
        assertFalse(gate.update(nowMs = 50_800L, hasClients = false, lastHttpActivityMs = 35_900L))
        assertTrue(
            gate.update(nowMs = 50_900L, hasClients = false, lastHttpActivityMs = 35_900L),
            "HTTP 请求后 15 秒无活动应再次暂停",
        )
    }
}

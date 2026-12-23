package com.hpu.airboard.server

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [AuthRateLimiter] 限流表清理单测。
 *
 * 验证过期 IP 条目会在记录失败时被回收（避免 Map 随失败来源 IP 数单调增长），
 * 同时保证窗口内计数与阻塞阈值行为不变。
 */
class AuthRateLimiterTest {

    @Test
    fun expiredIpEntriesArePrunedWhenRecordingFailure() = runBlocking {
        val limiter = AuthRateLimiter(maxAttempts = 10, windowMs = 100L)
        val staleIps = listOf("10.0.0.1", "10.0.0.2", "10.0.0.3", "10.0.0.4")
        for (ip in staleIps) limiter.recordFailure(ip)
        assertEquals(staleIps.size, limiter.trackedIpCount())

        // 等窗口过期后再记录一次失败：应顺带清掉全部过期 IP，只保留本次 IP
        Thread.sleep(200L)
        limiter.recordFailure("10.0.0.9")
        assertEquals(1, limiter.trackedIpCount())
        assertFalse(limiter.isBlocked("10.0.0.9"))
    }

    @Test
    fun activeIpCountingAndBlockingThresholdUnchanged() = runBlocking {
        val limiter = AuthRateLimiter(maxAttempts = 3, windowMs = 5_000L)
        repeat(2) { limiter.recordFailure("10.0.0.1") }
        limiter.recordFailure("10.0.0.2")
        // 全表清理不误删窗口内的 IP
        assertEquals(2, limiter.trackedIpCount())
        assertFalse(limiter.isBlocked("10.0.0.1"))

        // 达到阈值后阻塞，且不影响其他 IP 的计数
        limiter.recordFailure("10.0.0.1")
        assertTrue(limiter.isBlocked("10.0.0.1"))
        assertFalse(limiter.isBlocked("10.0.0.2"))
        assertEquals(2, limiter.trackedIpCount())
    }

    @Test
    fun expiredFailuresAreNotCountedAgainstCurrentIp() = runBlocking {
        val limiter = AuthRateLimiter(maxAttempts = 2, windowMs = 180L)
        limiter.recordFailure("10.0.0.7")
        Thread.sleep(260L)
        // 旧失败已过期：不应被计入当前计数（仍视为第 1 次失败）
        limiter.recordFailure("10.0.0.7")
        assertEquals(1, limiter.trackedIpCount())
        assertFalse(limiter.isBlocked("10.0.0.7"))

        limiter.recordFailure("10.0.0.7")
        assertTrue(limiter.isBlocked("10.0.0.7"))
    }
}

package com.hpu.airboard.server

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.secureRandomInt
import com.hpu.airboard.platform.currentEpochMs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 生成 [hexChars] 位小写十六进制随机串（使用密码学安全随机源）。 */
internal fun randomHex(hexChars: Int): String {
    require(hexChars > 0) { "hexChars 必须大于 0" }
    val digits = "0123456789abcdef"
    val builder = StringBuilder(hexChars)
    repeat(hexChars) { builder.append(digits[secureRandomInt(16)]) }
    return builder.toString()
}

/** 常量时间字符串比较（用于配对码与令牌校验，避免按字符提前返回）。 */
internal fun constantTimeEquals(expected: String, provided: String): Boolean {
    if (expected.length != provided.length) return false
    var diff = 0
    for (i in expected.indices) diff = diff or (expected[i].code xor provided[i].code)
    return diff == 0
}

/**
 * `/frame.jpg` 页面级令牌仓库。
 *
 * - 每次浏览器请求 `/` 或 `/index.html` 时签发一个新令牌，并内联注入到返回的 HTML；
 * - 浏览器随后以 `/frame.jpg?token=<token>` 轮询；
 * - 令牌在本次服务会话内有效，最多保留 [maxTokens] 个（FIFO 淘汰最旧的），服务停止/重启即全部失效。
 */
internal class FrameTokenStore(private val maxTokens: Int = DEFAULT_MAX_TOKENS) {
    init {
        require(maxTokens > 0) { "maxTokens 必须大于 0" }
    }

    private val mutex = Mutex()
    private val tokens = ArrayDeque<String>()

    suspend fun issue(): String {
        // 24 字节 = 48 位十六进制字符
        val token = randomHex(TOKEN_HEX_LENGTH)
        mutex.withLock {
            tokens.addLast(token)
            while (tokens.size > maxTokens) tokens.removeFirst()
        }
        return token
    }

    suspend fun isValid(token: String): Boolean {
        if (token.isEmpty()) return false
        return mutex.withLock { tokens.any { constantTimeEquals(it, token) } }
    }

    suspend fun clear() {
        mutex.withLock { tokens.clear() }
    }

    private companion object {
        const val DEFAULT_MAX_TOKENS = 256
        const val TOKEN_HEX_LENGTH = 48
    }
}

/**
 * WebSocket 认证失败限流：同一来源 IP 在 [AppConfig.PAIRING_WINDOW_MS] 窗口内失败达到
 * [AppConfig.PAIRING_MAX_ATTEMPTS] 次后，后续认证请求返回 `RATE_LIMITED`（关闭码 4005）。
 */
internal class AuthRateLimiter(
    private val maxAttempts: Int = AppConfig.PAIRING_MAX_ATTEMPTS,
    private val windowMs: Long = AppConfig.PAIRING_WINDOW_MS,
) {
    private val mutex = Mutex()
    private val failures = HashMap<String, ArrayDeque<Long>>()

    suspend fun isBlocked(ip: String): Boolean = mutex.withLock {
        val now = currentEpochMs()
        pruneLocked(ip, now)
        (failures[ip]?.size ?: 0) >= maxAttempts
    }

    suspend fun recordFailure(ip: String) {
        mutex.withLock {
            val now = currentEpochMs()
            pruneAllExpiredLocked(now)
            val queue = failures.getOrPut(ip) { ArrayDeque() }
            queue.addLast(now)
        }
    }

    suspend fun clearFailures(ip: String) {
        mutex.withLock { failures.remove(ip) }
    }

    suspend fun clear() {
        mutex.withLock { failures.clear() }
    }

    /** 当前仍在跟踪的失败 IP 数量（供测试观测清理效果）。 */
    internal suspend fun trackedIpCount(): Int = mutex.withLock { failures.size }

    private fun pruneLocked(ip: String, now: Long) {
        val queue = failures[ip] ?: return
        while (queue.isNotEmpty() && now - queue.first() > windowMs) {
            queue.removeFirst()
        }
        if (queue.isEmpty()) failures.remove(ip)
    }

    /** 清理全表：移除所有 IP 队列中已滑出时间窗口的失败时间戳，队列清空的 IP 直接删除条目。 */
    private fun pruneAllExpiredLocked(now: Long) {
        val iterator = failures.entries.iterator()
        while (iterator.hasNext()) {
            val queue = iterator.next().value
            while (queue.isNotEmpty() && now - queue.first() > windowMs) {
                queue.removeFirst()
            }
            if (queue.isEmpty()) iterator.remove()
        }
    }
}

package com.hpu.airboard.core

/**
 * 平台提供的密码学安全随机整数，返回 [0, bound)。
 *
 * common 侧不直接使用 kotlin.random.Random，避免配对码可被时间种子预测。
 * actual 实现位于：
 * - androidMain/.../core/SecureRandom.android.kt
 * - desktopMain/.../core/SecureRandom.desktop.kt
 */
expect fun secureRandomInt(bound: Int): Int

/**
 * 6 位数字配对码工具。
 *
 * - 始终以字符串保存，保留前导零（例如 "002468"）。
 * - 校验只接受恰好 6 个 ASCII 数字，不做隐式补零。
 * - 比较使用常量时间实现，降低计时侧信道影响（局域网场景下的额外防护）。
 */
object PairingCode {
    const val LENGTH: Int = AppConfig.PAIRING_CODE_LENGTH

    private const val SPACE = 1_000_000

    /** 生成 000000..999999 均匀分布的 6 位数字字符串。 */
    fun generate(): String = secureRandomInt(SPACE).toString().padStart(LENGTH, '0')

    /** 严格的格式校验：长度必须为 6，且每个字符都是 ASCII 数字 '0'..'9'。 */
    fun isValid(code: String): Boolean {
        if (code.length != LENGTH) return false
        for (ch in code) {
            if (ch !in '0'..'9') return false
        }
        return true
    }

    /**
     * 规范化用户界面输入：去除空白与连字符后做严格校验。
     *
     * 仅用于本机 UI 输入便利（例如粘贴 "246 810"），服务端协议仍要求 `hello.code` 为 6 位纯数字。
     */
    fun normalize(input: String): String? {
        val cleaned = buildString(input.length) {
            for (ch in input) {
                if (!ch.isWhitespace() && ch != '-') append(ch)
            }
        }
        return if (isValid(cleaned)) cleaned else null
    }

    /** 常量时间比较：仅当两者都是合法 6 位数字且逐位相同时返回 true。 */
    fun matches(expected: String, provided: String): Boolean {
        if (!isValid(expected) || !isValid(provided)) return false
        var diff = expected.length xor provided.length
        for (i in 0 until LENGTH) {
            diff = diff or (expected[i].code xor provided[i].code)
        }
        return diff == 0
    }
}

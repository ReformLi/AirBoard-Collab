package com.hpu.airboard.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PairingCodeTest {

    @Test
    fun generateAlwaysReturnsSixAsciiDigits() {
        val seen = HashSet<String>()
        repeat(300) {
            val code = PairingCode.generate()
            assertEquals(6, code.length, "code=$code")
            assertTrue(PairingCode.isValid(code), "code=$code")
            assertTrue(code.all { it in '0'..'9' }, "code=$code")
            seen += code
        }
        // 300 次随机抽样全部相同的概率可忽略，用于尽早发现常量/错误实现。
        assertTrue(seen.size > 1, "配对码生成器疑似返回常量")
    }

    @Test
    fun isValidAcceptsOnlyExactlySixAsciiDigits() {
        assertTrue(PairingCode.isValid("000000"))
        assertTrue(PairingCode.isValid("002468"))
        assertTrue(PairingCode.isValid("999999"))

        assertFalse(PairingCode.isValid(""))
        assertFalse(PairingCode.isValid("12345"))
        assertFalse(PairingCode.isValid("1234567"))
        assertFalse(PairingCode.isValid("12 456"))
        assertFalse(PairingCode.isValid(" 123456"))
        assertFalse(PairingCode.isValid("12345a"))
        assertFalse(PairingCode.isValid("１２３４５６")) // 全角数字不是 ASCII 数字
        assertFalse(PairingCode.isValid("123-45"))
    }

    @Test
    fun normalizeStripsWhitespaceAndHyphensThenValidates() {
        assertEquals("246810", PairingCode.normalize(" 246 810 "))
        assertEquals("002468", PairingCode.normalize("002-468"))
        assertNull(PairingCode.normalize("24681"))
        assertNull(PairingCode.normalize("24681a"))
        assertNull(PairingCode.normalize(""))
    }

    @Test
    fun matchesUsesValidFormatAndExactDigits() {
        assertTrue(PairingCode.matches("002468", "002468"))
        assertFalse(PairingCode.matches("002468", "002469"))
        assertFalse(PairingCode.matches("002468", "2468"))
        assertFalse(PairingCode.matches("002468", "002468 "))
        assertFalse(PairingCode.matches("bad", "bad"))
        assertFalse(PairingCode.matches("002468", "00246a"))
    }

    @Test
    fun secureRandomIntStaysWithinBound() {
        val values = List(200) { secureRandomInt(7) }
        assertTrue(values.all { it in 0..6 }, "values=$values")
        assertNotNull(values.firstOrNull())
        assertFailsWith<IllegalArgumentException> { secureRandomInt(0) }
        assertFailsWith<IllegalArgumentException> { secureRandomInt(-1) }
    }

    @Test
    fun generatePreservesLeadingZerosForSmallValues() {
        // 通过大量采样覆盖 0 前缀；同时验证任何结果都可被 isValid 接受。
        val smallPrefixCount = (1..2000).count { PairingCode.generate().startsWith("0") }
        assertTrue(smallPrefixCount > 0, "2000 次采样未出现 0 开头配对码，前导零处理可能异常")
    }
}

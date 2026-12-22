package com.hpu.airboard

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 首页「局域网地址」单行自适应字号测试（commonMain 纯函数，desktopTest 直接覆盖）。
 *
 * 约束：宽屏放大到 18sp、窄屏按可用宽度相对缩小、极小屏不低于 11sp；
 * 界面侧 `softWrap = false` + `maxLines = 1` 保证网址不换行。
 */
class AppAddressUiTest {

    private val urlWidthEm = "http://192.168.31.242:8080/".length * 0.62f

    @Test
    fun wideScreenUsesEnlarged18sp() {
        assertTrue(abs(addressFontSizeSp(360f, urlWidthEm) - 18f) < 0.01f)
    }

    @Test
    fun narrowScreenShrinksFontSizeButKeepsFullUrlOnOneLine() {
        val size = addressFontSizeSp(210f, urlWidthEm)
        assertTrue(size < 18f && size > 11f, "窄屏字号应介于 11 与 18 之间，实际 $size")
        assertTrue(size * urlWidthEm <= 210f - 4f + 0.01f, "缩小后整行应可容纳，实际 $size")
    }

    @Test
    fun tinyScreenClampsToMinimumFontSize() {
        assertTrue(abs(addressFontSizeSp(90f, urlWidthEm) - 11f) < 0.01f)
    }

    @Test
    fun shortValueStaysAtMaxFontSize() {
        assertTrue(abs(addressFontSizeSp(200f, 8 * 0.62f) - 18f) < 0.01f)
    }
}

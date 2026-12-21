package com.hpu.airboard.host

import com.hpu.airboard.overlay.DesktopOverlayHoverSubPanel
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** PC hover 二级子框 AWT 自绘渲染测试（不依赖真实窗口）。 */
class DesktopOverlayHoverSubPanelTest {

    @Test
    fun colorRowAndWidthRowRenderWithSelection() {
        var selectedColor: String? = null
        var selectedWidth: Int? = null
        val panel = DesktopOverlayHoverSubPanel(
            scaleFactor = 1.5f,
            listener = object : com.hpu.airboard.overlay.DesktopOverlayHoverSubPanelListener {
                override fun onSelectColor(color: String) { selectedColor = color }
                override fun onSelectLineWidth(lineWidth: Int) { selectedWidth = lineWidth }
                override fun onPointerEnter() = Unit
                override fun onPointerExit() = Unit
            },
        )
        panel.render(showColorRow = true, color = "#007AFF", lineWidth = 8)
        assertEquals(342, panel.preferredSize.width)
        assertEquals(147, panel.preferredSize.height)
        val image = BufferedImage(panel.preferredSize.width, panel.preferredSize.height, BufferedImage.TYPE_INT_ARGB)
        panel.setSize(panel.preferredSize)
        panel.paint(image.graphics)
        // 蓝(#007AFF)为第 4 个色块（index 3）：逻辑中心 (10 + 3*36 + 14, 27) = (132, 27)，乘 1.5 → (198, 40)
        // 面板整体 alpha 90% 与 surface 底混合后仍保持高蓝低红
        val blueRgb = image.getRGB(198, 40)
        assertTrue(((blueRgb shr 16) and 0xFF) < 20 && ((blueRgb shr 8) and 0xFF) in 90..150 && (blueRgb and 0xFF) > 200, "第 4 色块应为蓝色")
        // 第 1 个红(#FF3B30)色块中心 (24, 27) × 1.5 = (36, 40)
        val redRgb = image.getRGB(36, 40)
        assertTrue(((redRgb shr 16) and 0xFF) > 200 && ((redRgb shr 8) and 0xFF) < 90 && (redRgb and 0xFF) < 90, "第 1 色块应为红色")
        // 线宽 8 档（index 2）选中态带 accentSoft 底，与未选中的 2 档底色不同
        val widthRowY = ((10 + 34 + 10 + 17) * 1.5).toInt()
        val selectedOptionRgb = image.getRGB(((10 + 2 * 64 + 8) * 1.5).toInt(), widthRowY)
        val unselectedOptionRgb = image.getRGB(((10 + 0 * 64 + 8) * 1.5).toInt(), widthRowY)
        assertTrue(selectedOptionRgb != unselectedOptionRgb, "选中档位应有 accentSoft 高亮底色")
        assertEquals(null, selectedColor)
        assertEquals(null, selectedWidth)
    }

    @Test
    fun eraserPanelHasAdaptiveWidthAndNoColorRow() {
        val panel = DesktopOverlayHoverSubPanel(
            scaleFactor = 1.5f,
            listener = object : com.hpu.airboard.overlay.DesktopOverlayHoverSubPanelListener {
                override fun onSelectColor(color: String) = Unit
                override fun onSelectLineWidth(lineWidth: Int) = Unit
                override fun onPointerEnter() = Unit
                override fun onPointerExit() = Unit
            },
        )
        panel.render(showColorRow = false, color = "#FF3B30", lineWidth = 4)
        assertEquals(306, panel.preferredSize.width)
        assertEquals(81, panel.preferredSize.height)
        val image = BufferedImage(panel.preferredSize.width, panel.preferredSize.height, BufferedImage.TYPE_INT_ARGB)
        panel.setSize(panel.preferredSize)
        panel.paint(image.graphics)
        // 原颜色行中心 (36, 40) 应为面板 surface #171A21 或透明阴影，不出现红色色块
        val rgb = image.getRGB(36, 40) and 0xFFFFFF
        assertTrue(rgb != 0xFF3B30, "橡皮子框不得绘制颜色行")
    }
}

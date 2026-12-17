package com.hpu.airboard.host

import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Tool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 悬浮层触摸绘制纯逻辑测试（Phase 3-2 子批次 1，不依赖 Android）：
 * 1. 模式切换状态机：默认观看 → 切换/进入/退出绘制，保留工具与线宽；
 * 2. 工具栏状态：工具与线宽档位切换，非法线宽忽略；
 * 3. 坐标归一化：裁剪到 [0,1]，非法尺寸/非有限值返回 null；
 * 4. 最小采样距离：与浏览器 0.0015 一致；
 * 5. 窗口标志：绘制模式移除 FLAG_NOT_TOUCHABLE、保持 NOT_FOCUSABLE 且永不 FLAG_SECURE。
 */
class OverlayDrawTest {

    @Test
    fun modeToggleSwitchesBetweenViewingAndDrawing() {
        val initial = FloatingOverlayDrawState()
        assertEquals(FloatingOverlayMode.VIEWING, initial.mode)
        assertFalse(initial.isDrawing)
        assertEquals(Tool.PEN, initial.tool)
        assertEquals(4, initial.lineWidth)

        val drawing = initial.toggleMode()
        assertEquals(FloatingOverlayMode.DRAWING, drawing.mode)
        assertTrue(drawing.isDrawing)

        val exited = drawing.toggleMode()
        assertEquals(FloatingOverlayMode.VIEWING, exited.mode)
        assertFalse(exited.isDrawing)

        assertEquals(FloatingOverlayMode.DRAWING, initial.enterDrawing().mode)
        assertEquals(FloatingOverlayMode.VIEWING, drawing.exitDrawing().mode)
        // 幂等
        assertEquals(FloatingOverlayMode.DRAWING, drawing.enterDrawing().mode)
        assertEquals(FloatingOverlayMode.VIEWING, exited.exitDrawing().mode)
    }

    @Test
    fun toolbarSelectionUpdatesToolAndLineWidth() {
        val state = FloatingOverlayDrawState()
        assertEquals(Tool.RECT, state.selectTool(Tool.RECT).tool)
        assertEquals(Tool.ARROW, state.selectTool(Tool.ARROW).tool)
        assertEquals(Tool.ERASER, state.selectTool(Tool.ERASER).tool)

        assertEquals(2, state.selectLineWidth(2).lineWidth)
        assertEquals(8, state.selectLineWidth(8).lineWidth)
        // 非法线宽（非 2 / 4 / 8）忽略，保持原状态
        assertEquals(4, state.selectLineWidth(3).lineWidth)
        assertEquals(4, state.selectLineWidth(0).lineWidth)
        assertEquals(4, state.selectLineWidth(16).lineWidth)

        // 切换模式不影响工具与线宽
        val configured = state.enterDrawing().selectTool(Tool.ARROW).selectLineWidth(8)
        assertEquals(FloatingOverlayMode.DRAWING, configured.mode)
        assertEquals(Tool.ARROW, configured.tool)
        assertEquals(8, configured.lineWidth)
        assertEquals(Tool.ARROW, configured.exitDrawing().tool)
        assertEquals(8, configured.exitDrawing().lineWidth)
    }

    @Test
    fun normalizePointMapsAndClampsToUnitSquare() {
        assertEquals(Point(0.5f, 0.25f), normalizeOverlayPoint(450f, 400f, 900f, 1600f))
        // 越界裁剪到 [0,1]（与 StrokeStore.clampedOrNull 一致）
        assertEquals(Point(0f, 0f), normalizeOverlayPoint(-10f, -20f, 900f, 1600f))
        assertEquals(Point(1f, 1f), normalizeOverlayPoint(950f, 1700f, 900f, 1600f))
        // 视图尺寸非法或坐标非有限：返回 null 忽略该点
        assertNull(normalizeOverlayPoint(10f, 10f, 0f, 100f))
        assertNull(normalizeOverlayPoint(10f, 10f, 100f, -1f))
        assertNull(normalizeOverlayPoint(Float.NaN, 10f, 100f, 100f))
        assertNull(normalizeOverlayPoint(10f, Float.POSITIVE_INFINITY, 100f, 100f))
    }

    @Test
    fun minPointDistanceSkipsTinyMovesLikeBrowser() {
        assertEquals(0.0015f, com.hpu.airboard.core.AppConfig.MIN_POINT_DISTANCE)
        val start = Point(0.5f, 0.5f)
        assertTrue(shouldAppendOverlayPoint(null, start), "首个点总是发送")
        assertFalse(shouldAppendOverlayPoint(start, Point(0.5005f, 0.5f)), "距离 < 0.0015 忽略")
        assertFalse(shouldAppendOverlayPoint(start, Point(0.5f, 0.5005f)), "距离 < 0.0015 忽略")
        assertTrue(shouldAppendOverlayPoint(start, Point(0.5015f, 0.5f)), "距离 = 0.0015 发送")
        assertTrue(shouldAppendOverlayPoint(start, Point(0.6f, 0.6f)), "明显移动发送")
    }

    @Test
    fun drawingModeWindowFlagsDropNotTouchable() {
        // 观看模式：保留触摸穿透
        val viewing = floatingOverlayWindowFlags(apiLevel = 35, drawing = false)
        assertTrue(viewing.notFocusable)
        assertTrue(viewing.notTouchable)
        assertTrue(viewing.layoutInScreen)
        assertTrue(viewing.layoutNoLimits)
        assertTrue(viewing.hardwareAccelerated)
        assertFalse(viewing.secure)

        // 绘制模式：移除 NOT_TOUCHABLE（拦截触摸），仍不抢焦点、不设 FLAG_SECURE
        for (api in listOf(26, 28, 29, 34, 35)) {
            val drawing = floatingOverlayWindowFlags(apiLevel = api, drawing = true)
            assertTrue(drawing.notFocusable, "API $api 绘制模式仍保持 FLAG_NOT_FOCUSABLE（不拦截返回/主页键）")
            assertFalse(drawing.notTouchable, "API $api 绘制模式必须移除 FLAG_NOT_TOUCHABLE")
            assertFalse(drawing.secure, "API $api 绘制模式不得请求 FLAG_SECURE（方案 A）")
            assertTrue(drawing.layoutInScreen)
            assertTrue(drawing.layoutNoLimits)
            assertTrue(drawing.hardwareAccelerated)
        }

        // 默认参数等价于观看模式
        val defaultFlags = floatingOverlayWindowFlags(29)
        assertNotNull(defaultFlags)
        assertTrue(defaultFlags.notTouchable)
    }
}

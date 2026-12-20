package com.hpu.airboard.core

import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Stroke
import com.hpu.airboard.protocol.Tool
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 共享笔画几何规划测试（BoardStrokeRenderer，Phase 3-1）：
 * 覆盖坐标/线宽缩放、四工具图元语义（含 eraser 双倍线宽与阈值），确保 Compose Canvas 与 Android 悬浮层
 * 使用同一套几何规则，不因平台适配层不同而漂移。
 */
class BoardStrokeRendererTest {

    private fun stroke(
        tool: Tool,
        lineWidth: Int = 4,
        vararg points: Pair<Float, Float>,
    ): Stroke = Stroke(
        strokeId = "stroke-0001",
        clientId = "client-0001",
        tool = tool,
        lineWidth = lineWidth,
        points = points.map { Point(it.first, it.second) },
        finished = false,
    )

    private fun assertPolyline(
        shape: BoardShape,
        vararg expected: Pair<Float, Float>,
    ) {
        assertTrue(shape is BoardShape.Polyline, "期望 Polyline，实际 ${shape::class.simpleName}")
        assertEquals(expected.size, shape.points.size, "折线点数不一致")
        expected.forEachIndexed { index, (x, y) ->
            assertEquals(x, shape.points[index].x, 1e-2f, "第 $index 点 x")
            assertEquals(y, shape.points[index].y, 1e-2f, "第 $index 点 y")
        }
    }

    @Test
    fun renderScaleUsesLongEdgeReference() {
        assertEquals(1f, BoardStrokeRenderer.renderScale(960f, 540f), 1e-6f)
        assertEquals(1f, BoardStrokeRenderer.renderScale(540f, 960f), 1e-6f)
        assertEquals(2f, BoardStrokeRenderer.renderScale(1920f, 1080f), 1e-6f)
        assertEquals(1.5f, BoardStrokeRenderer.renderScale(1440f, 720f), 1e-6f)
        assertEquals(0f, BoardStrokeRenderer.renderScale(0f, 1080f), 1e-6f)
        assertEquals(0f, BoardStrokeRenderer.renderScale(1080f, 0f), 1e-6f)
    }

    @Test
    fun effectiveStrokeWidthScalesWithReferenceAndEraserMultiplier() {
        // 常规工具：lineWidth × scale，最小 1px
        assertEquals(4f, BoardStrokeRenderer.effectiveStrokeWidth(4, Tool.PEN, 1f), 1e-6f)
        assertEquals(2f, BoardStrokeRenderer.effectiveStrokeWidth(4, Tool.PEN, 0.5f), 1e-6f)
        assertEquals(1f, BoardStrokeRenderer.effectiveStrokeWidth(2, Tool.RECT, 0.25f), 1e-6f)
        assertEquals(16f, BoardStrokeRenderer.effectiveStrokeWidth(8, Tool.ARROW, 2f), 1e-6f)
        // eraser 直径按 ERASER_WIDTH_MULTIPLIER(=2) 放大
        assertEquals(8f, BoardStrokeRenderer.effectiveStrokeWidth(4, Tool.ERASER, 1f), 1e-6f)
        assertEquals(4f, BoardStrokeRenderer.effectiveStrokeWidth(2, Tool.ERASER, 1f), 1e-6f)
    }

    @Test
    fun penPlansPolylineInPixelCoordinates() {
        val boardW = 1000f
        val boardH = 500f
        val scale = BoardStrokeRenderer.renderScale(boardW, boardH) // 1000 / 960
        val plan = BoardStrokeRenderer.plan(
            stroke(Tool.PEN, 4, 0.25f to 0.5f, 0.75f to 0.25f, 0.9f to 0.0f),
            boardW,
            boardH,
            scale,
        )
        assertNotNull(plan)
        assertFalse(plan.erase)
        assertEquals(4f * scale, plan.strokeWidth, 1e-4f)
        assertEquals(1, plan.shapes.size)
        assertPolyline(plan.shapes[0], 250f to 250f, 750f to 125f, 900f to 0f)
    }

    @Test
    fun penSingleOrCollapsedPointBecomesDot() {
        val single = BoardStrokeRenderer.plan(stroke(Tool.PEN, 8, 0.5f to 0.5f), 960f, 960f)
        assertNotNull(single)
        assertEquals(1, single.shapes.size)
        val dot = single.shapes[0]
        assertTrue(dot is BoardShape.Dot)
        assertEquals(480f, dot.center.x, 1e-4f)
        assertEquals(480f, dot.center.y, 1e-4f)
        assertEquals(4f, dot.radius, 1e-4f) // 线宽 8 / 2

        val collapsed = BoardStrokeRenderer.plan(
            stroke(Tool.PEN, 4, 0.2f to 0.3f, 0.2f to 0.3f, 0.2f to 0.3f),
            960f,
            960f,
        )
        assertNotNull(collapsed)
        assertTrue(collapsed.shapes.single() is BoardShape.Dot)
    }

    @Test
    fun rectPlansDiagonalBoundsAndSkipsDegenerateShapes() {
        val boardW = 1000f
        val boardH = 500f
        // 首尾点任意方向：取 min 作为左上角
        val plan = BoardStrokeRenderer.plan(
            stroke(Tool.RECT, 4, 0.6f to 0.7f, 0.2f to 0.3f),
            boardW,
            boardH,
            BoardStrokeRenderer.renderScale(boardW, boardH),
        )
        assertNotNull(plan)
        assertFalse(plan.erase)
        val rect = plan.shapes.single()
        assertTrue(rect is BoardShape.Rect)
        assertEquals(200f, rect.left, 1e-3f)
        assertEquals(150f, rect.top, 1e-3f)
        assertEquals(400f, rect.width, 1e-3f)
        assertEquals(200f, rect.height, 1e-3f)

        // 零宽但有高度：仍满足 w >= 0.5 || h >= 0.5
        val vertical = BoardStrokeRenderer.plan(
            stroke(Tool.RECT, 2, 0.5f to 0.2f, 0.5f to 0.8f),
            boardW,
            boardH,
            BoardStrokeRenderer.renderScale(boardW, boardH),
        )
        assertNotNull(vertical)
        val lineRect = vertical.shapes.single() as BoardShape.Rect
        assertEquals(0f, lineRect.width, 1e-3f)
        assertEquals(300f, lineRect.height, 1e-3f)

        // 宽高都 < 0.5px（或零面积）：不绘制
        assertNull(
            BoardStrokeRenderer.plan(
                stroke(Tool.RECT, 4, 0.5f to 0.5f, 0.5f to 0.5f),
                boardW,
                boardH,
                BoardStrokeRenderer.renderScale(boardW, boardH),
            ),
        )
        assertNull(
            BoardStrokeRenderer.plan(
                stroke(Tool.RECT, 4, 0.5f to 0.5f, 0.5004f to 0.5f), // 0.4px < 0.5px
                boardW,
                boardH,
                BoardStrokeRenderer.renderScale(boardW, boardH),
            ),
        )
    }

    @Test
    fun arrowPlansShaftAndTwoThirtyDegreeWings() {
        // 960×960 → scale = 1；线宽 4：翼长上限 max(4*4, 12) * 1 = 16
        val plan = BoardStrokeRenderer.plan(
            stroke(Tool.ARROW, 4, 0.2f to 0.5f, 0.7f to 0.5f),
            960f,
            960f,
            BoardStrokeRenderer.renderScale(960f, 960f),
        )
        assertNotNull(plan)
        assertFalse(plan.erase)
        assertEquals(4f, plan.strokeWidth, 1e-4f)
        assertEquals(3, plan.shapes.size)

        val x0 = 192f
        val y0 = 480f
        val x1 = 672f
        val y1 = 480f
        val head = 16f
        assertPolyline(plan.shapes[0], x0 to y0, x1 to y1)
        // 两条翼分别与主线成 ±30°，从终点指向左后方
        val wingYOffset = head * sin((PI / 6.0)).toFloat()
        val wingXOffset = head * cos((PI / 6.0)).toFloat()
        assertPolyline(plan.shapes[1], x1 to y1, (x1 - wingXOffset) to (y1 + wingYOffset))
        assertPolyline(plan.shapes[2], x1 to y1, (x1 - wingXOffset) to (y1 - wingYOffset))

        // 翼长取 min(length*0.6, max(4*lineWidth,12)*scale)：长箭头受上限约束
        val longArrow = BoardStrokeRenderer.plan(
            stroke(Tool.ARROW, 8, 0.1f to 0.5f, 0.9f to 0.5f),
            960f,
            960f,
            1f,
        )
        assertNotNull(longArrow)
        val wing = longArrow.shapes[1] as BoardShape.Polyline
        val wingLength = hypot(
            (wing.points[1].x - wing.points[0].x).toDouble(),
            (wing.points[1].y - wing.points[0].y).toDouble(),
        ).toFloat()
        assertEquals(32f, wingLength, 1e-2f) // min(768*0.6, max(32,12)*1) = 32

        // 过短（起点=终点或长度 < 0.5px）：不绘制
        assertNull(BoardStrokeRenderer.plan(stroke(Tool.ARROW, 4, 0.5f to 0.5f), 960f, 960f, 1f))
        assertNull(BoardStrokeRenderer.plan(stroke(Tool.ARROW, 4, 0.5f to 0.5f, 0.5f to 0.5f), 960f, 960f, 1f))
    }

    @Test
    fun eraserIsFlaggedAndUsesDoubledWidth() {
        val boardW = 100f
        val boardH = 100f
        val scale = BoardStrokeRenderer.renderScale(boardW, boardH) // 100 / 960
        val plan = BoardStrokeRenderer.plan(
            stroke(Tool.ERASER, 4, 0.1f to 0.1f, 0.9f to 0.9f),
            boardW,
            boardH,
            scale,
        )
        assertNotNull(plan)
        assertTrue(plan.erase, "eraser 笔画必须标记 erase=true")
        // max(1, 4 * 2 * 0.1041667) = 1px
        assertEquals(1f, plan.strokeWidth, 1e-4f)
        assertPolyline(plan.shapes.single(), 10f to 10f, 90f to 90f)

        // 大屏下双倍线宽放大：960×960、线宽 4 → 8px
        val big = BoardStrokeRenderer.plan(
            stroke(Tool.ERASER, 4, 0.0f to 0.0f, 1f to 1f),
            960f,
            960f,
            1f,
        )
        assertNotNull(big)
        assertTrue(big.erase)
        assertEquals(8f, big.strokeWidth, 1e-4f)
    }

    @Test
    fun planAllSkipsInvalidCanvasAndKeepsOrder() {
        val strokes = listOf(
            stroke(Tool.PEN, 2, 0.0f to 0.0f, 1f to 1f),
            stroke(Tool.RECT, 2, 0.5f to 0.5f, 0.5f to 0.5f), // 退化矩形被跳过
            stroke(Tool.RECT, 2, 0.1f to 0.1f, 0.4f to 0.4f),
        )
        val plans = BoardStrokeRenderer.planAll(strokes, 960f, 960f)
        assertEquals(2, plans.size)
        assertFalse(plans[0].erase)
        assertTrue(plans[0].shapes.single() is BoardShape.Polyline)
        assertTrue(plans[1].shapes.single() is BoardShape.Rect)

        assertTrue(BoardStrokeRenderer.planAll(strokes, 0f, 960f).isEmpty(), "非法画布尺寸应返回空")
        assertTrue(BoardStrokeRenderer.planAll(emptyList(), 960f, 960f).isEmpty())
    }

    @Test
    fun planCarriesStrokeColorAndFallsBackToAccent() {
        fun colored(tool: Tool, color: String) = Stroke(
            strokeId = "stroke-color-1",
            clientId = "client-0001",
            tool = tool,
            lineWidth = 4,
            points = listOf(Point(0.1f, 0.1f), Point(0.9f, 0.9f)),
            finished = true,
            color = color,
        )

        // 颜色解析：大小写不敏感并规范化，非法/缺省回退默认 accent
        assertEquals(BoardStrokeRenderer.ACCENT_ARGB, BoardStrokeRenderer.colorArgb(null))
        assertEquals(BoardStrokeRenderer.ACCENT_ARGB, BoardStrokeRenderer.colorArgb("not-a-color"))
        assertEquals(BoardStrokeRenderer.ACCENT_ARGB, BoardStrokeRenderer.colorArgb("#12"))
        assertEquals(0xFFFF6B35.toInt(), BoardStrokeRenderer.colorArgb("#ff6b35"))
        assertEquals(0xFFFF3B30.toInt(), BoardStrokeRenderer.colorArgb("#FF3B30"))
        assertEquals(0xFF007AFF.toInt(), BoardStrokeRenderer.colorArgb("#007aff"))
        assertEquals(0xFF000000.toInt(), BoardStrokeRenderer.colorArgb("#000000"))

        // 规划产物携带每笔颜色（pen / rect / arrow），与缺省 accent 区分
        val redPlan = BoardStrokeRenderer.plan(colored(Tool.PEN, "#FF3B30"), 960f, 960f)
        assertNotNull(redPlan)
        assertEquals(0xFFFF3B30.toInt(), redPlan.colorArgb)
        val bluePlan = BoardStrokeRenderer.plan(colored(Tool.RECT, "#007AFF"), 960f, 960f)
        assertNotNull(bluePlan)
        assertEquals(0xFF007AFF.toInt(), bluePlan.colorArgb)
        val arrowPlan = BoardStrokeRenderer.plan(colored(Tool.ARROW, "#34c759"), 960f, 960f)
        assertNotNull(arrowPlan)
        assertEquals(0xFF34C759.toInt(), arrowPlan.colorArgb)
        val invalidPlan = BoardStrokeRenderer.plan(colored(Tool.PEN, "#ZZZZZZ"), 960f, 960f)
        assertNotNull(invalidPlan)
        assertEquals(BoardStrokeRenderer.ACCENT_ARGB, invalidPlan.colorArgb)
    }

    @Test
    fun planAllKeepsPerStrokeColorIndependent() {
        val strokes = listOf(
            Stroke("stroke-0001", "client-0001", Tool.PEN, 4, listOf(Point(0f, 0f), Point(1f, 1f)), true, "#FF3B30"),
            Stroke("stroke-0002", "client-0001", Tool.RECT, 2, listOf(Point(0.1f, 0.1f), Point(0.4f, 0.4f)), true, "#000000"),
            Stroke("stroke-0003", "client-0001", Tool.ARROW, 8, listOf(Point(0.2f, 0.2f), Point(0.8f, 0.8f)), true, "#FFFFFF"),
        )
        val plans = BoardStrokeRenderer.planAll(strokes, 960f, 960f)
        assertEquals(3, plans.size)
        assertEquals(
            listOf(0xFFFF3B30.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt()),
            plans.map { it.colorArgb },
            "不同 color 的笔画应各自产出对应颜色的图元计划",
        )
    }
}

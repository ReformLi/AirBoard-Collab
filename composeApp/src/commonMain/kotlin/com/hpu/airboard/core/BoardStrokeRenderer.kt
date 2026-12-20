package com.hpu.airboard.core

import com.hpu.airboard.protocol.Stroke
import com.hpu.airboard.protocol.Tool
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 像素坐标点（已从归一化坐标 [0,1] 映射到画布宽高）。 */
internal data class BoardPoint(
    val x: Float,
    val y: Float,
)

/** 与平台无关的绘制图元：Compose Canvas 与 Android 悬浮批注层共用同一份几何输出。 */
internal sealed interface BoardShape {
    /** 折线（圆头圆角）；单点或重合点折叠为 [Dot]。 */
    data class Polyline(val points: List<BoardPoint>) : BoardShape

    /** 圆点（pen / eraser 的单点笔画），半径为线宽的一半。 */
    data class Dot(val center: BoardPoint, val radius: Float) : BoardShape

    /** 描边矩形（rect 工具），坐标与宽高均为像素。 */
    data class Rect(val left: Float, val top: Float, val width: Float, val height: Float) : BoardShape
}

/** 单条笔画的绘制计划：[shapes] 为像素图元，[strokeWidth] 为像素线宽，[erase] 为 true 时表示橡皮擦，[colorArgb] 为笔画颜色（ARGB）。 */
internal data class BoardStrokePlan(
    val shapes: List<BoardShape>,
    val strokeWidth: Float,
    val erase: Boolean,
    val colorArgb: Int = BoardStrokeRenderer.ACCENT_ARGB,
)

/**
 * 与平台无关的笔画几何规划（commonMain，纯函数，不依赖 Compose / Android）。
 *
 * 浏览器、发起端应用内 Canvas 与 Android 悬浮批注层必须使用同一套换算规则，否则会出现位置/粗细漂移：
 * - 坐标：`px = normalized × boardSize`；
 * - 线宽：`max(1, lineWidth × (eraser ? ERASER_WIDTH_MULTIPLIER : 1) × scale)`，`scale = max(boardW, boardH) / 960`；
 * - pen / eraser：折线（圆头圆角），单点或所有点重合时画半径 `width / 2` 的圆点；
 * - rect：以首尾点为对角线的描边矩形，宽或高 ≥ 0.5px 才绘制；
 * - arrow：主线 + 两条与主线夹角 30° 的翼，翼长 `min(length × 0.6, max(4 × lineWidth, 12) × scale)`，`length ≥ 0.5px` 才绘制；
 * - eraser：图元上标记 [BoardStrokePlan.erase]，由各端用“仅擦除标注层”的混合模式执行
 *   （Compose `BlendMode.Clear` + 离屏层 / Android `PorterDuff.Mode.CLEAR` + `saveLayer`）。
 *
 * 本类只产出几何图元，不直接落笔：Compose 适配层见 `BoardStrokeDrawing.kt`，
 * Android 悬浮层适配层见 `androidMain/.../overlay/BoardOverlayView.kt`。
 */
internal object BoardStrokeRenderer {

    /** 标注主色（与 `AirBoardColors.Accent` 一致），协议缺省/非法 `color` 的回退色。 */
    const val ACCENT_ARGB: Int = 0xFFFF6B35.toInt()

    /** rect / arrow 的最小可见尺寸（像素），与浏览器 `drawSingleStroke` 的 0.5px 阈值一致。 */
    const val MIN_VISIBLE_PX: Float = 0.5f

    /**
     * 画笔颜色字符串 `#RRGGBB` → ARGB Int（不透明）。
     * 缺省或非法值经 [AppConfig.normalizeStrokeColor] 回退为默认 accent `#FF6B35`；
     * 合法值大小写不敏感（规范化后统一大写）。各端绘制时按 [BoardStrokePlan.colorArgb] 着色。
     */
    fun colorArgb(color: String?): Int {
        val normalized = AppConfig.normalizeStrokeColor(color)
        return (0xFF000000.toInt()) or normalized.substring(1).toInt(16)
    }

    private const val ARROW_HEAD_LENGTH_FACTOR: Float = 0.6f
    private const val ARROW_MIN_HEAD_BASE_PX: Float = 12f
    private const val ARROW_HEAD_BASE_MULTIPLIER: Float = 4f
    private const val ARROW_WING_SPREAD_RADIANS: Float = (PI / 6.0).toFloat()

    /** 线宽/字号参考比例：`max(boardW, boardH) / 960`；宽或高非法时返回 0（调用方应跳过绘制）。 */
    fun renderScale(boardWidth: Float, boardHeight: Float): Float {
        if (boardWidth <= 0f || boardHeight <= 0f) return 0f
        return max(boardWidth, boardHeight) / AppConfig.WIDTH_REFERENCE_LONG_EDGE.toFloat()
    }

    /** 有效像素线宽：eraser 直径按 `ERASER_WIDTH_MULTIPLIER` 放大，且最小 1px。 */
    fun effectiveStrokeWidth(lineWidth: Int, tool: Tool, scale: Float): Float {
        val reference = lineWidth * (if (tool == Tool.ERASER) AppConfig.ERASER_WIDTH_MULTIPLIER else 1)
        return max(1f, reference * scale)
    }

    /**
     * 将一条笔画规划为像素图元。
     *
     * @param scale 由 [renderScale] 计算；同一快照批量规划时可复用同一值（见 [planAll]）。
     * @return 画布尺寸非法、无点或形状小于可见阈值时返回 null（无需绘制）。
     */
    fun plan(
        stroke: Stroke,
        boardWidth: Float,
        boardHeight: Float,
        scale: Float = renderScale(boardWidth, boardHeight),
    ): BoardStrokePlan? {
        if (boardWidth <= 0f || boardHeight <= 0f) return null
        val points = stroke.points
        if (points.isEmpty()) return null

        val erase = stroke.tool == Tool.ERASER
        val width = effectiveStrokeWidth(stroke.lineWidth, stroke.tool, scale)
        val shapes: List<BoardShape> = when (stroke.tool) {
            Tool.RECT -> {
                val a = points.first()
                val b = points.last()
                val left = min(a.x, b.x) * boardWidth
                val top = min(a.y, b.y) * boardHeight
                val rectWidth = abs(b.x - a.x) * boardWidth
                val rectHeight = abs(b.y - a.y) * boardHeight
                if (rectWidth >= MIN_VISIBLE_PX || rectHeight >= MIN_VISIBLE_PX) {
                    listOf(BoardShape.Rect(left, top, rectWidth, rectHeight))
                } else {
                    emptyList()
                }
            }

            Tool.ARROW -> {
                val a = points.first()
                val b = points.last()
                val x0 = a.x * boardWidth
                val y0 = a.y * boardHeight
                val x1 = b.x * boardWidth
                val y1 = b.y * boardHeight
                val length = hypot(x1 - x0, y1 - y0)
                if (length < MIN_VISIBLE_PX) {
                    emptyList()
                } else {
                    val angle = atan2(y1 - y0, x1 - x0)
                    val headLength = min(
                        length * ARROW_HEAD_LENGTH_FACTOR,
                        max(ARROW_HEAD_BASE_MULTIPLIER * stroke.lineWidth, ARROW_MIN_HEAD_BASE_PX) * scale,
                    )
                    val start = BoardPoint(x0, y0)
                    val end = BoardPoint(x1, y1)
                    val wingA = BoardPoint(
                        x1 - headLength * cos(angle - ARROW_WING_SPREAD_RADIANS),
                        y1 - headLength * sin(angle - ARROW_WING_SPREAD_RADIANS),
                    )
                    val wingB = BoardPoint(
                        x1 - headLength * cos(angle + ARROW_WING_SPREAD_RADIANS),
                        y1 - headLength * sin(angle + ARROW_WING_SPREAD_RADIANS),
                    )
                    listOf(
                        BoardShape.Polyline(listOf(start, end)),
                        BoardShape.Polyline(listOf(end, wingA)),
                        BoardShape.Polyline(listOf(end, wingB)),
                    )
                }
            }

            Tool.PEN, Tool.ERASER -> {
                val first = points.first()
                val collapsed = points.all { it.x == first.x && it.y == first.y }
                if (points.size == 1 || collapsed) {
                    listOf(
                        BoardShape.Dot(
                            center = BoardPoint(first.x * boardWidth, first.y * boardHeight),
                            radius = width / 2f,
                        ),
                    )
                } else {
                    listOf(
                        BoardShape.Polyline(
                            points.map { BoardPoint(it.x * boardWidth, it.y * boardHeight) },
                        ),
                    )
                }
            }
        }
        if (shapes.isEmpty()) return null
        return BoardStrokePlan(
            shapes = shapes,
            strokeWidth = width,
            erase = erase,
            colorArgb = colorArgb(stroke.color),
        )
    }

    /** 批量规划（画布尺寸非法或无笔画时返回空列表）；共享同一 scale，避免逐笔重复计算。 */
    fun planAll(strokes: List<Stroke>, boardWidth: Float, boardHeight: Float): List<BoardStrokePlan> {
        if (strokes.isEmpty()) return emptyList()
        val scale = renderScale(boardWidth, boardHeight)
        if (scale <= 0f) return emptyList()
        return strokes.mapNotNull { plan(it, boardWidth, boardHeight, scale) }
    }
}

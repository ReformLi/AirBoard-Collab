package com.hpu.airboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.hpu.airboard.core.BoardShape
import com.hpu.airboard.core.BoardStrokePlan
import com.hpu.airboard.core.BoardStrokeRenderer
import com.hpu.airboard.protocol.Stroke as BoardStroke

/**
 * 发起端应用内 Canvas 的笔画绘制（Compose 适配层）。
 *
 * 几何规划统一由 commonMain 的 [BoardStrokeRenderer] 产出（与 Android 悬浮批注层 `BoardOverlayView` 共用），
 * 本文件只负责把图元落到 Compose [DrawScope]：
 * - pen / rect / arrow：按每条笔画 `stroke.color`（缺省/非法回退 accent）描边，圆头圆角，线宽与坐标由共享规划给出；
 * - eraser：`BlendMode.Clear`（调用方需提供离屏合成层，见 `App.kt` 的 `CompositingStrategy.Offscreen`），只擦除标注层。
 */
internal fun DrawScope.drawBoardStroke(
    stroke: BoardStroke,
    boardWidth: Float,
    boardHeight: Float,
    scale: Float,
) {
    val plan = BoardStrokeRenderer.plan(stroke, boardWidth, boardHeight, scale) ?: return
    drawBoardStrokePlan(plan)
}

internal fun DrawScope.drawBoardStrokePlan(plan: BoardStrokePlan) {
    // eraser 使用 BlendMode.Clear 只擦除标注层（颜色不参与）；其余工具按每笔 stroke.color 着色
    val color = if (plan.erase) Color.Black else Color(plan.colorArgb)
    val blend = if (plan.erase) BlendMode.Clear else BlendMode.SrcOver
    val strokeStyle = Stroke(width = plan.strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)

    for (shape in plan.shapes) {
        when (shape) {
            is BoardShape.Polyline -> {
                val points = shape.points
                if (points.isEmpty()) continue
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        val p = points[i]
                        lineTo(p.x, p.y)
                    }
                }
                drawPath(path = path, color = color, style = strokeStyle, blendMode = blend)
            }

            is BoardShape.Dot -> drawCircle(
                color = color,
                radius = shape.radius,
                center = Offset(shape.center.x, shape.center.y),
                blendMode = blend,
            )

            is BoardShape.Rect -> drawRect(
                color = color,
                topLeft = Offset(shape.left, shape.top),
                size = Size(shape.width, shape.height),
                style = strokeStyle,
                blendMode = blend,
            )
        }
    }
}

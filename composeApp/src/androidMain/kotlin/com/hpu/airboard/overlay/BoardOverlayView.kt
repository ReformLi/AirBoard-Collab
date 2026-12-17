package com.hpu.airboard.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.view.View
import com.hpu.airboard.core.BoardShape
import com.hpu.airboard.core.BoardStrokePlan
import com.hpu.airboard.core.BoardStrokeRenderer
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.protocol.Tool

/**
 * 全屏透明悬浮批注层视图（观看模式，Phase 3-1）。
 *
 * - 完全透明、无背景、无 chrome，只绘制 [StrokeSnapshot] 中的浏览器标注；
 * - 几何规划复用 commonMain 的 [BoardStrokeRenderer]，与发起端应用内 Canvas / 浏览器画布语义一致：
 *   归一化坐标 → 视图宽高，`scale = max(W,H)/960`，pen/rect/arrow 品牌主色描边（圆头圆角），eraser 双倍线宽；
 * - eraser 使用 `PorterDuff.Mode.CLEAR` 只擦除本层标注：存在 eraser 时用 `saveLayer` 隔离离屏层，
 *   避免擦穿悬浮层下方的屏幕内容（对应 Compose 端 `CompositingStrategy.Offscreen` + `BlendMode.Clear`）；
 * - 坐标相对整个悬浮层（即整个显示区），与 MediaProjection 采集的全屏画面 1:1 对齐。
 *
 * 本类只在主线程被创建 / 更新 / 绘制（见 [AndroidFloatingOverlay]）。
 */
internal class BoardOverlayView(context: Context) : View(context) {

    private var snapshot: StrokeSnapshot = StrokeSnapshot(emptyList(), 0L)
    private val path = Path()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = BoardStrokeRenderer.ACCENT_ARGB
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = BoardStrokeRenderer.ACCENT_ARGB
    }

    private val clearStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val clearDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    init {
        setWillNotDraw(false)
        // 观看模式：悬浮层纯绘制，不参与点击/焦点（窗口层另有 FLAG_NOT_TOUCHABLE / FLAG_NOT_FOCUSABLE）
        isClickable = false
        isFocusable = false
    }

    /** 更新待绘制快照；调用方保证在主线程执行，相同快照引用不触发重绘。 */
    fun updateSnapshot(newSnapshot: StrokeSnapshot) {
        if (newSnapshot === snapshot) return
        snapshot = newSnapshot
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 旋转 / 分辨率变化：按新的视图尺寸重绘（归一化坐标自动适配）
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val strokes = snapshot.strokes
        if (strokes.isEmpty()) return

        val scale = BoardStrokeRenderer.renderScale(w, h)
        val hasEraser = strokes.any { it.tool == Tool.ERASER }
        val layer = if (hasEraser) canvas.saveLayer(0f, 0f, w, h, null) else -1
        try {
            for (stroke in strokes) {
                val plan = BoardStrokeRenderer.plan(stroke, w, h, scale) ?: continue
                drawPlan(canvas, plan)
            }
        } finally {
            if (layer >= 0) canvas.restoreToCount(layer)
        }
    }

    private fun drawPlan(canvas: Canvas, plan: BoardStrokePlan) {
        val stroke = if (plan.erase) clearStrokePaint else strokePaint
        stroke.strokeWidth = plan.strokeWidth
        val dot = if (plan.erase) clearDotPaint else dotPaint
        for (shape in plan.shapes) {
            when (shape) {
                is BoardShape.Polyline -> {
                    val points = shape.points
                    if (points.isEmpty()) continue
                    path.reset()
                    path.moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        val p = points[i]
                        path.lineTo(p.x, p.y)
                    }
                    canvas.drawPath(path, stroke)
                }

                is BoardShape.Dot -> canvas.drawCircle(shape.center.x, shape.center.y, shape.radius, dot)

                is BoardShape.Rect -> canvas.drawRect(
                    shape.left,
                    shape.top,
                    shape.left + shape.width,
                    shape.top + shape.height,
                    stroke,
                )
            }
        }
    }
}

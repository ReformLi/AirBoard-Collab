package com.hpu.airboard.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.view.MotionEvent
import android.view.View
import com.hpu.airboard.core.BoardShape
import com.hpu.airboard.core.BoardStrokePlan
import com.hpu.airboard.core.BoardStrokeRenderer
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.host.normalizeOverlayPoint
import com.hpu.airboard.host.shouldAppendOverlayPoint
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Tool

/** 悬浮层本地绘制事件回调（由 [AndroidFloatingOverlay] 转发给 AirBoardController）。 */
internal interface OverlayStrokeListener {
    fun onStrokeStart(point: Point, tool: Tool, lineWidth: Int)
    fun onStrokeMove(point: Point)
    fun onStrokeEnd(point: Point)
}

/**
 * 全屏透明悬浮批注层视图（Phase 3-1 观看 + Phase 3-2 子批次 1 触摸绘制）。
 *
 * - 完全透明、无背景、无 chrome，只绘制 [StrokeSnapshot] 中的标注（浏览器或本地悬浮层提交）；
 * - 几何规划复用 commonMain 的 [BoardStrokeRenderer]，与发起端应用内 Canvas / 浏览器画布语义一致：
 *   归一化坐标 → 视图宽高，`scale = max(W,H)/960`，pen/rect/arrow 按每笔 `stroke.color` 描边（缺省 accent，圆头圆角），eraser 双倍线宽；
 * - eraser 使用 `PorterDuff.Mode.CLEAR` 只擦除本层标注：存在 eraser 时用 `saveLayer` 隔离离屏层，
 *   避免擦穿悬浮层下方的屏幕内容（对应 Compose 端 `CompositingStrategy.Offscreen` + `BlendMode.Clear`）；
 * - 触摸绘制（仅绘制模式）：`ACTION_DOWN/MOVE/UP/CANCEL` → 归一化坐标 → [OverlayStrokeListener]；
 *   只跟踪第一个 pointer（多指时忽略其他指针），采样距离与浏览器一致（`MIN_POINT_DISTANCE = 0.0015`）；
 *   观看模式下不处理触摸（窗口层另有 `FLAG_NOT_TOUCHABLE`，触摸直接穿透到下层应用）；
 * - 渲染策略（T4-a）：始终从 StrokeStore 快照渲染，无本地乐观图层；提交后由快照流触发重绘。
 *
 * 本类只在主线程被创建 / 更新 / 绘制 / 触摸（见 [AndroidFloatingOverlay]）。
 */
internal class BoardOverlayView(context: Context) : View(context) {

    private var snapshot: StrokeSnapshot = StrokeSnapshot(emptyList(), 0L)
    private var drawState: FloatingOverlayDrawState = FloatingOverlayDrawState()
    private var strokeListener: OverlayStrokeListener? = null

    /** 当前活动 pointer id；null 表示没有进行中的手势。 */
    private var activePointerId: Int? = null
    private var lastSentPoint: Point? = null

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
        // 不参与焦点（窗口层另有 FLAG_NOT_FOCUSABLE）；绘制模式下的触摸由 onTouchEvent 处理
        isClickable = false
        isFocusable = false
    }

    /** 设置本地绘制事件回调（由 [AndroidFloatingOverlay] 在 show 时注入）。 */
    fun setStrokeListener(listener: OverlayStrokeListener?) {
        strokeListener = listener
    }

    /**
     * 更新绘制状态（模式 / 工具 / 线宽）。
     * 从绘制模式切到观看模式时自动收尾进行中的笔画（以最后采样点发送 end），避免笔画悬挂未完成。
     */
    fun setDrawState(newState: FloatingOverlayDrawState) {
        val wasDrawing = drawState.isDrawing
        drawState = newState
        if (wasDrawing && !newState.isDrawing) {
            finishActiveGesture()
        }
    }

    /** 结束当前进行中的本地手势（若有）：以最后采样点发送 end 并释放 pointer 跟踪。幂等。 */
    fun finishActiveGesture() {
        if (activePointerId == null) return
        activePointerId = null
        val endPoint = lastSentPoint
        lastSentPoint = null
        if (endPoint != null) {
            strokeListener?.onStrokeEnd(endPoint)
        }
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

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!drawState.isDrawing) return false
        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (activePointerId != null) return true // 同一时刻只允许一条本地活动笔画（忽略多指）
                val point = normalizeOverlayPoint(event.x, event.y, viewWidth, viewHeight) ?: return false
                activePointerId = event.getPointerId(0)
                lastSentPoint = point
                strokeListener?.onStrokeStart(point, drawState.tool, drawState.lineWidth)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val pointerId = activePointerId ?: return false
                val index = event.findPointerIndex(pointerId)
                if (index < 0) return false
                // 批量点：先处理历史采样（更平滑），再处理当前点
                for (i in 0 until event.historySize) {
                    appendTouchPoint(event.getHistoricalX(index, i), event.getHistoricalY(index, i), viewWidth, viewHeight)
                }
                appendTouchPoint(event.getX(index), event.getY(index), viewWidth, viewHeight)
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerId = activePointerId ?: return true
                val actionIndex = event.actionIndex
                if (event.getPointerId(actionIndex) == pointerId) {
                    appendTouchPoint(event.getX(actionIndex), event.getY(actionIndex), viewWidth, viewHeight)
                    finishActiveGesture()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val pointerId = activePointerId ?: return false
                val index = event.findPointerIndex(pointerId)
                if (index >= 0) {
                    appendTouchPoint(event.getX(index), event.getY(index), viewWidth, viewHeight)
                }
                finishActiveGesture()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                finishActiveGesture()
                return true
            }
        }
        return true
    }

    private fun appendTouchPoint(x: Float, y: Float, viewWidth: Float, viewHeight: Float) {
        val point = normalizeOverlayPoint(x, y, viewWidth, viewHeight) ?: return
        if (!shouldAppendOverlayPoint(lastSentPoint, point)) return
        lastSentPoint = point
        strokeListener?.onStrokeMove(point)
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
        if (!plan.erase) stroke.color = plan.colorArgb
        stroke.strokeWidth = plan.strokeWidth
        val dot = if (plan.erase) clearDotPaint else dotPaint
        if (!plan.erase) dot.color = plan.colorArgb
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

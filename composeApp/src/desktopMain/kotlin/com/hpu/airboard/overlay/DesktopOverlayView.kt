package com.hpu.airboard.overlay

import com.hpu.airboard.core.BoardShape
import com.hpu.airboard.core.BoardStrokeRenderer
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.desktopOverlayBackgroundAlpha
import com.hpu.airboard.host.normalizeOverlayPoint
import com.hpu.airboard.host.shouldAppendOverlayPoint
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Tool
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import javax.swing.JPanel
import kotlin.math.roundToInt

/** 置顶层画布输入回调：子框显示期间指针移到画布 / 按下开始作画前通知宿主。 */
internal interface DesktopOverlayInputListener {
    /** 指针在画布窗口上移动 / 进入（屏幕坐标）；宿主据此判断是否仍处于按钮↔子框转移通道。 */
    fun onOverlayPointerMoved(screenX: Int, screenY: Int)

    /** 即将开始新笔画前调用：宿主先收起仍显示的 hover 子框，确保子框消失后才开始作画。 */
    fun onBeforeStrokeStart()
}

/** 置顶层笔画输入回调（与 Android 悬浮层 `OverlayStrokeListener` 语义一致）。 */
internal interface DesktopOverlayStrokeListener {
    fun onStrokeStart(tool: Tool, lineWidth: Int, point: Point)
    fun onStrokeMove(point: Point)
    fun onStrokeEnd(point: Point)
}

/**
 * PC 桌面置顶批注层画布（AWT 全屏透明窗口的内容面板）。
 *
 * 渲染与 Android 悬浮层 `BoardOverlayView` 对齐：
 * - 几何统一由 commonMain [BoardStrokeRenderer] 规划（pen / rect / arrow / eraser 语义一致）；
 * - 标注先画到离屏 ARGB 图层，橡皮擦用 [AlphaComposite.Clear] 只擦标注层，不擦穿下层画面；
 * - 背景 alpha 由绘制模式决定：观看 `0`（透明像素点击穿透），绘制 `1`（视觉不可见但整窗命中，
 *   见 `docs/ARCHITECTURE.md` 第 13 节与探针实测结论）。
 */
internal class DesktopOverlayView : JPanel() {

    var strokeListener: DesktopOverlayStrokeListener? = null
    var inputListener: DesktopOverlayInputListener? = null

    private var snapshot: StrokeSnapshot = StrokeSnapshot(emptyList(), 0L)
    private var drawingMode: Boolean = false
    /** 组 18：批注层是否隐藏（隐藏时不渲染标注，快照数据仍保留；恢复后重绘当前 strokes）。 */
    private var annotationsHidden: Boolean = false
    private var tool: Tool = Tool.PEN
    private var lineWidth: Int = 4

    private var layer: BufferedImage? = null
    private var activeStroke: Boolean = false
    private var lastSentPoint: Point? = null

    init {
        isOpaque = true
        background = Color(0, 0, 0, 0)
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) = handlePress(e)
            override fun mouseReleased(e: MouseEvent) = handleRelease(e)
            override fun mouseEntered(e: MouseEvent) = notifyPointerMoved(e)
        })
        addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) = notifyPointerMoved(e)
            override fun mouseDragged(e: MouseEvent) = handleDrag(e)
        })
    }

    /** 更新标注快照并重绘（调用方已做 30fps 节流）。 */
    fun updateSnapshot(newSnapshot: StrokeSnapshot) {
        if (snapshot === newSnapshot) return
        snapshot = newSnapshot
        repaint()
    }

    /**
     * 切换观看 / 绘制模式：绘制模式把背景 alpha 设为 1，使整窗参与命中测试；
     * 退出绘制模式时以最后采样点收尾进行中笔画，避免悬挂笔画。
     */
    fun setDrawingMode(enabled: Boolean) {
        if (drawingMode == enabled) return
        if (!enabled) finishActiveGesture()
        drawingMode = enabled
        background = Color(0, 0, 0, desktopOverlayBackgroundAlpha(enabled))
        repaint()
    }

    /** 组 18：隐藏 / 恢复批注层渲染（隐藏时画布清空且不渲染标注，但保留 snapshot；恢复后立即重绘当前 strokes）。 */
    fun setAnnotationsHidden(hidden: Boolean) {
        if (annotationsHidden == hidden) return
        annotationsHidden = hidden
        repaint()
    }

    fun setTool(newTool: Tool) {
        tool = newTool
    }

    fun setLineWidth(newWidth: Int) {
        lineWidth = newWidth
    }

    /** 以最后采样点结束进行中笔画（退出绘制模式 / 关闭置顶层时调用）。 */
    fun finishActiveGesture() {
        if (!activeStroke) return
        val point = lastSentPoint
        activeStroke = false
        lastSentPoint = null
        if (point != null) strokeListener?.onStrokeEnd(point)
    }

    private fun notifyPointerMoved(e: MouseEvent) {
        inputListener?.onOverlayPointerMoved(e.xOnScreen, e.yOnScreen)
    }

    private fun handlePress(e: MouseEvent) {
        if (!drawingMode || e.button != MouseEvent.BUTTON1) return
        val point = normalized(e) ?: return
        // 子框仍显示时先同步收起子框，确保“子框消失后才确定配置并开始作画”
        inputListener?.onBeforeStrokeStart()
        activeStroke = true
        lastSentPoint = point
        strokeListener?.onStrokeStart(tool, lineWidth, point)
    }

    private fun handleDrag(e: MouseEvent) {
        if (!drawingMode || !activeStroke) return
        val point = normalized(e) ?: return
        if (!shouldAppendOverlayPoint(lastSentPoint, point)) return
        lastSentPoint = point
        strokeListener?.onStrokeMove(point)
    }

    private fun handleRelease(e: MouseEvent) {
        if (!activeStroke) return
        val point = normalized(e) ?: lastSentPoint ?: return
        activeStroke = false
        lastSentPoint = null
        strokeListener?.onStrokeEnd(point)
    }

    private fun normalized(e: MouseEvent): Point? =
        normalizeOverlayPoint(e.x.toFloat(), e.y.toFloat(), width.toFloat(), height.toFloat())

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            // 先按当前模式铺底色（观看 alpha=0 / 绘制 alpha=1），再叠加标注图层
            g2.composite = AlphaComposite.Src
            g2.color = background
            g2.fillRect(0, 0, width, height)
            g2.composite = AlphaComposite.SrcOver
            paintStrokes(g2, width, height)
        } finally {
            g2.dispose()
        }
    }

    private fun paintStrokes(g2: Graphics2D, boardWidth: Int, boardHeight: Int) {
        // 组 18：批注层隐藏时不渲染任何标注（paintComponent 已先铺透明底，旧像素被清空）；stroke 数据保留在 snapshot 中
        if (annotationsHidden) return
        if (boardWidth <= 0 || boardHeight <= 0 || snapshot.strokes.isEmpty()) return
        val layer = ensureLayer(boardWidth, boardHeight)
        val lg = layer.createGraphics()
        try {
            lg.composite = AlphaComposite.Clear
            lg.fillRect(0, 0, boardWidth, boardHeight)
            lg.composite = AlphaComposite.SrcOver
            lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            lg.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)

            val plans = BoardStrokeRenderer.planAll(
                snapshot.strokes,
                boardWidth.toFloat(),
                boardHeight.toFloat(),
            )
            for (plan in plans) {
                lg.composite = if (plan.erase) AlphaComposite.Clear else AlphaComposite.SrcOver
                // 非橡皮按笔画 color 着色（缺省/非法由规划阶段回退 accent）；橡皮走 Clear 不依赖颜色
                lg.color = if (plan.erase) Color.BLACK else Color(plan.colorArgb, true)
                lg.stroke = BasicStroke(plan.strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                for (shape in plan.shapes) {
                    when (shape) {
                        is BoardShape.Polyline -> {
                            val points = shape.points
                            if (points.isEmpty()) continue
                            val path = Path2D.Float()
                            path.moveTo(points.first().x, points.first().y)
                            for (index in 1 until points.size) {
                                path.lineTo(points[index].x, points[index].y)
                            }
                            lg.draw(path)
                        }

                        is BoardShape.Dot -> lg.fillOval(
                            (shape.center.x - shape.radius).roundToInt(),
                            (shape.center.y - shape.radius).roundToInt(),
                            (shape.radius * 2f).roundToInt().coerceAtLeast(1),
                            (shape.radius * 2f).roundToInt().coerceAtLeast(1),
                        )

                        is BoardShape.Rect -> lg.draw(
                            Rectangle2D.Float(shape.left, shape.top, shape.width, shape.height),
                        )
                    }
                }
            }
        } finally {
            lg.dispose()
        }
        g2.drawImage(layer, 0, 0, null)
    }

    private fun ensureLayer(boardWidth: Int, boardHeight: Int): BufferedImage {
        val current = layer
        if (current != null && current.width == boardWidth && current.height == boardHeight) return current
        return BufferedImage(boardWidth, boardHeight, BufferedImage.TYPE_INT_ARGB).also { layer = it }
    }
}

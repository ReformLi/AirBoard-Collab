package com.hpu.airboard.overlay

import com.hpu.airboard.host.DESKTOP_OVERLAY_TOOLBAR_PANEL_ALPHA
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.host.FloatingOverlaySettings
import com.hpu.airboard.host.desktopOverlayToolbarScale
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JPanel
import kotlin.math.roundToInt

/** PC 工具栏 hover 二级子框交互回调。 */
internal interface DesktopOverlayHoverSubPanelListener {
    fun onSelectColor(color: String)
    fun onSelectLineWidth(lineWidth: Int)
    fun onPointerEnter()
    fun onPointerExit()
}

/**
 * PC 置顶工具栏 hover 二级子框（AWT 自绘 `JPanel`，由宿主包在独立不可聚焦 `JWindow` 中）。
 *
 * 与 Android 2.9 设置弹框同一视觉令牌：
 * - 面板 `surface #171A21`、1px `#2A2F3A`、圆角 12、内边距 10、整体 alpha 90%（与工具栏一致）；
 * - 颜色行：6 色圆形色块（直径 28、间距 8），取自 [FloatingOverlaySettings.COLOR_PRESETS]，
 *   选中态 2px `accent` 外环，未选中浅描边（保证白/黑色块在深底上可辨）；
 * - 线宽行：2 / 4 / 8 三档（宽 56、间距 8、高 34），圆点示意粗细 + 数字，选中 `accentSoft` 底 + `accent`；
 * - 橡皮子框仅显示线宽行，宽度自适应收窄（228 → 204 逻辑像素，不强行留空）；
 * - 全部尺寸按 [desktopOverlayToolbarScale] 放大（上限 1.5，与工具栏一致）。
 *
 * 指针进入 / 离开由宿主定时器做 280ms 开 / 关延迟；点击色块或线宽后子框保持打开，重绘选中态。
 */
internal class DesktopOverlayHoverSubPanel(
    scaleFactor: Float,
    private val listener: DesktopOverlayHoverSubPanelListener,
) : JPanel() {

    companion object {
        const val PADDING: Float = 10f
        const val RADIUS: Float = 12f
        const val COLOR_ROW_HEIGHT: Float = 34f
        const val SWATCH_SIZE: Float = 28f
        const val SWATCH_GAP: Float = 8f
        const val WIDTH_ROW_HEIGHT: Float = 34f
        const val WIDTH_OPTION_WIDTH: Float = 56f
        const val WIDTH_OPTION_GAP: Float = 8f
        const val ROW_GAP: Float = 10f

        private val SURFACE = Color(0x17, 0x1A, 0x21)
        private val BORDER = Color(0x2A, 0x2F, 0x3A)
        private val BUTTON_BG = Color(0x1F, 0x23, 0x2C)
        private val HOVER_BG = Color(0x26, 0x2B, 0x36)
        private val TEXT = Color(0xF5, 0xF7, 0xFA)
        private val ACCENT = Color(0xFF, 0x6B, 0x35)
        private val ACCENT_SOFT = Color(0xFF, 0x6B, 0x35, 0x24)
        private val ACCENT_SOFT_HOVER = Color(0xFF, 0x6B, 0x35, 0x38)
        private val SHADOW = Color(0, 0, 0, 70)
        private const val FONT_SIZE: Int = 12
    }

    private val scale: Float = desktopOverlayToolbarScale(scaleFactor)
    private val colors: List<String> = FloatingOverlaySettings.COLOR_PRESETS
    private val widths: List<Int> = FloatingOverlaySettings.LINE_WIDTH_OPTIONS

    private var showColorRow: Boolean = true
    private var selectedColor: String = com.hpu.airboard.core.AppConfig.STROKE_COLOR_UI_DEFAULT
    private var selectedWidth: Int = FloatingOverlayDrawState.DEFAULT_LINE_WIDTH
    private var hovered: Pair<String, Int>? = null // first: "color"/"width", second: index

    init {
        isOpaque = false
        addMouseListener(object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) = listener.onPointerEnter()
            override fun mouseExited(e: MouseEvent) {
                if (hovered != null) {
                    hovered = null
                    cursor = Cursor.getDefaultCursor()
                    repaint()
                }
                listener.onPointerExit()
            }

            override fun mousePressed(e: MouseEvent) = handlePress(e)
        })
        addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) = updateHover(e)
        })
        render(showColorRow = true, color = selectedColor, lineWidth = selectedWidth)
    }

    /** 刷新子框内容并重算 preferredSize（切换工具 / 颜色 / 线宽后调用）。 */
    fun render(showColorRow: Boolean, color: String, lineWidth: Int) {
        this.showColorRow = showColorRow
        this.selectedColor = color
        this.selectedWidth = lineWidth
        preferredSize = Dimension(
            ((PADDING * 2 + (if (showColorRow) 208f else 184f)) * scale).roundToInt(),
            ((PADDING * 2 + COLOR_ROW_HEIGHT + (if (showColorRow) ROW_GAP + WIDTH_ROW_HEIGHT else 0f)) * scale).roundToInt(),
        )
        revalidate()
        repaint()
    }

    private fun widthRowY(): Float =
        PADDING + if (showColorRow) COLOR_ROW_HEIGHT + ROW_GAP else 0f

    private fun swatchCenter(index: Int): Pair<Float, Float> =
        PADDING + index * (SWATCH_SIZE + SWATCH_GAP) + SWATCH_SIZE / 2f to PADDING + COLOR_ROW_HEIGHT / 2f

    private fun widthOptionRect(index: Int): java.awt.geom.Rectangle2D.Float = java.awt.geom.Rectangle2D.Float(
        PADDING + index * (WIDTH_OPTION_WIDTH + WIDTH_OPTION_GAP),
        widthRowY(),
        WIDTH_OPTION_WIDTH,
        WIDTH_ROW_HEIGHT,
    )

    private fun hitTest(logicalX: Float, logicalY: Float): Pair<String, Int>? {
        if (showColorRow) {
            for (i in colors.indices) {
                val (cx, cy) = swatchCenter(i)
                if ((logicalX - cx) * (logicalX - cx) + (logicalY - cy) * (logicalY - cy) <= 16f * 16f) {
                    return "color" to i
                }
            }
        }
        for (i in widths.indices) {
            if (widthOptionRect(i).contains(logicalX.toDouble(), logicalY.toDouble())) return "width" to i
        }
        return null
    }

    private fun updateHover(e: MouseEvent) {
        val next = hitTest((e.x / scale).toFloat(), (e.y / scale).toFloat())
        if (next != hovered) {
            hovered = next
            cursor = if (next != null) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()
            repaint()
        }
    }

    private fun handlePress(e: MouseEvent) {
        if (e.button != MouseEvent.BUTTON1) return
        val hit = hitTest((e.x / scale).toFloat(), (e.y / scale).toFloat()) ?: return
        when (hit.first) {
            "color" -> listener.onSelectColor(colors[hit.second])
            "width" -> listener.onSelectLineWidth(widths[hit.second])
        }
        // 点击后子框保持打开（用户可能还要调另一项），仅刷新选中态
        repaint()
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.composite = AlphaComposite.Src
            g2.color = Color(0, 0, 0, 0)
            g2.fillRect(0, 0, width, height)
            g2.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, DESKTOP_OVERLAY_TOOLBAR_PANEL_ALPHA)
            g2.scale(scale.toDouble(), scale.toDouble())
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            val panelWidth = PADDING * 2 + (if (showColorRow) 208f else 184f)
            val panelHeight = PADDING * 2 + COLOR_ROW_HEIGHT + (if (showColorRow) ROW_GAP + WIDTH_ROW_HEIGHT else 0f)
            g2.color = SHADOW
            g2.fill(RoundRectangle2D.Float(0f, 6f, panelWidth, panelHeight, RADIUS, RADIUS))
            g2.color = SURFACE
            g2.fill(RoundRectangle2D.Float(0f, 0f, panelWidth, panelHeight, RADIUS, RADIUS))
            g2.color = BORDER
            g2.stroke = BasicStroke(1f)
            g2.draw(RoundRectangle2D.Float(0.5f, 0.5f, panelWidth - 1f, panelHeight - 1f, RADIUS, RADIUS))

            if (showColorRow) {
                for (i in colors.indices) {
                    val hex = colors[i]
                    val (cx, cy) = swatchCenter(i)
                    val selected = hex.equals(selectedColor, ignoreCase = true)
                    val isHovered = hovered == "color" to i
                    if (selected) {
                        g2.color = ACCENT
                        g2.stroke = BasicStroke(2f)
                        g2.draw(Ellipse2D.Double((cx - 16).toDouble(), (cy - 16).toDouble(), 32.0, 32.0))
                    }
                    g2.color = Color.decode(hex)
                    g2.fill(
                        Ellipse2D.Double(
                            (cx - SWATCH_SIZE / 2).toDouble(),
                            (cy - SWATCH_SIZE / 2).toDouble(),
                            SWATCH_SIZE.toDouble(),
                            SWATCH_SIZE.toDouble(),
                        ),
                    )
                    g2.color = if (selected) ACCENT else BORDER
                    g2.stroke = BasicStroke(if (selected) 1.5f else 1f)
                    g2.draw(
                        Ellipse2D.Double(
                            (cx - SWATCH_SIZE / 2).toDouble(),
                            (cy - SWATCH_SIZE / 2).toDouble(),
                            SWATCH_SIZE.toDouble(),
                            SWATCH_SIZE.toDouble(),
                        ),
                    )
                    if (isHovered && !selected) {
                        g2.color = TEXT
                        g2.stroke = BasicStroke(1f)
                        g2.draw(Ellipse2D.Double((cx - 15).toDouble(), (cy - 15).toDouble(), 30.0, 30.0))
                    }
                }
            }

            for (i in widths.indices) {
                val width = widths[i]
                val rect = widthOptionRect(i)
                val selected = width == selectedWidth
                val isHovered = hovered == "width" to i
                g2.color = when {
                    selected && isHovered -> ACCENT_SOFT_HOVER
                    selected -> ACCENT_SOFT
                    isHovered -> HOVER_BG
                    else -> BUTTON_BG
                }
                g2.fill(RoundRectangle2D.Float(rect.x, rect.y, rect.width, rect.height, 10f, 10f))
                val foreground = if (selected) ACCENT else TEXT
                val dotDiameter = when (width) {
                    2 -> 5f
                    4 -> 8f
                    else -> 13f
                }
                val dotCx = rect.x + 15f
                val dotCy = rect.y + rect.height / 2f
                g2.color = foreground
                g2.fill(
                    Ellipse2D.Double(
                        (dotCx - dotDiameter / 2).toDouble(),
                        (dotCy - dotDiameter / 2).toDouble(),
                        dotDiameter.toDouble(),
                        dotDiameter.toDouble(),
                    ),
                )
                g2.font = Font(Font.SANS_SERIF, Font.PLAIN, FONT_SIZE)
                val label = width.toString()
                val fm = g2.fontMetrics
                g2.drawString(
                    label,
                    rect.x + 28f,
                    rect.y + (rect.height - fm.height) / 2f + fm.ascent,
                )
            }
        } finally {
            g2.dispose()
        }
    }
}

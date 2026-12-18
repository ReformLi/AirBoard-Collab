package com.hpu.airboard.overlay

import com.hpu.airboard.host.FloatingOverlayMode
import com.hpu.airboard.protocol.Tool
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.awt.geom.RoundRectangle2D
import javax.swing.JPanel

/** 置顶批注层工具栏动作（与 Android 悬浮工具栏语义一致）。 */
internal enum class DesktopToolbarAction {
    TOGGLE_MODE,
    TOOL_PEN,
    TOOL_RECT,
    TOOL_ARROW,
    TOOL_ERASER,
    WIDTH_2,
    WIDTH_4,
    WIDTH_8,
    UNDO,
    CLEAR,
}

/**
 * PC 桌面置顶批注层的右下角悬浮工具栏（AWT 自绘，独立 `JWindow`）。
 *
 * 视觉严格复用 `docs/UI_DESIGN.md` 2.6（与 Android 悬浮工具栏一致）：
 * 面板 292×108、圆角 14、底 `#0E1014` 90% 不透明、描边 `#2A2F3A`；
 * 按钮 52×44、间距 4、圆角 10；选中工具/线宽用 `accentSoft` 底 + `accent` 文字；
 * 绘制模式下“完成”为实心 `accent` 底 + `onAccent` 文字，观看模式下“编辑”为 `accent` 文字。
 *
 * 使用 AWT 自绘而非 Compose：Compose 的透明窗口在 Windows 会强制 `alpha=1` 背景以阻止点击穿透
 * （见 Compose 1.7.3 `Utils.desktop.kt`），与置顶层“观看模式穿透”的目标冲突。
 */
internal class DesktopOverlayToolbarView(
    scaleFactor: Float = 1f,
    private val onAction: (DesktopToolbarAction) -> Unit,
) : JPanel() {

    companion object {
        const val BUTTON_WIDTH: Int = 52
        const val BUTTON_HEIGHT: Int = 44
        const val GAP: Int = 4
        const val PADDING: Int = 8
        const val PANEL_WIDTH: Int = PADDING * 2 + BUTTON_WIDTH * 5 + GAP * 4
        const val PANEL_HEIGHT: Int = PADDING * 2 + BUTTON_HEIGHT * 2 + GAP

        private val PANEL_BG = Color(0x0E, 0x10, 0x14, 0xE6)
        private val BORDER = Color(0x2A, 0x2F, 0x3A)
        private val BUTTON_BG = Color(0x1F, 0x23, 0x2C)
        private val TEXT = Color(0xF5, 0xF7, 0xFA)
        private val ACCENT = Color(0xFF, 0x6B, 0x35)
        private val ACCENT_SOFT = Color(0xFF, 0x6B, 0x35, 0x24)
        private val ON_ACCENT = Color(0x1A, 0x0F, 0x0A)

        /** 悬停底色（规范 1.5 Secondary 悬停色 #262B36）与按压底色（规范 1.1 borderStrong #3A4150）。 */
        private val HOVER_BG = Color(0x26, 0x2B, 0x36)
        private val PRESSED_BG = Color(0x3A, 0x41, 0x50)

        /** 禁用态整按钮不透明度（规范 1.5 / Q14 统一 0.38）。 */
        private const val DISABLED_ALPHA: Float = 0.38f

        private val ACTIONS = listOf(
            DesktopToolbarAction.TOGGLE_MODE,
            DesktopToolbarAction.TOOL_PEN,
            DesktopToolbarAction.TOOL_RECT,
            DesktopToolbarAction.TOOL_ARROW,
            DesktopToolbarAction.TOOL_ERASER,
            DesktopToolbarAction.WIDTH_2,
            DesktopToolbarAction.WIDTH_4,
            DesktopToolbarAction.WIDTH_8,
            DesktopToolbarAction.UNDO,
            DesktopToolbarAction.CLEAR,
        )

        fun preferredPanelSize(): Dimension = Dimension(PANEL_WIDTH, PANEL_HEIGHT)
    }

    private var mode: FloatingOverlayMode = FloatingOverlayMode.VIEWING
    private var tool: Tool = Tool.PEN
    private var lineWidth: Int = 4
    private var canUndo: Boolean = false
    private var hoveredIndex: Int? = null
    private var pressedIndex: Int? = null

    /** 屏幕缩放因子：绘制的图形按该因子放大，保持与基准布局一致的视觉比例。 */
    private val scale: Float = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f

    init {
        isOpaque = false
        preferredSize = preferredPanelSize()
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                val index = buttonIndexAt((e.x / scale).toInt(), (e.y / scale).toInt()) ?: return
                // P4：按下只记录按下态（禁用按钮忽略），实际动作在 release 命中时触发
                if (!isActionEnabled(index)) return
                pressedIndex = index
                repaint()
            }

            override fun mouseReleased(e: MouseEvent) {
                val pressed = pressedIndex ?: return
                pressedIndex = null
                val releasedIndex = buttonIndexAt((e.x / scale).toInt(), (e.y / scale).toInt())
                if (releasedIndex == pressed && isActionEnabled(pressed)) {
                    onAction(ACTIONS[pressed])
                }
                repaint()
            }

            override fun mouseExited(e: MouseEvent) {
                if (hoveredIndex != null) {
                    hoveredIndex = null
                    repaint()
                }
            }
        })
        addMouseMotionListener(object : MouseMotionAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                val index = buttonIndexAt((e.x / scale).toInt(), (e.y / scale).toInt())
                if (index != hoveredIndex) {
                    hoveredIndex = index
                    repaint()
                }
            }
        })
    }

    /** 刷新工具栏展示状态并重绘（模式 / 工具 / 线宽 / 撤销可用性变化后调用）。 */
    fun render(
        mode: FloatingOverlayMode,
        tool: Tool,
        lineWidth: Int,
        canUndo: Boolean = false,
    ) {
        this.mode = mode
        this.tool = tool
        this.lineWidth = lineWidth
        this.canUndo = canUndo
        repaint()
    }

    /** 撤销键在“自己无已完成笔画”时禁用（规范 2.6 / 2.7 / Q7）；其余键始终可用。 */
    private fun isActionEnabled(index: Int): Boolean =
        ACTIONS.getOrNull(index) != DesktopToolbarAction.UNDO || canUndo

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            // 先按组件实际像素清为全透明，避免模式切换后残留旧像素
            g2.composite = AlphaComposite.Src
            g2.color = Color(0, 0, 0, 0)
            g2.fillRect(0, 0, width, height)
            g2.composite = AlphaComposite.SrcOver
            // 按屏幕缩放因子放大绘制，保持 2.6 节基准布局比例
            g2.scale(scale.toDouble(), scale.toDouble())
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            g2.color = PANEL_BG
            g2.fill(RoundRectangle2D.Float(0.5f, 0.5f, PANEL_WIDTH - 1f, PANEL_HEIGHT - 1f, 14f, 14f))
            g2.color = BORDER
            g2.stroke = BasicStroke(1f)
            g2.draw(RoundRectangle2D.Float(0.5f, 0.5f, PANEL_WIDTH - 1f, PANEL_HEIGHT - 1f, 14f, 14f))

            for (index in ACTIONS.indices) {
                val rect = buttonRect(index)
                if (rect == null) continue
                paintButton(g2, index, rect, textOf(index), selected(index), modeButton = index == 0)
            }
        } finally {
            g2.dispose()
        }
    }

    private fun paintButton(
        g2: Graphics2D,
        index: Int,
        rect: java.awt.Rectangle,
        label: String,
        selected: Boolean,
        modeButton: Boolean,
    ) {
        val drawingMode = mode == FloatingOverlayMode.DRAWING
        val filledAccent = modeButton && drawingMode
        val disabled = !isActionEnabled(index)
        val hovered = !disabled && hoveredIndex == index
        val pressed = !disabled && pressedIndex == index
        val background = when {
            filledAccent -> ACCENT
            selected -> ACCENT_SOFT
            pressed -> PRESSED_BG
            hovered -> HOVER_BG
            else -> BUTTON_BG
        }
        val foreground = when {
            filledAccent -> ON_ACCENT
            selected -> ACCENT
            modeButton -> ACCENT
            else -> TEXT
        }
        val bold = selected || modeButton

        // P1：撤销禁用态整按钮 opacity 0.38（背景与文字一起降低不透明度）
        val previousComposite = g2.composite
        if (disabled) {
            g2.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, DISABLED_ALPHA)
        }
        g2.color = background
        g2.fill(RoundRectangle2D.Float(rect.x.toFloat(), rect.y.toFloat(), rect.width.toFloat(), rect.height.toFloat(), 10f, 10f))

        g2.color = foreground
        g2.font = Font(Font.SANS_SERIF, if (bold) Font.BOLD else Font.PLAIN, 12)
        val metrics: FontMetrics = g2.fontMetrics
        val textWidth = metrics.stringWidth(label)
        val textX = rect.x + (rect.width - textWidth) / 2
        val textY = rect.y + (rect.height - metrics.height) / 2 + metrics.ascent
        g2.drawString(label, textX, textY)
        g2.composite = previousComposite
    }

    private fun textOf(index: Int): String = when (index) {
        0 -> com.hpu.airboard.host.desktopOverlayModeLabel(mode)
        1 -> "画笔"
        2 -> "矩形"
        3 -> "箭头"
        4 -> "橡皮"
        5 -> "2"
        6 -> "4"
        7 -> "8"
        8 -> "撤销"
        else -> "清空"
    }

    private fun selected(index: Int): Boolean = when (index) {
        1 -> tool == Tool.PEN
        2 -> tool == Tool.RECT
        3 -> tool == Tool.ARROW
        4 -> tool == Tool.ERASER
        5 -> lineWidth == 2
        6 -> lineWidth == 4
        7 -> lineWidth == 8
        else -> false
    }

    /** 单个按钮在面板内的矩形；索引越界返回 null。 */
    private fun buttonRect(index: Int): java.awt.Rectangle? {
        if (index !in ACTIONS.indices) return null
        val row = index / 5
        val column = index % 5
        return java.awt.Rectangle(
            PADDING + column * (BUTTON_WIDTH + GAP),
            PADDING + row * (BUTTON_HEIGHT + GAP),
            BUTTON_WIDTH,
            BUTTON_HEIGHT,
        )
    }

    private fun buttonIndexAt(x: Int, y: Int): Int? {
        for (index in ACTIONS.indices) {
            val rect = buttonRect(index) ?: continue
            if (rect.contains(x, y)) return index
        }
        return null
    }
}

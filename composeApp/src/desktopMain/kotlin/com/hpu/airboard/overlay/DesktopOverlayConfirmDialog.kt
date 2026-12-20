package com.hpu.airboard.overlay

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JPanel
import javax.swing.JWindow

/**
 * PC 清空图层的轻量二次确认弹框（独立 AWT `JWindow`，覆盖当前共享屏幕）。
 *
 * 形态与 Android 设置弹框内的清空确认视图一致：半透明遮罩 `rgba(8,10,14,0.82)` + 居中卡片
 * （`surface #171A21`、圆角 16、1px `#2A2F3A`、内边距 24）；文案 [message]（默认
 * [com.hpu.airboard.host.DESKTOP_OVERLAY_CLEAR_CONFIRM_MESSAGE]）；按钮“取消”（Secondary）与
 * “确认清空”（Danger：`rgba(242,90,90,0.14)` 底 + `#F25A5A` 文字 + 35% danger 描边）。
 *
 * 交互：点击“取消” / 点击遮罩 / Esc → 取消返回；点击“确认清空” → 确认；
 * 点击卡片空白区不关闭；弹框覆盖工具栏（工具栏不可点）。结果经 [onResult] 只回调一次；
 * 宿主隐藏/关闭置顶层时调用 [dismissSilently] 静默销毁（不触发回调）。
 */
internal class DesktopOverlayConfirmDialog(
    screen: Rectangle,
    scaleFactor: Float = 1f,
    message: String,
    private val onResult: (Boolean) -> Unit,
) : JWindow() {

    private val scale: Float = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f
    private val panel = ConfirmPanel(scale, message) { confirmed -> finish(confirmed) }
    private var finished: Boolean = false

    init {
        background = Color(0, 0, 0, 0)
        isAlwaysOnTop = true
        focusableWindowState = true
        bounds = Rectangle(screen)
        contentPane = panel
    }

    /** 显示并请求焦点（Esc 取消需要键盘焦点）。 */
    fun showDialog() {
        isVisible = true
        toFront()
        panel.requestFocusInWindow()
    }

    /** 结束确认并回调结果（只回调一次）。 */
    private fun finish(confirmed: Boolean) {
        if (finished) return
        finished = true
        runCatching { isVisible = false }
        runCatching { dispose() }
        onResult(confirmed)
    }

    /** 静默关闭（宿主隐藏 / 关闭置顶层）：不触发 [onResult]。 */
    fun dismissSilently() {
        if (finished) return
        finished = true
        runCatching { isVisible = false }
        runCatching { dispose() }
    }

    private class ConfirmPanel(
        private val scale: Float,
        private val message: String,
        private val onChoice: (Boolean) -> Unit,
    ) : JPanel() {

        companion object {
            const val CARD_WIDTH: Float = 340f
            const val CARD_HEIGHT: Float = 140f
            const val CARD_RADIUS: Float = 16f
            const val CARD_PADDING: Float = 24f
            const val BUTTON_HEIGHT: Float = 40f
            const val BUTTON_GAP: Float = 16f
            const val BUTTON_BOTTOM_PADDING: Float = 20f

            private val MASK = Color(0x08, 0x0A, 0x0E, 209) // rgba(8,10,14,0.82)
            private val SURFACE = Color(0x17, 0x1A, 0x21)
            private val BORDER = Color(0x2A, 0x2F, 0x3A)
            private val TEXT_PRIMARY = Color(0xF5, 0xF7, 0xFA)
            private val SECONDARY_BG = Color(0x26, 0x2B, 0x36)
            private val SECONDARY_HOVER_BG = Color(0x3A, 0x41, 0x50)
            private val DANGER = Color(0xF2, 0x5A, 0x5A)
            private val DANGER_BG = Color(0xF2, 0x5A, 0x5A, 0x24) // rgba(242,90,90,0.14)
            private val DANGER_HOVER_BG = Color(0xF2, 0x5A, 0x5A, 0x40)
            private val DANGER_BORDER = Color(0xF2, 0x5A, 0x5A, 0x59) // 35% danger
            private val SHADOW = Color(0, 0, 0, 70)
        }

        private var cardRect = Rectangle2D.Float()
        private var cancelRect = Rectangle2D.Float()
        private var confirmRect = Rectangle2D.Float()
        private var hoveredButton: Int? = null

        init {
            isOpaque = false
            isFocusable = true
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) = handlePress(e)
            })
            addMouseMotionListener(object : MouseAdapter() {
                override fun mouseMoved(e: MouseEvent) = handleMove(e)
                override fun mouseExited(e: MouseEvent) {
                    if (hoveredButton != null) {
                        hoveredButton = null
                        cursor = Cursor.getDefaultCursor()
                        repaint()
                    }
                }
            })
            addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    if (e.keyCode == KeyEvent.VK_ESCAPE) onChoice(false)
                }
            })
        }

        private fun handlePress(e: MouseEvent) {
            if (e.button != MouseEvent.BUTTON1) return
            val x = (e.x / scale).toFloat()
            val y = (e.y / scale).toFloat()
            when {
                cancelRect.contains(x.toDouble(), y.toDouble()) -> onChoice(false)
                confirmRect.contains(x.toDouble(), y.toDouble()) -> onChoice(true)
                !cardRect.contains(x.toDouble(), y.toDouble()) -> onChoice(false) // 点击遮罩 = 取消
                else -> Unit // 卡片空白区不关闭
            }
        }

        private fun handleMove(e: MouseEvent) {
            val x = (e.x / scale).toDouble()
            val y = (e.y / scale).toDouble()
            val hovered = when {
                cancelRect.contains(x, y) -> 0
                confirmRect.contains(x, y) -> 1
                else -> null
            }
            if (hovered != hoveredButton) {
                hoveredButton = hovered
                cursor = if (hovered != null) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()
                repaint()
            }
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.color = MASK
                g2.fillRect(0, 0, width, height)
                g2.scale(scale.toDouble(), scale.toDouble())
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

                val logicalWidth = width / scale
                val logicalHeight = height / scale
                val cardWidth = minOf(CARD_WIDTH, (logicalWidth - 32f).coerceAtLeast(160f))
                val cardX = (logicalWidth - cardWidth) / 2f
                val cardY = (logicalHeight - CARD_HEIGHT) / 2f
                cardRect = Rectangle2D.Float(cardX, cardY, cardWidth, CARD_HEIGHT)

                // 阴影 + 卡片
                g2.color = SHADOW
                g2.fill(
                    RoundRectangle2D.Float(cardX, cardY + 8f, cardWidth, CARD_HEIGHT, CARD_RADIUS, CARD_RADIUS),
                )
                g2.color = SURFACE
                g2.fill(RoundRectangle2D.Float(cardX, cardY, cardWidth, CARD_HEIGHT, CARD_RADIUS, CARD_RADIUS))
                g2.color = BORDER
                g2.stroke = BasicStroke(1f)
                g2.draw(
                    RoundRectangle2D.Float(cardX + 0.5f, cardY + 0.5f, cardWidth - 1f, CARD_HEIGHT - 1f, CARD_RADIUS, CARD_RADIUS),
                )

                // 文案（居中单行）
                g2.color = TEXT_PRIMARY
                g2.font = Font(Font.SANS_SERIF, Font.BOLD, 15)
                val metrics = g2.fontMetrics
                val textWidth = metrics.stringWidth(message)
                val textX = cardX + (cardWidth - textWidth) / 2f
                val textY = cardY + CARD_PADDING + metrics.ascent
                g2.drawString(message, textX, textY)

                // 按钮行：取消（Secondary）| 确认清空（Danger）
                val buttonsWidth = cardWidth - CARD_PADDING * 2f
                val buttonWidth = (buttonsWidth - BUTTON_GAP) / 2f
                val buttonY = cardY + CARD_HEIGHT - BUTTON_BOTTOM_PADDING - BUTTON_HEIGHT
                cancelRect = Rectangle2D.Float(cardX + CARD_PADDING, buttonY, buttonWidth, BUTTON_HEIGHT)
                confirmRect = Rectangle2D.Float(
                    cardX + CARD_PADDING + buttonWidth + BUTTON_GAP,
                    buttonY,
                    buttonWidth,
                    BUTTON_HEIGHT,
                )
                paintButton(
                    g2,
                    cancelRect,
                    "取消",
                    background = if (hoveredButton == 0) SECONDARY_HOVER_BG else SECONDARY_BG,
                    border = BORDER,
                    foreground = TEXT_PRIMARY,
                )
                paintButton(
                    g2,
                    confirmRect,
                    "确认清空",
                    background = if (hoveredButton == 1) DANGER_HOVER_BG else DANGER_BG,
                    border = DANGER_BORDER,
                    foreground = DANGER,
                )
            } finally {
                g2.dispose()
            }
        }

        private fun paintButton(
            g2: Graphics2D,
            rect: Rectangle2D.Float,
            label: String,
            background: Color,
            border: Color,
            foreground: Color,
        ) {
            val shape = RoundRectangle2D.Float(rect.x, rect.y, rect.width, rect.height, 10f, 10f)
            g2.color = background
            g2.fill(shape)
            g2.color = border
            g2.stroke = BasicStroke(1f)
            g2.draw(RoundRectangle2D.Float(rect.x + 0.5f, rect.y + 0.5f, rect.width - 1f, rect.height - 1f, 10f, 10f))
            g2.color = foreground
            g2.font = Font(Font.SANS_SERIF, Font.BOLD, 13)
            val metrics = g2.fontMetrics
            val textWidth = metrics.stringWidth(label)
            val textX = rect.x + (rect.width - textWidth) / 2f
            val textY = rect.y + (rect.height - metrics.height) / 2f + metrics.ascent
            g2.drawString(label, textX, textY)
        }
    }
}

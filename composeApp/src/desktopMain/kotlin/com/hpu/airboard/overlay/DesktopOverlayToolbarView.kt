package com.hpu.airboard.overlay

import com.hpu.airboard.host.DESKTOP_OVERLAY_TOOLBAR_DRAG_THRESHOLD
import com.hpu.airboard.host.DESKTOP_OVERLAY_TOOLBAR_PANEL_ALPHA
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.host.desktopOverlayModeLabel
import com.hpu.airboard.host.desktopOverlayHoverToolForAction
import com.hpu.airboard.host.desktopOverlayToolbarExceedsDragThreshold
import com.hpu.airboard.host.overlayToolbarAvailability
import com.hpu.airboard.protocol.Tool
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.swing.JPanel
import javax.swing.JWindow
import javax.swing.Timer
import kotlin.math.roundToInt

/** 置顶批注层工具栏动作（与 Android 悬浮工具栏语义一致；PC 本批无设置按钮）。 */
internal enum class DesktopToolbarAction {
    TOGGLE_PANEL,
    TOOL_PEN,
    TOOL_RECT,
    TOOL_ARROW,
    TOOL_ERASER,
    UNDO,
    HIDE_ANNOTATIONS,
    CLEAR,
}

/** PC 工具栏交互回调（点击动作 + 拖动生命周期 + hover 工具变化；拖动由宿主窗口按增量移动，不吸附）。 */
internal interface DesktopOverlayToolbarListener {
    fun onAction(action: DesktopToolbarAction)

    /** 悬停工具按钮变化（仅画笔/矩形/箭头/橡皮返回对应 [Tool]，其他按钮或离开为 null；用于二级子框）。 */
    fun onHoverToolChanged(tool: Tool?) = Unit

    /** 指针移动超过阈值，进入拖动（宿主随后会收到 [onDragMove]）。 */
    fun onDragStart()

    /** 拖动增量（AWT 屏幕逻辑像素，相对上一次事件）。 */
    fun onDragMove(deltaX: Int, deltaY: Int)

    /** 松开鼠标：结束拖动，面板停在当前位置（不吸附），宿主可持久化位置。 */
    fun onDragEnd()
}

/**
 * PC 桌面置顶批注层的悬浮工具栏（AWT 自绘，独立 `JWindow`；组 4 重写为竖排形态，组 7 紧凑化 + 仅主按钮拖动）。
 *
 * 与 Android 悬浮工具栏（组 6 / 2.6 / 组 18）结构一致，颜色 / 线宽改由工具按钮 hover 二级子框提供（无设置弹框）：
 * - 竖排自上而下：主按钮（折叠/展开 + 编辑/观看整合）→ 画笔 → 矩形 → 箭头 → 橡皮 → 撤销 → 隐藏批注层 → 清空；
 * - 默认折叠只显示主按钮（54×48），展开显示全部 8 个按钮（54×335）；按钮 44×38、间距 3、内边距 5
 *   （组 7 紧凑化，原 68×60 / 348、按钮 52×44、间距 4、内边距 8；组 18 新增“隐藏批注层”按钮 +41）；
 * - 面板底色 #0E1014 90% + 1px #2A2F3A 描边 + 圆角 12，整体 alpha 固定 90%；
 * - 主按钮：折叠态铅笔图标于 #1F232C 底 + accent 图标；展开态三横线图标（MAIN，与 Android `ic_overlay_main` 同源）于普通按钮底 #1F232C + text 图标（与普通可点击按钮同色，不用实心 accent）；
 * - 工具单选（编辑模式下必有且只有一个高亮，默认画笔）；选中 accentSoft 底 + accent 图标；
 * - 隐藏批注层按钮（组 18）：可见态眼睛斜线图标（EYE_OFF / text），隐藏态切眼睛图标（EYE / accentSoft 底 + accent，与 Android 一致）；
 * - 隐藏批注层时除主按钮 + 隐藏批注层按钮外全部置灰（opacity 0.38 且不响应点击，复用 commonMain `overlayToolbarAvailability`）；
 * - 撤销无可撤销笔画时禁用（opacity 0.38 且不响应点击）；清空位于末尾（Secondary 底 + danger 图标）；
 * - 图标由 [DesktopOverlayIcons] 以 Graphics2D 自绘（24×24、1.8 描边、圆头圆角，与 Android 矢量图同源）。
 *
 * 手势：
 * - 短按（按下与松开在同一按钮内）触发动作；
 * - **仅主按钮可拖动**：按住主按钮移动超过 8 逻辑像素即进入拖动并取消点击（无需长按）；
 * - 非主按钮与面板空白区移动超过阈值只取消本次点击，不移动工具栏；
 * - 拖动期间不触发任何按钮；松手后停在当前位置（PC 不吸附）。
 * tooltip：自绘轻量 `JWindow` 气泡（不依赖 Swing ToolTipManager——工具栏窗口不可聚焦，
 * 系统 tooltip 不会弹出），悬停 450ms 后在面板外侧显示当前按钮文案（编辑/观看/画笔/…/清空）。
 */
internal class DesktopOverlayToolbarView(
    scaleFactor: Float = 1f,
    private val listener: DesktopOverlayToolbarListener? = null,
) : JPanel() {

    companion object {
        /** 组 7 紧凑尺寸（与 Android 2.6 一致）：面板宽 54 = 5 + 44 + 5，折叠 48、展开 335 = 8×38 + 7×3 + 5×2。 */
        const val BUTTON_WIDTH: Int = 44
        const val BUTTON_HEIGHT: Int = 38
        const val GAP: Int = 3
        const val PADDING: Int = 5
        const val PANEL_WIDTH: Int = PADDING * 2 + BUTTON_WIDTH
        const val COLLAPSED_HEIGHT: Int = PADDING * 2 + BUTTON_HEIGHT
        const val PANEL_HEIGHT: Int = PADDING * 2 + BUTTON_HEIGHT * 8 + GAP * 7
        const val PANEL_RADIUS: Int = 12
        const val BUTTON_RADIUS: Int = 8

        /** 展开态按钮顺序（索引即按钮序号）；折叠态只显示索引 0（主按钮）；清空固定在末尾。 */
        val ACTIONS: List<DesktopToolbarAction> = listOf(
            DesktopToolbarAction.TOGGLE_PANEL,
            DesktopToolbarAction.TOOL_PEN,
            DesktopToolbarAction.TOOL_RECT,
            DesktopToolbarAction.TOOL_ARROW,
            DesktopToolbarAction.TOOL_ERASER,
            DesktopToolbarAction.UNDO,
            DesktopToolbarAction.HIDE_ANNOTATIONS,
            DesktopToolbarAction.CLEAR,
        )

        private const val ICON_SIZE: Float = 24f

        private val PANEL_BG = Color(0x0E, 0x10, 0x14, 0xE6)
        private val BORDER = Color(0x2A, 0x2F, 0x3A)
        private val BUTTON_BG = Color(0x1F, 0x23, 0x2C)
        private val TEXT = Color(0xF5, 0xF7, 0xFA)
        private val ACCENT = Color(0xFF, 0x6B, 0x35)
        private val ACCENT_SOFT = Color(0xFF, 0x6B, 0x35, 0x24)
        private val HOVER_BG = Color(0x26, 0x2B, 0x36)
        private val PRESSED_BG = Color(0x3A, 0x41, 0x50)
        private val DANGER = Color(0xF2, 0x5A, 0x5A)

        /** 禁用态整按钮不透明度（规范 1.5 / Q14 统一 0.38）。 */
        private const val DISABLED_ALPHA: Float = 0.38f

        /** 悬停多久后显示 tooltip（毫秒）。 */
        private const val TOOLTIP_DELAY_MS: Int = 450

        /** 展开 / 折叠面板的逻辑尺寸（未乘以缩放因子）。 */
        fun preferredPanelSize(expanded: Boolean): Dimension =
            Dimension(PANEL_WIDTH, if (expanded) PANEL_HEIGHT else COLLAPSED_HEIGHT)
    }

    /** 自绘 tooltip 气泡：surface 底 + 1px border + 圆角 8 + 文字居中（按工具栏同一 scale 放大）。 */
    private class TooltipBubble(private val scale: Float) : JPanel() {
        companion object {
            private const val FONT_SIZE: Int = 12
            private const val PAD_X: Int = 8
            private const val PAD_Y: Int = 5
            private val BG = Color(0x17, 0x1A, 0x21, 0xF2)
            private val BORDER = Color(0x2A, 0x2F, 0x3A)
            private val TEXT = Color(0xF5, 0xF7, 0xFA)
        }

        private var label: String = ""
        private var logicalWidth: Int = 0
        private var logicalHeight: Int = 0

        init {
            isOpaque = false
        }

        fun updateLabel(text: String) {
            label = text
            val fm = getFontMetrics(Font(Font.SANS_SERIF, Font.PLAIN, FONT_SIZE))
            logicalWidth = fm.stringWidth(text) + PAD_X * 2
            logicalHeight = fm.height.coerceAtLeast(18) + PAD_Y * 2
            preferredSize = Dimension(
                (logicalWidth * scale).roundToInt(),
                (logicalHeight * scale).roundToInt(),
            )
            revalidate()
            repaint()
        }

        override fun paintComponent(g: Graphics) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                g2.scale(scale.toDouble(), scale.toDouble())
                val shape = RoundRectangle2D.Float(0.5f, 0.5f, logicalWidth - 1f, logicalHeight - 1f, 8f, 8f)
                g2.color = BG
                g2.fill(shape)
                g2.color = BORDER
                g2.stroke = BasicStroke(1f)
                g2.draw(shape)
                g2.color = TEXT
                g2.font = Font(Font.SANS_SERIF, Font.PLAIN, FONT_SIZE)
                val fm = g2.fontMetrics
                val tx = (logicalWidth - fm.stringWidth(label)) / 2f
                val ty = (logicalHeight - fm.height) / 2f + fm.ascent
                g2.drawString(label, tx, ty)
            } finally {
                g2.dispose()
            }
        }
    }

    private var drawState: FloatingOverlayDrawState = FloatingOverlayDrawState()
    private var hoveredIndex: Int? = null
    private var reportedHoverTool: Tool? = null
    private var pressedIndex: Int? = null

    /** 当前生效缩放因子（供宿主计算 hover 子框对齐的按钮屏幕矩形）。 */
    internal val scaleFactor: Float get() = scale

    /** 二级子框显示期间抑制工具按钮 tooltip，避免气泡与子框重叠。 */
    internal var isSubPanelVisible: Boolean = false

    /** 屏幕缩放因子：绘制的图形按该因子放大，保持基准布局比例。 */
    private val scale: Float = if (scaleFactor.isFinite() && scaleFactor > 0f) scaleFactor else 1f

    // 指针手势状态（拖动增量 / 阈值基于屏幕坐标：窗口移动会改变组件相对坐标，不能用于跟随鼠标）
    private var pointerDown: Boolean = false
    private var dragging: Boolean = false
    private var downScreenX: Int = 0
    private var downScreenY: Int = 0
    private var lastDragScreenX: Int = 0
    private var lastDragScreenY: Int = 0

    // 自绘 tooltip
    private val tooltipBubble = TooltipBubble(scale)
    private var tooltipWindow: JWindow? = null
    private val tooltipTimer = Timer(TOOLTIP_DELAY_MS) { showTooltipNow() }.apply { isRepeats = false }
    private var tooltipHoveredIndex: Int? = null

    init {
        isOpaque = false
        preferredSize = preferredPanelSize(expanded = false)
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) = handlePressed(e)
            override fun mouseReleased(e: MouseEvent) = handleReleased(e)
            override fun mouseExited(e: MouseEvent) {
                hideTooltip()
                if (hoveredIndex != null) {
                    setHoveredIndex(null)
                    repaint()
                }
            }
        })
        addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) = updateHover(e.x, e.y)
            override fun mouseDragged(e: MouseEvent) = handleDragged(e)
        })
    }

    override fun removeNotify() {
        hideTooltip()
        tooltipTimer.stop()
        runCatching { tooltipWindow?.dispose() }
        tooltipWindow = null
        super.removeNotify()
    }

    /** 刷新工具栏展示状态并重绘（展开/折叠、工具、撤销可用性变化后调用）。 */
    fun render(state: FloatingOverlayDrawState) {
        val expansionChanged = drawState.panelExpanded != state.panelExpanded
        drawState = state
        preferredSize = preferredPanelSize(state.panelExpanded)
        if (expansionChanged) {
            // 展开 / 折叠后窗口高度变化（顶边不动、底边移动），指针实际落在哪个按钮已改变：
            // 清空悬停态与 tooltip，等下一次真实鼠标移动重新计算
            pressedIndex = null
            setHoveredIndex(null)
            hideTooltip()
        }
        revalidate()
        repaint()
    }

    // ------------------------------------------------------------------------
    // 指针手势：点击 / 仅主按钮按住拖动（阈值 8 逻辑像素，松手不吸附）
    // ------------------------------------------------------------------------

    private fun handlePressed(e: MouseEvent) {
        if (e.button != MouseEvent.BUTTON1) return
        hideTooltip()
        pointerDown = true
        dragging = false
        downScreenX = e.xOnScreen
        downScreenY = e.yOnScreen
        lastDragScreenX = e.xOnScreen
        lastDragScreenY = e.yOnScreen
        pressedIndex = buttonIndexAt(toLogical(e.x), toLogical(e.y))
        repaint()
    }

    private fun handleDragged(e: MouseEvent) {
        if (!pointerDown) return
        val thresholdPx = DESKTOP_OVERLAY_TOOLBAR_DRAG_THRESHOLD * scale
        if (!dragging) {
            if (!desktopOverlayToolbarExceedsDragThreshold(
                    e.xOnScreen - downScreenX,
                    e.yOnScreen - downScreenY,
                    thresholdPx,
                )
            ) {
                return
            }
            if (pressedIndex != 0) {
                // 仅主按钮可拖动：其他按钮 / 面板空白区移动超过阈值只取消本次点击，不移动工具栏
                pressedIndex = null
                setHoveredIndex(null)
                hideTooltip()
                return
            }
            dragging = true
            pressedIndex = null
            setHoveredIndex(null)
            hideTooltip()
            listener?.onDragStart()
        }
        val stepX = e.xOnScreen - lastDragScreenX
        val stepY = e.yOnScreen - lastDragScreenY
        lastDragScreenX = e.xOnScreen
        lastDragScreenY = e.yOnScreen
        if (stepX != 0 || stepY != 0) {
            listener?.onDragMove(stepX, stepY)
        }
        repaint()
    }

    private fun handleReleased(e: MouseEvent) {
        if (!pointerDown) return
        pointerDown = false
        val wasDragging = dragging
        dragging = false
        if (wasDragging) {
            // 拖动结束：不触发任何按钮点击，面板停在当前位置（不吸附）
            pressedIndex = null
            listener?.onDragEnd()
            repaint()
            return
        }
        val pressed = pressedIndex
        pressedIndex = null
        val releasedIndex = buttonIndexAt(toLogical(e.x), toLogical(e.y))
        val shouldClick = pressed != null && releasedIndex == pressed && isActionEnabled(pressed)
        // 先按当前几何刷新悬停态，再触发动作：展开 / 折叠会清空悬停并隐藏 tooltip，其余动作后重新计时
        updateHover(e.x, e.y)
        if (shouldClick) {
            listener?.onAction(ACTIONS[pressed!!])
        }
        if (hoveredIndex != null && !pointerDown) scheduleTooltip()
        repaint()
    }

    private fun updateHover(x: Int, y: Int) {
        val index = buttonIndexAt(toLogical(x), toLogical(y))
        if (index != hoveredIndex) {
            setHoveredIndex(index)
            repaint()
            scheduleTooltip()
        }
    }

    /** 统一更新悬停索引，并把 4 个工具按钮的 hover 变化通知宿主（用于二级子框；置灰按钮不触发子框）。 */
    private fun setHoveredIndex(index: Int?) {
        hoveredIndex = index
        val tool = index?.takeIf { isActionEnabled(it) }?.let { desktopOverlayHoverToolForAction(ACTIONS[it]) }
        if (tool != reportedHoverTool) {
            reportedHoverTool = tool
            listener?.onHoverToolChanged(tool)
        }
    }

    /** 悬停稳定 450ms 后显示 tooltip（悬停对象变化时重新计时；指针按下 / 拖动 / 离开 / 按钮置灰时立即隐藏）。 */
    private fun scheduleTooltip() {
        tooltipTimer.stop()
        hideTooltip()
        val index = hoveredIndex ?: return
        if (!isActionEnabled(index)) return
        tooltipHoveredIndex = index
        tooltipTimer.start()
    }

    private fun showTooltipNow() {
        val index = hoveredIndex ?: return
        if (index != tooltipHoveredIndex || pointerDown || dragging) return
        if (!isActionEnabled(index)) return
        if (isSubPanelVisible && desktopOverlayHoverToolForAction(ACTIONS[index]) != null) return
        val label = labelOf(index) ?: return
        val bubble = tooltipBubble
        bubble.updateLabel(label)
        val bubbleWindow = tooltipWindow ?: JWindow().apply {
            background = Color(0, 0, 0, 0)
            isAlwaysOnTop = true
            focusableWindowState = false
            contentPane = bubble
        }.also { tooltipWindow = it }
        val size = bubble.preferredSize
        val origin = runCatching { locationOnScreen }.getOrNull() ?: return
        val gap = (6f * scale).roundToInt()
        // 优先显示在工具栏左侧（不遮挡按钮与指针），左侧空间不足时放到右侧
        var tipX = origin.x - size.width - gap
        if (tipX < 0) tipX = origin.x + width + gap
        val buttonTop = (PADDING + index * (BUTTON_HEIGHT + GAP)) * scale
        var tipY = origin.y + (buttonTop + (BUTTON_HEIGHT * scale - size.height) / 2f).roundToInt()
        if (tipY < 0) tipY = 0
        bubbleWindow.bounds = Rectangle(tipX, tipY, size.width, size.height)
        bubbleWindow.isVisible = true
    }

    private fun hideTooltip() {
        tooltipTimer.stop()
        tooltipHoveredIndex = null
        val win = tooltipWindow
        if (win != null && win.isVisible) {
            win.isVisible = false
        }
    }

    /** 宿主在显示 hover 二级子框时清除可能已排期的工具按钮 tooltip。 */
    internal fun cancelTooltip() = hideTooltip()

    private fun labelOf(index: Int): String? = when (ACTIONS.getOrNull(index)) {
        DesktopToolbarAction.TOGGLE_PANEL ->
            if (drawState.annotationsHidden) {
                // 隐藏批注层时主按钮只切换折叠 / 展开（不进入编辑）
                if (drawState.panelExpanded) "折叠工具栏" else "展开工具栏"
            } else {
                desktopOverlayModeLabel(drawState.mode)
            }
        DesktopToolbarAction.TOOL_PEN -> "画笔"
        DesktopToolbarAction.TOOL_RECT -> "矩形"
        DesktopToolbarAction.TOOL_ARROW -> "箭头"
        DesktopToolbarAction.TOOL_ERASER -> "橡皮"
        DesktopToolbarAction.UNDO -> "撤销"
        DesktopToolbarAction.HIDE_ANNOTATIONS -> if (drawState.annotationsHidden) "显示批注层" else "隐藏批注层"
        DesktopToolbarAction.CLEAR -> "清空"
        null -> null
    }

    /**
     * 按钮可用性（组 18，复用 commonMain [overlayToolbarAvailability]）：
     * 隐藏批注层时仅主按钮 + 隐藏批注层按钮可用，工具 / 撤销 / 清空全部置灰不可点；可见时撤销跟随 canUndo。
     */
    private fun isActionEnabled(index: Int): Boolean {
        val action = ACTIONS.getOrNull(index) ?: return false
        val availability = overlayToolbarAvailability(drawState)
        return when (action) {
            DesktopToolbarAction.TOGGLE_PANEL -> availability.mainEnabled
            DesktopToolbarAction.TOOL_PEN,
            DesktopToolbarAction.TOOL_RECT,
            DesktopToolbarAction.TOOL_ARROW,
            DesktopToolbarAction.TOOL_ERASER -> availability.toolsEnabled
            DesktopToolbarAction.UNDO -> availability.undoEnabled
            DesktopToolbarAction.HIDE_ANNOTATIONS -> availability.annotationsToggleEnabled
            DesktopToolbarAction.CLEAR -> availability.clearEnabled
        }
    }

    // ------------------------------------------------------------------------
    // 绘制
    // ------------------------------------------------------------------------

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            // 先按组件实际像素清为全透明，避免折叠/展开后残留旧像素
            g2.composite = AlphaComposite.Src
            g2.color = Color(0, 0, 0, 0)
            g2.fillRect(0, 0, width, height)
            // 面板整体 alpha 固定 90%（底色 #0E1014 90% × 整体 alpha，与 Android 工具栏 view.alpha 一致）
            g2.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, DESKTOP_OVERLAY_TOOLBAR_PANEL_ALPHA)
            g2.scale(scale.toDouble(), scale.toDouble())
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)

            val panelHeight = if (drawState.panelExpanded) PANEL_HEIGHT else COLLAPSED_HEIGHT
            val panelShape = RoundRectangle2D.Float(
                0.5f,
                0.5f,
                PANEL_WIDTH - 1f,
                panelHeight - 1f,
                PANEL_RADIUS.toFloat(),
                PANEL_RADIUS.toFloat(),
            )
            g2.color = PANEL_BG
            g2.fill(panelShape)
            g2.color = BORDER
            g2.stroke = BasicStroke(1f)
            g2.draw(panelShape)

            for (index in visibleIndices()) {
                val rect = buttonRect(index) ?: continue
                paintButton(g2, index, rect)
            }
        } finally {
            g2.dispose()
        }
    }

    private fun paintButton(g2: Graphics2D, index: Int, rect: java.awt.Rectangle) {
        val action = ACTIONS[index]
        val expanded = drawState.panelExpanded
        val isMain = action == DesktopToolbarAction.TOGGLE_PANEL
        val selected = isSelected(action)
        val disabled = !isActionEnabled(index)
        val hovered = !disabled && hoveredIndex == index
        val pressed = !disabled && pressedIndex == index

        // 展开态主按钮与普通可点击按钮同色（surfaceRaised 底 + text 图标），不用实心 accent
        val background = when {
            selected -> ACCENT_SOFT
            pressed -> PRESSED_BG
            hovered -> HOVER_BG
            else -> BUTTON_BG
        }
        val foreground = when {
            selected -> ACCENT
            isMain && !expanded -> ACCENT
            action == DesktopToolbarAction.CLEAR -> DANGER
            else -> TEXT
        }
        val icon = iconOf(action, expanded)

        val previousComposite = g2.composite
        if (disabled) {
            // 面板整体 alpha × 禁用态 0.38（与 Android view alpha × child alpha 一致）
            g2.composite = AlphaComposite.getInstance(
                AlphaComposite.SRC_OVER,
                DESKTOP_OVERLAY_TOOLBAR_PANEL_ALPHA * DISABLED_ALPHA,
            )
        }
        g2.color = background
        g2.fill(
            RoundRectangle2D.Float(
                rect.x.toFloat(),
                rect.y.toFloat(),
                rect.width.toFloat(),
                rect.height.toFloat(),
                BUTTON_RADIUS.toFloat(),
                BUTTON_RADIUS.toFloat(),
            ),
        )
        val iconLeft = rect.x + (rect.width - ICON_SIZE) / 2f
        val iconTop = rect.y + (rect.height - ICON_SIZE) / 2f
        DesktopOverlayIcons.paint(g2, icon, iconLeft, iconTop, foreground)
        g2.composite = previousComposite
    }

    private fun iconOf(action: DesktopToolbarAction, expanded: Boolean): DesktopOverlayIcon = when (action) {
        DesktopToolbarAction.TOGGLE_PANEL ->
            if (expanded) DesktopOverlayIcon.MAIN else DesktopOverlayIcon.PENCIL
        DesktopToolbarAction.TOOL_PEN -> DesktopOverlayIcon.PEN
        DesktopToolbarAction.TOOL_RECT -> DesktopOverlayIcon.RECT
        DesktopToolbarAction.TOOL_ARROW -> DesktopOverlayIcon.ARROW
        DesktopToolbarAction.TOOL_ERASER -> DesktopOverlayIcon.ERASER
        DesktopToolbarAction.UNDO -> DesktopOverlayIcon.UNDO
        // 可见态眼睛斜线（点击隐藏）；隐藏态切眼睛（点击显示），与 Android ic_overlay_eye(_off) 一致
        DesktopToolbarAction.HIDE_ANNOTATIONS ->
            if (drawState.annotationsHidden) DesktopOverlayIcon.EYE else DesktopOverlayIcon.EYE_OFF
        DesktopToolbarAction.CLEAR -> DesktopOverlayIcon.CLEAR
    }

    private fun isSelected(action: DesktopToolbarAction): Boolean = when (action) {
        DesktopToolbarAction.TOOL_PEN -> drawState.tool == com.hpu.airboard.protocol.Tool.PEN
        DesktopToolbarAction.TOOL_RECT -> drawState.tool == com.hpu.airboard.protocol.Tool.RECT
        DesktopToolbarAction.TOOL_ARROW -> drawState.tool == com.hpu.airboard.protocol.Tool.ARROW
        DesktopToolbarAction.TOOL_ERASER -> drawState.tool == com.hpu.airboard.protocol.Tool.ERASER
        DesktopToolbarAction.HIDE_ANNOTATIONS -> drawState.annotationsHidden
        else -> false
    }

    /** 当前可见按钮索引：折叠态只有主按钮（0），展开态全部 8 个。 */
    private fun visibleIndices(): IntRange =
        if (drawState.panelExpanded) ACTIONS.indices else IntRange(0, 0)

    /** 指定动作按钮在面板内的逻辑矩形（供宿主计算 hover 子框垂直对齐；折叠态子按钮返回 null）。 */
    internal fun buttonRectFor(action: DesktopToolbarAction): java.awt.Rectangle? {
        val index = ACTIONS.indexOf(action)
        return if (index >= 0) buttonRect(index) else null
    }

    /** 单个按钮在面板内的逻辑矩形；索引越界或折叠态子按钮返回 null。 */
    private fun buttonRect(index: Int): java.awt.Rectangle? {
        if (index !in ACTIONS.indices) return null
        if (!drawState.panelExpanded && index != 0) return null
        return java.awt.Rectangle(
            PADDING,
            PADDING + index * (BUTTON_HEIGHT + GAP),
            BUTTON_WIDTH,
            BUTTON_HEIGHT,
        )
    }

    private fun buttonIndexAt(logicalX: Int, logicalY: Int): Int? {
        for (index in visibleIndices()) {
            val rect = buttonRect(index) ?: continue
            if (rect.contains(logicalX, logicalY)) return index
        }
        return null
    }

    private fun toLogical(value: Int): Int = (value / scale).toInt()
}

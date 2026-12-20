package com.hpu.airboard.overlay

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import com.hpu.airboard.R
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.protocol.Tool
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 悬浮批注层工具栏（组 2-C/2-D：竖排形态 + 主按钮整合 + 矢量图标 + 拖动吸附 + tooltip）。
 *
 * 竖排布局（自上而下）：主按钮（折叠/展开 + 编辑/非编辑整合）→ 画笔 → 矩形 → 箭头 → 橡皮 → 撤销 → 设置；
 * 折叠态默认只显示主按钮（约 60dp 高），展开态显示全部 7 个按钮（宽 68dp、高约 348dp）。
 * 按钮尺寸 52×44dp（触摸目标满足 44dp 下限），面板内边距 8dp、按钮间距 4dp、圆角 14dp、1px #2A2F3A 描边、
 * 面板底色 #0E1014 90%；按钮圆角 10dp、默认 #1F232C；选中态 accentSoft 底 + accent 图标；
 * 主按钮折叠态（编辑入口）：铅笔图标 #FF6B35 于 surfaceRaised 底；展开态（编辑中）：眼睛图标 onAccent 于实心 accent 底。
 * 图标均为 `res/drawable/ic_overlay_*.xml` 矢量图（24×24 viewport、1.8 描边、圆头圆角、白色描边后着色），
 * 不引入图标库；不再包含线宽与“清空”按钮（清空移至组 3 设置弹框）。
 *
 * 手势语义：
 * - 短按 < 500ms：触发对应按钮动作；
 * - 按下后移动超过 8dp（未满 500ms）：取消点击，不触发任何动作；
 * - 长按 ≥ 500ms 不移动：显示 tooltip（系统 Toast 短时，文案反映当前状态：编辑/观看/工具名/撤销/设置），不触发点击；
 * - 长按 ≥ 500ms 后移动 > 8dp：进入拖动（宿主窗口跟随手指并吸附左右边缘），隐藏 tooltip。
 *
 * 注意：工具栏位于独立悬浮窗口，方案 A 下会被采集进 `/frame.jpg`（已知副作用）。
 */
internal class OverlayToolbarView(context: Context) : LinearLayout(context) {

    /** 工具栏交互回调（由 [AndroidFloatingOverlay] 实现并转发给控制器 / 窗口管理）。 */
    interface Listener {
        fun onMainClick()
        fun onSelectTool(tool: Tool)
        fun onUndo()
        fun onSettings()
        fun onDragStart()
        fun onDragMove(deltaX: Float, deltaY: Float)
        fun onDragEnd()
    }

    var listener: Listener? = null

    private val mainButton: ImageView
    private val toolButtons = LinkedHashMap<Tool, ImageView>()
    private val undoButton: ImageView
    private val settingsButton: ImageView

    /** 面板当前是否展开（用于 tooltip 文案：主按钮折叠态“编辑”/展开态“观看”）。 */
    private var panelExpanded: Boolean = false
    private var canUndo: Boolean = false

    // 手势状态
    private var pointerDown = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var pressedButton: ImageView? = null
    private var longPressTriggered = false
    private var clickCancelled = false
    private var dragging = false
    private var tooltipToast: Toast? = null

    private val dragThresholdPx: Float = dp(DRAG_THRESHOLD_DP).toFloat()

    private val longPressRunnable = Runnable {
        if (!pointerDown || clickCancelled || dragging) return@Runnable
        longPressTriggered = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        showTooltipFor(pressedButton)
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(PADDING_DP), dp(PADDING_DP), dp(PADDING_DP), dp(PADDING_DP))
        background = roundedBackground(COLOR_PANEL, dp(1), COLOR_BORDER, dp(PANEL_RADIUS_DP))
        // 整个面板消费触摸：空白区不穿透，并统一处理点击/长按/拖动
        isClickable = true
        isFocusable = false

        mainButton = createButton(R.drawable.ic_overlay_pencil, "编辑")
        addButton(mainButton, first = true)

        val toolIcons = linkedMapOf(
            Tool.PEN to R.drawable.ic_overlay_pen,
            Tool.RECT to R.drawable.ic_overlay_rect,
            Tool.ARROW to R.drawable.ic_overlay_arrow,
            Tool.ERASER to R.drawable.ic_overlay_eraser,
        )
        for ((tool, iconRes) in toolIcons) {
            val label = toolLabel(tool)
            val button = createButton(iconRes, label)
            toolButtons[tool] = button
            addButton(button)
        }
        undoButton = createButton(R.drawable.ic_overlay_undo, "撤销")
        addButton(undoButton)
        settingsButton = createButton(R.drawable.ic_overlay_settings, "设置")
        addButton(settingsButton)
        settingsButton.visibility = View.GONE
    }

    /** 渲染图标、高亮与可见性；展开/折叠同步切换主按钮图标与子按钮可见性（主线程调用）。 */
    fun render(state: FloatingOverlayDrawState) {
        panelExpanded = state.panelExpanded
        canUndo = state.canUndo

        // 主按钮：折叠态（非编辑）铅笔 → 点击编辑；展开态（编辑）眼睛 → 点击观看
        mainButton.setImageResource(
            if (state.isDrawing) R.drawable.ic_overlay_eye else R.drawable.ic_overlay_pencil,
        )
        mainButton.contentDescription = if (state.isDrawing) "观看" else "编辑"
        applyButtonStyle(
            mainButton,
            background = if (state.isDrawing) COLOR_ACCENT else COLOR_BUTTON,
            tintColor = if (state.isDrawing) COLOR_ON_ACCENT else COLOR_ACCENT,
        )

        for ((tool, button) in toolButtons) {
            val selected = state.tool == tool
            applyButtonStyle(
                button,
                background = if (selected) COLOR_ACCENT_SOFT else COLOR_BUTTON,
                tintColor = if (selected) COLOR_ACCENT else COLOR_TEXT,
            )
            applySelectedSemantics(button, selected)
            button.contentDescription = toolLabel(tool)
            button.visibility = if (state.panelExpanded) View.VISIBLE else View.GONE
        }

        // 撤销：无可撤销笔画时禁用（opacity 0.38、不可点击，沿用既有逻辑）
        applyButtonStyle(undoButton, background = COLOR_BUTTON, tintColor = COLOR_TEXT)
        undoButton.alpha = if (state.canUndo) 1f else 0.38f
        undoButton.isEnabled = state.canUndo
        undoButton.contentDescription = "撤销"
        undoButton.visibility = if (state.panelExpanded) View.VISIBLE else View.GONE

        applyButtonStyle(settingsButton, background = COLOR_BUTTON, tintColor = COLOR_TEXT)
        settingsButton.contentDescription = "设置"
        settingsButton.visibility = if (state.panelExpanded) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------------
    // 触摸手势：点击 / 长按 tooltip / 拖动
    // ------------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(longPressRunnable)
                hideTooltip()
                pointerDown = true
                downRawX = event.rawX
                downRawY = event.rawY
                pressedButton = findButtonAt(event.x, event.y)
                longPressTriggered = false
                clickCancelled = false
                dragging = false
                postDelayed(longPressRunnable, LONG_PRESS_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!pointerDown) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val moved = hypot(dx.toDouble(), dy.toDouble()) > dragThresholdPx
                if (moved && !longPressTriggered && !dragging && !clickCancelled) {
                    // 未满 500ms 就移动超过阈值：取消点击与长按（不触发任何动作）
                    removeCallbacks(longPressRunnable)
                    clickCancelled = true
                }
                if (longPressTriggered && !dragging && moved) {
                    // 长按 500ms 后继续移动 > 8dp：进入拖动
                    dragging = true
                    hideTooltip()
                    listener?.onDragStart()
                }
                if (dragging) {
                    listener?.onDragMove(dx, dy)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!pointerDown) return true
                removeCallbacks(longPressRunnable)
                pointerDown = false
                val wasDragging = dragging
                dragging = false
                if (wasDragging) {
                    listener?.onDragEnd()
                } else if (!longPressTriggered && !clickCancelled) {
                    val button = pressedButton
                    if (button != null && isInsideButton(button, event.x, event.y)) {
                        handleTap(button)
                    }
                }
                onGestureFinished()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                pointerDown = false
                if (dragging) {
                    dragging = false
                    listener?.onDragEnd()
                } else if (!clickCancelled && !longPressTriggered) {
                    // 系统取消：不触发点击
                    clickCancelled = true
                }
                onGestureFinished()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        hideTooltip()
        pointerDown = false
        dragging = false
        super.onDetachedFromWindow()
    }

    private fun handleTap(button: ImageView) {
        when {
            button === mainButton -> listener?.onMainClick()
            button === undoButton -> if (canUndo) listener?.onUndo()
            button === settingsButton -> listener?.onSettings()
            else -> toolButtons.entries.firstOrNull { it.value === button }?.let { listener?.onSelectTool(it.key) }
        }
    }

    private fun findButtonAt(x: Float, y: Float): ImageView? {
        val candidates = ArrayList<ImageView>(TOOLS.size + 3)
        candidates.add(mainButton)
        candidates.addAll(toolButtons.values)
        candidates.add(undoButton)
        candidates.add(settingsButton)
        return candidates.firstOrNull { it.visibility == View.VISIBLE && isInsideButton(it, x, y) }
    }

    private fun isInsideButton(button: View, x: Float, y: Float): Boolean =
        x >= button.left && x <= button.right && y >= button.top && y <= button.bottom

    /** 长按 500ms 无移动：显示 tooltip（系统 Toast 短时），文案反映当前状态。 */
    private fun showTooltipFor(button: ImageView?) {
        val label = tooltipLabelFor(button) ?: return
        tooltipToast?.cancel()
        tooltipToast = Toast.makeText(context.applicationContext, label, Toast.LENGTH_SHORT).also { it.show() }
    }

    private fun hideTooltip() {
        tooltipToast?.cancel()
        tooltipToast = null
    }

    private fun tooltipLabelFor(button: ImageView?): String? = when {
        button == null -> null
        button === mainButton -> if (panelExpanded) "观看" else "编辑"
        button === undoButton -> "撤销"
        button === settingsButton -> "设置"
        else -> {
            val tool = toolButtons.entries.firstOrNull { it.value === button }?.key
            tool?.let { toolLabel(it) }
        }
    }

    private fun onGestureFinished() {
        pressedButton = null
        longPressTriggered = false
        clickCancelled = false
    }

    // ------------------------------------------------------------------------
    // 视图创建与样式
    // ------------------------------------------------------------------------

    private fun createButton(iconRes: Int, description: String): ImageView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setImageResource(iconRes)
        isClickable = false
        isFocusable = false
        contentDescription = description
        background = roundedBackground(COLOR_BUTTON, 0, 0, dp(BUTTON_RADIUS_DP))
    }

    private fun addButton(button: View, first: Boolean = false) {
        val params = LayoutParams(dp(BUTTON_WIDTH_DP), dp(BUTTON_HEIGHT_DP)).apply {
            topMargin = if (first) 0 else dp(GAP_DP)
        }
        addView(button, params)
    }

    /** 工具选中态语义（isSelected + API 30+ stateDescription）。 */
    private fun applySelectedSemantics(button: ImageView, selected: Boolean) {
        button.isSelected = selected
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            button.stateDescription = if (selected) "已选中" else "未选中"
        }
    }

    private fun applyButtonStyle(button: ImageView, background: Int, tintColor: Int) {
        button.setColorFilter(tintColor)
        button.background = roundedBackground(background, 0, 0, dp(BUTTON_RADIUS_DP))
    }

    private fun roundedBackground(fill: Int, strokeWidth: Int, strokeColor: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = radius.toFloat()
            if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).roundToInt()

    private fun toolLabel(tool: Tool): String = when (tool) {
        Tool.PEN -> "画笔"
        Tool.RECT -> "矩形"
        Tool.ARROW -> "箭头"
        Tool.ERASER -> "橡皮"
    }

    companion object {
        val TOOLS: List<Tool> = listOf(Tool.PEN, Tool.RECT, Tool.ARROW, Tool.ERASER)

        const val BUTTON_WIDTH_DP: Int = 52
        const val BUTTON_HEIGHT_DP: Int = 44
        const val PADDING_DP: Int = 8
        const val GAP_DP: Int = 4
        const val PANEL_RADIUS_DP: Int = 14
        const val BUTTON_RADIUS_DP: Int = 10
        /** 长按判定阈值（毫秒）：≥500ms 进入长按（tooltip / 拖动前置）。 */
        const val LONG_PRESS_MS: Long = 500L
        /** 移动判定阈值（dp）：超过视为移动，取消点击 / 进入拖动。 */
        const val DRAG_THRESHOLD_DP: Int = 8

        /** 面板底色 #0E1014 + 90% alpha（0xE6）。 */
        private const val COLOR_PANEL: Int = 0xE60E1014.toInt()
        private const val COLOR_BORDER: Int = 0xFF2A2F3A.toInt()
        private const val COLOR_BUTTON: Int = 0xFF1F232C.toInt()
        private const val COLOR_TEXT: Int = 0xFFF5F7FA.toInt()
        private const val COLOR_ACCENT: Int = 0xFFFF6B35.toInt()
        private const val COLOR_ON_ACCENT: Int = 0xFF1A0F0A.toInt()

        /** accentSoft：rgba(255,107,53,0.14) ≈ 0x24 alpha。 */
        private const val COLOR_ACCENT_SOFT: Int = 0x24FF6B35
    }
}

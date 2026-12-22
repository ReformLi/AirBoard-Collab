package com.hpu.airboard.overlay

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import com.hpu.airboard.R
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.host.OverlayToolbarMetrics
import com.hpu.airboard.host.overlayToolbarAvailability
import com.hpu.airboard.host.overlayToolbarMaxScroll
import com.hpu.airboard.host.overlayToolbarMetrics
import com.hpu.airboard.protocol.Tool
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 悬浮批注层工具栏（组 2-C/2-D 竖排形态 + 主按钮整合 + 矢量图标；组 6 紧凑化 + 仅主按钮拖动；
 * 组 18 新增“隐藏批注层”按钮、隐藏批注层置灰规则、横屏压缩 + 面板内滚动兜底）。
 *
 * 竖排布局（自上而下）：主按钮（折叠/展开 + 编辑/非编辑整合）→ 画笔 → 矩形 → 箭头 → 橡皮 → 撤销 →
 * **隐藏批注层（眼睛斜线 / 眼睛）** → 设置；折叠态默认只显示主按钮，展开态显示全部 8 个按钮。
 * 尺寸（组 18 起按屏幕可用高度选择，见 [overlayToolbarMetrics]）：
 * - 竖屏（可用高度 ≥ 480dp）：按钮 44×38dp、内边距 5dp、间距 3dp（与组 6 紧凑尺寸一致）；
 * - 横屏 / 矮可用高度（< 480dp）：按钮高 36dp、内边距 6dp、间距 2dp（与浏览器端 `max-height: 480px` 一致）；
 * - 压缩后展开态自然高度仍超出屏幕可用高度时：宿主窗口高度夹取为可用高度，面板内容内部垂直滚动兜底
 *   （非主按钮区域按住上下拖动滚动，见 [onTouchEvent]）。
 * 圆角 12dp、1px #2A2F3A 描边、面板底色 #0E1014 90%；按钮圆角 8dp、默认 #1F232C；选中态 accentSoft 底 + accent 图标。
 * 主按钮折叠态（编辑入口）：铅笔图标 #FF6B35 于 surfaceRaised 底；展开态：三横线 `ic_overlay_main` #F5F7FA（编辑中）。
 * 隐藏批注层按钮默认显示 `ic_overlay_eye_off`（眼睛斜线，点击隐藏批注层），隐藏后切 `ic_overlay_eye`（眼睛，点击恢复）。
 * 隐藏批注层时（组 18）：除主按钮 + 隐藏批注层按钮外全部置灰不可点（工具 / 撤销 / 设置 alpha 0.38），
 * 主按钮只切换折叠 / 展开（不进入编辑），由 [overlayToolbarAvailability] 统一给出可用性。
 * 图标均为 `res/drawable/ic_overlay_*.xml` 矢量图（24×24 viewport、1.8 描边、圆头圆角、白色描边后着色），
 * 不引入图标库；不包含线宽与“清空”按钮（清空在组 3 设置弹框）。
 *
 * 手势语义（组 6 调整 + 组 18 滚动补充）：
 * - 主按钮：只有“点击”与“按住拖动”两个功能——按下后移动超过 8dp 立即进入拖动（无需长按），
 *   宿主窗口跟随手指并在松手后吸附左右边缘；位移 ≤ 8dp 松手视为点击（切换展开/折叠；批注层可见时同步编辑/观看）。
 * - 其余按钮：短按触发对应动作（置灰按钮忽略点击）；按下后移动超过 8dp 取消点击；长按 ≥ 500ms 不移动显示 tooltip
 *   （系统 Toast 短时），不触发点击；非主按钮不触发拖动。
 * - 滚动兜底：内容超出窗口可视高度时，非主按钮区域按住上下拖动滚动内容（不触发点击 / 长按）；主按钮仍拖动窗口。
 * - 面板空白处（内边距 / 按钮间距）不触发任何动作与拖动。
 *
 * 注意：工具栏位于独立悬浮窗口，方案 A 下会被采集进 `/frame.jpg`（已知副作用）。
 */
internal class OverlayToolbarView(context: Context) : FrameLayout(context) {

    /** 工具栏交互回调（由 [AndroidFloatingOverlay] 实现并转发给控制器 / 窗口管理）。 */
    interface Listener {
        fun onMainClick()
        fun onSelectTool(tool: Tool)
        fun onUndo()
        fun onToggleAnnotations()
        fun onSettings()
        fun onDragStart()
        fun onDragMove(deltaX: Float, deltaY: Float)
        fun onDragEnd()
    }

    var listener: Listener? = null

    /** 按钮容器（组 18：独立于外层面板，便于内容超出窗口高度时垂直滚动）。 */
    private val contentView: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    private val mainButton: ImageView
    private val toolButtons = LinkedHashMap<Tool, ImageView>()
    private val undoButton: ImageView
    private val annotationsButton: ImageView
    private val settingsButton: ImageView

    private var canUndo: Boolean = false
    private var annotationsHidden: Boolean = false
    private var currentMetrics: OverlayToolbarMetrics? = null

    // 滚动兜底状态（组 18）
    private var maxScroll: Int = 0
    private var scrollOffset: Int = 0
    private var scrollAtDown: Int = 0
    private var scrolling: Boolean = false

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

    /** 长按 tooltip（仅非主按钮）：500ms 未移动时显示当前按钮文案。 */
    private val longPressRunnable = Runnable {
        if (!pointerDown || clickCancelled || dragging || scrolling) return@Runnable
        if (pressedButton === mainButton) return@Runnable
        longPressTriggered = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        showTooltipFor(pressedButton)
    }

    init {
        background = roundedBackground(COLOR_PANEL, dp(1), COLOR_BORDER, dp(PANEL_RADIUS_DP))
        // 整个面板消费触摸：空白区不穿透，并统一处理点击/长按/拖动/滚动
        isClickable = true
        isFocusable = false
        addView(contentView)

        val initialMetrics = overlayToolbarMetrics(800)
        applyMetrics(initialMetrics)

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
        annotationsButton = createButton(R.drawable.ic_overlay_eye_off, "隐藏批注层")
        addButton(annotationsButton)
        settingsButton = createButton(R.drawable.ic_overlay_settings, "设置")
        addButton(settingsButton)
        annotationsButton.visibility = View.GONE
        settingsButton.visibility = View.GONE
    }

    /**
     * 应用尺寸规格（组 18：竖屏 / 横屏压缩 / 滚动兜底）。规格变化时更新面板内边距与全部按钮宽高 / 间距。
     * 由 [AndroidFloatingOverlay] 在附加、重排与屏幕方向变化时调用（主线程）。
     */
    fun applyMetrics(metrics: OverlayToolbarMetrics) {
        if (metrics == currentMetrics) return
        currentMetrics = metrics
        setPadding(dp(metrics.paddingDp), dp(metrics.paddingDp), dp(metrics.paddingDp), dp(metrics.paddingDp))
        val children = (0 until contentView.childCount).map { contentView.getChildAt(it) }
        children.forEachIndexed { index, child ->
            val params = child.layoutParams as? LinearLayout.LayoutParams
                ?: LinearLayout.LayoutParams(dp(metrics.buttonWidthDp), dp(metrics.buttonHeightDp))
            params.width = dp(metrics.buttonWidthDp)
            params.height = dp(metrics.buttonHeightDp)
            params.topMargin = if (index == 0) 0 else dp(metrics.gapDp)
            child.layoutParams = params
        }
        // 规格变化后原滚动偏移可能越界：交给下一次 measure/layout 夹取
        requestLayout()
    }

    /** 渲染图标、高亮、置灰与可见性；展开/折叠同步切换主按钮图标与子按钮可见性（主线程调用）。 */
    fun render(state: FloatingOverlayDrawState) {
        canUndo = state.canUndo
        annotationsHidden = state.annotationsHidden
        val availability = overlayToolbarAvailability(state)

        // 主按钮：折叠态铅笔（accent）→ 展开；展开态三横线（编辑中为 text 色，隐藏批注层时保持 accent 提示）；
        // 隐藏批注层时主按钮只切换折叠 / 展开（isDrawing 恒为 false），不进入编辑
        mainButton.setImageResource(
            if (state.panelExpanded) R.drawable.ic_overlay_main else R.drawable.ic_overlay_pencil,
        )
        mainButton.contentDescription = when {
            state.annotationsHidden && state.panelExpanded -> "折叠工具栏"
            state.annotationsHidden -> "展开工具栏"
            state.isDrawing -> "观看"
            else -> "编辑"
        }
        applyButtonStyle(
            mainButton,
            background = COLOR_BUTTON,
            tintColor = if (state.isDrawing) COLOR_TEXT else COLOR_ACCENT,
        )
        mainButton.alpha = 1f
        mainButton.isEnabled = availability.mainEnabled

        val toolsEnabled = availability.toolsEnabled
        for ((tool, button) in toolButtons) {
            val selected = state.tool == tool
            applyButtonStyle(
                button,
                background = if (selected && toolsEnabled) COLOR_ACCENT_SOFT else COLOR_BUTTON,
                tintColor = if (selected && toolsEnabled) COLOR_ACCENT else COLOR_TEXT,
            )
            applySelectedSemantics(button, selected)
            button.contentDescription = toolLabel(tool)
            button.alpha = if (toolsEnabled) 1f else DISABLED_ALPHA
            button.isEnabled = toolsEnabled
            button.visibility = if (state.panelExpanded) View.VISIBLE else View.GONE
        }

        // 撤销：批注层可见时跟随 canUndo；隐藏批注层时一律置灰（opacity 0.38、不可点击）
        applyButtonStyle(undoButton, background = COLOR_BUTTON, tintColor = COLOR_TEXT)
        undoButton.alpha = if (availability.undoEnabled) 1f else DISABLED_ALPHA
        undoButton.isEnabled = availability.undoEnabled
        undoButton.contentDescription = "撤销"
        undoButton.visibility = if (state.panelExpanded) View.VISIBLE else View.GONE

        // 隐藏批注层按钮：始终可用；可见态显示眼睛斜线（点击隐藏），隐藏态显示眼睛（点击恢复）
        applyButtonStyle(
            annotationsButton,
            background = if (state.annotationsHidden) COLOR_ACCENT_SOFT else COLOR_BUTTON,
            tintColor = if (state.annotationsHidden) COLOR_ACCENT else COLOR_TEXT,
        )
        annotationsButton.setImageResource(
            if (state.annotationsHidden) R.drawable.ic_overlay_eye else R.drawable.ic_overlay_eye_off,
        )
        annotationsButton.contentDescription = if (state.annotationsHidden) "显示批注层" else "隐藏批注层"
        annotationsButton.alpha = 1f
        annotationsButton.isEnabled = availability.annotationsToggleEnabled
        annotationsButton.visibility = if (state.panelExpanded) View.VISIBLE else View.GONE

        applyButtonStyle(settingsButton, background = COLOR_BUTTON, tintColor = COLOR_TEXT)
        settingsButton.contentDescription = "设置"
        settingsButton.alpha = if (availability.settingsEnabled) 1f else DISABLED_ALPHA
        settingsButton.isEnabled = availability.settingsEnabled
        settingsButton.visibility = if (state.panelExpanded) View.VISIBLE else View.GONE

        // 折叠态回到顶部（主按钮可见）；展开态保持滚动偏移并在下一次 layout 夹取
        if (!state.panelExpanded) setScrollOffset(0)
    }

    // ------------------------------------------------------------------------
    // 测量 / 布局 / 滚动兜底（组 18：可视高度由宿主窗口高度限定，内容超出时内部滚动）
    // ------------------------------------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        contentView.measure(
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val desiredWidth = contentView.measuredWidth + paddingLeft + paddingRight
        val desiredHeight = contentView.measuredHeight + paddingTop + paddingBottom
        val width = resolveSize(desiredWidth, widthMeasureSpec)
        val height = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(width, height)
        val viewportHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        maxScroll = overlayToolbarMaxScroll(contentView.measuredHeight, viewportHeight)
        if (scrollOffset > maxScroll) scrollOffset = maxScroll
        contentView.translationY = -scrollOffset.toFloat()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        contentView.layout(
            paddingLeft,
            paddingTop,
            paddingLeft + contentView.measuredWidth,
            paddingTop + contentView.measuredHeight,
        )
        val viewportHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        maxScroll = overlayToolbarMaxScroll(contentView.measuredHeight, viewportHeight)
        if (scrollOffset > maxScroll) setScrollOffset(maxScroll) else contentView.translationY = -scrollOffset.toFloat()
    }

    private fun setScrollOffset(offset: Int) {
        val clamped = offset.coerceIn(0, maxScroll.coerceAtLeast(0))
        if (clamped == scrollOffset) {
            contentView.translationY = -scrollOffset.toFloat()
            return
        }
        scrollOffset = clamped
        contentView.translationY = -scrollOffset.toFloat()
    }

    // ------------------------------------------------------------------------
    // 触摸手势：点击（全部按钮）/ 按住直接拖动（仅主按钮）/ 长按 tooltip（仅非主按钮）/ 内容滚动（溢出时）
    // ------------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(longPressRunnable)
                hideTooltip()
                pointerDown = true
                downRawX = event.rawX
                downRawY = event.rawY
                scrollAtDown = scrollOffset
                scrolling = false
                pressedButton = findButtonAt(event.x, event.y)
                longPressTriggered = false
                clickCancelled = false
                dragging = false
                // 主按钮只有点击与按住拖动：不排期长按 tooltip
                if (pressedButton != null && pressedButton !== mainButton) {
                    postDelayed(longPressRunnable, TOOLTIP_LONG_PRESS_MS)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!pointerDown) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val moved = hypot(dx.toDouble(), dy.toDouble()) > dragThresholdPx
                if (pressedButton === mainButton) {
                    // 主按钮：移动超过阈值立即进入拖动（无需长按），此后不再触发点击
                    if (moved && !dragging) {
                        dragging = true
                        clickCancelled = true
                        hideTooltip()
                        listener?.onDragStart()
                    }
                    if (dragging) {
                        listener?.onDragMove(dx, dy)
                    }
                } else if (moved && !longPressTriggered && !clickCancelled) {
                    // 非主按钮：移动超过阈值取消点击与长按 tooltip；内容溢出时可垂直拖动滚动（不触发拖动窗口）
                    removeCallbacks(longPressRunnable)
                    clickCancelled = true
                    if (maxScroll > 0) {
                        scrolling = true
                        setScrollOffset(scrollAtDown - dy.roundToInt())
                    }
                } else if (scrolling && maxScroll > 0) {
                    // 已进入滚动：手指继续移动时持续滚动
                    setScrollOffset(scrollAtDown - dy.roundToInt())
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!pointerDown) return true
                removeCallbacks(longPressRunnable)
                pointerDown = false
                val wasDragging = dragging
                val wasScrolling = scrolling
                dragging = false
                scrolling = false
                if (wasDragging) {
                    listener?.onDragEnd()
                } else if (!wasScrolling && !longPressTriggered && !clickCancelled) {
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
                scrolling = false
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
        scrolling = false
        super.onDetachedFromWindow()
    }

    private fun handleTap(button: ImageView) {
        when {
            button === mainButton -> listener?.onMainClick()
            button === annotationsButton -> if (annotationsButton.isEnabled) listener?.onToggleAnnotations()
            button === undoButton -> if (undoButton.isEnabled) listener?.onUndo()
            button === settingsButton -> if (settingsButton.isEnabled) listener?.onSettings()
            else -> toolButtons.entries.firstOrNull { it.value === button }?.let {
                if (button.isEnabled) listener?.onSelectTool(it.key)
            }
        }
    }

    private fun findButtonAt(x: Float, y: Float): ImageView? {
        val candidates = ArrayList<ImageView>(TOOLS.size + 4)
        candidates.add(mainButton)
        candidates.addAll(toolButtons.values)
        candidates.add(undoButton)
        candidates.add(annotationsButton)
        candidates.add(settingsButton)
        return candidates.firstOrNull { it.visibility == View.VISIBLE && isInsideButton(it, x, y) }
    }

    /** 按钮命中判定：坐标换算内容容器偏移与滚动位移（组 18 滚动兜底）。 */
    private fun isInsideButton(button: View, x: Float, y: Float): Boolean {
        val contentLeft = contentView.left + contentView.translationX
        val contentTop = contentView.top + contentView.translationY
        val left = contentLeft + button.left
        val top = contentTop + button.top
        return x >= left && x <= left + button.width && y >= top && y <= top + button.height
    }

    /** 长按 500ms 无移动：显示 tooltip（系统 Toast 短时），文案为当前按钮名（仅非主按钮）。 */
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
        button == null || button === mainButton -> null
        button === undoButton -> "撤销"
        button === annotationsButton -> if (annotationsHidden) "显示批注层" else "隐藏批注层"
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
        val metrics = currentMetrics ?: overlayToolbarMetrics(800)
        val params = LinearLayout.LayoutParams(
            dp(metrics.buttonWidthDp),
            dp(metrics.buttonHeightDp),
        ).apply {
            topMargin = if (first) 0 else dp(metrics.gapDp)
        }
        contentView.addView(button, params)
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

        /**
         * 竖屏默认尺寸（沿用组 6 紧凑值，组 18 由 [applyMetrics] 按可用高度动态切换）：
         * 面板宽 54dp、折叠高 48dp、展开 8 键高 8×38+7×3+2×5 = 335dp。
         */
        const val BUTTON_WIDTH_DP: Int = 44
        const val BUTTON_HEIGHT_DP: Int = 38
        const val PADDING_DP: Int = 5
        const val GAP_DP: Int = 3
        const val PANEL_RADIUS_DP: Int = 12
        const val BUTTON_RADIUS_DP: Int = 8

        /** 置灰按钮透明度（沿用既有撤销禁用视觉，规范 2.6）。 */
        const val DISABLED_ALPHA: Float = 0.38f

        /** 非主按钮长按显示 tooltip 的判定阈值（毫秒）；主按钮不参与长按。 */
        const val TOOLTIP_LONG_PRESS_MS: Long = 500L

        /** 移动判定阈值（dp）：主按钮超过即进入拖动；非主按钮超过取消点击 / tooltip（溢出时进入滚动）。 */
        const val DRAG_THRESHOLD_DP: Int = 8

        /** 面板底色 #0E1014 + 90% alpha（0xE6）。 */
        private const val COLOR_PANEL: Int = 0xE60E1014.toInt()
        private const val COLOR_BORDER: Int = 0xFF2A2F3A.toInt()
        private const val COLOR_BUTTON: Int = 0xFF1F232C.toInt()
        private const val COLOR_TEXT: Int = 0xFFF5F7FA.toInt()
        private const val COLOR_ACCENT: Int = 0xFFFF6B35.toInt()

        /** accentSoft：rgba(255,107,53,0.14) ≈ 0x24 alpha。 */
        private const val COLOR_ACCENT_SOFT: Int = 0x24FF6B35
    }
}

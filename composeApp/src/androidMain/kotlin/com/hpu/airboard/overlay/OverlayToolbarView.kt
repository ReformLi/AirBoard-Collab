package com.hpu.airboard.overlay

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.hpu.airboard.host.FloatingOverlayDrawState
import com.hpu.airboard.protocol.Tool
import kotlin.math.roundToInt

/**
 * 悬浮批注层工具栏（Phase 3-2 子批次 1，独立 `WindowManager` 小窗口内容视图，方案 T1-a）。
 *
 * 两行布局（每按钮 52dp × 44dp，满足最小 44dp 触摸目标）：
 * - 第一行：编辑/完成 | 画笔 | 矩形 | 箭头 | 橡皮
 * - 第二行：2 | 4 | 8 | 撤销 | 清空
 *
 * 视觉令牌遵循 `docs/UI_DESIGN.md`：面板底色 `#0E1014` 90% 不透明、描边 `#2A2F3A`、圆角 14dp；
 * 按钮底色 `#1F232C`、文字 `#F5F7FA`；选中态 `accentSoft` 底 + `#FF6B35` 文字（“完成”为实心强调色）。
 *
 * 注意：工具栏位于独立悬浮窗口，在方案 A（无 `FLAG_SECURE`）下会被采集进 `/frame.jpg`，
 * 浏览器端能看到工具栏本身——这是已知副作用，详见 `docs/ARCHITECTURE.md` 第 12 节。
 */
internal class OverlayToolbarView(context: Context) : LinearLayout(context) {

    /** 工具栏交互回调（由 [AndroidFloatingOverlay] 实现并转发给控制器）。 */
    interface Listener {
        fun onToggleMode()
        fun onSelectTool(tool: Tool)
        fun onSelectLineWidth(lineWidth: Int)
        fun onUndo()
        fun onClear()
    }

    var listener: Listener? = null

    private val modeButton: TextView
    private val toolButtons = LinkedHashMap<Tool, TextView>()
    private val widthButtons = LinkedHashMap<Int, TextView>()
    private val undoButton: TextView
    private val clearButton: TextView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = roundedBackground(COLOR_PANEL, dp(1), COLOR_BORDER, dp(14))
        // 空白区域也要消费触摸，避免点击面板缝隙穿透到下层画布/应用（空监听，不触发任何业务动作）
        isClickable = true
        setOnClickListener { /* 消费面板空白区域触摸 */ }

        val row1 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modeButton = createButton("编辑").apply {
            setOnClickListener { listener?.onToggleMode() }
        }
        row1.addView(modeButton)
        for (tool in TOOLS) {
            val button = createButton(toolLabel(tool)).apply {
                setOnClickListener { listener?.onSelectTool(tool) }
            }
            toolButtons[tool] = button
            addWithGap(row1, button)
        }
        addView(row1)

        val row2 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (width in WIDTHS) {
            val button = createButton(width.toString()).apply {
                // 无障碍描述使用完整语义“线宽 N”，不读裸数字（A6）
                contentDescription = "线宽 $width"
                setOnClickListener { listener?.onSelectLineWidth(width) }
            }
            widthButtons[width] = button
            if (row2.childCount == 0) row2.addView(button) else addWithGap(row2, button)
        }
        undoButton = createButton("撤销").apply {
            setOnClickListener { listener?.onUndo() }
        }
        clearButton = createButton("清空").apply {
            setOnClickListener { listener?.onClear() }
        }
        addWithGap(row2, undoButton)
        addWithGap(row2, clearButton)
        addView(
            row2,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )
    }

    /** 按当前绘制状态刷新按钮文案与高亮（主线程调用）。 */
    fun render(state: FloatingOverlayDrawState) {
        modeButton.text = if (state.isDrawing) "完成" else "编辑"
        // A4：模式键无障碍描述随模式动态变化（绘制态“完成”，观看态“编辑”）
        modeButton.contentDescription = if (state.isDrawing) "完成" else "编辑"
        applyButtonStyle(
            button = modeButton,
            background = if (state.isDrawing) COLOR_ACCENT else COLOR_BUTTON,
            textColor = if (state.isDrawing) COLOR_ON_ACCENT else COLOR_ACCENT,
            bold = true,
        )
        for ((tool, button) in toolButtons) {
            val selected = state.tool == tool
            applyButtonStyle(
                button = button,
                background = if (selected) COLOR_ACCENT_SOFT else COLOR_BUTTON,
                textColor = if (selected) COLOR_ACCENT else COLOR_TEXT,
                bold = selected,
            )
            applySelectedSemantics(button, selected)
        }
        for ((width, button) in widthButtons) {
            val selected = state.lineWidth == width
            applyButtonStyle(
                button = button,
                background = if (selected) COLOR_ACCENT_SOFT else COLOR_BUTTON,
                textColor = if (selected) COLOR_ACCENT else COLOR_TEXT,
                bold = selected,
            )
            applySelectedSemantics(button, selected)
        }
        // A1：撤销在“自己无已完成笔画”时禁用（整按钮 opacity 0.38、不可点）
        applyButtonStyle(undoButton, COLOR_BUTTON, COLOR_TEXT, bold = false)
        undoButton.alpha = if (state.canUndo) 1f else 0.38f
        undoButton.isEnabled = state.canUndo
        applyButtonStyle(clearButton, COLOR_BUTTON, COLOR_TEXT, bold = false)
    }

    /** A5：工具 / 线宽键选中态语义（isSelected + API 30+ stateDescription）。 */
    private fun applySelectedSemantics(button: TextView, selected: Boolean) {
        button.isSelected = selected
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            button.stateDescription = if (selected) "已选中" else "未选中"
        }
    }

    private fun createButton(label: String): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(COLOR_TEXT)
        includeFontPadding = false
        isAllCaps = false
        isClickable = true
        isFocusable = false
        layoutParams = LayoutParams(dp(BUTTON_WIDTH_DP), dp(BUTTON_HEIGHT_DP))
        background = roundedBackground(COLOR_BUTTON, 0, 0, dp(10))
        contentDescription = label
    }

    private fun applyButtonStyle(button: TextView, background: Int, textColor: Int, bold: Boolean) {
        button.setTextColor(textColor)
        button.setTypeface(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        button.background = roundedBackground(background, 0, 0, dp(10))
    }

    private fun addWithGap(row: LinearLayout, view: View) {
        val params = LayoutParams(dp(BUTTON_WIDTH_DP), dp(BUTTON_HEIGHT_DP)).apply {
            marginStart = dp(4)
        }
        row.addView(view, params)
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
        val WIDTHS: List<Int> = listOf(2, 4, 8)

        private const val BUTTON_WIDTH_DP: Int = 52
        private const val BUTTON_HEIGHT_DP: Int = 44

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

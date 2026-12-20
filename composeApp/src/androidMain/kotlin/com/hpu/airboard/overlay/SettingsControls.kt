package com.hpu.airboard.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.MotionEvent
import android.view.View
import com.hpu.airboard.host.FloatingOverlaySettings
import kotlin.math.roundToInt

/**
 * 设置弹框使用的中性色令牌（仅复用 UI_DESIGN 1.1 既有色值，不新增设计颜色）。
 */
internal object OverlaySettingsColors {
    const val SURFACE: Int = 0xFF171A21.toInt()
    const val SURFACE_RAISED: Int = 0xFF1F232C.toInt()
    const val BORDER: Int = 0xFF2A2F3A.toInt()
    const val BORDER_STRONG: Int = 0xFF3A4150.toInt()
    const val TEXT: Int = 0xFFF5F7FA.toInt()
    const val TEXT_MUTED: Int = 0xFF9AA3B2.toInt()
    const val ACCENT: Int = 0xFFFF6B35.toInt()
    const val ACCENT_SOFT: Int = 0x24FF6B35
    const val ACCENT_RING: Int = 0x59FF6B35
    const val ON_ACCENT: Int = 0xFF1A0F0A.toInt()
    const val DANGER: Int = 0xFFF2555A.toInt()
    const val DANGER_SOFT: Int = 0x24F2555A
    const val DANGER_BORDER: Int = 0x59F2555A
    const val SWATCH_EDGE: Int = 0x33FFFFFF
    /** 半透明遮罩：`overlay` 令牌 rgba(8,10,14,0.82)（alpha 0.82×255 ≈ 0xD1）。 */
    const val DIM: Int = 0xD1080A0E.toInt()
}

/** 颜色中文名（用于色块无障碍描述；仅覆盖 6 色预设，其他合法色回退十六进制）。 */
internal fun strokeColorName(hex: String): String = when (hex.uppercase()) {
    "#FF3B30" -> "红"
    "#FFCC00" -> "黄"
    "#34C759" -> "绿"
    "#007AFF" -> "蓝"
    "#000000" -> "黑"
    "#FFFFFF" -> "白"
    else -> hex.uppercase()
}

private fun View.dp(value: Float): Float = value * resources.displayMetrics.density

private fun View.sp(value: Float): Float = value * resources.displayMetrics.scaledDensity

/**
 * 画笔颜色色块（组 3，6 色一行）：
 * - 直径约 34dp 实心圆（视觉尺寸在 32–36dp 之间），触摸区 44dp 高（单元格宽度自适应）；
 * - 选中态：色块外留 2dp 间隙的 2dp `accent` 圆环；未选中无外环；
 * - 色块 1dp 半透明白描边，保证纯黑/纯白色块在深色卡片上可辨识。
 */
internal class ColorSwatchView(
    context: Context,
    val colorHex: String,
    private val onPick: (String) -> Unit,
) : View(context) {

    private val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = runCatching { Color.parseColor(colorHex) }.getOrDefault(Color.TRANSPARENT)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = OverlaySettingsColors.ACCENT
    }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = OverlaySettingsColors.SWATCH_EDGE
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "画笔颜色${strokeColorName(colorHex)}"
        updateStateDescription(false)
        setOnClickListener { onPick(colorHex) }
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        updateStateDescription(selected)
        invalidate()
    }

    private fun updateStateDescription(selected: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            stateDescription = if (selected) "已选中" else "未选中"
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(dp(17f), minOf(width, height) / 2f - dp(5f)).coerceAtLeast(dp(6f))
        if (isSelected) {
            canvas.drawCircle(cx, cy, radius + dp(3f), ringPaint)
        }
        canvas.drawCircle(cx, cy, radius, swatchPaint)
        canvas.drawCircle(cx, cy, radius, edgePaint)
    }
}

/**
 * 画笔大小选项（2 / 4 / 8 三档，一行三列）：
 * - 背景圆角 10dp：选中 `accentSoft` 底，未选中 `surfaceRaised` 底（沿用规范选中态）；
 * - 内容横向居中：左侧实心圆点按档位示意粗细（2→5dp / 4→8dp / 8→13dp），右侧数字标签（13sp 500）；
 * - 选中：圆点与文字为 `accent`，未选中为 `text`；触摸目标 44dp 高。
 */
internal class LineWidthOptionView(
    context: Context,
    val lineWidthValue: Int,
    private val onPick: (Int) -> Unit,
) : View(context) {

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(13f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }
    private val backgroundDrawable = GradientDrawable()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "画笔大小 $lineWidthValue"
        setOnClickListener { onPick(lineWidthValue) }
        applyStyle()
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        applyStyle()
    }

    private fun applyStyle() {
        val selected = isSelected
        backgroundDrawable.apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10f)
            setColor(if (selected) OverlaySettingsColors.ACCENT_SOFT else OverlaySettingsColors.SURFACE_RAISED)
            if (selected) {
                setStroke(dp(1f).roundToInt(), OverlaySettingsColors.ACCENT_RING)
            } else {
                setStroke(0, 0)
            }
        }
        background = backgroundDrawable
        dotPaint.color = if (selected) OverlaySettingsColors.ACCENT else OverlaySettingsColors.TEXT
        textPaint.color = if (selected) OverlaySettingsColors.ACCENT else OverlaySettingsColors.TEXT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            stateDescription = if (selected) "已选中" else "未选中"
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val diameter = when (lineWidthValue) {
            2 -> dp(5f)
            4 -> dp(8f)
            8 -> dp(13f)
            else -> dp(8f)
        }
        val dotCx = width * 0.32f
        canvas.drawCircle(dotCx, cy, diameter / 2f, dotPaint)
        val label = lineWidthValue.toString()
        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, width * 0.54f, baseline, textPaint)
    }
}

/**
 * 悬浮框透明度滑块（自绘，30%–100%，步进 5%）：
 * - 轨道 4dp 圆角条，已填充部分与滑块拇指为 `accent`；拇指直径 20dp；控件高度 44dp 保证触摸目标；
 * - 拖动即时回调 [onPercentChanged]（只在档位变化时回调），用于实时改变工具栏面板 alpha；
 * - 左右两端以拇指半径内缩，滑块可拖到 30% / 100% 且不越出控件。
 */
internal class OpacitySliderView(
    context: Context,
    initialPercent: Int,
    private val onPercentChanged: (Int) -> Unit,
) : View(context) {

    /** 当前透明度百分比（30–100，5 的倍数）。 */
    var percent: Int = FloatingOverlaySettings.snapPanelAlphaPercent(initialPercent)
        private set

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = OverlaySettingsColors.BORDER
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = OverlaySettingsColors.ACCENT
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = OverlaySettingsColors.ACCENT
    }
    private val thumbInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = OverlaySettingsColors.SURFACE
    }
    private val trackHeight = dp(4f)
    private val thumbRadius = dp(10f)

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "悬浮框透明度"
        updateStateDescription()
    }

    /** 仅同步显示值，不触发回调（用于初始化/外部重置）。 */
    fun setPercentSilently(value: Int) {
        val snapped = FloatingOverlaySettings.snapPanelAlphaPercent(value)
        if (snapped != percent) {
            percent = snapped
            updateStateDescription()
            invalidate()
        }
    }

    private fun updateStateDescription() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            stateDescription = "$percent%"
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromX(event.x)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                updateFromX(event.x)
                return true
            }

            MotionEvent.ACTION_UP -> {
                updateFromX(event.x)
                performClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> return true
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateFromX(x: Float) {
        val usable = (width - 2f * thumbRadius).coerceAtLeast(1f)
        val fraction = ((x - thumbRadius) / usable).coerceIn(0f, 1f)
        val range = FloatingOverlaySettings.MAX_PANEL_ALPHA_PERCENT - FloatingOverlaySettings.MIN_PANEL_ALPHA_PERCENT
        val raw = FloatingOverlaySettings.MIN_PANEL_ALPHA_PERCENT + (fraction * range).roundToInt()
        val next = FloatingOverlaySettings.snapPanelAlphaPercent(raw)
        if (next != percent) {
            percent = next
            updateStateDescription()
            invalidate()
            onPercentChanged(next)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val left = thumbRadius
        val right = width - thumbRadius
        if (right <= left) return
        val range = (FloatingOverlaySettings.MAX_PANEL_ALPHA_PERCENT - FloatingOverlaySettings.MIN_PANEL_ALPHA_PERCENT).toFloat()
        val fraction = (percent - FloatingOverlaySettings.MIN_PANEL_ALPHA_PERCENT) / range
        val thumbCx = left + fraction * (right - left)
        val halfTrack = trackHeight / 2f
        canvas.drawRoundRect(left, cy - halfTrack, right, cy + halfTrack, halfTrack, halfTrack, trackPaint)
        if (thumbCx > left) {
            canvas.drawRoundRect(left, cy - halfTrack, thumbCx, cy + halfTrack, halfTrack, halfTrack, fillPaint)
        }
        canvas.drawCircle(thumbCx, cy, thumbRadius, thumbPaint)
        canvas.drawCircle(thumbCx, cy, thumbRadius - dp(4f), thumbInnerPaint)
    }
}

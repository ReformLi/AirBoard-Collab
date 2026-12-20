package com.hpu.airboard.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hpu.airboard.host.FloatingOverlaySettings
import kotlin.math.roundToInt

/**
 * 悬浮批注层设置弹框（组 3，独立 `WindowManager` 悬浮窗口，屏幕中央 + 半透明遮罩）。
 *
 * 窗口方案：与工具栏一致使用独立 `TYPE_APPLICATION_OVERLAY` 窗口（全屏 `MATCH_PARENT`，不设 `FLAG_NOT_FOCUSABLE`
 * 以便接收返回键），而不是 `Dialog`——悬浮层运行在 `Service`/Application 上下文，无 Activity token 与主题，
 * `Dialog` 在这类上下文上需要额外主题与 token 处理且窗口层级受宿主窗口约束；独立悬浮窗与既有主悬浮层 / 工具栏
 * 同源（同一 WindowManager、同一窗口类型解析），天然盖在工具栏之上并拦截全部触摸（遮罩覆盖工具栏，工具栏不可点）。
 *
 * 内容（自上而下）：标题“设置” → 画笔颜色（6 色一行，取自 [FloatingOverlaySettings.COLOR_PRESETS]）→
 * 画笔大小（2 / 4 / 8 三档单选）→ 悬浮框透明度（30–100%，步进 5%，拖动实时回调）→ 清空图层（点击后卡片内切换
 * 为二次确认视图，不叠加新窗口；“取消”返回设置视图，“确认清空”回调后关闭弹框）。
 *
 * 交互：卡片右上角圆形“×”关闭按钮（设置视图与确认视图均常驻，类似广告关闭键）、点击遮罩（卡片外任意区域）关闭、
 * 返回键关闭；关闭后由宿主恢复工具栏交互；弹框本身不透明，透明度只作用于工具栏面板
 * （由宿主设置 `toolbar.alpha`），不影响本弹框。
 */
internal class OverlaySettingsDialog(
    private val context: Context,
    private val windowManager: WindowManager,
    private val windowType: Int,
    initialSettings: FloatingOverlaySettings,
    private val listener: Listener,
) {

    /** 设置弹框回调（全部在主线程触发）。 */
    interface Listener {
        /** 颜色 / 大小 / 透明度任一变化（透明度拖动时每个档位都会回调一次）。 */
        fun onSettingsChanged(settings: FloatingOverlaySettings)

        /** 用户在二次确认视图点击“确认清空”。 */
        fun onClearConfirmed()

        /** 弹框已关闭（右上角 × / 遮罩 / 返回键 / 确认清空 / 宿主主动关闭）。 */
        fun onDismissed()
    }

    private var settings: FloatingOverlaySettings = initialSettings
    private var attached: Boolean = false

    private lateinit var colorSwatches: List<Pair<String, ColorSwatchView>>
    private lateinit var widthOptions: List<Pair<Int, LineWidthOptionView>>
    private lateinit var alphaSlider: OpacitySliderView
    private lateinit var alphaValueLabel: TextView
    private lateinit var settingsContent: LinearLayout
    private lateinit var confirmContent: LinearLayout

    private val root = DimOverlayRoot(context).apply {
        onOutsideTouch = { dismiss() }
        onBackPressed = { dismiss() }
        setBackgroundColor(OverlaySettingsColors.DIM)
        isClickable = true
    }

    /** 是否正在显示。 */
    val isShowing: Boolean get() = attached

    /** 显示设置弹框（窗口附加失败返回 false，不抛异常；弹框仍可再次打开）。 */
    fun show(): Boolean {
        if (attached) return true
        val card = buildCard()
        root.setCard(card)
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            val padH = dp(12)
            val padV = dp(12)
            setPadding(padH, padV, padH, padV)
        }
        val frame = FrameLayout(context).apply {
            val pad = dp(8)
            setPadding(pad, pad, pad, pad)
        }
        // 卡片宽度上限 360dp（横屏时避免铺满整屏、色块被拉得过散），左右至少留 40dp 边距
        val density = context.resources.displayMetrics.density
        val screenWidthPx = context.resources.displayMetrics.widthPixels
        val cardWidth = minOf(
            (360f * density + 0.5f).toInt(),
            screenWidthPx - (40f * density + 0.5f).toInt(),
        ).coerceAtLeast((240f * density).toInt())
        frame.addView(
            card,
            FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        scroll.addView(frame, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.isFocusableInTouchMode = true
        val added = runCatching { windowManager.addView(root, buildWindowParams()) }
        if (added.isFailure) {
            runCatching { windowManager.removeViewImmediate(root) }
            return false
        }
        attached = true
        root.requestFocus()
        return true
    }

    /** 关闭并移除窗口（幂等）。 */
    fun dismiss() {
        if (!attached) return
        attached = false
        runCatching { windowManager.removeViewImmediate(root) }
        listener.onDismissed()
    }

    // ------------------------------------------------------------------------
    // 视图构建
    // ------------------------------------------------------------------------

    private fun buildWindowParams(): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }
    }

    private fun buildCard(): FrameLayout {
        val card = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(OverlaySettingsColors.SURFACE)
                setStroke(dp(1), OverlaySettingsColors.BORDER)
            }
            isClickable = true
            elevation = dp(12).toFloat()
            clipToOutline = false
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, pad, pad, pad)
        }
        settingsContent = buildSettingsContent()
        confirmContent = buildConfirmContent().apply { visibility = View.GONE }
        content.addView(settingsContent, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(confirmContent, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

        // 右上角关闭按钮（类似广告的圆形 ×）：两视图常驻，点击直接关闭整个弹框
        val closeButton = CloseButtonView(context) { dismiss() }
        card.addView(
            closeButton,
            FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8)
                marginEnd = dp(8)
            },
        )
        return card
    }

    private fun buildSettingsContent(): LinearLayout {
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        // 标题
        content.addView(
            textView("设置", 16f, OverlaySettingsColors.TEXT, Typeface.create("sans-serif-medium", Typeface.NORMAL)),
        )

        // 1. 画笔颜色（6 色一行）
        addSectionLabel(content, "画笔颜色")
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val swatches = ArrayList<Pair<String, ColorSwatchView>>(FloatingOverlaySettings.COLOR_PRESETS.size)
        for (hex in FloatingOverlaySettings.COLOR_PRESETS) {
            val swatch = ColorSwatchView(context, hex) { picked -> selectColor(picked) }
            swatch.isSelected = settings.color.equals(hex, ignoreCase = true)
            colorRow.addView(swatch, LinearLayout.LayoutParams(0, dp(44), 1f))
            swatches += hex to swatch
        }
        colorSwatches = swatches
        content.addView(colorRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        // 2. 画笔大小（2 / 4 / 8 三档单选）
        addSectionLabel(content, "画笔大小")
        val widthRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val options = ArrayList<Pair<Int, LineWidthOptionView>>(FloatingOverlaySettings.LINE_WIDTH_OPTIONS.size)
        FloatingOverlaySettings.LINE_WIDTH_OPTIONS.forEachIndexed { index, widthValue ->
            val option = LineWidthOptionView(context, widthValue) { picked -> selectLineWidth(picked) }
            option.isSelected = settings.lineWidth == widthValue
            val lp = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                if (index > 0) marginStart = dp(8)
            }
            widthRow.addView(option, lp)
            options += widthValue to option
        }
        widthOptions = options
        content.addView(widthRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        // 3. 悬浮框透明度（30%–100%，步进 5%）
        val alphaHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        alphaHeader.addView(
            textView(
                "悬浮框透明度",
                13f,
                OverlaySettingsColors.TEXT_MUTED,
                Typeface.create("sans-serif-medium", Typeface.NORMAL),
            ),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        alphaValueLabel = textView(
            "${settings.panelAlphaPercent}%",
            13f,
            OverlaySettingsColors.TEXT,
            Typeface.create("sans-serif-medium", Typeface.NORMAL),
        )
        alphaHeader.addView(alphaValueLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(
            alphaHeader,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
                bottomMargin = dp(8)
            },
        )
        alphaSlider = OpacitySliderView(context, settings.panelAlphaPercent) { percent -> onAlphaChanged(percent) }
        content.addView(alphaSlider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        // 4. 清空图层（Secondary 底 + danger 文字；确认视图内才是 Danger 按钮）
        val clearButton = actionButton(
            text = "清空图层",
            fillColor = OverlaySettingsColors.SURFACE_RAISED,
            textColor = OverlaySettingsColors.DANGER,
            strokeColor = OverlaySettingsColors.BORDER,
        ) { showConfirmView(true) }
        content.addView(
            clearButton,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(16) },
        )
        return content
    }

    private fun buildConfirmContent(): LinearLayout {
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val message = textView("清空所有标注？此操作不可撤销", 15f, OverlaySettingsColors.TEXT, Typeface.DEFAULT).apply {
            setLineSpacing(dp(4).toFloat(), 1f)
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            // 为右上角常驻的关闭 × 留出避让空间，避免窄屏/确认视图文案与按钮重叠
            setPadding(0, 0, dp(28), 0)
        }
        content.addView(message, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cancel = actionButton(
            text = "取消",
            fillColor = OverlaySettingsColors.SURFACE_RAISED,
            textColor = OverlaySettingsColors.TEXT,
            strokeColor = OverlaySettingsColors.BORDER,
        ) { showConfirmView(false) }
        val confirm = actionButton(
            text = "确认清空",
            fillColor = OverlaySettingsColors.DANGER_SOFT,
            textColor = OverlaySettingsColors.DANGER,
            strokeColor = OverlaySettingsColors.DANGER_BORDER,
        ) {
            listener.onClearConfirmed()
            dismiss()
        }
        buttons.addView(cancel, LinearLayout.LayoutParams(0, dp(44), 1f))
        buttons.addView(
            confirm,
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(12) },
        )
        content.addView(
            buttons,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(20)
            },
        )
        return content
    }

    private fun addSectionLabel(parent: LinearLayout, text: String) {
        val label = textView(
            text,
            13f,
            OverlaySettingsColors.TEXT_MUTED,
            Typeface.create("sans-serif-medium", Typeface.NORMAL),
        )
        parent.addView(
            label,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
                bottomMargin = dp(8)
            },
        )
    }

    private fun textView(text: String, sizeSp: Float, color: Int, typeface: Typeface): TextView =
        TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            this.typeface = typeface
            includeFontPadding = false
        }

    private fun actionButton(
        text: String,
        fillColor: Int,
        textColor: Int,
        strokeColor: Int,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(textColor)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
        setOnClickListener { onClick() }
    }

    // ------------------------------------------------------------------------
    // 状态变更
    // ------------------------------------------------------------------------

    private fun selectColor(hex: String) {
        val next = settings.withColor(hex)
        if (next == settings) return
        settings = next
        refreshSelection()
        listener.onSettingsChanged(settings)
    }

    private fun selectLineWidth(width: Int) {
        val next = settings.withLineWidth(width)
        if (next == settings) return
        settings = next
        refreshSelection()
        listener.onSettingsChanged(settings)
    }

    private fun onAlphaChanged(percent: Int) {
        val next = settings.withPanelAlphaPercent(percent)
        if (next == settings) return
        settings = next
        alphaValueLabel.text = "${next.panelAlphaPercent}%"
        listener.onSettingsChanged(settings)
    }

    private fun refreshSelection() {
        for ((hex, view) in colorSwatches) {
            view.isSelected = settings.color.equals(hex, ignoreCase = true)
        }
        for ((width, view) in widthOptions) {
            view.isSelected = settings.lineWidth == width
        }
    }

    private fun showConfirmView(confirm: Boolean) {
        settingsContent.visibility = if (confirm) View.GONE else View.VISIBLE
        confirmContent.visibility = if (confirm) View.VISIBLE else View.GONE
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).roundToInt()

    /**
     * 卡片右上角关闭按钮（类似广告的圆形 ×）：半透明深色圆底 + 1px 半透明白描边 + 白色 1.8dp 圆头交叉线，
     * 仅复用既有色令牌，不新增设计色。按下时圆底加深，点击回调 [onClick]。
     */
    private class CloseButtonView(context: Context, onClick: () -> Unit) : View(context) {
        private val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(NORMAL_BG)
            setStroke(dp(1f), OverlaySettingsColors.SWATCH_EDGE)
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = OverlaySettingsColors.TEXT
            style = Paint.Style.STROKE
            strokeWidth = dp(1.8f).toFloat()
            strokeCap = Paint.Cap.ROUND
        }

        init {
            background = circle
            isClickable = true
            isFocusable = true
            contentDescription = "关闭设置"
            setOnClickListener { onClick() }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = dp(5.5f)
            canvas.drawLine(cx - r, cy - r, cx + r, cy + r, strokePaint)
            canvas.drawLine(cx - r, cy + r, cx + r, cy - r, strokePaint)
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            circle.setColor(if (isPressed) PRESSED_BG else NORMAL_BG)
        }

        private fun dp(value: Float): Int =
            (value * resources.displayMetrics.density + 0.5f).roundToInt()

        companion object {
            private val NORMAL_BG = 0x4D2A2F3A
            private val PRESSED_BG = 0x802A2F3A.toInt()
        }
    }

    /**
     * 弹框根视图（遮罩）：拦截卡片外的 DOWN 触摸关闭弹框；拦截返回键关闭弹框。
     * 卡片自身可点击，因此点在卡片内（含空白处）不会触发关闭（右上角 × 除外，由按钮自身处理）。
     */
    private class DimOverlayRoot(context: Context) : FrameLayout(context) {

        var onOutsideTouch: (() -> Unit)? = null
        var onBackPressed: (() -> Unit)? = null
        private var card: View? = null
        private val cardLocation = IntArray(2)

        fun setCard(view: View) {
            card = view
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && !isInsideCard(ev.rawX, ev.rawY)) {
                onOutsideTouch?.invoke()
                return true
            }
            return super.dispatchTouchEvent(ev)
        }

        private fun isInsideCard(rawX: Float, rawY: Float): Boolean {
            val target = card ?: return false
            if (target.width <= 0 || target.height <= 0) return false
            target.getLocationOnScreen(cardLocation)
            val left = cardLocation[0]
            val top = cardLocation[1]
            return rawX >= left && rawX <= left + target.width && rawY >= top && rawY <= top + target.height
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBackPressed?.invoke()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }
}

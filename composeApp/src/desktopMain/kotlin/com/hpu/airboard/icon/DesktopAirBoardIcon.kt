package com.hpu.airboard.icon

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/**
 * 桌面端统一图标绘制（窗口标题栏 / 任务栏 / 系统托盘共用）。
 *
 * 几何完全对齐 Android `res/drawable/ic_launcher_foreground.xml` 的 108×108 viewport：
 * - 深色底 `#0E1014`（与 `res/values/colors.xml` 的 `ic_launcher_background` 一致）
 * - 白色显示器圆角轮廓 + 底座（`#F5F7FA`，strokeWidth 4）
 * - 橙色折线批注笔迹（`#FF6B35`，strokeWidth 4）
 *
 * 小尺寸适配：≤64px 时按比例加粗描边（避免 16/32px 下白线糊成一片），
 * ≤32px 时省略底座竖杆、仅保留横向底座线。打包期 `build.gradle.kts` 的
 * `drawAirBoardIcon()` 复刻同一套几何与加粗策略，修改时需同步两处。
 */
internal object DesktopAirBoardIcon {
    private val Background = Color(0x0E, 0x10, 0x14)
    private val Foreground = Color(0xF5, 0xF7, 0xFA)
    private val Accent = Color(0xFF, 0x6B, 0x35)

    fun draw(size: Int): BufferedImage {
        val imageSize = size.coerceAtLeast(16)
        val image = BufferedImage(imageSize, imageSize, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)

            val s = imageSize.toFloat()
            val k = s / 108f
            val compact = s <= 32f
            val stroke = if (s <= 64f) maxOf(4f * k, s * 0.042f) else 4f * k

            // 深色圆角底（对应 Android 自适应图标背景）
            val corner = (s * 0.16f).toInt().coerceAtLeast(1)
            g.color = Background
            g.fillRoundRect(0, 0, imageSize, imageSize, corner, corner)

            // 显示器外框：path M38,34 H70 A8,8 ... Z（x=30..78, y=34..72, r=8）
            g.stroke = BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.color = Foreground
            g.draw(RoundRectangle2D.Float(30f * k, 34f * k, 48f * k, 38f * k, 16f * k, 16f * k))

            // 底座：M54,72 V79 M44,81 H64；≤32px 省略竖杆，保留单行底座
            if (compact) {
                g.draw(Line2D.Float(44f * k, 79f * k, 64f * k, 79f * k))
            } else {
                g.draw(Line2D.Float(54f * k, 72f * k, 54f * k, 79f * k))
                g.draw(Line2D.Float(44f * k, 81f * k, 64f * k, 81f * k))
            }

            // 橙色批注折线：M41,58 L50,47 L56,54 L67,43
            g.color = Accent
            g.stroke = BasicStroke(
                if (compact) stroke * 0.95f else stroke,
                BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND,
            )
            val trace = Path2D.Float()
            trace.moveTo(41f * k, 58f * k)
            if (compact) {
                // ≤32px 简化为两段折峰，避免三段细节在 8px 内糊成色块
                trace.lineTo(54f * k, 46f * k)
                trace.lineTo(67f * k, 55f * k)
            } else {
                trace.lineTo(50f * k, 47f * k)
                trace.lineTo(56f * k, 54f * k)
                trace.lineTo(67f * k, 43f * k)
            }
            g.draw(trace)
        } finally {
            g.dispose()
        }
        return image
    }
}

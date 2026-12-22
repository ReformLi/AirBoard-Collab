package com.hpu.airboard.overlay

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D

/** PC 工具栏矢量图标（与 Android `res/drawable/ic_overlay_*.xml` 一一对应）。 */
internal enum class DesktopOverlayIcon {
    PENCIL,
    EYE,
    EYE_OFF,
    MAIN,
    PEN,
    RECT,
    ARROW,
    ERASER,
    UNDO,
    CLEAR,
}

/**
 * AWT Graphics2D 自绘矢量图标（不引入图标库；不依赖 Android VectorDrawable）。
 *
 * 规格与 Android 矢量图一致：24×24 viewport、描边 1.8、圆头（CAP_ROUND）、圆角（JOIN_ROUND）。
 * 调用方传入逻辑坐标下的左上角（画布已按 `scale` 放大），图标颜色由 [color] 指定。
 * 路径数据与 `composeApp/src/androidMain/res/drawable/ic_overlay_*.xml`（含 `src/main/res/drawable/ic_overlay_main.xml`）保持同源；
 * CLEAR 为 PC 端末尾“清空”按钮新增的垃圾桶图标（Android 清空入口在设置弹框内，无独立图标）；
 * EYE / EYE_OFF 为组 18“隐藏批注层”按钮图标（可见态眼睛斜线 / 隐藏态眼睛，与 Android `ic_overlay_eye` / `ic_overlay_eye_off` 同源）；
 * EYE 曾用于展开态主按钮，组 10 起 PC 展开态主按钮改用 MAIN 三横线（与 Android 组 9 一致）。
 */
internal object DesktopOverlayIcons {

    /** 图标 viewport 逻辑边长。 */
    const val VIEWPORT: Float = 24f

    /** 描边宽度（逻辑像素，与 Android VectorDrawable 的 strokeWidth 1.8 一致）。 */
    const val STROKE_WIDTH: Float = 1.8f

    /** `ic_overlay_main.xml` 三横线图标的描边宽度（与该资源 strokeWidth 1.5 一致）。 */
    private const val MAIN_STROKE_WIDTH: Float = 1.5f

    /** 在 [left] / [top] 为左上角的 24×24 逻辑区域内绘制 [icon]。 */
    fun paint(g2: Graphics2D, icon: DesktopOverlayIcon, left: Float, top: Float, color: Color) {
        val previousColor = g2.color
        val previousStroke = g2.stroke
        val g = g2.create() as Graphics2D
        try {
            g.translate(left.toDouble(), top.toDouble())
            g.color = color
            val strokeWidth = if (icon == DesktopOverlayIcon.MAIN) MAIN_STROKE_WIDTH else STROKE_WIDTH
            g.stroke = BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            when (icon) {
                DesktopOverlayIcon.PENCIL -> paintPencil(g)
                DesktopOverlayIcon.EYE -> paintEye(g)
                DesktopOverlayIcon.EYE_OFF -> paintEyeOff(g)
                DesktopOverlayIcon.MAIN -> paintMain(g)
                DesktopOverlayIcon.PEN -> paintPen(g)
                DesktopOverlayIcon.RECT -> paintRect(g)
                DesktopOverlayIcon.ARROW -> paintArrow(g)
                DesktopOverlayIcon.ERASER -> paintEraser(g)
                DesktopOverlayIcon.UNDO -> paintUndo(g)
                DesktopOverlayIcon.CLEAR -> paintClear(g)
            }
        } finally {
            g.dispose()
            g2.color = previousColor
            g2.stroke = previousStroke
        }
    }

    private fun paintPencil(g: Graphics2D) {
        // M4.5,19.5 L5.3,15.7 L15.8,5.2 L18.8,8.2 L8.3,18.7 Z
        val body = Path2D.Double().apply {
            moveTo(4.5, 19.5)
            lineTo(5.3, 15.7)
            lineTo(15.8, 5.2)
            lineTo(18.8, 8.2)
            lineTo(8.3, 18.7)
            closePath()
        }
        g.draw(body)
        // M14.2,6.8 L17.2,9.8
        g.draw(
            Path2D.Double().apply {
                moveTo(14.2, 6.8)
                lineTo(17.2, 9.8)
            },
        )
    }

    private fun paintEye(g: Graphics2D) {
        // M2.5,12 C5,7.2 8.4,5 12,5 C15.6,5 19,7.2 21.5,12 C19,16.8 15.6,19 12,19 C8.4,19 5,16.8 2.5,12 Z
        val lens = Path2D.Double().apply {
            moveTo(2.5, 12.0)
            curveTo(5.0, 7.2, 8.4, 5.0, 12.0, 5.0)
            curveTo(15.6, 5.0, 19.0, 7.2, 21.5, 12.0)
            curveTo(19.0, 16.8, 15.6, 19.0, 12.0, 19.0)
            curveTo(8.4, 19.0, 5.0, 16.8, 2.5, 12.0)
            closePath()
        }
        g.draw(lens)
        // 瞳孔：M12,9 A3,3 0 1,1 12,15 A3,3 0 1,1 12,9 Z
        g.draw(Ellipse2D.Double(9.0, 9.0, 6.0, 6.0))
    }

    private fun paintEyeOff(g: Graphics2D) {
        paintEye(g)
        // 斜线：M4,4 L20,20（与 Android ic_overlay_eye_off.xml 同源）
        g.draw(
            Path2D.Double().apply {
                moveTo(4.0, 4.0)
                lineTo(20.0, 20.0)
            },
        )
    }

    private fun paintMain(g: Graphics2D) {
        // 与 composeApp/src/main/res/drawable/ic_overlay_main.xml 同源：
        // M2,15.5v2h20v-2L2,15.5z M2,10.5v2h20v-2L2,10.5z M2,5.5v2h20v-2L2,5.5z（1.5 描边）
        g.draw(Rectangle2D.Double(2.0, 15.5, 20.0, 2.0))
        g.draw(Rectangle2D.Double(2.0, 10.5, 20.0, 2.0))
        g.draw(Rectangle2D.Double(2.0, 5.5, 20.0, 2.0))
    }

    private fun paintPen(g: Graphics2D) {
        // M9.06,11.9 L17.13,3.83 A2.85,2.85 0 0,1 21.16,7.86 L13.08,15.94
        g.draw(
            Path2D.Double().apply {
                moveTo(9.06, 11.9)
                lineTo(17.13, 3.83)
            },
        )
        // 笔杆端部半圆弧：圆心 (19.145,5.845)、半径 2.85，从 135° 顺时针扫到 -45°
        g.draw(
            Arc2D.Double(
                19.145 - 2.85,
                5.845 - 2.85,
                5.7,
                5.7,
                135.0,
                -180.0,
                Arc2D.OPEN,
            ),
        )
        g.draw(
            Path2D.Double().apply {
                moveTo(21.16, 7.86)
                lineTo(13.08, 15.94)
            },
        )
        // M7.07,14.94 C5.41,14.94 4.07,16.29 4.07,17.96 C4.07,19.29 1.57,19.48 2.07,19.98
        // C3.15,21.08 4.56,22 6.07,22 C8.27,22 10.07,20.2 10.07,17.96 C10.07,16.29 8.73,14.94 7.07,14.94 Z
        val nib = Path2D.Double().apply {
            moveTo(7.07, 14.94)
            curveTo(5.41, 14.94, 4.07, 16.29, 4.07, 17.96)
            curveTo(4.07, 19.29, 1.57, 19.48, 2.07, 19.98)
            curveTo(3.15, 21.08, 4.56, 22.0, 6.07, 22.0)
            curveTo(8.27, 22.0, 10.07, 20.2, 10.07, 17.96)
            curveTo(10.07, 16.29, 8.73, 14.94, 7.07, 14.94)
            closePath()
        }
        g.draw(nib)
    }

    private fun paintRect(g: Graphics2D) {
        // M4.5,6.5 L19.5,6.5 L19.5,17.5 L4.5,17.5 Z
        g.draw(Rectangle2D.Double(4.5, 6.5, 15.0, 11.0))
    }

    private fun paintArrow(g: Graphics2D) {
        // M4.5,19.5 L19.5,4.5
        g.draw(
            Path2D.Double().apply {
                moveTo(4.5, 19.5)
                lineTo(19.5, 4.5)
            },
        )
        // M10.5,4.5 L19.5,4.5 L19.5,13.5
        g.draw(
            Path2D.Double().apply {
                moveTo(10.5, 4.5)
                lineTo(19.5, 4.5)
                lineTo(19.5, 13.5)
            },
        )
    }

    private fun paintEraser(g: Graphics2D) {
        // M7,21 L2.7,16.7 C1.7,15.7 1.7,14.2 2.7,13.3 L12.3,3.7 C13.3,2.7 14.8,2.7 15.7,3.7
        // L21.3,9.3 C22.3,10.3 22.3,11.8 21.3,12.7 L13,21
        val body = Path2D.Double().apply {
            moveTo(7.0, 21.0)
            lineTo(2.7, 16.7)
            curveTo(1.7, 15.7, 1.7, 14.2, 2.7, 13.3)
            lineTo(12.3, 3.7)
            curveTo(13.3, 2.7, 14.8, 2.7, 15.7, 3.7)
            lineTo(21.3, 9.3)
            curveTo(22.3, 10.3, 22.3, 11.8, 21.3, 12.7)
            lineTo(13.0, 21.0)
        }
        g.draw(body)
        // M22,21 L7,21 M5,11 L14,20
        g.draw(
            Path2D.Double().apply {
                moveTo(22.0, 21.0)
                lineTo(7.0, 21.0)
                moveTo(5.0, 11.0)
                lineTo(14.0, 20.0)
            },
        )
    }

    private fun paintUndo(g: Graphics2D) {
        // M9,14 L4,9 L9,4
        g.draw(
            Path2D.Double().apply {
                moveTo(9.0, 14.0)
                lineTo(4.0, 9.0)
                lineTo(9.0, 4.0)
            },
        )
        // M4,9 L14.5,9 A5.5,5.5 0 0,1 14.5,20 L11,20
        g.draw(
            Path2D.Double().apply {
                moveTo(4.0, 9.0)
                lineTo(14.5, 9.0)
            },
        )
        // 圆弧：圆心 (14.5,14.5)、半径 5.5，从顶部 90° 顺时针经右侧到 -90°（底部）
        g.draw(Arc2D.Double(14.5 - 5.5, 14.5 - 5.5, 11.0, 11.0, 90.0, -180.0, Arc2D.OPEN))
        g.draw(
            Path2D.Double().apply {
                moveTo(14.5, 20.0)
                lineTo(11.0, 20.0)
            },
        )
    }

    private fun paintClear(g: Graphics2D) {
        // 垃圾桶：盖子 M4,6.5 L20,6.5；提手 M9.5,6.5 L9.5,4.6 C9.5,4 9.9,3.6 10.5,3.6
        // L13.5,3.6 C14.1,3.6 14.5,4 14.5,4.6 L14.5,6.5
        val lid = Path2D.Double().apply {
            moveTo(4.0, 6.5)
            lineTo(20.0, 6.5)
            moveTo(9.5, 6.5)
            lineTo(9.5, 4.6)
            curveTo(9.5, 4.0, 9.9, 3.6, 10.5, 3.6)
            lineTo(13.5, 3.6)
            curveTo(14.1, 3.6, 14.5, 4.0, 14.5, 4.6)
            lineTo(14.5, 6.5)
        }
        g.draw(lid)
        // 桶身 M6.5,6.5 L7.3,19.4 C7.4,20.3 8.1,21 9,21 L15,21 C15.9,21 16.6,20.3 16.7,19.4 L17.5,6.5
        val can = Path2D.Double().apply {
            moveTo(6.5, 6.5)
            lineTo(7.3, 19.4)
            curveTo(7.4, 20.3, 8.1, 21.0, 9.0, 21.0)
            lineTo(15.0, 21.0)
            curveTo(15.9, 21.0, 16.6, 20.3, 16.7, 19.4)
            lineTo(17.5, 6.5)
        }
        g.draw(can)
        // 内竖线 M10.2,10.5 L10.5,17 M13.8,10.5 L13.5,17
        g.draw(
            Path2D.Double().apply {
                moveTo(10.2, 10.5)
                lineTo(10.5, 17.0)
                moveTo(13.8, 10.5)
                lineTo(13.5, 17.0)
            },
        )
    }
}

package com.hpu.airboard.host

import java.awt.GraphicsEnvironment
import java.awt.Rectangle

/**
 * 桌面屏幕信息（用于多屏选择与 DPI 说明）。
 *
 * @param id 稳定标识，格式 `screen-<GraphicsEnvironment.screenDevices 下标>`，例如 `screen-0`。
 * @param bounds 目标屏在 AWT 用户空间（逻辑坐标）中的边界；多屏时 x/y 可能为负数或非 0。
 * @param scaleX 目标屏默认配置 `defaultTransform.scaleX`（HiDPI/Retina 通常为 2.0）。
 * @param scaleY 目标屏默认配置 `defaultTransform.scaleY`。
 * @param isPrimary 是否为系统主屏（非 headless 环境下通常恰有一个）。
 */
data class DesktopScreenInfo(
    val id: String,
    val bounds: Rectangle,
    val scaleX: Double,
    val scaleY: Double,
    val isPrimary: Boolean,
) {
    /** 期望的物理像素宽度（逻辑宽度 × scaleX），用于采集端选择原生分辨率图像。 */
    val physicalWidth: Int get() = (bounds.width * scaleX).toInt().coerceAtLeast(1)

    /** 期望的物理像素高度（逻辑高度 × scaleY）。 */
    val physicalHeight: Int get() = (bounds.height * scaleY).toInt().coerceAtLeast(1)
}

/** 屏幕 id 的统一构造函数；采集端按同样规则解析下标。 */
internal fun desktopScreenId(index: Int): String = "screen-$index"

/**
 * 枚举当前桌面环境的屏幕列表；headless 或无图形设备时返回空列表，不抛异常。
 */
fun enumerateDesktopScreens(): List<DesktopScreenInfo> {
    if (GraphicsEnvironment.isHeadless()) return emptyList()
    return try {
        val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val devices = env.screenDevices
        if (devices.isEmpty()) return emptyList()
        val primaryDevice = env.defaultScreenDevice
        val primaryIdString = primaryDevice?.iDstring
        devices.mapIndexed { index, device ->
            val config = device.defaultConfiguration
            val bounds = Rectangle(config.bounds)
            val transform = config.defaultTransform
            DesktopScreenInfo(
                id = desktopScreenId(index),
                bounds = bounds,
                scaleX = transform.scaleX,
                scaleY = transform.scaleY,
                isPrimary = device === primaryDevice ||
                    (primaryIdString != null && device.iDstring == primaryIdString),
            )
        }
    } catch (t: Throwable) {
        emptyList()
    }
}

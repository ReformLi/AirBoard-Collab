package com.hpu.airboard.host

import androidx.compose.runtime.Composable

/** Android 端不显示屏幕选择控件（屏幕选择仅用于 Desktop 多屏采集）。 */
@Composable
actual fun PlatformScreenSelector(isSharing: Boolean, enabled: Boolean) {
    // Android 端为空实现：MediaProjection 由系统录屏授权弹窗选择采集范围
}

/** Android 端不显示桌面平台提示（录屏授权与前台服务流程由系统弹窗与现有提示条承担）。 */
@Composable
actual fun PlatformSharingHints(isSharing: Boolean) {
    // Android 端为空实现
}

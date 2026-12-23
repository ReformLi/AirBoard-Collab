package com.hpu.airboard.host

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/**
 * 平台二维码图像：输入完整配对 URL，输出可扫描的二维码（白底黑码 + 4 模块静区）。
 *
 * 编码统一使用 `com.google.zxing:core`（唯一新依赖）；Android 输出 Bitmap、Desktop 输出 BufferedImage，
 * 由各平台 actual 负责，commonMain 只约定尺寸与内容。
 */
@Composable
expect fun PairingQrCodeImage(
    content: String,
    size: Dp,
    modifier: Modifier = Modifier,
)

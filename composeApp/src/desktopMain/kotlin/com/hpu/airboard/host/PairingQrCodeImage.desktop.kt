package com.hpu.airboard.host

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.image.BufferedImage

/** PC 配对二维码：zxing core 编码 → BufferedImage（白底黑码 + 4 模块静区）。 */
@Composable
actual fun PairingQrCodeImage(
    content: String,
    size: Dp,
    modifier: Modifier,
) {
    val image = remember(content) {
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            512,
            512,
            mapOf(EncodeHintType.MARGIN to 0),
        )
        val module = (512 / matrix.width).coerceAtLeast(1)
        val quiet = module * 4
        val total = matrix.width + quiet * 2
        BufferedImage(total, total, BufferedImage.TYPE_INT_RGB).apply {
            for (y in 0 until total) {
                for (x in 0 until total) {
                    val inCode = x >= quiet && x < quiet + matrix.width &&
                        y >= quiet && y < quiet + matrix.height
                    val dark = inCode && matrix.get(x - quiet, y - quiet)
                    setRGB(x, y, if (dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
                }
            }
        }
    }
    Image(
        bitmap = image.toComposeImageBitmap(),
        contentDescription = "配对二维码",
        modifier = modifier.size(size),
    )
}
